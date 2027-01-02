package com.bobbuy.statements;

import static com.bobbuy.statements.Statements.check;

import com.bobbuy.fees.FeePreview;
import com.bobbuy.model.OrderStatus;
import com.bobbuy.model.PaymentStatus;
import com.bobbuy.service.MerchantPriceRevisions;
import com.bobbuy.service.MerchantWorkScope;
import com.bobbuy.service.OrderWriteCoordinator;
import java.time.LocalDateTime;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
public class StatementSelection {
    public record Share(MerchantPriceRevisions.Target target, UUID stockId, long tripId, String businessId,
                        LocalDateTime orderedAt, String productId, String name, long yen,
                        StatementEligibility.Proof proof) {}
    record Selected(List<Share> shares, List<StatementPayments.Existing> existing, FeePreview.Result fees) {}

    private final MerchantWorkScope scope;
    private final OrderWriteCoordinator writers;
    private final MerchantPriceRevisions prices;
    private final Optional<StatementEligibility> eligibility;
    private final StatementPayments payments;
    private final FeePreview fees;
    private final JdbcTemplate db;

    public StatementSelection(MerchantWorkScope scope, OrderWriteCoordinator writers, MerchantPriceRevisions prices,
                              Optional<StatementEligibility> eligibility, StatementPayments payments,
                              FeePreview fees, JdbcTemplate db) {
        this.scope = scope;
        this.writers = writers;
        this.prices = prices;
        this.eligibility = eligibility;
        this.payments = payments;
        this.fees = fees;
        this.db = db;
    }

    private StatementEligibility adapter() {
        return eligibility.orElseThrow(() -> new Statements.Conflict("ELIGIBILITY_UNAVAILABLE"));
    }

    void requireCollection(List<Share> shares) {
        check(shares != null && !shares.isEmpty(), "NO_SHARES");
        // Same profile then ascending trip lock order as issue. Use only the authorized snapshot.
        shares.stream().mapToLong(Share::tripId).distinct().sorted().forEachOrdered(adapter()::requireCollection);
    }

    Selected resolve(long merchant, UUID profile, Statements.Draft draft) {
        var adapter = adapter();
        check(draft != null && draft.items() != null && !draft.items().isEmpty(), "NO_SHARES");
        var grouped = new TreeMap<Long, Set<UUID>>();
        Set<UUID> allocations = new HashSet<>();
        for (var ref : draft.items()) {
            check(ref != null && ref.orderId() != null && ref.allocationId() != null
                    && allocations.add(ref.allocationId()), "INVALID_SELECTION");
            grouped.computeIfAbsent(ref.orderId(), k -> new TreeSet<>()).add(ref.allocationId());
        }
        var anchors = grouped.keySet().stream().map(scope::order).toList();
        List<Long> trips = new ArrayList<>();
        for (var a : anchors) {
            check(profile.equals(a.profileId()) && a.tripId() != null, "WRONG_PROFILE_OR_TRIP");
            trips.add(a.tripId());
            trips.add(a.heldFromTripId());
        }
        writers.trips(trips);
        List<Share> shares = new ArrayList<>();
        List<StatementPayments.Existing> receipts = new ArrayList<>();
        Map<FeePreview.OrderRef, Set<UUID>> visits = new LinkedHashMap<>();
        Set<UUID> stocks = new HashSet<>();
        for (var anchor : anchors) {
            var order = writers.order(anchor.orderId());
            check(Objects.equals(order.getTripId(), anchor.tripId())
                    && Objects.equals(order.getHeldFromTripId(), anchor.heldFromTripId())
                    && profile.equals(order.getMerchantProfileId()), "ORDER_CHANGED");
            scope.lockForEdit(anchor.orderId());
            check(!order.isHeld() && EnumSet.of(OrderStatus.CONFIRMED, OrderStatus.PURCHASED, OrderStatus.DELIVERED)
                    .contains(order.getStatus()) && order.getBillingConfirmedAt() == null, "ORDER_NOT_ELIGIBLE");
            check(order.getPaymentStatus() == PaymentStatus.UNPAID, "CHECK_PAYMENT_STATUS");
            receipts.addAll(payments.existing(order));
            var current = prices.prices(order.getId());
            check("JPY".equals(order.getCurrency()) && "JPY".equals(current.currency().getCurrencyCode()), "CURRENCY");
            var ref = new FeePreview.OrderRef(order.getTripId(), order.getBusinessId());
            Set<UUID> actual = new HashSet<>();
            visits.put(ref, actual);
            boolean pickup = false;
            for (UUID id : grouped.get(order.getId())) {
                var item = current.items().stream().filter(i -> i.target() != null && id.equals(i.target().allocationId()))
                        .findFirst().orElseThrow(() -> new Statements.Conflict("UNKNOWN_SHARE"));
                check(!item.gift(), "GIFT_NOT_CHARGEABLE");
                check(item.billable(), "SHARE_NOT_CONFIRMED");
                UUID stock = item.evidence().unit().stockUnitId();
                check(stocks.add(stock) && db.queryForObject("""
                        select count(*) from bb_statement_share where allocation_id=? or stock_id=?
                        """, Long.class, id, stock) == 0, "ALREADY_BILLED");
                var proof = adapter.lock(merchant, profile, item.target(), stock)
                        .orElseThrow(() -> new Statements.Conflict("CHECK_FULFILMENT:" + id));
                check(proof.revision() >= 0 && proof.pickup() == (proof.visitId() == null), "INVALID_PROOF");
                if (proof.pickup()) pickup = true;
                else actual.add(proof.visitId());
                check(!pickup || actual.isEmpty(), "MIXED_FULFILMENT");
                var line = order.getLines().stream().filter(l -> l.getId() == item.target().lineId())
                        .findFirst().orElseThrow(() -> new Statements.Conflict("MISSING_LINE"));
                long yen = item.evidence().detail().finalPrice().amount().longValueExact();
                shares.add(new Share(item.target(), stock, order.getTripId(), order.getBusinessId(),
                        order.getCreatedAt(), line.getSkuId(), line.getItemName(), yen, proof));
            }
        }
        var items = shares.stream().map(s -> new FeePreview.Item(s.target.allocationId().toString(), s.yen)).toList();
        var charged = new FeePreview.Charged(Set.of(), new HashSet<>(db.queryForList("""
                select visit_key from bb_statement_visit where merchant_id=? and profile_id=?
                """, String.class, merchant, profile)));
        var input = new FeePreview.Input(items, List.copyOf(visits.keySet()), draft.freightOverrides(), draft.serviceOverride());
        var result = fees.calculateSelected(profile, input, charged, visits);
        check(result.pending().isEmpty() && result.totalYen() != null, "CHECK_FEES");
        return new Selected(shares, receipts, result);
    }

    void freeze(UUID statement, Share share) {
        var target = share.target;
        var receipt = prices.bill(UUID.randomUUID(), target, statement.toString());
        db.update("""
            insert into bb_statement_share(statement_id,order_id,line_id,allocation_id,stock_id,billed_revision,final_yen)
            values(?,?,?,?,?,?,?)
            """, statement, target.orderId(), target.lineId(), target.allocationId(), share.stockId,
                receipt.revision(), share.yen);
    }
}

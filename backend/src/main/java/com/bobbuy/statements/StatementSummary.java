package com.bobbuy.statements;

import com.bobbuy.model.OrderHeader;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.*;
import org.springframework.stereotype.Component;

/** V86 is the only source of settlement amounts. Never add legacy ledger rows to linked receipts. */
@Component
public class StatementSummary {
    public record Share(long tripId, long orderId, long lineId, UUID allocationId, long yen) {}
    public record Payment(long ledgerId, Long originalLedgerId, LocalDateTime occurredAt, long netYen) {}
    public record Bill(UUID profileId, UUID statementId, Instant issuedAt, List<Share> shares, long goods,
                       Long fees, Long creditUsed, Long debtAdded, Long due, List<Payment> payments,
                       Long received, Long outstanding, String state, boolean carriedForward) {}
    public record Result(String currency, long goods, Long fees, Long received, Long outstanding,
                         Long credit, Long debt, Map<UUID,Statements.Balance> balances, List<Bill> bills,
                         List<UUID> unsettled, Set<UUID> unbilledAllocations, Set<Long> ordersWithoutStatement) {}

    private final Statements statements;
    public StatementSummary(Statements statements) { this.statements = statements; }

    Result read(long merchant, Set<Long> trips, UUID profile, List<OrderHeader> orders, List<ProcurementSummary.Line> lines) {
        Set<UUID> unbilledAllocations = new TreeSet<>();
        lines.forEach(l -> unbilledAllocations.addAll(l.allocated()));
        Set<UUID> profiles = new TreeSet<>();
        if (profile != null) profiles.add(profile);
        Set<Long> unbilled = new TreeSet<>();
        for (var order : orders) {
            if (order.getMerchantProfileId() != null) profiles.add(order.getMerchantProfileId());
            unbilled.add(order.getId());
        }
        List<Bill> bills = new ArrayList<>();
        List<UUID> unsettled = new ArrayList<>();
        Map<UUID,Statements.Balance> balances = new TreeMap<>();
        Set<Long> ledgers = new HashSet<>();
        long goods = 0, fees = 0, received = 0, outstanding = 0;
        boolean partial = false;
        for (UUID owner : profiles) {
            for (UUID id : statements.list(owner)) {
                var detail = statements.detail(owner,id);
                var snapshot = detail.snapshot();
                if (snapshot.merchantId()!=merchant || !owner.equals(snapshot.profileId()) || !"JPY".equals(snapshot.currency()))
                    throw new IllegalStateException("Statement scope mismatch");
                var shares = snapshot.shares().stream().filter(s -> trips.isEmpty() || trips.contains(s.tripId()))
                        .map(s -> new Share(s.tripId(),s.target().orderId(),s.target().lineId(),s.target().allocationId(),s.yen()))
                        .toList();
                if (shares.isEmpty()) continue;
                shares.forEach(s -> {
                    unbilled.remove(s.orderId);
                    unbilledAllocations.remove(s.allocationId);
                });
                long subtotal = shares.stream().mapToLong(Share::yen).reduce(0,Math::addExact);
                goods = Math.addExact(goods,subtotal);
                // No proportional split of a cross-trip payment or fee without an explicit attribution.
                if (shares.size() != snapshot.shares().size()) {
                    partial = true;
                    bills.add(new Bill(owner,id,detail.issuedAt(),shares,subtotal,null,null,null,null,List.of(),
                            null,null,"CROSS_TRIP",detail.carriedForward()));
                    continue;
                }
                var amounts = snapshot.amounts();
                long extra = Math.subtractExact(amounts.total(),subtotal);
                if (subtotal != snapshot.goodsYen() || extra < 0) throw new IllegalStateException("Invalid statement total");
                List<Payment> entries = new ArrayList<>();
                for (var p : detail.payments()) {
                    if (!ledgers.add(p.ledgerId())) throw new IllegalStateException("Repeated statement ledger");
                    entries.add(new Payment(p.ledgerId(),p.originalLedgerId(),p.occurredAt(),p.netYen()));
                }
                fees = Math.addExact(fees,extra);
                received = Math.addExact(received,detail.received());
                outstanding = Math.addExact(outstanding,detail.outstanding());
                if (detail.outstanding()>0) unsettled.add(id);
                if (trips.isEmpty()) balances.put(owner,detail.current());
                bills.add(new Bill(owner,id,detail.issuedAt(),shares,subtotal,extra,amounts.creditUsed(),amounts.debtAdded(),
                        amounts.due(),entries,detail.received(),detail.outstanding(),detail.state(),detail.carriedForward()));
            }
        }
        boolean unknown = partial || bills.isEmpty();
        long credit = balances.values().stream().mapToLong(Statements.Balance::yen).filter(v -> v>0).reduce(0,Math::addExact);
        long debt = balances.values().stream().mapToLong(Statements.Balance::yen).filter(v -> v<0).reduce(0,Math::addExact);
        return new Result("JPY",goods,unknown ? null : fees,unknown ? null : received,unknown ? null : outstanding,
                balances.isEmpty()?null:credit,balances.isEmpty()?null:debt,balances,bills,unsettled,unbilledAllocations,unbilled);
    }
}

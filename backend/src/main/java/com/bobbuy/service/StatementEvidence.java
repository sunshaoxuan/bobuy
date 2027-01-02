package com.bobbuy.service;

import com.bobbuy.model.*;
import com.bobbuy.repository.OrderHeaderRepository;
import com.bobbuy.selfdelivery.DeliveryFacts;
import com.bobbuy.selfdelivery.DeliveryLedger;
import com.bobbuy.service.MerchantPriceRevisions.Target;
import com.bobbuy.service.MerchantPurchases.Stock;
import com.bobbuy.statements.StatementCandidateEvidence;
import com.bobbuy.statements.StatementEligibility;
import java.math.BigDecimal;
import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class StatementEvidence implements StatementEligibility, StatementCandidateEvidence {
    private final MerchantWorkScope scope;
    private final TripAdmission admission;
    private final OrderHeaderRepository orders;
    private final MerchantPurchases purchases;
    private final MerchantReceipts receipts;
    private final MerchantPriceRevisions prices;
    private final DeliveryLedger ledger;
    private final JdbcClient db;

    public StatementEvidence(MerchantWorkScope scope, TripAdmission admission,
            OrderHeaderRepository orders, MerchantPurchases purchases, MerchantReceipts receipts,
            MerchantPriceRevisions prices, DeliveryLedger ledger, JdbcClient db) {
        this.scope = scope;
        this.admission = admission;
        this.orders = orders;
        this.purchases = purchases;
        this.receipts = receipts;
        this.prices = prices;
        this.ledger = ledger;
        this.db = db;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void requireCollection(long tripId) {
        admission.requireActive(tripId);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<Proof> lock(long merchant, UUID profile, Target target, UUID stockId) {
        // StatementSelection already owns the sorted trip and order locks.
        return resolve(merchant, profile, target, stockId, true);
    }

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public boolean verified(long merchant, UUID profile, Target target, UUID stockId) {
        return resolve(merchant, profile, target, stockId, false).isPresent();
    }

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Optional<Boolean> delivered(long merchant, UUID profile, Stock stock) {
        // Historical delivery counts must survive billing and do not imply eligibility.
        if (stock.orderId() == null || stock.lineId() == null || stock.allocationId() == null
                || merchant != scope.merchant().merchantId() || profile == null) return Optional.empty();
        var owner = scope.order(stock.orderId());
        if (!profile.equals(owner.profileId()) || owner.tripId() == null) return Optional.empty();
        var event = ledger.completed(profile, stock.orderId(), stock.lineId(), stock.allocationId(), stock.unit().stockUnitId());
        if (event.isEmpty()) return Optional.of(false);
        return confirmed(merchant, owner.tripId(), stock, event.get()) ? Optional.of(true) : Optional.empty();
    }

    private Optional<Proof> resolve(long merchant, UUID profile, Target target, UUID stockId, boolean writing) {
        if (merchant != scope.merchant().merchantId() || profile == null || stockId == null || target == null
                || target.allocationId() == null) return Optional.empty();
        var owner = scope.order(target.orderId());
        if (!profile.equals(owner.profileId()) || owner.tripId() == null) return Optional.empty();
        if (writing) admission.requireActive(owner.tripId());
        else if (admission.effectiveMode(owner.tripId()) != TripAdmission.Mode.ACTIVE) return Optional.empty();
        var order = orders.findById(target.orderId()).orElseThrow();
        if (order.isHeld() || order.getBillingConfirmedAt() != null || order.getPaymentStatus() != PaymentStatus.UNPAID
                || !"JPY".equals(order.getCurrency()) || !EnumSet.of(OrderStatus.CONFIRMED, OrderStatus.PURCHASED,
                        OrderStatus.DELIVERED).contains(order.getStatus())) return Optional.empty();

        var found = purchases.allocations(target.orderId(), target.lineId()).stream()
                .filter(s -> target.allocationId().equals(s.allocationId()) && stockId.equals(s.unit().stockUnitId()))
                .findFirst();
        var paid = receipts.verified(stockId);
        if (found.isEmpty() || paid.isEmpty()) return Optional.empty();
        var stock = found.get();
        var receipt = paid.get();
        if (writing) {
            // D2 updates the header before locking stock. Shares themselves are immutable.
            db.sql("select id from bb_shop_receipt where merchant_id=? and id=? for update")
                    .params(merchant, receipt.receiptId()).query(UUID.class).single();
            stock = purchases.lockStock(List.of(stock.unit())).get(0);
            if (!found.get().equals(stock) || !paid.equals(receipts.verified(stockId))) return Optional.empty();
        }
        if (!"ALLOCATED".equals(stock.state()) || !stock.item().currency().equals("JPY")
                || !stock.purchaseLineId().equals(receipt.purchaseLineId()) || !"JPY".equals(receipt.currency())
                || receipt.net().signum() <= 0 || !receipt.stockUnitId().equals(stockId)
                || (!writing && target.evidenceVersion() != stock.unit().revision())) return Optional.empty();

        var event = ledger.completed(profile, target.orderId(), target.lineId(), target.allocationId(), stockId);
        if (event.isEmpty() || !confirmed(merchant, owner.tripId(), stock, event.get())
                || !picked(merchant, order, stock, event.get()) || !priced(target, stock, receipt, writing))
            return Optional.empty();

        var ticket = receipts.detail(receipt.receiptId());
        if (!Objects.equals(ticket.ticket().tripId(), stock.sourceTripId())
                || ticket.status().totalDifference().signum() != 0
                || ticket.review().revision() < receipt.revision()
                || ticket.review().lines().stream().noneMatch(l -> l.lineId().equals(receipt.lineId())
                    && !l.personal() && stockItemMatches(l, found.get(), receipt))) return Optional.empty();
        var done = event.get();
        return Optional.of(new Proof(done.attempt(), done.outcome() == DeliveryLedger.Outcome.PICKUP, done.visitId()));
    }

    private static boolean stockItemMatches(MerchantReceipts.Line line, Stock stock, MerchantReceipts.Verified receipt) {
        return stock.item().equals(line.item()) && line.shares().stream().anyMatch(s ->
                s.unit().stockUnitId().equals(receipt.stockUnitId()) && s.purchaseLineId().equals(receipt.purchaseLineId())
                && s.net().compareTo(receipt.net()) == 0 && s.discount().compareTo(receipt.discount()) == 0);
    }

    private boolean priced(Target target, Stock stock, MerchantReceipts.Verified receipt, boolean writing) {
        var price = prices.prices(target.orderId()).items().stream().filter(i -> i.target() != null
                && target.allocationId().equals(i.target().allocationId()) && target.lineId() == i.target().lineId()
                && target.revision() == i.target().revision() && (!writing || target.equals(i.target())))
                .findFirst();
        if (price.isEmpty() || !price.get().billable()) return false;
        var unit = price.get().evidence().unit();
        var paid = unit.verifiedPayment();
        // The sale price can differ from cost. Match only the immutable C2 payment evidence to D2.
        return unit.stockUnitId().equals(stock.unit().stockUnitId()) && same(unit.grams(),stock.piece().grams())
                && paid != null && paid.paid().compareTo(receipt.net()) == 0
                && paid.receiptRef().equals(receipt.receiptId() + "/" + receipt.lineId() + "/" + receipt.revision());
    }

    private static boolean same(BigDecimal a, BigDecimal b) {
        return a == null ? b == null : b != null && a.compareTo(b) == 0;
    }

    private boolean picked(long merchant, OrderHeader order, Stock stock, DeliveryLedger.Event done) {
        return db.sql("""
            select r.revision,r.grams from bb_pick_review r
            join bb_order_line_ref l on l.order_id=r.order_id and l.line_id=r.line_id and l.merchant_id=r.merchant_id
            where r.merchant_id=? and r.allocation_id=? and r.trip_id=? and r.profile_id=?
              and r.order_id=? and r.line_id=? and r.order_revision=? and r.stock_unit_id=? and r.stock_revision=?
              and r.picked and not l.inactive
              and r.revision=(select max(p.revision) from bb_pick_review p
                              where p.merchant_id=r.merchant_id and p.allocation_id=r.allocation_id)
              and exists(select 1 from bb_purchase_allocation a
                         join bb_purchase_decision d on d.id=a.decision_id
                         join bb_purchase_decision reviewed on reviewed.merchant_id=d.merchant_id
                              and reviewed.order_id=d.order_id and reviewed.line_id=d.line_id
                         where a.id=r.allocation_id and a.stock_unit_id=r.stock_unit_id
                           and d.merchant_id=r.merchant_id and d.order_id=r.order_id and d.line_id=r.line_id
                           and d.revision<=r.decision_revision and reviewed.revision=r.decision_revision)
              and not exists(select 1 from bb_statement_share b
                              where b.stock_id=r.stock_unit_id or b.allocation_id=r.allocation_id)
            """).params(merchant,stock.allocationId(),order.getTripId(),order.getMerchantProfileId(),
                    stock.orderId(),stock.lineId(),order.getOrderRevision(),stock.unit().stockUnitId(),stock.unit().revision())
                .query((r,n) -> r.getLong(1) == done.reviewRevision() && same(r.getBigDecimal(2),stock.piece().grams()))
                .optional().orElse(false);
    }

    private boolean confirmed(long merchant, long trip, Stock stock, DeliveryLedger.Event event) {
        if (event.tripId() != trip || event.stockRevision() != stock.unit().revision()
                || db.sql("""
                    select 1 from bb_delivery_final where merchant_id=? and allocation_id=? and stock_id=? and attempt=?
                    """).params(merchant,stock.allocationId(),stock.unit().stockUnitId(),event.attempt())
                    .query(Integer.class).optional().isEmpty()) return false;
        var facts = ledger.read(merchant,trip,Set.of(stock.orderId())).get(stock.orderId());
        return facts != null && (event.outcome() == DeliveryLedger.Outcome.PICKUP
                ? facts.mode() == DeliveryFacts.Mode.PICKUP && event.visitId() == null
                : event.outcome() == DeliveryLedger.Outcome.DELIVERED && facts.visits().contains(event.visitId()));
    }
}

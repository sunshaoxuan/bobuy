package com.bobbuy.service;

import com.bobbuy.model.OrderLineRef.Key;
import com.bobbuy.selfdelivery.DeliveryLedger;
import com.bobbuy.service.MerchantPurchases.*;
import com.bobbuy.service.MerchantStock.*;
import com.bobbuy.service.RequestLineBridge.Withdraw;
import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Called under the D4 order and stock locks. No default production adapters. */
@Service
@Transactional(propagation=Propagation.MANDATORY)
public class MerchantStockOrders implements OrderPort {
    public interface Amendments {
        Target createDeliveryLine(UUID key, Move move);
        int additionalReserved(Key source);
        void removeUnbought(UUID operationId, Withdraw input);
    }
    public interface Statements { boolean billed(UUID stockUnitId); }

    private final Optional<Amendments> amendments;
    private final DeliveryLedger delivery;
    private final Optional<Statements> statements;
    private final Optional<MerchantPurchases.Admission> admission;
    private final MerchantWorkScope scope;
    private final MerchantPicking picking;
    private final MerchantPriceRevisions prices;
    private final JdbcClient db;
    private final boolean hasEvidence;

    public MerchantStockOrders(Optional<Amendments> amendments, DeliveryLedger delivery,
            Optional<Statements> statements, Optional<MerchantPurchases.Admission> admission,
            MerchantWorkScope scope, MerchantPicking picking, MerchantPriceRevisions prices, JdbcClient db,
            Optional<MerchantPriceRevisions.EvidenceProvider> evidence) {
        this.amendments=amendments;
        this.delivery=delivery;
        this.statements=statements;
        this.admission=admission;
        this.scope=scope;
        this.picking=picking;
        this.prices=prices;
        this.db=db;
        this.hasEvidence=evidence.isPresent();
    }

    private static Conflict disabled() { return new Conflict("STOCK_ORDER_DISABLED"); }

    void admit(Long tripId) {
        long owner=scope.merchant().merchantId();
        if (tripId==null || !admission.orElseThrow(MerchantStockOrders::disabled).allowed(owner,tripId))
            throw disabled();
    }

    @Override public Target createDeliveryLine(UUID key, Move move) {
        admit(move.tripId());
        return amendments.orElseThrow(MerchantStockOrders::disabled).createDeliveryLine(key,move);
    }

    @Override public int additionalReserved(Key source) {
        admit(scope.order(source.orderId()).tripId());
        return amendments.orElseThrow(MerchantStockOrders::disabled).additionalReserved(source);
    }

    @Override public void removeUnbought(Withdraw input) { throw disabled(); }

    @Override public void removeUnbought(UUID key, Withdraw input) {
        admit(scope.order(input.source().orderId()).tripId());
        amendments.orElseThrow(MerchantStockOrders::disabled).removeUnbought(key,input);
    }

    /** Both D4 callers retain the unit lock through commit, as does DeliveryWork.record. */
    boolean frozen(Stock stock) {
        var id=stock.unit().stockUnitId();
        boolean delivered=delivery.frozen(id);
        boolean billed=statements.orElseThrow(MerchantStockOrders::disabled).billed(id);
        return delivered || billed || db.sql("""
            select 1 from bb_merchant_price_revision p join bb_purchase_decision d
              on d.order_id=p.order_id and d.line_id=p.line_id and d.merchant_id=p.merchant_id
            join bb_purchase_allocation a on a.decision_id=d.id and a.id=p.allocation_id
            where p.merchant_id=? and a.stock_unit_id=? and p.state='BILLED' limit 1
            """).params(scope.merchant().merchantId(),id).query(Integer.class).optional().isPresent();
    }

    @Override public Protection protection(Stock stock, Target target, Action action) {
        var order=scope.order(target.orderId());
        admit(order.tripId());
        if (action==Action.ADD && db.sql("""
            select 1 from bb_draft_order_snapshot s where s.order_id=? and s.line_id=?
            and ((s.manual_rate is null and s.snapshot_rate is null)
                or exists (select 1 from bb_draft_order_gift g where g.order_id=s.order_id and g.line_id=s.line_id))
            """).params(target.orderId(),target.lineId()).query(Integer.class).optional().isPresent())
            throw new Conflict("STOCK_PRICE_REVIEW");
        if (frozen(stock)) throw new Conflict("STOCK_CORRECTION_REQUIRED " + stock.unit().stockUnitId());
        if (action!=Action.ADD) {
            long review=db.sql("""
                select coalesce(max(revision),0) from bb_pick_review where merchant_id=? and allocation_id=?
                """).params(order.merchantId(),stock.allocationId()).query(Long.class).single();
            picking.requireRemovable(new MerchantPicking.Token(order.tripId(),order.profileId(),target,
                    stock.allocationId(),stock.unit(),review));
        }
        return new Protection(false,false,false,false);
    }

    @Override public void refresh(Move move, Decision decision) {
        if (!hasEvidence) throw disabled();
        var target=decision.target();
        if (move.action()==Action.ADD && decision.balance().pending() <
                additionalReserved(new Key(target.orderId(),target.lineId())))
            throw new Conflict("STOCK_RESERVED");
        var current=prices.prices(target.orderId());
        var expected=new HashMap<>(decision.allocations());
        int allocated=0;
        for (var item : current.items()) {
            var t=item.target();
            if (t==null || t.lineId()!=target.lineId()) continue;
            allocated++;
            var unit=item.evidence().unit();
            if (!expected.remove(unit.stockUnitId(),t.allocationId())) continue;
            if (move.action()!=Action.ADD) throw new Conflict("STOCK_PRICE_STALE");
            if (item.needsRefresh()) prices.revise(UUID.randomUUID(),
                    new MerchantPriceRevisions.Edit(t,null,false,move.reason()));
        }
        if (allocated!=decision.balance().allocated()) throw new Conflict("STOCK_PRICE_COUNT");
        if (move.action()==Action.ADD && !expected.isEmpty()) throw new Conflict("STOCK_PRICE_MISSING");
    }
}

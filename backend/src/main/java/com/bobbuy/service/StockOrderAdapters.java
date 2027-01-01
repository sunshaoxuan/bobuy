package com.bobbuy.service;

import com.bobbuy.model.OrderLineRef.Key;
import com.bobbuy.model.OrderStatus;
import com.bobbuy.service.MerchantPurchases.*;
import com.bobbuy.service.MerchantStock.Move;
import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** No independent quantity writer. V88 owns the order, V86 owns statement membership. */
@Service
@Transactional(propagation=Propagation.MANDATORY)
public class StockOrderAdapters implements MerchantStockOrders.Amendments, MerchantStockOrders.Statements {
    private final MerchantWorkScope scope;
    private final MerchantAmendments orders;
    private final MerchantPurchases purchases;
    private final OrderWriteCoordinator writers;
    private final JdbcClient db;

    public StockOrderAdapters(MerchantWorkScope scope, MerchantAmendments orders, MerchantPurchases purchases,
                              OrderWriteCoordinator writers, JdbcClient db) {
        this.scope=scope;
        this.orders=orders;
        this.purchases=purchases;
        this.writers=writers;
        this.db=db;
    }

    @Override public boolean billed(UUID id) {
        return db.sql("""
            select s.allocation_id from bb_statement_share s join bb_statement h on h.id=s.statement_id
            where h.merchant_id=? and s.stock_id=?
            """).params(scope.merchant().merchantId(),id).query(UUID.class).optional().isPresent();
    }

    @Override public int additionalReserved(Key source) {
        // A B4 withdrawal with a matching V88 decrease has already left the current requested quantity.
        return db.sql("""
            select count(*) from bb_request_unit u
            where u.merchant_id=? and u.source_order_id=? and u.source_line_id=? and u.state<>'CANCELLED'
            and not exists (
                select 1 from bb_request_event e join bb_order_amendment a
                  on a.operation_id=e.operation_id and a.merchant_id=u.merchant_id
                  and a.order_id=u.source_order_id and a.line_id=u.source_line_id
                where e.unit_id=u.id and e.action='WITHDRAW' and a.channel='WITHDRAW'
                  and u.ordinal_no<=a.before_qty-a.after_qty)
            """).params(scope.merchant().merchantId(),source.orderId(),source.lineId()).query(Integer.class).single();
    }

    private MerchantAmendments.State editable(long orderId,long revision) {
        scope.lockForEdit(orderId);
        var order=writers.order(orderId);
        if (order.getStatus()!=OrderStatus.CONFIRMED || !Objects.equals(order.getOrderRevision(),revision))
            throw new Conflict("STOCK_ORDER_CHANGED");
        var state=orders.state(orderId);
        if (db.sql("""
            select 1 from bb_draft_order_snapshot s join bb_order_line_ref r
              on r.order_id=s.order_id and r.line_id=s.line_id
            where s.order_id=? and not r.inactive and ((s.snapshot_rate is null and s.manual_rate is null)
              or exists (select 1 from bb_draft_order_gift g where g.order_id=s.order_id and g.line_id=s.line_id))
            limit 1
            """).param(orderId).query(Integer.class).optional().isPresent())
            throw new Conflict("STOCK_PRICE_REVIEW");
        return state;
    }

    @Override public void removeUnbought(UUID key, RequestLineBridge.Withdraw input) {
        var state=editable(input.source().orderId(),input.orderRevision());
        var row=state.rows().stream().filter(r -> r.lineId()==input.source().lineId()).findFirst()
                .orElseThrow(() -> new Conflict("STOCK_LINE_CHANGED"));
        if (state.rows().size()==1 && row.quantity()==input.quantity())
            throw new Conflict("USE_ORDER_CANCELLATION");
        if (input.quantity()>row.pending()-additionalReserved(input.source()))
            throw new Conflict("STOCK_RESERVED");
        orders.removeUnbought(key,input);
    }

    @Override public Target createDeliveryLine(UUID key, Move move) {
        var choice=move.deliveryLine();
        if (choice==null || choice.price()==null || choice.price().signum()<=0 || move.units().size()>99)
            throw new Conflict("STOCK_DELIVERY_CHOICE");
        var before=editable(choice.orderId(),choice.orderRevision());
        if (!Objects.equals(before.tripId(),move.tripId()) || !Objects.equals(before.profileId(),move.profileId()))
            throw new Conflict("STOCK_ORDER_CHANGED");
        // Read immutable item identity before the V88 product lock. D1 rechecks every selected unit under lock.
        var item=purchases.stock(move.units().get(0).stockUnitId()).item();
        if (item.mode()!=Mode.PIECE) throw new Conflict("STOCK_PRICE_REVIEW");
        if (before.rows().stream().anyMatch(r -> r.pending()>0 && r.productId().equals(item.productId())
                && r.unit().equals(item.unit()) && r.spec().equals(item.spec()) && r.mode().equals(item.mode().name())))
            throw new Conflict("STOCK_SELECT_EXISTING_LINE");
        var edit=new MerchantAmendments.Edit(null,move.units().size(),item.productId(),item.spec(),choice.price());
        var receipt=orders.amend(key,new MerchantAmendments.Input(before,List.of(edit),move.reason()));
        var after=orders.state(choice.orderId());
        var added=after.rows().stream().filter(r -> before.rows().stream().noneMatch(b -> b.lineId()==r.lineId())).toList();
        if (added.size()!=1 || after.revision()!=receipt.revision() || added.get(0).pending()!=move.units().size())
            throw new Conflict("STOCK_LINE_CHANGED");
        var row=added.get(0);
        return new Target(choice.orderId(),row.lineId(),after.revision(),row.purchaseRevision());
    }
}

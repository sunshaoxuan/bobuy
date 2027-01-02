package com.bobbuy.service;

import com.bobbuy.model.OrderLineRef.Key;
import com.bobbuy.service.MerchantPurchases.*;
import com.bobbuy.service.MerchantStock.*;
import java.time.OffsetDateTime;
import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class StockDispositions {
    public enum Kind { RETURN_STORE, PUBLIC, TRANSFER, CORRECTION }
    public record Input(Target source, Selection unit, UUID allocationId, Kind action, Target destination, String reason) {}
    public record Result(UUID operationId, Selection unit, Kind action, UUID allocationId, UUID destinationAllocationId) {}
    public record Event(Result result, long orderId, long lineId, String reason, OffsetDateTime recordedAt) {}
    public record Origin(Trace trace, MerchantReceipts.Verified ticket, List<Event> events) {}
    private static final MerchantOperations.Operation<Input,Result> OP =
            new MerchantOperations.Operation<>("stock-disposition",Result.class);
    private final MerchantStock stock;
    private final MerchantPurchases purchases;
    private final MerchantRequests requests;
    private final MerchantReceipts receipts;
    private final MerchantOperations operations;
    private final MerchantWorkScope scope;
    private final OrderWriteCoordinator writers;
    private final Optional<MerchantStockOrders> orders;
    private final JdbcClient db;

    public StockDispositions(MerchantStock stock, MerchantPurchases purchases, MerchantRequests requests,
            MerchantReceipts receipts, MerchantOperations operations, MerchantWorkScope scope,
            OrderWriteCoordinator writers, Optional<MerchantStockOrders> orders, JdbcClient db) {
        this.stock=stock;
        this.purchases=purchases;
        this.requests=requests;
        this.receipts=receipts;
        this.operations=operations;
        this.scope=scope;
        this.writers=writers;
        this.orders=orders;
        this.db=db;
    }

    private static void check(boolean valid) {
        if (!valid) throw new Conflict("STOCK_DISPOSITION_CHANGED");
    }

    @Transactional
    public Result dispose(UUID key, Input input) {
        return operations.execute(OP,key,input,() -> apply(key,input),this::authorize);
    }

    private void authorize(Result result) { purchases.stock(result.unit().stockUnitId()); }

    @Transactional(readOnly=true)
    public Result result(UUID key) { return operations.result(OP,key,this::authorize); }

    private Result apply(UUID key, Input in) {
        var port=orders.orElseThrow(() -> new Conflict("STOCK_ORDER_DISABLED"));
        var source=in.source();
        var dest=in.destination();
        check(source!=null && in.unit()!=null && in.unit().stockUnitId()!=null && in.allocationId()!=null
                && in.action()!=null && (dest!=null)==(in.action()==Kind.TRANSFER)
                && in.reason()!=null && !in.reason().isBlank() && in.reason().length()<=500);
        var from=scope.order(source.orderId());
        var to=dest==null ? null : scope.order(dest.orderId());
        check(from.tripId()!=null && from.profileId()!=null);
        if (to!=null) check(to.tripId()!=null && to.profileId()!=null && !to.profileId().equals(from.profileId()));
        writers.trips(Arrays.asList(from.tripId(),to==null?null:to.tripId()));
        var ids=new TreeSet<Long>();
        ids.add(source.orderId());
        if (to!=null) ids.add(dest.orderId());
        ids.forEach(writers::order);
        check(scope.order(source.orderId()).equals(from) && (to==null || scope.order(dest.orderId()).equals(to)));
        port.admit(from.tripId());
        var original=writers.order(source.orderId());
        check(Objects.equals(original.getOrderRevision(),source.orderRevision()));
        var id=in.unit().stockUnitId();
        var locked=purchases.lockStock(List.of(in.unit())).get(0);
        check(in.allocationId().equals(locked.allocationId()) && Objects.equals(locked.orderId(),source.orderId())
                && Objects.equals(locked.lineId(),source.lineId()));
        Selection unit=in.unit();
        UUID next=null;
        if (in.action()==Kind.CORRECTION) {
            check(port.frozen(locked) || original.getStatus()==com.bobbuy.model.OrderStatus.DELIVERED
                    || original.getDeliveryStatus()==com.bobbuy.model.DeliveryStatus.DELIVERED);
        } else {
            int quantity=original.getLines().stream().filter(l -> Objects.equals(l.getId(),source.lineId()))
                    .findFirst().orElseThrow().getQuantity();
            var released=stock.releaseForDisposition(UUID.randomUUID(),new Move(from.tripId(),from.profileId(),source,
                    List.of(unit),Action.KEEP_FOR_CUSTOMER,in.reason()));
            var shared=stock.assign(UUID.randomUUID(),new Assign(released.units().get(0),null,in.reason()));
            if (shared.requests()!=null) requests.change(UUID.randomUUID(),new MerchantRequests.Change(
                    MerchantRequests.Action.CANCEL,shared.requests().units(),in.reason()));
            unit=shared.units().get(0);
            // Cancel the order demand without creating another pending B4 request.
            port.removeUnbought(key,new RequestLineBridge.Withdraw(new Key(source.orderId(),source.lineId()),
                    source.orderRevision(),1,in.reason(),null));
            var updated=writers.order(source.orderId());
            check(updated.getOrderRevision()>source.orderRevision() &&
                    (updated.getStatus()==com.bobbuy.model.OrderStatus.CANCELLED ? quantity==1 : updated.getLines().stream()
                    .filter(l -> Objects.equals(l.getId(),source.lineId())).mapToInt(l -> l.getQuantity()).sum()==quantity-1));
            if (in.action()==Kind.RETURN_STORE) {
                check(db.sql("""
                    update bb_stock_unit set state='FROZEN',revision=revision+1
                    where id=? and revision=? and state='AVAILABLE'
                    """).params(id,unit.revision()).update()==1);
                unit=new Selection(id,unit.revision()+1);
            } else if (to!=null) {
                var added=stock.move(UUID.randomUUID(),new Move(to.tripId(),to.profileId(),dest,
                        List.of(unit),Action.ADD,in.reason()));
                unit=added.units().get(0);
                next=added.decision().allocations().get(id);
            }
        }
        db.sql("""
            insert into bb_stock_disposition(merchant_id,operation_id,stock_unit_id,allocation_id,
              order_id,line_id,action,destination_allocation_id,reason,stock_revision) values (?,?,?,?,?,?,?,?,?,?)
            """).params(from.merchantId(),key,id,in.allocationId(),source.orderId(),source.lineId(),
                in.action().name(),next,in.reason(),unit.revision()).update();
        return new Result(key,unit,in.action(),in.allocationId(),next);
    }

    @Transactional(readOnly=true,isolation=org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public Origin origin(UUID id) {
        var trace=stock.trace(id);
        var events=db.sql("""
            select * from bb_stock_disposition where merchant_id=? and stock_unit_id=? order by recorded_at,operation_id
            """).params(scope.merchant().merchantId(),id).query((r,n) -> new Event(
                new Result(r.getObject("operation_id",UUID.class),new Selection(id,r.getLong("stock_revision")),
                        Kind.valueOf(r.getString("action")),r.getObject("allocation_id",UUID.class),
                        r.getObject("destination_allocation_id",UUID.class)),
                r.getLong("order_id"),r.getLong("line_id"),r.getString("reason"),
                r.getObject("recorded_at",OffsetDateTime.class))).list();
        return new Origin(trace,receipts.verified(id).orElse(null),events);
    }
}

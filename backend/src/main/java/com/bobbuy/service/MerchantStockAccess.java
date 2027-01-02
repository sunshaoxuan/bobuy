package com.bobbuy.service;

import com.bobbuy.model.OrderLineRef.Key;
import com.bobbuy.model.Trip;
import com.bobbuy.service.MerchantPurchases.*;
import com.bobbuy.service.MerchantStock.Entry;
import jakarta.persistence.EntityManager;
import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** Advisory only. Every command still checks membership, versions and protection under lock. */
@Service
public class MerchantStockAccess {
    public record Snapshot(long tripId,String owner,List<UUID> entryProfiles,List<LineScope> lines) {}
    public record LineScope(long tripId,UUID profileId,Target target,int withdrawable,
                            List<Unit> units,List<Destination> destinations) {}
    public record Unit(Entry entry,List<String> actions) {}
    public record Destination(UUID profileId,Target target) {}

    private final MerchantWorkScope scope;
    private final TripAdmission admission;
    private final MerchantPurchases purchases;
    private final MerchantStock stock;
    private final Optional<MerchantStockOrders> orders;
    private final MerchantPicking picking;
    private final StockOrderAdapters adapters;
    private final JdbcClient db;
    private final EntityManager em;

    public MerchantStockAccess(MerchantWorkScope scope, TripAdmission admission, MerchantPurchases purchases,
            MerchantStock stock, Optional<MerchantStockOrders> orders, MerchantPicking picking,
            StockOrderAdapters adapters, JdbcClient db, EntityManager em) {
        this.scope=scope;
        this.admission=admission;
        this.purchases=purchases;
        this.stock=stock;
        this.orders=orders;
        this.picking=picking;
        this.adapters=adapters;
        this.db=db;
        this.em=em;
    }

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Snapshot snapshot(long tripId) {
        long merchant=scope.legacyTrip(tripId).merchantId();
        String owner=Long.toString(merchant);
        if (orders.isEmpty() || !admission.stockAccessAllowed(merchant,tripId))
            return new Snapshot(tripId,owner,List.of(),List.of());
        var members=db.sql("""
            select c.profile_id from bb_trip_customer c join bb_merchant_customer_profile p
              on p.id=c.profile_id and p.merchant_id=c.merchant_id
            where c.merchant_id=? and c.trip_id=? order by c.profile_id
            """).params(merchant,tripId).query(UUID.class).list();
        var joined=new HashSet<>(members);
        var ordinary=new HashMap<Long,Boolean>();
        var lines=new ArrayList<LineScope>();
        for (var group:purchases.demand(tripId)) {
            var open=new LinkedHashMap<Demand,Integer>();
            for (var d:group.households()) {
                var t=d.target();
                if (!joined.contains(d.profileId())) continue;
                int pending=d.balance().pending()-adapters.additionalReserved(new Key(t.orderId(),t.lineId()));
                open.put(d,ordinary.computeIfAbsent(t.orderId(),adapters::ordinary) ? pending : -1);
            }
            for (var d:open.keySet()) {
                var t=d.target();
                int available=open.get(d);
                var destinations=new ArrayList<Destination>();
                var units=new ArrayList<Unit>();
                if (d.balance().allocated()>0) {
                    for (var other:open.keySet())
                        if (open.get(other)>0 && !d.profileId().equals(other.profileId()))
                            destinations.add(new Destination(other.profileId(),other.target()));
                    for (var s:purchases.allocations(t.orderId(),t.lineId())) {
                        if (!"ALLOCATED".equals(s.state()) || !group.item().equals(s.item())) continue;
                        var entry=new Entry(s,stock.profile(s));
                        units.add(new Unit(entry,actions(merchant,tripId,d,entry,available>=0,!destinations.isEmpty())));
                    }
                }
                if (available>0 || !units.isEmpty())
                    lines.add(new LineScope(tripId,d.profileId(),t,Math.max(0,available),units,destinations));
            }
        }
        return new Snapshot(tripId,owner,TripCustomers.canPlaceOrder(em.find(Trip.class,tripId))
                ? members : List.of(),lines);
    }

    private List<String> actions(long owner,long trip,Demand d,Entry entry,boolean editable,boolean transfer) {
        var unit=entry.stock();
        if (orders.orElseThrow().frozen(unit)) return List.of("CORRECTION");
        if (!editable || entry.profileId()!=null && !entry.profileId().equals(d.profileId())
                || !picking.removable(owner,trip,d,unit)) return List.of();
        var actions=new ArrayList<>(List.of("KEEP_FOR_CUSTOMER","PUBLIC","RETURN_STORE"));
        if (entry.profileId()==null) actions.add("RETURN_PUBLIC");
        if (transfer) actions.add("TRANSFER");
        return actions;
    }
}

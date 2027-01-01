package com.bobbuy.selfdelivery;

import com.bobbuy.model.OrderDeliverySnapshot;
import com.bobbuy.service.MerchantWorkScope;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Read-only dependency for D3/D4 and E. Never calls the picking adapter. */
@Service
@Transactional(readOnly = true)
public class DeliveryLedger implements DeliveryFacts {
    public enum Outcome { FAILED, DELIVERED, PICKUP }
    public record Event(UUID operationId, long actorId, long tripId, UUID profileId, long orderId,
                        long lineId, UUID allocationId, UUID stockId, long stockRevision, long reviewRevision,
                        long attempt, Outcome outcome, UUID visitId, String reason, OrderDeliverySnapshot address,
                        Instant occurredAt) {}

    private final JdbcClient db;
    private final MerchantWorkScope scope;
    private final ObjectMapper json;

    public DeliveryLedger(JdbcClient db, MerchantWorkScope scope, ObjectMapper json) {
        this.db = db;
        this.scope = scope;
        this.json = json;
    }

    public boolean frozen(UUID stockId) {
        return db.sql("select 1 from bb_delivery_final where merchant_id=? and stock_id=?")
                .params(scope.merchant().merchantId(),stockId).query(Integer.class).optional().isPresent();
    }

    /** Under the caller's order and stock locks. Receipt and pricing remain separate checks. */
    public Optional<Event> completed(UUID profile, long order, long line, UUID allocation, UUID stock) {
        return events("and profile_id=? and order_id=? and line_id=? and allocation_id=? and stock_id=? and outcome<>'FAILED'",
                profile,order,line,allocation,stock).stream().findFirst();
    }

    public List<Event> history(UUID profile) {
        scope.profile(profile);
        return events("and profile_id=?",profile);
    }

    List<Event> trip(long trip) {
        scope.legacyTrip(trip);
        return events("and trip_id=?",trip);
    }

    private List<Event> events(String predicate, Object... args) {
        return db.sql("select * from bb_delivery_attempt where merchant_id=? " + predicate +
                " order by occurred_at desc,attempt desc,allocation_id")
                .param(scope.merchant().merchantId()).params(args).query((r,n) -> {
                    try {
                        return new Event(r.getObject("operation_id",UUID.class),r.getLong("actor_id"),r.getLong("trip_id"),
                            r.getObject("profile_id",UUID.class),r.getLong("order_id"),r.getLong("line_id"),
                            r.getObject("allocation_id",UUID.class),r.getObject("stock_id",UUID.class),
                            r.getLong("stock_revision"),r.getLong("review_revision"),r.getLong("attempt"),
                            Outcome.valueOf(r.getString("outcome")),r.getObject("visit_id",UUID.class),r.getString("reason"),
                            json.readValue(r.getString("address_json"),OrderDeliverySnapshot.class),
                            r.getTimestamp("occurred_at").toInstant());
                    } catch (JsonProcessingException ex) { throw new IllegalStateException(ex); }
                }).list();
    }

    public record Supplement(UUID operation, OrderDeliverySnapshot address) {}

    Supplement address(long trip, long order, UUID profile) {
        if (profile==null) return null;
        return db.sql("""
            select operation_id,address_json from bb_delivery_address
            where merchant_id=? and trip_id=? and order_id=? and profile_id=?
            """).params(scope.merchant().merchantId(),trip,order,profile).query((r,n) -> {
                try { return new Supplement(r.getObject(1,UUID.class),json.readValue(r.getString(2),OrderDeliverySnapshot.class)); }
                catch (JsonProcessingException ex) { throw new IllegalStateException(ex); }
            }).optional().orElse(null);
    }

    @Override
    public OrderDeliverySnapshot supplement(long trip, long order, UUID profile) {
        var row = address(trip,order,profile);
        return row==null ? null : row.address();
    }

    @Override
    public Map<Long,Evidence> read(long merchantId, long tripId, Set<Long> orderIds) {
        if (scope.legacyTrip(tripId).merchantId() != merchantId) return Map.of();
        var visits = new HashMap<Long,Set<UUID>>();
        db.sql("""
            select distinct order_id,visit_id from bb_delivery_attempt
            where merchant_id=? and trip_id=? and outcome<>'FAILED'
            """).params(merchantId,tripId).query((r,n) -> {
                long order = r.getLong(1);
                if (orderIds.contains(order)) {
                    var ids = visits.computeIfAbsent(order,k -> new TreeSet<>());
                    UUID visit = r.getObject(2,UUID.class);
                    if (visit != null) ids.add(visit);
                }
                return order;
            }).list();
        var result = new HashMap<Long,Evidence>();
        visits.forEach((order,ids) -> result.put(order,new Evidence(ids.isEmpty() ? Mode.PICKUP : Mode.DELIVERY,List.copyOf(ids))));
        return result;
    }
}

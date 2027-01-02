package com.bobbuy.service;

import com.bobbuy.api.response.ApiException;
import com.bobbuy.api.response.ErrorCode;
import com.bobbuy.model.OrderHeader;
import com.bobbuy.model.Trip;
import com.bobbuy.repository.OrderHeaderRepository;
import com.bobbuy.repository.TripRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import org.springframework.stereotype.Service;

/** Common writer order: sorted trip locks, then order locks, then sorted product locks.
 * Refresh after waiting: a prior authorization/read may already have attached a stale entity.
 */
@Service
public class OrderWriteCoordinator {
    private final TripRepository trips;
    private final OrderHeaderRepository orders;
    private final EntityManager entities;
    @org.springframework.beans.factory.annotation.Autowired private TripAdmission admission;

    boolean configuredStop(long merchant, long trip) { return admission.configuredStop(merchant, trip); }
    void requireLegacyFlow(Long tripId) { admission.requireLegacy(tripId); }
    void requireWritableFlow(Long tripId) { admission.requireWritable(tripId); }
    public OrderWriteCoordinator(TripRepository trips, OrderHeaderRepository orders, EntityManager entities) {
        this.trips = trips; this.orders = orders; this.entities = entities;
    }
    // Only legacy writers call these after authorization and the existing trip/order locks.
    // Never put this check in order(): reference registration and new writers share that lock.
    void requireLegacyOrder(OrderHeader order) {
        requireLegacyFlow(order.getTripId());
        requireLegacyPricing(List.of(order.getId()));
    }

    void requireLegacyTrip(long tripId) {
        requireLegacyFlow(tripId);
        requireLegacyPricing(entities.createQuery(
                "select o.id from OrderHeader o where o.tripId = :trip", Long.class)
                .setParameter("trip", tripId).getResultList());
    }

    private void requireLegacyPricing(List<Long> ids) {
        if (ids.isEmpty()) return;
        // V72 alone is also used by legacy orders. V74 requires a V72 parent.
        // Retain inactive references and follow split roots even after reassignment.
        var referenced = entities.createQuery(
                "select distinct r.id.orderId from OrderLineRef r where r.id.orderId in :ids", Long.class)
                .setParameter("ids", ids).getResultList();
        if (referenced.isEmpty()) return;
        var protectedOrders = entities.createNativeQuery("""
                select 1 from bb_order_line_ref r
                where r.order_id in (:ids) and (
                    exists (select 1 from bb_draft_order_snapshot s
                            where s.order_id = r.order_id or
                                  (s.order_id = r.origin_order_id and s.line_id = r.origin_line_id))
                    or exists (select 1 from bb_merchant_multi_draft d
                               where d.state = 'SUBMITTED' and d.order_id in (r.order_id, r.origin_order_id)))
                """).setParameter("ids", referenced).setMaxResults(1).getResultList();
        if (!protectedOrders.isEmpty()) {
            throw new ApiException(ErrorCode.INVALID_STATUS, "error.order.versioned_pricing");
        }
    }

    public Trip trip(Long id) {
        return tripIfPresent(id).orElseThrow(() -> new ApiException(ErrorCode.RESOURCE_NOT_FOUND,"error.trip.not_found"));
    }
    public java.util.Optional<Trip> tripIfPresent(Long id) {
        var attached=entities.find(Trip.class,id);
        // A repeated helper call must retain changes already made under this transaction's lock.
        if(attached!=null&&entities.getLockMode(attached)==LockModeType.PESSIMISTIC_WRITE)return java.util.Optional.of(attached);
        return trips.findByIdForUpdate(id).map(trip -> {
            entities.refresh(trip, LockModeType.PESSIMISTIC_WRITE); return trip;
        });
    }
    public void trips(Collection<Long> ids) { ids.stream().filter(Objects::nonNull).distinct().sorted().forEach(this::trip); }
    /** Caller must hold the trip lock identified by a scalar locator, before loading this order. */
    public OrderHeader order(Long id) {
        var attached=entities.find(OrderHeader.class,id);
        // A pre-lock authorization read may have attached an old @Version. A locking
        // query checks that version before refresh can run; discard only that unlocked
        // snapshot after holding the trip lock. Retain this transaction's own locked edits.
        if(attached!=null){if(writeLocked(attached))return attached;entities.detach(attached);}
        var order = orders.findByIdForUpdate(id).orElseThrow(() -> new ApiException(ErrorCode.RESOURCE_NOT_FOUND,"error.order.not_found"));
        entities.refresh(order, LockModeType.PESSIMISTIC_WRITE); return order;
    }
    public List<OrderHeader> orders(Long tripId) {
        var held=new java.util.HashSet<Long>();
        for(var attached:orders.findByTripId(tripId)){
            if(writeLocked(attached))held.add(attached.getId());else entities.detach(attached);
        }
        var result = orders.findByTripIdForUpdate(tripId);
        result.stream().filter(o->!held.contains(o.getId())).forEach(o -> entities.refresh(o, LockModeType.PESSIMISTIC_WRITE)); return result;
    }
    private boolean writeLocked(OrderHeader order){var mode=entities.getLockMode(order);return mode==LockModeType.PESSIMISTIC_WRITE||mode==LockModeType.PESSIMISTIC_FORCE_INCREMENT;}
    public OrderHeader existing(Long id) {
        Long tripId = orders.locate(id).orElseThrow(() -> new ApiException(ErrorCode.RESOURCE_NOT_FOUND,"error.order.not_found")).getTripId();
        if (tripId!=null) {var trip=trip(tripId);com.bobbuy.security.MerchantScope.require(trip.getAgentId());}
        var order = order(id);
        if (!Objects.equals(tripId, order.getTripId())) throw new org.springframework.orm.ObjectOptimisticLockingFailureException(OrderHeader.class,id);
        return order;
    }
}

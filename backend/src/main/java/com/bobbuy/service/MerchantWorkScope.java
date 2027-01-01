package com.bobbuy.service;

import com.bobbuy.api.response.ApiException;
import com.bobbuy.api.response.ErrorCode;
import com.bobbuy.model.OrderHeader;
import com.bobbuy.model.Trip;
import com.bobbuy.repository.OrderHeaderRepository;
import com.bobbuy.repository.TripRepository;
import com.bobbuy.security.MerchantScope;
import java.util.Arrays;
import java.util.Objects;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Server-side ownership and source resolution. A scope alone never authorizes a domain mutation. */
@Service
public class MerchantWorkScope {
    public record Scope(long merchantId, UUID profileId, Long orderId, Long tripId, Long heldFromTripId) {}

    private final JdbcClient db;
    private final TripRepository trips;
    private final OrderHeaderRepository orders;
    private final OrderWriteCoordinator writers;

    public MerchantWorkScope(JdbcClient db, TripRepository trips, OrderHeaderRepository orders,
                             OrderWriteCoordinator writers) {
        this.db = db;
        this.trips = trips;
        this.orders = orders;
        this.writers = writers;
    }

    /** Starting boundary for new work without an existing target. */
    public Scope merchant() {
        return new Scope(owner(), null, null, null, null);
    }

    public Scope profile(UUID id) {
        long merchant = owner();
        requireProfile(merchant, id);
        return new Scope(merchant, id, null, null, null);
    }

    public Scope legacyTrip(long id) {
        long merchant = owner();
        owned(merchant, trips.findById(id).orElseThrow(this::forbidden));
        return new Scope(merchant, null, null, id, null);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public Scope lockForPlacement(long id) {
        long merchant = owner();
        Scope result = placement(merchant, id, writers.trip(id));
        writers.requireWritableFlow(id);
        return result;
    }

    Scope readPlacement(long id) {
        return placement(owner(), id, trips.findById(id).orElseThrow(this::forbidden));
    }

    private Scope placement(long merchant, long id, Trip trip) {
        owned(merchant, trip);
        requireMutable(trip);
        if (!TripCustomers.canPlaceOrder(trip)) {
            throw new ApiException(ErrorCode.INVALID_REQUEST, "error.merchant.draft_invalid");
        }
        return new Scope(merchant, null, null, id, null);
    }

    @Transactional(readOnly = true)
    public Scope order(long id) {
        long merchant = owner();
        return resolve(merchant, orders.findById(id).orElseThrow(this::forbidden), false);
    }

    /** Single-order edits only. Caller checks revision and domain rules under these locks. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Scope lockForEdit(long id) {
        long merchant = owner();
        var anchor = orders.anchor(id).orElseThrow(this::forbidden);
        writers.trips(Arrays.asList(anchor.getTripId(), anchor.getHeldFromTripId()));
        OrderHeader order = writers.order(id);
        if (!Objects.equals(anchor.getTripId(), order.getTripId())
                || !Objects.equals(anchor.getHeldFromTripId(), order.getHeldFromTripId())) {
            throw new ObjectOptimisticLockingFailureException(OrderHeader.class, id);
        }
        return resolve(merchant, order, true);
    }

    private Scope resolve(long merchant, OrderHeader order, boolean locked) {
        UUID profile = order.getMerchantProfileId();
        Long current = order.getTripId();
        Long source = order.getHeldFromTripId();
        if (profile == null && current == null && source == null) throw forbidden();
        if (profile != null) requireProfile(merchant, profile);
        Trip active = lookup(merchant, current, locked);
        Trip original = Objects.equals(source, current) ? active : lookup(merchant, source, locked);
        // An old trip proves origin, but does not freeze a later reassignment to an active trip.
        Trip governing = active != null ? active : original;
        if (locked && governing != null) requireMutable(governing);
        if (locked && governing != null) writers.requireWritableFlow(governing.getId());
        return new Scope(merchant, profile, order.getId(), current, source);
    }

    private Trip lookup(long merchant, Long id, boolean locked) {
        if (id == null) return null;
        return owned(merchant, locked ? writers.trip(id) : trips.findById(id).orElseThrow(this::forbidden));
    }

    private Trip owned(long merchant, Trip trip) {
        if (!Objects.equals(merchant, trip.getAgentId())) throw forbidden();
        return trip;
    }

    private void requireMutable(Trip trip) {
        if (trip.isDeleted() || trip.getStatus() == null || trip.isSettlementFrozen()) {
            throw new ApiException(ErrorCode.INVALID_REQUEST, "error.trip.settlement_frozen");
        }
    }

    private void requireProfile(long merchant, UUID id) {
        if (id == null || db.sql("select id from bb_merchant_customer_profile where merchant_id=? and id=?")
                .params(merchant, id).query(UUID.class).optional().isEmpty()) throw forbidden();
    }

    private long owner() {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated()) throw forbidden();
        Long id = MerchantScope.current();
        if (id == null) throw forbidden();
        return id;
    }

    private ApiException forbidden() {
        return new ApiException(ErrorCode.FORBIDDEN, "error.merchant.customer_scope");
    }
}

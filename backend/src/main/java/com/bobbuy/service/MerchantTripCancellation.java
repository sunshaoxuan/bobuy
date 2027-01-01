package com.bobbuy.service;

import com.bobbuy.api.response.ApiException;
import com.bobbuy.api.response.ErrorCode;
import com.bobbuy.model.OrderHeader;
import com.bobbuy.model.OrderStatus;
import com.bobbuy.model.PaymentStatus;
import com.bobbuy.model.Trip;
import com.bobbuy.model.TripStatus;
import com.bobbuy.repository.CustomerPaymentLedgerRepository;
import com.bobbuy.repository.OrderHeaderRepository;
import com.bobbuy.security.MerchantScope;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class MerchantTripCancellation {
    public enum Action { HOLD, CANCEL_ELIGIBLE }
    public record LineImpact(Long id, String name, int quantity, double unitPrice) {}
    public record OrderImpact(Long id, String businessId, OrderStatus status, boolean held, boolean cancellable,
                              boolean bound, List<LineImpact> lines) {}
    public record Impact(Long tripId, TripStatus status, String reason, LocalDateTime cancelledAt, Long cancelledBy,
                         List<OrderImpact> orders) {}

    private final OrderLineReferences lineReferences;
    private final OrderWriteCoordinator writers;
    private final OrderHeaderRepository orders;
    private final CustomerPaymentLedgerRepository payments;
    private final ProcurementHudService procurement;
    private final AuditLogService audit;
    private final OrderReassignment reassignment;

    public MerchantTripCancellation(OrderLineReferences lineReferences, OrderWriteCoordinator writers, OrderHeaderRepository orders,
            CustomerPaymentLedgerRepository payments, ProcurementHudService procurement,
            AuditLogService audit, OrderReassignment reassignment) {
        this.lineReferences = lineReferences;
        this.writers = writers;
        this.orders = orders;
        this.payments = payments;
        this.procurement = procurement;
        this.audit = audit;
        this.reassignment = reassignment;
    }

    @Transactional
    public Impact impact(Long id) {
        Trip trip = owned(id);
        return impact(trip, writers.orders(id));
    }

    @Transactional
    public Impact cancel(Long id, String reason, Action action) {
        Trip trip = owned(id);
        List<OrderHeader> affected = writers.orders(id);
        if (trip.getStatus() == TripStatus.CANCELLED) return impact(trip, affected);
        if (trip.getStatus() == TripStatus.SETTLED || reason == null || reason.isBlank() || reason.strip().length() > 500
                || (action == null && affected.stream().anyMatch(this::open))) throw invalid();
        LocalDateTime now = LocalDateTime.now();
        TripStatus old = trip.getStatus();
        writers.requireLegacyTrip(id);
        trip.cancel(reason.strip(), MerchantScope.current(), now);
        for (OrderHeader order : affected) {
            if (!open(order)) continue;
            if (action == Action.CANCEL_ELIGIBLE && cancellable(order)) cancelOrder(order, now);
            else order.hold(now);
        }
        audit.logStatusChange("TRIP", id, old.name(), TripStatus.CANCELLED.name(), MerchantScope.current());
        return impact(trip, affected);
    }

    @Transactional
    public Impact resolve(Long sourceId, Long orderId, Long targetId) {
        if (targetId != null) writers.trips(List.of(sourceId, targetId));
        Trip source = owned(sourceId);
        if (source.getStatus() != TripStatus.CANCELLED) throw invalid();
        Long currentTrip = orders.findTripIdForOrder(orderId).orElseThrow(this::invalid);
        if (targetId!=null && currentTrip.equals(targetId)) {
            owned(targetId);
            OrderHeader moved = writers.order(orderId);
            if (!moved.isHeld() && sourceId.equals(moved.getHeldFromTripId())) return impact(source, writers.orders(sourceId));
            throw invalid();
        }
        if (!currentTrip.equals(sourceId)) throw invalid();
        OrderHeader order = writers.order(orderId);
        if (!sourceId.equals(order.getTripId())) throw invalid();
        if (!order.isHeld()) {
            if (targetId == null && order.getStatus() == OrderStatus.CANCELLED) return impact(source, writers.orders(sourceId));
            throw invalid();
        }
        if (targetId == null) {
            writers.requireLegacyOrder(order);
            if (!cancellable(order)) throw invalid();
            cancelOrder(order, LocalDateTime.now());
        } else {
            reassignment.move(orderId, targetId, List.of(), false);
        }
        return impact(source, writers.orders(sourceId));
    }

    private Trip owned(Long id) {
        Trip trip = writers.trip(id);
        if (MerchantScope.current() == null || !Objects.equals(trip.getAgentId(), MerchantScope.current())) {
            throw new ApiException(ErrorCode.FORBIDDEN, "error.merchant.trip_scope");
        }
        return trip;
    }

    private Impact impact(Trip trip, List<OrderHeader> affected) {
        return new Impact(trip.getId(), trip.getStatus(), trip.getCancellationReason(), trip.getCancelledAt(), trip.getCancelledBy(),
            affected.stream().map(o -> new OrderImpact(o.getId(), o.getBusinessId(), o.getStatus(), o.isHeld(), cancellable(o),
                reassignment.bound(o), o.getLines().stream().map(line -> new LineImpact(line.getId(), line.getItemName(), line.getQuantity(), line.getUnitPrice())).toList())).toList());
    }

    private boolean open(OrderHeader order) {
        return order.getStatus() != OrderStatus.SETTLED && order.getStatus() != OrderStatus.CANCELLED;
    }

    private boolean cancellable(OrderHeader order) {
        return (order.getStatus() == OrderStatus.NEW || order.getStatus() == OrderStatus.CONFIRMED)
            && order.getLines().stream().noneMatch(line -> line.getPurchasedQuantity() > 0 || line.isPickingConfirmed())
            && !hasTripBoundCommitment(order);
    }

    private boolean hasTripBoundCommitment(OrderHeader order) {
        return order.getPaymentStatus() != PaymentStatus.UNPAID || order.getReceiptConfirmedAt() != null
            || order.getBillingConfirmedAt() != null || procurement.hasOrderProcurementCommitment(order)
            || !payments.findByTripIdAndBusinessIdOrderByCreatedAtAscIdAsc(order.getTripId(), order.getBusinessId()).isEmpty();
    }

    private void cancelOrder(OrderHeader order, LocalDateTime now) {
        String previous = order.getStatus().name();
        order.releaseHold();
        order.setStatus(OrderStatus.CANCELLED);
        lineReferences.afterWrite(order);
        order.setStatusUpdatedAt(now);
        audit.logStatusChange("ORDER", order.getId(), previous, OrderStatus.CANCELLED.name(), MerchantScope.current());
    }

    private ApiException invalid() {
        return new ApiException(ErrorCode.INVALID_REQUEST, "error.trip.cancellation_invalid");
    }
}

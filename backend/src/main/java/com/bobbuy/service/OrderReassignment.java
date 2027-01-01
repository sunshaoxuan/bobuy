package com.bobbuy.service;

import com.bobbuy.api.response.ApiException;
import com.bobbuy.api.response.ErrorCode;
import com.bobbuy.model.OrderHeader;
import com.bobbuy.model.OrderLine;
import com.bobbuy.model.OrderReassignmentLog;
import com.bobbuy.model.OrderStatus;
import com.bobbuy.model.PaymentStatus;
import com.bobbuy.model.Trip;
import com.bobbuy.repository.CheckoutIdentityRepository;
import com.bobbuy.repository.CustomerPaymentLedgerRepository;
import com.bobbuy.repository.OrderHeaderRepository;
import com.bobbuy.repository.OrderReassignmentLogRepository;
import com.bobbuy.security.MerchantScope;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class OrderReassignment {
    public record LineMove(Long lineId, int quantity) {}
    public record Result(Long orderId, Long newOrderId, Long fromTripId, Long toTripId) {}

    private final OrderLineReferences lineReferences;
    private final OrderWriteCoordinator writers;
    private final OrderHeaderRepository orders;
    private final CustomerPaymentLedgerRepository payments;
    private final ProcurementHudService procurement;
    private final TripWorkflowService workflow;
    private final CheckoutIdentityRepository identities;
    private final OrderReassignmentLogRepository history;
    private final AuditLogService audit;

    public OrderReassignment(OrderLineReferences lineReferences, OrderWriteCoordinator writers, OrderHeaderRepository orders,
            CustomerPaymentLedgerRepository payments, ProcurementHudService procurement, TripWorkflowService workflow,
            CheckoutIdentityRepository identities, OrderReassignmentLogRepository history, AuditLogService audit) {
        this.lineReferences = lineReferences;
        this.writers = writers;
        this.orders = orders;
        this.payments = payments;
        this.procurement = procurement;
        this.workflow = workflow;
        this.identities = identities;
        this.history = history;
        this.audit = audit;
    }

    public boolean bound(OrderHeader order) {
        if (order.getPaymentStatus() != PaymentStatus.UNPAID || order.getReceiptConfirmedAt() != null
                || order.getBillingConfirmedAt() != null) return true;
        if (order.getTripId() == null) return !payments.findUnassignedByBusinessId(order.getBusinessId()).isEmpty();
        return procurement.hasOrderProcurementCommitment(order)
            || !payments.findByTripIdAndBusinessIdOrderByCreatedAtAscIdAsc(order.getTripId(), order.getBusinessId()).isEmpty();
    }

    @Transactional
    public Result move(Long orderId, Long targetTripId, List<LineMove> lines, boolean confirmBound) {
        var place = orders.anchor(orderId).orElseThrow(this::invalid);
        Long located = place.getTripId();
        writers.trips(java.util.stream.Stream.of(located, place.getHeldFromTripId(), targetTripId).filter(Objects::nonNull).distinct().toList());
        OrderHeader order = writers.order(orderId);
        if (!Objects.equals(located, order.getTripId())) throw invalid();
        if (order.getStatus() == OrderStatus.SETTLED || order.getStatus() == OrderStatus.CANCELLED) throw invalid();
        Long sourceTripId = order.getTripId();
        if (sourceTripId == null) sourceTripId = order.getHeldFromTripId();
        if (sourceTripId == null) throw invalid();
        Trip source = writers.trip(sourceTripId);
        authorize(source);
        writers.requireLegacyOrder(order);
        if (order.getTripId() != null && source.isSettlementFrozen() && source.getStatus() != com.bobbuy.model.TripStatus.CANCELLED) throw invalid();
        if (Objects.equals(order.getTripId(), targetTripId)) throw invalid();
        if (targetTripId != null) {
            Trip target = writers.trip(targetTripId);
            authorize(target);
            writers.requireLegacyFlow(targetTripId);
            if (!Objects.equals(target.getAgentId(), source.getAgentId()) || !target.bookableOn(LocalDate.now())
                    || target.isSettlementFrozen()) throw invalid();
        }
        boolean split = lines != null && !lines.isEmpty();
        if (split && bound(order) && !confirmBound) {
            throw new ApiException(ErrorCode.INVALID_REQUEST, "error.order.reassignment_confirm");
        }
        Long actor = actor();
        LocalDateTime now = LocalDateTime.now();
        Long newOrderId = null;
        String moved;
        if (!split) {
            followMoney(order, targetTripId);
            order.rememberSourceTrip(order.getTripId());
            order.setTripId(targetTripId);
            order.releaseHold();
            order.setStatusUpdatedAt(now);
            recalculate(order);
            orders.saveAndFlush(order);
            lineReferences.afterWrite(order);
            moved = "all";
        } else {
            newOrderId = split(order, targetTripId, lines, now);
            moved = describe(lines);
        }
        Long from = source.getId();
        record(order.getId(), newOrderId, actor, from, targetTripId, moved, now);
        if (located != null) workflow.refresh(located);
        workflow.refresh(targetTripId);
        audit.logStatusChange("ORDER", order.getId(), "TRIP " + from, targetTripId == null ? "TRIP none" : "TRIP " + targetTripId, actor);
        return new Result(order.getId(), newOrderId, from, targetTripId);
    }

    private Long split(OrderHeader order, Long targetTripId, List<LineMove> lines, LocalDateTime now) {
        if (lines.stream().map(LineMove::lineId).distinct().count() != lines.size()) throw invalid();
        int leaving = 0;
        int staying = 0;
        for (OrderLine line : order.getLines()) {
            LineMove request = lines.stream().filter(item -> item.lineId().equals(line.getId())).findFirst().orElse(null);
            int move = request == null ? 0 : request.quantity();
            if (move < 0 || move > line.getQuantity()) throw invalid();
            if (move > 0 && line.isPickingConfirmed() && move != line.getQuantity()) throw invalid();
            int remain = line.getQuantity() - move;
            if (remain > 0 && line.getPurchasedQuantity() > remain) throw invalid();
            leaving += move;
            staying += remain;
        }
        if (leaving == 0 || staying == 0) throw invalid();
        OrderHeader created = new OrderHeader(order.getBusinessId() + "-split-" + identities.saveAndFlush(new com.bobbuy.model.CheckoutIdentity()).id,
                order.getCustomerId(), targetTripId);
        created.setId(identities.saveAndFlush(new com.bobbuy.model.CheckoutIdentity()).id);
        created.setCurrency(order.getCurrency());
        created.setMerchantProfileId(order.getMerchantProfileId());
        created.setDeliverySnapshot(order.getDeliverySnapshot());
        created.setCreatedAt(now);
        created.setStatusUpdatedAt(now);
        created.setPaymentStatus(PaymentStatus.UNPAID);
        if (targetTripId == null) created.rememberSourceTrip(order.getTripId() != null ? order.getTripId() : order.getHeldFromTripId());
        var parentIds = new java.util.HashMap<Long, Long>();
        for (OrderLine line : new ArrayList<>(order.getLines())) {
            LineMove request = lines.stream().filter(item -> item.lineId().equals(line.getId())).findFirst().orElse(null);
            if (request == null || request.quantity() == 0) continue;
            OrderLine copy = line.detachedCopy();
            copy.setId(identities.saveAndFlush(new com.bobbuy.model.CheckoutIdentity()).id);
            copy.setHeaderId(created.getId());
            copy.setQuantity(request.quantity());
            if (request.quantity() == line.getQuantity()) {
                copy.setPurchasedQuantity(line.getPurchasedQuantity());
                copy.setPickingConfirmed(line.isPickingConfirmed());
                order.getLines().remove(line);
            } else {
                copy.setPurchasedQuantity(0);
                copy.setPickingConfirmed(false);
                copy.setQuotedAmount(null);
                copy.setRegularAmount(null);
                line.setQuantity(line.getQuantity() - request.quantity());
            }
            parentIds.put(copy.getId(), line.getId());
            created.addLine(copy);
        }
        recalculate(order);
        recalculate(created);
        order.setStatusUpdatedAt(now);
        orders.saveAndFlush(order);
        orders.saveAndFlush(created);
        lineReferences.afterSplit(order, created, parentIds);
        return created.getId();
    }

    private void followMoney(OrderHeader order, Long targetTripId) {
        var rows = order.getTripId() != null
            ? payments.findByTripIdAndBusinessIdOrderByCreatedAtAscIdAsc(order.getTripId(), order.getBusinessId())
            : payments.findUnassignedByBusinessId(order.getBusinessId());
        for (var row : rows) {
            row.setTripId(targetTripId);
            payments.save(row);
        }
    }

    private void recalculate(OrderHeader order) {
        order.setTotalAmount(order.getLines().stream().mapToDouble(line -> line.getUnitPrice() * line.getQuantity()).sum());
    }

    private void record(Long orderId, Long newOrderId, Long actor, Long from, Long to, String lines, LocalDateTime now) {
        OrderReassignmentLog entry = new OrderReassignmentLog();
        entry.setOrderId(orderId);
        entry.setNewOrderId(newOrderId);
        entry.setActorId(actor);
        entry.setFromTripId(from);
        entry.setToTripId(to);
        entry.setLinesMoved(lines);
        entry.setCreatedAt(now);
        history.save(entry);
    }

    private String describe(List<LineMove> lines) {
        StringBuilder text = new StringBuilder("[");
        for (int i = 0; i < lines.size(); i++) {
            if (i > 0) text.append(',');
            text.append("{\"lineId\":").append(lines.get(i).lineId()).append(",\"quantity\":").append(lines.get(i).quantity()).append('}');
        }
        return text.append(']').toString();
    }

    private void authorize(Trip trip) {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        boolean customer = auth != null && auth.getAuthorities().stream().anyMatch(a -> a.getAuthority().equals("ROLE_CUSTOMER"));
        boolean staff = auth != null && auth.getAuthorities().stream().anyMatch(a -> a.getAuthority().equals("ROLE_AGENT") || a.getAuthority().equals("ROLE_MERCHANT"));
        if (auth == null || (customer && !staff)) throw new ApiException(ErrorCode.FORBIDDEN, "error.merchant.trip_scope");
        MerchantScope.require(trip.getAgentId());
    }

    private long actor() {
        Long merchant = MerchantScope.current();
        if (merchant != null) return merchant;
        String name = SecurityContextHolder.getContext().getAuthentication().getName();
        int dash = name.lastIndexOf('-');
        try { return Long.parseLong(dash < 0 ? name : name.substring(dash + 1)); }
        catch (NumberFormatException ex) { return 0L; }
    }

    private ApiException invalid() {
        return new ApiException(ErrorCode.INVALID_REQUEST, "error.order.reassignment_invalid");
    }
}

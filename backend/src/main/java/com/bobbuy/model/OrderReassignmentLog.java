package com.bobbuy.model;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDateTime;

@Entity
@Table(name = "bb_order_reassignment")
public class OrderReassignmentLog {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private Long orderId;
    private Long newOrderId;
    private Long actorId;
    private Long fromTripId;
    private Long toTripId;
    private String linesMoved;
    private LocalDateTime createdAt;

    public Long getId() { return id; }
    public Long getOrderId() { return orderId; }
    public void setOrderId(Long orderId) { this.orderId = orderId; }
    public Long getNewOrderId() { return newOrderId; }
    public void setNewOrderId(Long newOrderId) { this.newOrderId = newOrderId; }
    public Long getActorId() { return actorId; }
    public void setActorId(Long actorId) { this.actorId = actorId; }
    public Long getFromTripId() { return fromTripId; }
    public void setFromTripId(Long fromTripId) { this.fromTripId = fromTripId; }
    public Long getToTripId() { return toTripId; }
    public void setToTripId(Long toTripId) { this.toTripId = toTripId; }
    public String getLinesMoved() { return linesMoved; }
    public void setLinesMoved(String linesMoved) { this.linesMoved = linesMoved; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
}

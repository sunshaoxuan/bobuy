package com.bobbuy.model;

import com.fasterxml.jackson.annotation.JsonFormat;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import jakarta.validation.constraints.Size;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.time.LocalDate;
import java.time.LocalDateTime;

@Entity
@Table(name = "bb_trip")
public class Trip {
  @Id
  private Long id;

  private Long agentId;

  @NotBlank(message = "{validation.trip.delivery_area.required}")
  @Size(max = 255)
  private String deliveryArea;

  @NotNull(message = "{validation.trip.delivery_date.required}")
  @JsonFormat(pattern = "yyyy-MM-dd")
  private LocalDate deliveryDate;

  @NotNull(message = "{validation.trip.execution_date.required}")
  @JsonFormat(pattern = "yyyy-MM-dd")
  private LocalDate executionDate;


  @Enumerated(EnumType.STRING)
  private TripStatus status;

  private LocalDateTime statusUpdatedAt;
  private LocalDateTime deletedAt;

  @com.fasterxml.jackson.annotation.JsonIgnore
  public boolean isDeleted() { return deletedAt != null; }

  public void setDeletedAt(LocalDateTime deletedAt) { this.deletedAt = deletedAt; }

  @com.fasterxml.jackson.annotation.JsonIgnore
  private LocalDateTime cancelledAt;
  @com.fasterxml.jackson.annotation.JsonIgnore
  private String cancellationReason;
  @com.fasterxml.jackson.annotation.JsonIgnore
  private Long cancelledBy;

  public void cancel(String reason, Long operator, LocalDateTime now) {
    status = TripStatus.CANCELLED;
    statusUpdatedAt = now;
    cancelledAt = now;
    cancellationReason = reason;
    cancelledBy = operator;
  }

  @com.fasterxml.jackson.annotation.JsonIgnore
  public LocalDateTime getCancelledAt() { return cancelledAt; }
  @com.fasterxml.jackson.annotation.JsonIgnore
  public String getCancellationReason() { return cancellationReason; }
  @com.fasterxml.jackson.annotation.JsonIgnore
  public Long getCancelledBy() { return cancelledBy; }

  @Transient
  private double currentWeight;

  @Transient
  private double currentVolume;

  public Trip() {
  }

  public Trip(Long id, Long agentId, String deliveryArea, LocalDate deliveryDate,
              TripStatus status, LocalDateTime statusUpdatedAt) {
    this.id = id;
    this.agentId = agentId;
    this.deliveryArea = deliveryArea;
    this.deliveryDate = deliveryDate;
    this.executionDate = deliveryDate;
    this.status = status;
    this.statusUpdatedAt = statusUpdatedAt;
  }

  public boolean bookableOn(LocalDate date) {
    return status == TripStatus.PUBLISHED && deliveryDate != null && !deliveryDate.isBefore(date);
  }

  public Long getId() {
    return id;
  }

  public void setId(Long id) {
    this.id = id;
  }

  public Long getAgentId() {
    return agentId;
  }

  public void setAgentId(Long agentId) {
    this.agentId = agentId;
  }

  public String getDeliveryArea() { return deliveryArea; }

  public void setDeliveryArea(String deliveryArea) { this.deliveryArea = deliveryArea; }

  public LocalDate getDeliveryDate() { return deliveryDate; }

  public void setDeliveryDate(LocalDate deliveryDate) { this.deliveryDate = deliveryDate; }

  public LocalDate getExecutionDate() { return executionDate; }

  public void setExecutionDate(LocalDate executionDate) { this.executionDate = executionDate; }

  public TripStatus getStatus() {
    return status;
  }

  public void setStatus(TripStatus status) {
    this.status = status;
  }

  public LocalDateTime getStatusUpdatedAt() {
    return statusUpdatedAt;
  }

  public void setStatusUpdatedAt(LocalDateTime statusUpdatedAt) {
    this.statusUpdatedAt = statusUpdatedAt;
  }

  public double getCurrentWeight() {
    return currentWeight;
  }

  public void setCurrentWeight(double currentWeight) {
    this.currentWeight = Math.max(currentWeight, 0D);
  }

  public double getCurrentVolume() {
    return currentVolume;
  }

  public void setCurrentVolume(double currentVolume) {
    this.currentVolume = Math.max(currentVolume, 0D);
  }

  public void recalculateCurrentLoad(int purchasedQuantity, double weightPerUnit, double volumePerUnit) {
    setCurrentWeight(purchasedQuantity * Math.max(weightPerUnit, 0D));
    setCurrentVolume(purchasedQuantity * Math.max(volumePerUnit, 0D));
  }

  public boolean isSettlementFrozen() {
    return status == TripStatus.COMPLETED || status == TripStatus.SETTLED || status == TripStatus.CANCELLED;
  }

  public String getSettlementFreezeStage() {
    if (status == TripStatus.CANCELLED) return "CANCELLED";
    if (status == TripStatus.SETTLED) {
      return "SETTLED_FROZEN";
    }
    if (status == TripStatus.COMPLETED) {
      return "DELIVERY_PENDING_SETTLEMENT";
    }
    return "ACTIVE";
  }

  public String getSettlementFreezeReason() {
    if (status == TripStatus.SETTLED) {
      return "Trip already settled and frozen.";
    }
    if (status == TripStatus.COMPLETED) {
      return "Delivery completed; operational changes are frozen pending settlement.";
    }
    return "";
  }
}

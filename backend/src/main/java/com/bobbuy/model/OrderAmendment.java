package com.bobbuy.model;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name="bb_order_amendment")
public class OrderAmendment {
    @Id public UUID id = UUID.randomUUID();
    public long merchantId, actorId, orderId, lineId, beforeRevision, afterRevision, purchaseRevision, priceCount;
    public UUID operationId;
    public int beforeQty, afterQty, allocated, shortage;
    @Column(length=16) public String channel;
    @Column(length=500) public String reason;
    public Instant recordedAt = Instant.now();
}

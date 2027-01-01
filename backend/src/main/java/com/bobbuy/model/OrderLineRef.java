package com.bobbuy.model;

import jakarta.persistence.*;
import java.io.Serializable;
import java.util.UUID;

@Entity
@Table(name = "bb_order_line_ref")
public class OrderLineRef {
    @Embeddable
    public record Key(long orderId, long lineId) implements Serializable {}

    @EmbeddedId private Key id;
    @Column(nullable = false) private long merchantId;
    @Column(nullable = false) private long originOrderId;
    @Column(nullable = false) private long originLineId;
    private UUID draftId;
    @Column(length = 128) private String draftLineId;
    @Column(nullable = false) private boolean inactive;

    protected OrderLineRef() {}

    public OrderLineRef(Key id, long merchantId, Key origin, UUID draftId, String draftLineId) {
        this.id = id;
        this.merchantId = merchantId;
        this.originOrderId = origin.orderId();
        this.originLineId = origin.lineId();
        this.draftId = draftId;
        this.draftLineId = draftLineId;
    }

    public Key id() { return id; }
    public long merchantId() { return merchantId; }
    public Key origin() { return new Key(originOrderId, originLineId); }
    public UUID draftId() { return draftId; }
    public String draftLineId() { return draftLineId; }
    public boolean inactive() { return inactive; }
    public void deactivate() { inactive = true; }
}

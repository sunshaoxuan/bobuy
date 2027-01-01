package com.bobbuy.model;

import jakarta.persistence.*;
import java.time.OffsetDateTime;

/** V85. State transitions use conditional SQL under the parent trip lock. */
@Entity
@Table(name = "bb_merchant_trip_admission")
public class MerchantTripAdmission {
    @Id private Long tripId;
    @Column(nullable = false) private Long merchantId;
    @Column(nullable = false, length = 16) private String mode;
    @Column(nullable = false) private OffsetDateTime activatedAt;
    private OffsetDateTime stoppedAt;

    protected MerchantTripAdmission() {}
}

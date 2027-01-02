package com.bobbuy.service;

import org.springframework.stereotype.Component;

/** Read probes and OCR preflight never take a write lock. */
@Component
final class ReceiptAdmission implements MerchantReceipts.Admission {
    private final MerchantWorkScope scope;
    private final TripAdmission trips;

    ReceiptAdmission(MerchantWorkScope scope, TripAdmission trips) {
        this.scope = scope;
        this.trips = trips;
    }

    @Override
    public boolean allowed(long merchantId, Long tripId) {
        if (scope.merchant().merchantId() != merchantId) return false;
        return tripId == null ? trips.standaloneStockAllowed()
                : trips.effectiveMode(tripId) == TripAdmission.Mode.ACTIVE;
    }

    @Override
    public void requireActive(long tripId) {
        trips.requireActive(tripId);
    }
}

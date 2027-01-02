package com.bobbuy.statements;

import com.bobbuy.service.MerchantPriceRevisions.Target;
import java.util.Optional;
import java.util.UUID;

/**
 * Trusted D3/F2 adapter, invoked under the selected order locks.
 * Lock and verify active allocation, customer, physical package, receipt reconciliation,
 * picking and final delivery or pickup. Unresolved, held or cancelled units return empty.
 * Keep this proof stable through commit. The UUID is the actual F1 visit, never a planned stop.
 */
public interface StatementEligibility {
    /** Lock a frozen statement's trip for a new receipt without reopening billed items. */
    void requireCollection(long tripId);

    record Proof(long revision, boolean pickup, UUID visitId) {}
    Optional<Proof> lock(long merchant, UUID profile, Target target, UUID stockId);
}

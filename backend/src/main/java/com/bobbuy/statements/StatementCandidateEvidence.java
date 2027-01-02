package com.bobbuy.statements;

import com.bobbuy.service.MerchantPriceRevisions.Target;
import com.bobbuy.service.MerchantPurchases.Stock;
import java.util.Optional;
import java.util.UUID;

/** E2 reads within its snapshot. The candidate target carries the physical stock revision. */
public interface StatementCandidateEvidence {
    boolean verified(long merchant, UUID profile, Target target, UUID stockId);
    Optional<Boolean> delivered(long merchant, UUID profile, Stock stock);
}

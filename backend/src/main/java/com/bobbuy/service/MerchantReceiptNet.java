package com.bobbuy.service;

import com.bobbuy.service.MerchantPriceSupply.ReceiptNet;
import com.bobbuy.service.MerchantPriceSupply.Verified;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** D2 owns authorization and matching. Its per-unit net already includes discounts. */
@Component
final class MerchantReceiptNet implements ReceiptNet {
    private final MerchantReceipts receipts;

    MerchantReceiptNet(MerchantReceipts receipts) {
        this.receipts = receipts;
    }

    @Override
    public Optional<Verified> verified(UUID stockUnitId) {
        return receipts.verified(stockUnitId).map(v -> new Verified(v.receiptId(), v.lineId(), v.revision(),
                v.purchaseLineId(), v.stockUnitId(), v.currency(), v.net()));
    }
}

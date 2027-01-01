package com.bobbuy.service;

import com.bobbuy.service.MerchantPicking.*;
import com.bobbuy.service.MerchantPurchases.Stock;
import com.bobbuy.service.MerchantSharePricing.State;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;

@Service
public class PickingEvidence implements MerchantPicking.Evidence {
    /** F2 adapter must read under the same transaction as the delivery or review. */
    public interface DeliveryFacts {
        boolean delivered(long orderId, long lineId, UUID allocationId);
    }

    private final MerchantPriceRevisions prices;
    private final MerchantReceipts receipts;
    private final Optional<DeliveryFacts> delivery;

    public PickingEvidence(MerchantPriceRevisions prices, MerchantReceipts receipts, Optional<DeliveryFacts> delivery) {
        this.prices = prices;
        this.receipts = receipts;
        this.delivery = delivery;
    }

    @Override public boolean missingDeliveryFacts() { return delivery.isEmpty(); }

    @Override
    public Facts current(Stock stock) {
        var verified = receipts.verified(stock.unit().stockUnitId());
        var receipt = verified
                .map(v -> v.purchaseLineId().equals(stock.purchaseLineId()) && v.currency().equals(stock.item().currency())
                        ? Receipt.MATCHED : Receipt.DISPUTED).orElse(Receipt.MISSING);
        var history = prices.history(stock.orderId(),stock.lineId(),stock.allocationId());
        boolean frozen = delivery.isPresent() && delivery.get().delivered(stock.orderId(),stock.lineId(),stock.allocationId());
        if (history.isEmpty()) return new Facts(receipt,false,frozen);
        var evidence = history.get(history.size()-1).evidence();
        var unit = evidence.unit();
        var detail = evidence.detail();
        boolean matches = stock.allocationId().equals(unit.allocationId())
                && stock.unit().stockUnitId().equals(unit.stockUnitId())
                // C2 versions also advance on receipt changes. Compare physical identity and weight.
                && (unit.grams() == null ? stock.piece().grams() == null
                    : stock.piece().grams() != null && unit.grams().compareTo(stock.piece().grams()) == 0);
        if (verified.isPresent() && unit.verifiedPayment() != null
                && verified.get().net().compareTo(unit.verifiedPayment().paid()) != 0)
            receipt = Receipt.DISPUTED;
        return new Facts(receipt, matches && detail.state() == State.CONFIRMED && detail.finalPrice() != null,
                frozen || detail.state() == State.BILLED);
    }
}

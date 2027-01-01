package com.bobbuy.service;

import com.bobbuy.selfdelivery.DeliveryLedger;
import com.bobbuy.service.MerchantPicking.*;
import com.bobbuy.service.MerchantPurchases.Stock;
import com.bobbuy.service.MerchantSharePricing.State;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;

@Service
public class PickingEvidence implements MerchantPicking.Evidence {
    /** Optional #311 adapter. It grants only pricing eligibility for the exact live unit. */
    public interface GiftEvidence {
        boolean current(long orderId, long lineId, UUID allocationId, MerchantPurchases.Selection unit);
    }

    private final MerchantPriceRevisions prices;
    private final MerchantReceipts receipts;
    private final DeliveryLedger delivery;
    private final Optional<GiftEvidence> gifts;

    public PickingEvidence(MerchantPriceRevisions prices, MerchantReceipts receipts,
                           DeliveryLedger delivery, Optional<GiftEvidence> gifts) {
        this.prices = prices;
        this.receipts = receipts;
        this.delivery = delivery;
        this.gifts = gifts;
    }

    @Override
    public Facts current(Stock stock) {
        var verified = receipts.verified(stock.unit().stockUnitId());
        var receipt = verified
                .map(v -> v.purchaseLineId().equals(stock.purchaseLineId()) && v.currency().equals(stock.item().currency())
                        ? Receipt.MATCHED : Receipt.DISPUTED).orElse(Receipt.MISSING);
        var history = prices.history(stock.orderId(),stock.lineId(),stock.allocationId());
        boolean frozen = delivery.frozen(stock.unit().stockUnitId());
        if (history.isEmpty()) {
            boolean gift = gifts.isPresent() && gifts.get().current(stock.orderId(),stock.lineId(),
                    stock.allocationId(),stock.unit());
            return new Facts(receipt,gift,frozen);
        }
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

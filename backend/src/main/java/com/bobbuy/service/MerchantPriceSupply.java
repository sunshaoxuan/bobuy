package com.bobbuy.service;

import com.bobbuy.service.MerchantPriceRevisions.*;
import com.bobbuy.service.MerchantPurchases.Stock;
import com.bobbuy.service.MerchantSharePricing.Allocation;
import com.bobbuy.service.MerchantSharePricing.Key;
import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Internal V77 evidence for C2. The caller holds the order lock for mutations. */
@Component
@Transactional(propagation = Propagation.MANDATORY)
public class MerchantPriceSupply implements EvidenceProvider {
    /** D2 returns only the immutable, reconciled share for the authenticated merchant. */
    public interface ReceiptNet {
        Optional<Verified> verified(UUID stockUnitId);
    }

    public record Verified(UUID receiptId, UUID lineId, long revision, UUID purchaseLineId,
                           UUID stockUnitId, String currency, BigDecimal net) {}

    private final MerchantPurchases purchases;
    private final JdbcClient db;
    private final Optional<ReceiptNet> receipts;
    private final MerchantWorkScope scope;

    public MerchantPriceSupply(MerchantPurchases purchases, JdbcClient db,
                               Optional<ReceiptNet> receipts, MerchantWorkScope scope) {
        this.purchases = purchases;
        this.db = db;
        this.receipts = receipts;
        this.scope = scope;
    }

    @Override
    public void lockTarget(Target target) {
        var selection = purchases.allocations(target.orderId(), target.lineId()).stream()
                .filter(s -> target.allocationId().equals(s.allocationId()))
                .map(Stock::unit).findFirst().orElseThrow(() -> new Conflict("Missing allocation"));
        purchases.lockStock(List.of(selection));
    }

    @Override
    public Supply current(long merchantId, Line line) {
        if (scope.merchant().merchantId() != merchantId) throw new Conflict("Wrong merchant");
        var units = purchases.allocations(line.orderId(), line.lineId()).stream()
                .map(stock -> unit(line, stock)).toList();
        // A single decision can allocate multiple units and declare a shortage.
        int shortage = db.sql("""
                select coalesce(sum(shortage),0) from bb_purchase_decision
                where merchant_id=? and order_id=? and line_id=?
                """).params(merchantId, line.orderId(), line.lineId()).query(Integer.class).single();
        return new Supply(units, shortage, null);
    }

    private Unit unit(Line line, Stock stock) {
        var basis = line.basis();
        var expected = new MerchantPurchases.Item(line.productId(), basis.spec(), basis.unit(),
                basis.currency().getCurrencyCode(), MerchantPurchases.Mode.valueOf(basis.mode().name()));
        if (!"ALLOCATED".equals(stock.state()) || !expected.equals(stock.item()))
            throw new Conflict("Allocation does not match placement");
        UUID id = stock.unit().stockUnitId();
        var verified = receipts.flatMap(r -> r.verified(id));
        Allocation paid = verified.map(v -> payment(line, stock, v)).orElse(null);
        String issue = verified.isPresent() && paid == null ? "RECEIPT_REVIEW" : null;
        // The immutable D2 confirmation may arrive without changing the V77 stock revision.
        long version = Math.addExact(Math.multiplyExact(stock.unit().revision(), 2L), verified.isEmpty() ? 0 : 1);
        return new Unit(stock.allocationId(), id, version, stock.piece().grams(), paid, issue);
    }

    private Allocation payment(Line line, Stock stock, Verified v) {
        if (!stock.unit().stockUnitId().equals(v.stockUnitId()) || !stock.purchaseLineId().equals(v.purchaseLineId())
                || !stock.item().currency().equals(v.currency()) || v.receiptId() == null || v.lineId() == null
                || v.revision() < 1 || v.net() == null || v.net().signum() <= 0
                || v.net().stripTrailingZeros().scale() > line.basis().currency().getDefaultFractionDigits())
            return null;
        var key = new Key(line.orderId(), line.lineId(), stock.allocationId().toString());
        String ref = v.receiptId() + "/" + v.lineId() + "/" + v.revision();
        return new Allocation(key, line.basis(), v.net().setScale(line.basis().currency().getDefaultFractionDigits()), ref);
    }
}

package com.bobbuy.service;

import com.bobbuy.service.MerchantSharePricing.*;
import java.math.BigDecimal;
import java.util.Currency;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static com.bobbuy.service.MerchantSharePricing.calculate;
import static org.junit.jupiter.api.Assertions.*;

class MerchantSharePricingTest {
    private static final Currency JPY = Currency.getInstance("JPY");
    private static final Basis BOX = new Basis(JPY, "大盒", "盒", Mode.PIECE);
    private static final Basis PACK = new Basis(JPY, "牛肉", "包", Mode.PER_100G);
    private static final Key KEY = new Key(1, 2, "new");

    private static BigDecimal n(int value) { return BigDecimal.valueOf(value); }

    private static Rate rate(Integer value) {
        return value == null ? null : new Rate(BOX, n(value), "revision");
    }

    private static Share box(Key key, int quantity, Integer paid, Integer manual, Previous previous) {
        return new Share(key, BOX, quantity, null,
                paid == null ? null : new Allocation(key, BOX, n(paid), "receipt/" + key.shareId()),
                rate(1000), rate(950), manual == null ? null : new Manual(rate(manual), false, null), previous);
    }

    private static Detail price(Share share) {
        return calculate(JPY, List.of(share)).details().get(0);
    }

    @ParameterizedTest
    @CsvSource({"1280,,1280,ORDER_SNAPSHOT", ",1480,1480,MERCHANT",
            "1280,1280,1280,ORDER_SNAPSHOT", "1280,1480,1280,ORDER_SNAPSHOT"})
    void defaults(Integer b, Integer c, int expected, Source source) {
        Detail result = price(new Share(KEY, BOX, 2, null, null, rate(b), rate(c), null, null));
        assertEquals(source, result.finalPrice().source());
        assertEquals(n(2 * expected), result.finalPrice().amount());
        assertEquals(State.ESTIMATED, result.state());
        assertFalse(result.eligibleForStatement());
    }

    @Test
    void mixedOrdersCannotShareSummary() {
        Share first = box(KEY, 1, 900, null, null);
        Share second = box(new Key(2, 2, "new"), 1, 900, null, null);
        assertThrows(IllegalArgumentException.class, () -> calculate(JPY, List.of(first, second)));
    }

    @Test
    void separateBatchesAndDuplicateProtection() {
        Share stock = box(new Key(1, 2, "stock"), 2, 1400, null, null);
        Share fresh = box(KEY, 1, 900, null, null);
        assertEquals(n(2300), calculate(JPY, List.of(stock, fresh)).knownAmount());
        Share edited = box(KEY, 1, 900, 850, null);
        Summary result = calculate(JPY, List.of(stock, edited));
        assertEquals(n(2250), result.knownAmount());
        assertEquals(n(900), result.details().get(1).defaultPrice().amount());
        assertEquals(Source.ALLOCATED, result.details().get(0).defaultPrice().source());
        assertThrows(IllegalArgumentException.class, () -> calculate(JPY, List.of(fresh, edited)));
        assertThrows(IllegalArgumentException.class, () -> new Share(KEY, BOX, 1, null,
                stock.allocation(), null, null, null, null));
        assertThrows(UnsupportedOperationException.class, () -> result.details().clear());
    }

    @Test
    void lateReceiptOnlyReplacesAutomaticEstimate() {
        Price original = price(new Share(KEY, BOX, 1, null, null, rate(1280), rate(1480), null, null)).finalPrice();
        Detail updated = price(box(KEY, 1, 980, null, new Previous(KEY, BOX, original, false, null)));
        assertEquals(n(980), updated.finalPrice().amount());
        assertEquals(n(-300), updated.difference());
        Price manual = price(box(KEY, 1, null, 1200, null)).finalPrice();
        Previous protectedPrice = new Previous(KEY, BOX, manual, false, null);
        Detail retained = price(box(KEY, 1, 980, null, protectedPrice));
        assertEquals(manual, retained.finalPrice());
        assertEquals(Source.MANUAL, retained.finalPrice().source());
        assertEquals(n(-220), retained.difference());
        assertEquals(retained, price(box(KEY, 1, 980, null, protectedPrice)));

        for (boolean billed : List.of(false, true)) {
            Previous frozen = new Previous(KEY, BOX, original, true, billed ? "bill1" : null);
            Summary summary = calculate(JPY, List.of(box(KEY, 1, 980, 1200, frozen)));
            Detail detail = summary.details().get(0);
            assertEquals(original, detail.finalPrice());
            assertEquals(n(-300), detail.difference());
            assertEquals(frozen.statementRef(), detail.statementRef());
            assertEquals(!billed, detail.eligibleForStatement());
            assertTrue(summary.amountComplete());
            assertFalse(summary.legacySettlementAllowed());
        }
    }

    private static Share pack(String id, Integer grams, int rate) {
        return new Share(new Key(1, 3, id), PACK, 1, grams == null ? null : n(grams),
                null, null, null, new Manual(new Rate(PACK, n(rate), "operator"), false, null), null);
    }

    @Test
    void weighAndRoundEachPackageBeforeSumming() {
        Summary result = calculate(JPY, List.of(pack("a", 318, 500), pack("b", 407, 500)));
        assertEquals(n(1590), result.details().get(0).finalPrice().amount());
        assertEquals(n(2035), result.details().get(1).finalPrice().amount());
        assertEquals(n(3625), result.knownAmount());
        assertEquals(n(102), calculate(JPY, List.of(pack("a", 101, 50), pack("b", 101, 50))).knownAmount());
        assertEquals(Issue.MISSING_WEIGHT, price(pack("a", null, 500)).issue());
        Rate total = new Rate(PACK, n(1590), "label");
        assertThrows(IllegalArgumentException.class, () -> new Manual(total, true, " "));
        assertEquals(n(1590), price(new Share(KEY, PACK, 1, null, null, null, null,
                new Manual(total, true, "包价凭证"), null)).finalPrice().amount());
    }

    @Test
    void partialAmountsAreNeverLegacyTotals() {
        Share pending = new Share(KEY, BOX, 1, null, null, null, null, null, null);
        assertNull(calculate(JPY, List.of(pending)).knownAmount());
        Summary partial = calculate(JPY, List.of(pending, pack("b", 407, 500)));
        assertEquals(n(2035), partial.knownAmount());
        assertEquals(1, partial.pendingCount());
        assertEquals(1, partial.estimatedCount());
        assertFalse(partial.amountComplete());
        assertFalse(partial.legacySettlementAllowed());
        assertEquals(State.PENDING, partial.details().get(0).state());
        assertEquals(Issue.INVALID_AMOUNT, price(new Share(KEY, BOX, 1, null, null,
                rate(0), null, null, null)).issue());
    }

    @Test
    void incompatibleSourcesCannotSetAPrice() {
        Basis missing = new Basis(JPY, null, "盒", Mode.PIECE);
        assertEquals(Issue.MISSING_SPEC, price(new Share(KEY, missing, 1, null, null,
                rate(100), null, null, null)).issue());
        for (Basis wrong : List.of(new Basis(Currency.getInstance("USD"), "大盒", "盒", Mode.PIECE),
                new Basis(JPY, "小盒", "盒", Mode.PIECE), new Basis(JPY, "大盒", "件", Mode.PIECE),
                new Basis(JPY, "大盒", "盒", Mode.PER_100G))) {
            Rate incompatible = new Rate(wrong, n(100), "other");
            assertEquals(Issue.MISMATCH, price(new Share(KEY, BOX, 1, null, null,
                    incompatible, null, null, null)).issue());
            assertEquals(Source.MERCHANT, price(new Share(KEY, BOX, 1, null,
                    new Allocation(KEY, wrong, n(90), "receipt"), incompatible, rate(150), null, null))
                    .finalPrice().source());
        }
    }
}

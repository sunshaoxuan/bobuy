package com.bobbuy.livecart;

import com.fasterxml.jackson.annotation.JsonAnyGetter;
import com.fasterxml.jackson.annotation.JsonIgnore;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class LiveCartModels {
    private LiveCartModels() {}

    public record Total(int lineCount, int itemCount, BigDecimal amount, int unpricedLineCount, int unpricedItemCount, String currency) {}

    public static final class Line {
        public long id;
        public String productId;
        public int quantity;
        public BigDecimal unitPrice;
        public String currency;
        public String priceSource;
        public boolean ready;
        public boolean visibleToCustomer;
        public Long settlementId;
        public long version;
        public boolean changedAfterReady;
        public boolean duplicateOpenProduct;
        public Map<String, String> productName = Map.of();
        public String itemNumber;
        public Map<String, String> productSpecification = Map.of();
        public String imageUrl;
        @JsonIgnore
        public String addedBy;
        @JsonIgnore
        public final Map<String, Object> extras = new LinkedHashMap<>();

        @JsonAnyGetter
        public Map<String, Object> extras() {
            return extras;
        }

        public void put(String key, Object value) {
            if (value != null) extras.put(key, value);
        }
    }

    public record Settlement(long id, Instant settledAt, Instant reopenedAt, Total total, List<Line> lines) {}

    public record Cart(long id, long customerId, long merchantId, long version, String customerName, String phone, String email,
                       boolean emailVerified, int readyLineCount, List<Line> openLines, List<Settlement> settlements,
                       Total openTotal, Total settledTotal, Instant lastActivityAt) {}

    public record CartList(List<Cart> changes, long version) {}

    public record Preview(Total selected, Total remaining) {}

    public record AddLine(String productId, Integer quantity, BigDecimal unitPrice, Boolean hiddenFromCustomer, Long expectedVersion) {
        public AddLine(String productId, Integer quantity, BigDecimal unitPrice, Boolean hiddenFromCustomer) {
            this(productId, quantity, unitPrice, hiddenFromCustomer, null);
        }
    }
    public record ImportDraft(long merchantId, long expectedVersion, Map<String, Integer> items, Long sourceTripId, Long targetTripId) {}

    public record ChangeLine(Integer quantity, BigDecimal unitPrice, Boolean hiddenFromCustomer, long expectedVersion) {}

    public record SelectLines(List<Long> lineIds, long expectedVersion) {}

    public record Reopen(String note) {}
}

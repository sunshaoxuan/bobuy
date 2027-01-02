package com.bobbuy.service;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** Current per-share status for submitted drafts. Never publish this preview as a receivable. */
@Service
public class MerchantDraftPricing {
    public record Share(long lineId, UUID allocationId, String state, BigDecimal amount, String issue) {}
    public record Order(long orderId, int pendingCount, int missingWeightCount, int giftCount, List<Share> shares) {}
    public record Trip(long tripId, int pendingCount, int missingWeightCount, int giftCount, List<Order> orders) {}

    private final MerchantWorkScope scope;
    private final MerchantPriceRevisions prices;
    private final JdbcClient db;

    public MerchantDraftPricing(MerchantWorkScope scope, MerchantPriceRevisions prices, JdbcClient db) {
        this.scope = scope;
        this.prices = prices;
        this.db = db;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Trip trip(long tripId) {
        long owner = scope.legacyTrip(tripId).merchantId();
        // Ordinary drafts have no per-share pricing. Only immutable V74 placements enter V79.
        var ids = db.sql("""
            select d.order_id from bb_merchant_multi_draft d
            join bb_order_header o on o.id=d.order_id and o.trip_id=d.trip_id
            where d.trip_id=? and d.merchant_id=? and d.state='SUBMITTED' and o.status <> 'CANCELLED'
              and exists (select 1 from bb_draft_order_snapshot s
                          where s.order_id=d.order_id and s.draft_id=d.id)
            order by d.order_id
            """).params(tripId, owner).query(Long.class).list();
        var orders = ids.stream().map(this::order).toList();
        return new Trip(tripId, orders.stream().mapToInt(Order::pendingCount).sum(),
                orders.stream().mapToInt(Order::missingWeightCount).sum(),
                orders.stream().mapToInt(Order::giftCount).sum(), orders);
    }

    private Order order(long id) {
        List<Share> shares = new ArrayList<>();
        int pending = 0;
        int missingWeight = 0;
        int gifted = 0;
        for (var item : prices.prices(id).items()) {
            var detail = item.evidence().detail();
            long line = detail.key().lineId();
            UUID allocation = item.target() == null ? null : item.target().allocationId();
            if (item.gift()) {
                gifted++;
                shares.add(new Share(line, allocation, "GIFT", BigDecimal.ZERO, null));
                continue;
            }
            if (detail.state() == MerchantSharePricing.State.PENDING) {
                if (detail.issue() == MerchantSharePricing.Issue.MISSING_WEIGHT) missingWeight++;
                else pending++;
            }
            shares.add(new Share(line, allocation, detail.state().name(),
                    detail.finalPrice() == null ? null : detail.finalPrice().amount(),
                    detail.issue() == null ? null : detail.issue().name()));
        }
        return new Order(id, pending, missingWeight, gifted, List.copyOf(shares));
    }
}

package com.bobbuy.fees;

import com.fasterxml.jackson.databind.annotation.JsonDeserialize;

import static com.bobbuy.fees.FeeRules.*;

import com.bobbuy.selfdelivery.SelfDeliveryService;
import com.bobbuy.selfdelivery.SelfDeliveryService.Row;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class FeePreview {
    // One stable share per independently sold package, including weighed packages.
    public record Item(String shareId, @JsonDeserialize(using = WholeNumber.class) Long finalYen) {}
    public record OrderRef(@JsonDeserialize(using = WholeNumber.class) Long tripId, String businessId) {}
    public record Input(List<Item> items, List<OrderRef> orders,
                        @JsonDeserialize(contentUsing = WholeNumber.class) Map<String, Long> freightOverrides,
                        @JsonDeserialize(using = WholeNumber.class) Long serviceOverride) {}
    // Supplied only by the future billing service, never bound from HTTP.
    public record Charged(Set<String> shares, Set<String> visits) {
        public Charged {
            shares = Set.copyOf(shares);
            visits = Set.copyOf(visits);
        }
    }
    public record Line(String source, Selection rules, Long originalYen, Long overrideYen, Long finalYen) {}
    public record Result(long merchantId, UUID profileId, Instant calculatedAt, String currency,
                         Map<String, Long> packages, long goodsYen, Line service, List<Line> freight,
                         Set<String> pending, Long totalYen) {}

    private final FeeRules rules;
    private final SelfDeliveryService delivery;

    public FeePreview(FeeRules rules, SelfDeliveryService delivery) {
        this.rules = rules;
        this.delivery = delivery;
    }

    @Transactional(readOnly = true)
    public Result calculate(UUID profile, Input input, Charged charged) {
        return calculateSelected(profile, input, charged, null);
    }

    /** Billing only. Empty visit set requires actual pickup evidence. */
    @Transactional(readOnly = true)
    public Result calculateSelected(UUID profile, Input input, Charged charged, Map<OrderRef, Set<UUID>> selected) {
        var actor = owner();
        String account = rules.accountKey(actor.id(), profile);
        require(input != null && input.items != null && input.orders != null
                && (input.serviceOverride == null || input.serviceOverride >= 0));
        var at = Instant.now();
        var pending = new LinkedHashSet<String>();
        var packages = new LinkedHashMap<String, Long>();
        for (Item item : input.items) {
            require(item != null && item.shareId != null && !item.shareId.isBlank()
                    && item.finalYen != null && item.finalYen >= 0);
            if (charged.shares.contains(item.shareId)) continue;
            Long previous = packages.putIfAbsent(item.shareId, item.finalYen);
            require(previous == null || previous.equals(item.finalYen));
        }
        try {
            long goods = packages.values().stream().reduce(0L, Math::addExact);
            var service = service(actor.id(), profile, at, packages.size(), goods, input.serviceOverride, pending);
            if (!packages.isEmpty() && input.orders.isEmpty()) pending.add("CHECK_DELIVERY");
            var visits = visits(profile, account, input.orders, charged, selected, pending);
            var overrides = input.freightOverrides == null ? Map.<String, Long>of() : input.freightOverrides;
            require(visits.keySet().containsAll(overrides.keySet())
                    && overrides.values().stream().allMatch(v -> v != null && v >= 0));
            var freight = new ArrayList<Line>();
            var byArea = new HashMap<String, Selection>();
            visits.forEach((id, area) -> {
                if (area.isEmpty()) {
                    pending.add("CHECK_AREA:" + id);
                    freight.add(new Line(id, null, null, overrides.get(id), null));
                    return;
                }
                var selection = byArea.computeIfAbsent(area, a -> rules.select(actor.id(), profile, a, at));
                Long original = selection.effective() == null ? null : selection.effective().rate().yen();
                freight.add(line(id, selection, original, overrides.get(id), pending));
            });
            Long total = null;
            if (pending.isEmpty()) {
                total = Math.addExact(goods, service.finalYen);
                for (var line : freight) total = Math.addExact(total, line.finalYen);
            }
            return new Result(actor.id(), profile, at, "JPY", Map.copyOf(packages), goods, service,
                    List.copyOf(freight), Set.copyOf(pending), total);
        } catch (ArithmeticException overflow) {
            throw new com.bobbuy.api.response.ApiException(com.bobbuy.api.response.ErrorCode.INVALID_REQUEST,
                    "Fee amount out of range");
        }
    }

    private Line service(long merchant, UUID profile, Instant at, int count, long goods,
                         Long override, Set<String> pending) {
        if (count == 0) {
            require(override == null || override == 0);
            return new Line("SERVICE", null, 0L, override, 0L);
        }
        var selection = rules.select(merchant, profile, null, at);
        Long amount = null;
        if (selection.effective() != null) {
            var rate = selection.effective().rate();
            amount = switch (rate.mode()) {
                case PER_PACKAGE -> Math.multiplyExact(count, rate.yen());
                case PERCENT -> BigDecimal.valueOf(goods).multiply(rate.percent()).movePointLeft(2)
                        .setScale(0, RoundingMode.HALF_UP).longValueExact();
                case FREE -> 0L;
                default -> throw new IllegalStateException("Invalid service fee mode");
            };
        }
        return line("SERVICE", selection, amount, override, pending);
    }

    private static Line line(String source, Selection rules, Long original, Long override, Set<String> pending) {
        Long amount = override == null ? original : override;
        if (amount == null) pending.add("MISSING_RATE:" + source);
        return new Line(source, rules, original, override, amount);
    }

    private Map<String, String> visits(UUID profile, String account, List<OrderRef> orders,
                                       Charged charged, Map<OrderRef, Set<UUID>> selected, Set<String> pending) {
        Map<Long, Set<String>> trips = new LinkedHashMap<>();
        for (var ref : orders) {
            require(ref != null && ref.tripId != null && ref.businessId != null && !ref.businessId.isBlank());
            trips.computeIfAbsent(ref.tripId, k -> new HashSet<>()).add(ref.businessId);
        }
        Map<String, String> visits = new LinkedHashMap<>();
        String customer = "profile:" + profile;
        trips.forEach((trip, requested) -> {
            for (Row row : delivery.overview(trip).orders()) {
                if (!requested.remove(row.businessId())) continue;
                if (!customer.equals(row.customerKey()) && (account.isEmpty() || !account.equals(row.customerKey()))) {
                    throw forbidden();
                }
                Set<String> allowed = new HashSet<>();
                if (selected != null) {
                    var ids = selected.get(new OrderRef(trip, row.businessId()));
                    require(ids != null);
                    for (UUID id : ids) allowed.add(owner().id() + ":" + row.customerKey() + ":" + id);
                    require(allowed.isEmpty() ? row.mode() == com.bobbuy.selfdelivery.DeliveryFacts.Mode.PICKUP
                            : row.mode() == com.bobbuy.selfdelivery.DeliveryFacts.Mode.DELIVERY
                                && row.deliveryIds().containsAll(allowed));
                }
                switch (row.mode()) {
                    case HELD, PICKUP -> { }
                    case UNKNOWN -> pending.add("CHECK_DELIVERY:" + row.businessId());
                    case DELIVERY -> {
                        if (row.deliveryIds().isEmpty()) pending.add("CHECK_DELIVERY:" + row.businessId());
                        String area = row.check() == SelfDeliveryService.Check.MATCHED && row.areaCode() != null
                                ? row.areaCode() : "";
                        for (String raw : row.deliveryIds()) {
                            if (selected != null && !allowed.contains(raw)) continue;
                            // Normalize F1 account aliases to the linked profile for cross-trip visits.
                            String id = raw.replace(":" + row.customerKey() + ":", ":" + customer + ":");
                            if (!charged.visits.contains(id) && !charged.visits.contains(raw)) {
                                visits.merge(id, area, (a, b) -> a.equals(b) ? a : "");
                            }
                        }
                    }
                }
            }
            if (!requested.isEmpty()) throw forbidden();
        });
        return visits;
    }
}

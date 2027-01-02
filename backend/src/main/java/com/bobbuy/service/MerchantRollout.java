package com.bobbuy.service;

import java.util.Arrays;
import java.util.Collections;
import java.util.Set;
import java.util.stream.Collectors;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.stereotype.Component;

/** Deployment configuration only. No wildcard, implicit merchant or client-supplied scope. */
@Component
final class MerchantRollout {
    record Pair(long merchant, long trip) {
        static Pair parse(String value) {
            String[] fields = value.split(":", -1);
            if (fields.length != 2) throw new IllegalArgumentException("Expected merchantId:tripId");
            return new Pair(id(fields[0]), id(fields[1]));
        }
    }

    private final Set<Long> stock;
    boolean stockEnabled(long merchant) { return stock.contains(merchant); }
    final Set<Pair> active;
    private final Set<Pair> stopped;
    Set<Pair> stoppedTrips() { return stopped; }

    MerchantRollout(@Value("${bobbuy.rollout.stock-merchants:}") String stock,
                    @Value("${bobbuy.rollout.active-trips:}") String active,
                    @Value("${bobbuy.rollout.stop-trips:}") String stopped) {
        this.stock = parse(stock, MerchantRollout::id);
        this.active = parse(active, Pair::parse);
        this.stopped = parse(stopped, Pair::parse);
        if (!Collections.disjoint(this.active, this.stopped))
            throw new IllegalArgumentException("Conflicting trip rollout settings");
    }

    private static long id(String value) {
        if (!value.matches("[1-9][0-9]*")) throw new IllegalArgumentException("Expected positive rollout ID");
        return Long.parseLong(value);
    }

    private static <T> Set<T> parse(String value, java.util.function.Function<String,T> parser) {
        if (value.isBlank()) return Set.of();
        return Arrays.stream(value.split(",", -1)).map(String::trim).map(parser).collect(Collectors.toUnmodifiableSet());
    }

    @Bean
    ApplicationRunner applyMerchantRollout(TripAdmission admission) {
        return args -> {
            var log = LoggerFactory.getLogger(MerchantRollout.class);
            for (var pairs : java.util.List.of(stopped, active)) {
                for (Pair pair : pairs) {
                    log.info("Trip rollout merchant={} trip={} effective={}",
                            pair.merchant(), pair.trip(), admission.applyConfigured(pair).map(Enum::name).orElse("UNMATCHED"));
                }
            }
        };
    }
}

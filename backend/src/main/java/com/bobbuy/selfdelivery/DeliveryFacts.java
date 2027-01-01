package com.bobbuy.selfdelivery;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Server-side evidence only. Each occurrence represents one actual customer visit.
 * Reuse its UUID across orders and trips, including partial orders. Never derive
 * visits from order status, a trip, or a planned stop. No entry means unknown.
 */
public interface DeliveryFacts {
    enum Mode { DELIVERY, PICKUP, HELD, UNKNOWN }

    record Evidence(Mode mode, List<UUID> visits) {
        public Evidence {
            visits = List.copyOf(visits);
            if (mode == null || (mode == Mode.DELIVERY) == visits.isEmpty()) {
                throw new IllegalArgumentException("Only completed deliveries carry visit IDs");
            }
        }
    }

    default com.bobbuy.model.OrderDeliverySnapshot supplement(long trip, long order, UUID profile) {
        return null;
    }

    Map<Long, Evidence> read(long merchantId, long tripId, Set<Long> orderIds);
}

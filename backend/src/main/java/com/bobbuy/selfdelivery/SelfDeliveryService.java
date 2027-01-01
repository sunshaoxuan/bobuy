package com.bobbuy.selfdelivery;

import com.bobbuy.api.response.ApiException;
import com.bobbuy.api.response.ErrorCode;
import com.bobbuy.model.DeliveryStatus;
import com.bobbuy.model.GeographicArea;
import com.bobbuy.model.OrderDeliverySnapshot;
import com.bobbuy.model.OrderHeader;
import com.bobbuy.model.OrderStatus;
import com.bobbuy.repository.OrderHeaderRepository;
import com.bobbuy.repository.SelfDeliveryAreas;
import com.bobbuy.repository.TripRepository;
import com.bobbuy.security.MerchantScope;
import com.bobbuy.selfdelivery.DeliveryFacts.Evidence;
import com.bobbuy.selfdelivery.DeliveryFacts.Mode;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class SelfDeliveryService {
    public enum Check { MISSING_ADDRESS, CHECK_AREA, MATCHED }
    public record Address(String contactName, String countryRegion, String city, String addressLine,
                          String postalCode, String snapshotAreaCode) {}
    public record Row(String businessId, String customerKey, DeliveryStatus deliveryStatus,
                      Address address, Check check, String areaCode, List<String> candidates,
                      Mode mode, List<String> deliveryIds) {}
    public record Overview(String tripId, List<Row> orders, List<String> deliveryIds) {}

    private static final Evidence UNKNOWN = new Evidence(Mode.UNKNOWN, List.of());
    private final TripRepository trips;
    private final OrderHeaderRepository orders;
    private final SelfDeliveryAreas areas;
    private final Optional<DeliveryFacts> facts;

    public SelfDeliveryService(TripRepository trips, OrderHeaderRepository orders,
                               SelfDeliveryAreas areas, Optional<DeliveryFacts> facts) {
        this.trips = trips;
        this.orders = orders;
        this.areas = areas;
        this.facts = facts;
    }

    @Transactional(readOnly = true)
    public Overview overview(long tripId) {
        Long owner = MerchantScope.current();
        if (owner == null || trips.findById(tripId)
                .filter(t -> !t.isDeleted() && owner.equals(t.getAgentId())).isEmpty()) {
            throw new ApiException(ErrorCode.FORBIDDEN, "error.merchant.customer_scope");
        }
        var current = orders.findByTripIdOrderByCreatedAtAscIdAsc(tripId).stream()
                .filter(o -> o.getStatus() != OrderStatus.CANCELLED).toList();
        Set<Long> ids = current.stream().filter(o -> !o.isHeld()).map(OrderHeader::getId)
                .collect(Collectors.toUnmodifiableSet());
        Map<Long, Evidence> evidence = facts.filter(source -> !ids.isEmpty())
                .map(source -> source.read(owner, tripId, ids)).orElse(Map.of());

        // V34 currently contains city-level entries only for Japan.
        var snapshots = new java.util.HashMap<Long,OrderDeliverySnapshot>();
        for (var o : current) {
            var snapshot = o.getDeliverySnapshot();
            if (snapshot == null && o.getMerchantProfileId()!=null && facts.isPresent())
                snapshot = facts.get().supplement(tripId,o.getId(),o.getMerchantProfileId());
            snapshots.put(o.getId(),snapshot);
        }
        var cities = snapshots.values().stream()
                .filter(s -> s != null && !blank(s.city())).map(s -> s.city().strip()).collect(Collectors.toSet());
        Map<String, List<String>> byCity = cities.isEmpty() ? Map.of() :
                areas.findByNameInAndLevelOrderByCodeAsc(cities, 3).stream()
                        .filter(a -> a.getCode().startsWith("JP-"))
                        .collect(Collectors.groupingBy(GeographicArea::getName,
                                Collectors.mapping(GeographicArea::getCode, Collectors.toList())));
        var rows = current.stream().map(o -> row(owner, o, evidence.getOrDefault(o.getId(), UNKNOWN), byCity, snapshots.get(o.getId()))).toList();
        return new Overview(Long.toString(tripId), rows,
                rows.stream().flatMap(r -> r.deliveryIds().stream()).distinct().sorted().toList());
    }

    private Row row(long owner, OrderHeader order, Evidence evidence, Map<String, List<String>> byCity, OrderDeliverySnapshot s) {
        String customer = order.getMerchantProfileId() != null ? "profile:" + order.getMerchantProfileId()
                : order.getCustomerId() != null ? "account:" + order.getCustomerId() : null;
        Mode mode = order.isHeld() ? Mode.HELD : evidence.mode();
        if (customer == null && mode == Mode.DELIVERY) mode = Mode.UNKNOWN;
        List<String> visits = mode == Mode.DELIVERY ? evidence.visits().stream()
                .map(id -> owner + ":" + customer + ":" + id).distinct().sorted().toList() : List.of();

        Address address = s == null ? null : new Address(s.contactName(), s.countryRegion(), s.city(),
                s.addressLine(), s.postalCode(), s.areaCode());
        List<String> candidates = s != null && !blank(s.city()) && "Japan".equals(s.countryRegion())
                ? byCity.getOrDefault(s.city().strip(), List.of()) : List.of();
        Check check = s == null || blank(s.city()) || blank(s.addressLine()) || blank(s.countryRegion())
                ? Check.MISSING_ADDRESS
                : !blank(s.areaCode()) && candidates.contains(s.areaCode()) ? Check.MATCHED : Check.CHECK_AREA;
        return new Row(order.getBusinessId(), customer, order.getDeliveryStatus(), address, check,
                check == Check.MATCHED ? s.areaCode() : null, candidates, mode, visits);
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }
}

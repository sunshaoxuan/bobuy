package com.bobbuy.service;

import com.bobbuy.api.OrderIdentitySnapshot;
import com.bobbuy.api.response.ApiException;
import com.bobbuy.api.response.ErrorCode;
import com.bobbuy.fees.WholeNumber;
import com.bobbuy.model.*;
import com.bobbuy.repository.OrderHeaderRepository;
import com.bobbuy.repository.ProductRepository;
import com.bobbuy.repository.TripRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectWriter;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.fasterxml.jackson.databind.json.JsonMapper;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class TripPickup {
    public record Input(String key, String version, @JsonDeserialize(using=WholeNumber.class) Long purchased) {}
    public record Row(String key, String version, String skuId, String itemName, List<OrderIdentitySnapshot> snapshots,
                      long required, long purchased, long remaining, boolean isTemporary, String visibilityStatus) {}
    public record Board(long tripId, boolean legacy, boolean writable, List<Row> rows) {}

    private record Identity(String sku, String spec, String unit, String itemNumber, String brand, String model,
                            String packaging, Map<String,String> specifications, String currency) {}
    private record Source(OrderHeader order, OrderLine line, int index) {
        Allocation state() {
            return new Allocation(order.getId(), order.getOrderRevision(), order.getStatus(), line.getId(), index,
                    line.getQuantity(), line.getPurchasedQuantity(), line.isPickingConfirmed());
        }
    }
    // Index also distinguishes old JSON lines that predate persistent line IDs.
    private record Allocation(long order, Long revision, OrderStatus status, Long line, int index,
                              int quantity, int purchased, boolean picked) {}
    private record Group(String key, Identity identity, List<Source> sources) {
        long required() { return sources.stream().mapToLong(s -> s.line.getQuantity()).sum(); }
        long purchased() { return sources.stream().mapToLong(s -> s.line.getPurchasedQuantity()).sum(); }
        String state() { return json(List.of(key, sources.stream().map(Source::state).toList())); }
        String version() { return digest(state()); }
    }

    private final MerchantWorkScope scope;
    private final TripAdmission admission;
    private final OrderWriteCoordinator locks;
    private final TripRepository trips;
    private final OrderHeaderRepository orders;
    private final ProductRepository products;
    private final OrderReassignment bindings;
    private final TripWorkflowService workflow;
    private final FinancialAuditTrailService audit;

    public TripPickup(MerchantWorkScope scope, TripAdmission admission, OrderWriteCoordinator locks,
                      TripRepository trips, OrderHeaderRepository orders, ProductRepository products,
                      OrderReassignment bindings, TripWorkflowService workflow, FinancialAuditTrailService audit) {
        this.scope = scope;
        this.admission = admission;
        this.locks = locks;
        this.trips = trips;
        this.orders = orders;
        this.products = products;
        this.bindings = bindings;
        this.workflow = workflow;
        this.audit = audit;
    }

    private static final ObjectWriter JSON = new JsonMapper().writer(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS);

    private static String json(Object value) {
        try { return JSON.writeValueAsString(value); }
        catch (JsonProcessingException ex) { throw new IllegalStateException(ex); }
    }

    private static String digest(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) { throw new IllegalStateException(ex); }
    }

    private static ApiException conflict() {
        return new ApiException(ErrorCode.INVALID_STATUS, "error.procurement.reconcile.invalid");
    }

    private static boolean open(Trip trip) {
        return !trip.isDeleted() && !trip.isSettlementFrozen()
                && (trip.getStatus() == TripStatus.PUBLISHED || trip.getStatus() == TripStatus.IN_PROGRESS);
    }

    @Transactional(readOnly=true, isolation=Isolation.REPEATABLE_READ)
    public Board read(long tripId) {
        long merchant = scope.legacyTrip(tripId).merchantId();
        if (admission.effectiveMode(tripId) != TripAdmission.Mode.LEGACY)
            return new Board(tripId, false, false, List.of());
        Trip trip = trips.findById(tripId).orElseThrow(TripPickup::conflict);
        return board(trip, groups(tripId, merchant, orders.findByTripId(tripId)));
    }

    @Transactional
    public Board save(long tripId, Input input) {
        long merchant = scope.legacyTrip(tripId).merchantId();
        Trip trip = locks.trip(tripId);
        if (!Objects.equals(merchant, trip.getAgentId()) || !open(trip)
                || admission.effectiveMode(tripId) != TripAdmission.Mode.LEGACY) throw conflict();
        locks.requireLegacyFlow(tripId);
        if (input == null || input.key == null || input.version == null || input.purchased == null)
            throw new ApiException(ErrorCode.INVALID_REQUEST, "error.procurement.reconcile.invalid");

        var groups = groups(tripId, merchant, locks.orders(tripId));
        var group = groups.stream().filter(g -> g.key.equals(input.key)).findFirst().orElseThrow(TripPickup::conflict);
        String before = group.state();
        if (!digest(before).equals(input.version) || input.purchased <= group.purchased()
                || input.purchased > group.required()) throw conflict();

        long left = input.purchased - group.purchased();
        var changes = new LinkedHashMap<Source,Integer>();
        var checked = new HashSet<Long>();
        for (var source : group.sources) {
            if (left == 0) break;
            var line = source.line;
            int fill = (int) Math.min(left, line.getQuantity() - line.getPurchasedQuantity());
            if (fill == 0) continue;
            if (line.isPickingConfirmed()) throw conflict();
            if (checked.add(source.order.getId())) {
                locks.requireLegacyOrder(source.order);
                // Legacy receivables depend on purchased quantity. Never skip a committed
                // earlier order to fill a later one, or rewrite a reviewed receipt.
                if (bindings.bound(source.order)) throw conflict();
            }
            changes.put(source, line.getPurchasedQuantity() + fill);
            left -= fill;
        }
        if (left != 0) throw conflict();
        changes.forEach((source, quantity) -> source.line.setPurchasedQuantity(quantity));
        // Flush managed JSON and its optimistic order revision before issuing new tokens.
        workflow.refresh(tripId);
        audit.logTripPickup(tripId, merchant, before, group.state());
        return board(trip, groups);
    }

    private List<Group> groups(long tripId, long merchant, List<OrderHeader> headers) {
        var grouped = new LinkedHashMap<Identity,List<Source>>();
        var fifo = Comparator.comparing(OrderHeader::getCreatedAt, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(OrderHeader::getId);
        for (var order : headers.stream().sorted(fifo).toList()) {
            if (!Objects.equals(order.getTripId(), tripId) || order.isHeld()
                    || (order.getStatus() != OrderStatus.NEW && order.getStatus() != OrderStatus.CONFIRMED)
                    || (order.getDeliveryStatus() != null && order.getDeliveryStatus() != DeliveryStatus.PENDING_DELIVERY))
                continue;
            var lines = order.getLines();
            if (lines == null) continue;
            for (int i = 0; i < lines.size(); i++) {
                var line = lines.get(i);
                if (line == null || line.getSkuId() == null || line.getSkuId().isBlank() || line.getQuantity() <= 0
                        || line.getPurchasedQuantity() < 0 || line.getPurchasedQuantity() > line.getQuantity()) continue;
                var id = new Identity(line.getSkuId(), line.getSpec(), line.getSaleUnit(), line.getItemNumber(),
                        line.getBrand(), line.getModel(), line.getPackaging(), new TreeMap<>(line.getSpecifications()),
                        line.getCurrency());
                grouped.computeIfAbsent(id, ignored -> new ArrayList<>()).add(new Source(order, line, i));
            }
        }
        return grouped.entrySet().stream().map(e -> new Group(digest(json(List.of(merchant, tripId, e.getKey()))),
                e.getKey(), e.getValue())).toList();
    }

    private Board board(Trip trip, List<Group> groups) {
        var catalog = new HashMap<String,Product>();
        var ids = groups.stream().map(g -> g.identity.sku).distinct().toList();
        if (!ids.isEmpty()) products.findAllByMerchantIdAndIdIn(trip.getAgentId(), ids)
                .forEach(p -> catalog.put(p.getId(), p));
        var rows = groups.stream().map(group -> {
            var sku = group.identity.sku;
            var product = catalog.get(sku);
            var snapshots = group.sources.stream().map(s -> OrderIdentitySnapshot.from(s.line)).distinct().toList();
            long required = group.required(), purchased = group.purchased();
            return new Row(group.key, group.version(), sku, Objects.requireNonNullElse(snapshots.get(0).itemName(), sku),
                    snapshots, required, purchased, required - purchased, product != null && product.isTemporary(),
                    product == null || product.getVisibilityStatus() == null ? "PUBLIC" : product.getVisibilityStatus().name());
        }).sorted(Comparator.comparingLong(Row::remaining).reversed()).toList();
        return new Board(trip.getId(), true, open(trip), rows);
    }
}

package com.bobbuy.service;

import com.bobbuy.api.response.ApiException;
import com.bobbuy.api.response.ErrorCode;
import com.bobbuy.security.MerchantScope;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

@Service
public class RegionalShelfService {
    private static final String ACTIVE_TRIP = """
        t.agent_id = p.merchant_id AND t.status = 'PUBLISHED' AND t.delivery_date >= :day
        """;
    private static final String OWNED_SUPPLIER = """
        JOIN bb_supplier s ON s.id = c.supplier_id AND s.merchant_id = p.merchant_id
        """;
    private static final String TRIP_SOURCE = """
        FROM bb_product_shelf_trip binding
        JOIN bb_trip t ON t.id = binding.trip_id
        JOIN bb_trip_shelf_area shelf ON shelf.trip_id = t.id
        WHERE binding.product_id = p.id AND shelf.area_code IN (:device) AND
        """ + ACTIVE_TRIP;
    private static final String PURCHASE_POINT = """
        SELECT 1 FROM bb_product_purchase_point point
        WHERE point.product_id = p.id AND point.area_code IN (:device)
        """;
    private final NamedParameterJdbcTemplate jdbc;
    private final StorefrontRegion region;
    private final boolean enabled;

    public RegionalShelfService(NamedParameterJdbcTemplate jdbc, StorefrontRegion region,
            @Value("${BOBBUY_REGIONAL_SHELVES_ENABLED:false}") boolean enabled) {
        this.jdbc = jdbc;
        this.region = region;
        this.enabled = enabled;
    }

    public boolean enabled() {
        return enabled;
    }

    public Predicate<String> visibleProducts() {
        if (!enabled) return id -> true;
        return visibleOwners()::containsKey;
    }

    public Map<String, Long> visibleOwners() {
        var device = deviceHierarchy();
        if (device.isEmpty()) return Map.of();
        return jdbc.query("""
            SELECT p.id, p.merchant_id FROM bb_product p JOIN bb_product_region_config c ON c.product_id = p.id
            """ + OWNED_SUPPLIER + """
            WHERE p.deleted_at IS NULL AND (EXISTS (SELECT 1
            """ + TRIP_SOURCE + ") OR EXISTS (" + PURCHASE_POINT + "))",
            Map.of("device", device, "day", LocalDate.now()), rs -> {
                Map<String, Long> visible = new java.util.HashMap<>();
                while (rs.next()) visible.put(rs.getString(1), rs.getLong(2));
                return Map.copyOf(visible);
            });
    }

    public boolean checkoutAllowed(String productId, long tripId, String destinationCode) {
        if (!enabled) return true;
        var device = deviceHierarchy();
        var destination = region.hierarchy(destinationCode);
        if (device.isEmpty() || destination.isEmpty()) return false;
        return Boolean.TRUE.equals(jdbc.queryForObject("""
            SELECT EXISTS (
                SELECT 1 FROM bb_product p
                JOIN bb_product_region_config c ON c.product_id = p.id
            """ + OWNED_SUPPLIER + """
                JOIN bb_trip t ON t.id = :trip
                WHERE p.id = :product AND p.deleted_at IS NULL AND
            """ + ACTIVE_TRIP + """
                AND EXISTS (SELECT 1 FROM bb_trip_destination_area d
                            WHERE d.trip_id = t.id AND d.area_code IN (:destination))
                AND (EXISTS (SELECT 1 FROM bb_product_shelf_trip binding
                             JOIN bb_trip_shelf_area shelf ON shelf.trip_id = binding.trip_id
                             WHERE binding.product_id = p.id AND binding.trip_id = t.id
                               AND shelf.area_code IN (:device))
                     OR EXISTS (
            """ + PURCHASE_POINT + """
                ))
                AND CASE WHEN c.shipping_override THEN EXISTS (
                    SELECT 1 FROM bb_product_shipping_area a
                    WHERE a.product_id = p.id AND a.area_code IN (:destination)
                ) ELSE EXISTS (
                    SELECT 1 FROM bb_supplier_shipping_area a
                    WHERE a.supplier_id = s.id AND a.area_code IN (:destination)
                ) END
            )
            """, Map.of("trip", tripId, "product", productId, "device", device,
                "destination", destination, "day", LocalDate.now()), Boolean.class));
    }

    private List<String> deviceHierarchy() {
        if (!(RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes)) return List.of();
        var request = attributes.getRequest();
        return region.currentHierarchy(request.getHeader(StorefrontRegion.HEADER),
            request.getHeader(StorefrontRegion.OBSERVED_AT_HEADER), Instant.now());
    }

    public record ProductConfig(String supplierId, List<String> shippingOverride, List<Long> tripIds,
                                List<String> purchasePointAreas) {}
    public record TripConfig(List<String> shelfAreas, List<String> destinationAreas) {}

    @Transactional(readOnly = true)
    public ProductConfig productConfig(String id) {
        requireOwned("SELECT merchant_id FROM bb_product WHERE id = :id AND deleted_at IS NULL", id);
        return readProduct(id);
    }

    @Transactional
    public ProductConfig saveProduct(String id, ProductConfig config) {
        requireOwned("SELECT merchant_id FROM bb_product WHERE id = :id AND deleted_at IS NULL FOR UPDATE", id);
        if (config == null) throw invalid();
        if (config.supplierId() != null) {
            requireOwned("SELECT merchant_id FROM bb_supplier WHERE id = :id FOR SHARE", config.supplierId());
        }
        var trips = checked(config.tripIds());
        for (long trip : trips) requireOwned("SELECT agent_id FROM bb_trip WHERE id = :id", trip);
        var overrideAreas = config.shippingOverride() == null ? List.<String>of() : checkedAreas(config.shippingOverride());
        var purchasePoints = checkedAreas(config.purchasePointAreas());
        var values = new org.springframework.jdbc.core.namedparam.MapSqlParameterSource()
            .addValue("id", id).addValue("supplier", config.supplierId()).addValue("override", config.shippingOverride() != null);
        jdbc.update("""
            INSERT INTO bb_product_region_config (product_id, supplier_id, shipping_override)
            VALUES (:id, :supplier, :override)
            ON CONFLICT (product_id) DO UPDATE SET supplier_id = excluded.supplier_id,
                shipping_override = excluded.shipping_override
            """, values);
        replace("bb_product_shipping_area", "product_id", "area_code", id, overrideAreas);
        replace("bb_product_purchase_point", "product_id", "area_code", id, purchasePoints);
        replace("bb_product_shelf_trip", "product_id", "trip_id", id, trips);
        return readProduct(id);
    }

    private ProductConfig readProduct(String id) {
        var rows = jdbc.query("""
            SELECT supplier_id, shipping_override FROM bb_product_region_config WHERE product_id = :id
            """, Map.of("id", id), (rs, n) -> new ProductConfig(rs.getString(1),
                rs.getBoolean(2) ? codes("bb_product_shipping_area", "product_id", id) : null,
                jdbc.queryForList("SELECT trip_id FROM bb_product_shelf_trip WHERE product_id = :id ORDER BY trip_id",
                    Map.of("id", id), Long.class), codes("bb_product_purchase_point", "product_id", id)));
        return rows.isEmpty() ? new ProductConfig(null, null, List.of(), List.of()) : rows.get(0);
    }

    @Transactional(readOnly = true)
    public List<String> supplierAreas(String id) {
        requireOwned("SELECT merchant_id FROM bb_supplier WHERE id = :id", id);
        return codes("bb_supplier_shipping_area", "supplier_id", id);
    }

    @Transactional
    public List<String> saveSupplier(String id, List<String> areas) {
        requireOwned("SELECT merchant_id FROM bb_supplier WHERE id = :id FOR UPDATE", id);
        replace("bb_supplier_shipping_area", "supplier_id", "area_code", id, checkedAreas(areas));
        return codes("bb_supplier_shipping_area", "supplier_id", id);
    }

    @Transactional(readOnly = true)
    public TripConfig tripConfig(long id) {
        requireOwned("SELECT agent_id FROM bb_trip WHERE id = :id", id);
        return readTrip(id);
    }

    @Transactional
    public TripConfig saveTrip(long id, TripConfig input) {
        requireOwned("SELECT agent_id FROM bb_trip WHERE id = :id FOR UPDATE", id);
        if (input == null) throw invalid();
        replace("bb_trip_shelf_area", "trip_id", "area_code", id, checkedAreas(input.shelfAreas()));
        replace("bb_trip_destination_area", "trip_id", "area_code", id, checkedAreas(input.destinationAreas()));
        return readTrip(id);
    }

    private TripConfig readTrip(long id) {
        return new TripConfig(codes("bb_trip_shelf_area", "trip_id", id),
            codes("bb_trip_destination_area", "trip_id", id));
    }

    private void requireOwned(String sql, Object id) {
        Long owner = MerchantScope.current();
        if (owner == null) throw new ApiException(ErrorCode.FORBIDDEN, "error.auth.forbidden");
        var rows = jdbc.queryForList(sql, Map.of("id", id), Long.class);
        if (rows.size() != 1 || !owner.equals(rows.get(0))) {
            throw new ApiException(ErrorCode.RESOURCE_NOT_FOUND, "error.not_found");
        }
    }

    private List<String> checkedAreas(List<String> values) {
        var list = checked(values);
        if (list.stream().anyMatch(code -> region.hierarchy(code).isEmpty())) throw invalid();
        return list;
    }

    private static <T> List<T> checked(List<T> values) {
        if (values == null || values.size() > 100 || values.stream().anyMatch(java.util.Objects::isNull)
            || values.size() != values.stream().distinct().count()) throw invalid();
        return values;
    }

    private List<String> codes(String table, String key, Object id) {
        return jdbc.queryForList("SELECT area_code FROM " + table + " WHERE " + key + " = :id ORDER BY area_code",
            Map.of("id", id), String.class);
    }

    private void replace(String table, String key, String member, Object id, List<?> values) {
        jdbc.update("DELETE FROM " + table + " WHERE " + key + " = :id", Map.of("id", id));
        if (values.isEmpty()) return;
        var batch = values.stream()
            .map(value -> new org.springframework.jdbc.core.namedparam.MapSqlParameterSource(Map.of("id", id, "value", value)))
            .toArray(org.springframework.jdbc.core.namedparam.SqlParameterSource[]::new);
        jdbc.batchUpdate("INSERT INTO " + table + " (" + key + ", " + member + ") VALUES (:id, :value)", batch);
    }

    private static ApiException invalid() {
        return new ApiException(ErrorCode.INVALID_REQUEST, "error.validation.failed");
    }
}

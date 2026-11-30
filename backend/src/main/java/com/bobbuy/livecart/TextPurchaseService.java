package com.bobbuy.livecart;

import com.bobbuy.model.OrderHeader;
import com.bobbuy.model.Product;
import com.bobbuy.model.Trip;
import com.bobbuy.repository.OrderHeaderRepository;
import com.bobbuy.repository.ProductRepository;
import com.bobbuy.repository.TripRepository;
import com.bobbuy.repository.UserRepository;
import com.bobbuy.security.BobbuyAuthenticatedUser;
import com.bobbuy.security.MerchantScope;
import com.bobbuy.service.LlmGateway;
import com.bobbuy.service.ProductSaleService;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class TextPurchaseService {
    public record AlreadyPresent(long lineId, Map<String, String> name, String requestedName, int quantity) {}
    public record TextResult(UUID batchId, LiveCartModels.Cart cart, boolean replayed, List<AlreadyPresent> alreadyPresent) {}
    public record TextRequest(UUID operationId, Long merchantId, Long customerId, Long orderId, Long expectedVersion, String text, boolean recognize) {}

    private final JdbcClient db;
    private final LiveCartService carts;
    private final ProductRepository products;
    private final UserRepository users;
    private final OrderHeaderRepository orders;
    private final TripRepository trips;
    private final ProductSaleService sales;
    private final LlmGateway llm;
    private final ObjectMapper json;
    private final LiveCartClock clock;

    public TextPurchaseService(JdbcClient db, LiveCartService carts, ProductRepository products, UserRepository users,
                               OrderHeaderRepository orders, TripRepository trips, ProductSaleService sales, LlmGateway llm,
                               ObjectMapper json, LiveCartClock clock) {
        this.db = db;
        this.carts = carts;
        this.products = products;
        this.users = users;
        this.orders = orders;
        this.trips = trips;
        this.sales = sales;
        this.llm = llm;
        this.json = json;
        this.clock = clock;
    }

    @Transactional
    public TextResult addCustomer(TextRequest request, Authentication authentication) {
        if (request == null || request.merchantId() == null) throw LiveCartException.invalid("CART_MERCHANT_INVALID");
        long customerId = customer(authentication);
        return add(customerId, request.merchantId(), request, customerId, "CUSTOMER", true, authentication, false);
    }

    @Transactional
    public TextResult addMerchantCart(long cartId, TextRequest request) {
        long merchantId = merchant();
        long customerId = db.sql("select customer_id from bb_live_cart where id=? and merchant_id=?").params(cartId, merchantId)
            .query(Long.class).optional().orElseThrow(LiveCartException::forbidden);
        return add(customerId, merchantId, request, merchantId, "AGENT", false, null, false);
    }

    @Transactional
    public TextResult addMerchantTarget(TextRequest request) {
        long merchantId = merchant();
        if (request == null || (request.customerId() == null) == (request.orderId() == null)) {
            throw LiveCartException.invalid("CART_TARGET_REQUIRED");
        }
        long customerId = request.customerId() != null ? request.customerId() : customerFromOrder(request.orderId(), merchantId);
        users.findById(customerId).orElseThrow(() -> LiveCartException.invalid("CART_CUSTOMER_NOT_FOUND"));
        return add(customerId, merchantId, request, merchantId, "AGENT", false, null, request.orderId() != null);
    }

    @Transactional
    public LiveCartModels.Cart link(long cartId, long lineId, String productId, long expectedVersion, Authentication authentication, boolean customer) {
        long actor = customer ? customer(authentication) : merchant();
        return resolve(cartId, lineId, productId, expectedVersion, actor, customer ? "CUSTOMER" : "AGENT", customer, authentication, "LINK");
    }

    @Transactional
    public LiveCartModels.Cart unlink(long cartId, long lineId, long expectedVersion, Authentication authentication, boolean customer) {
        long actor = customer ? customer(authentication) : merchant();
        return resolve(cartId, lineId, null, expectedVersion, actor, customer ? "CUSTOMER" : "AGENT", customer, authentication, "UNLINK");
    }

    @Transactional
    public LiveCartModels.Cart dismiss(long cartId, long lineId, long expectedVersion, Authentication authentication, boolean customer) {
        long actor = customer ? customer(authentication) : merchant();
        return resolve(cartId, lineId, null, expectedVersion, actor, customer ? "CUSTOMER" : "AGENT", customer, authentication, "NONE");
    }

    @Transactional
    public LiveCartModels.Cart temporary(long cartId, long lineId, long expectedVersion, Authentication authentication, boolean customer) {
        long actor = customer ? customer(authentication) : merchant();
        return resolve(cartId, lineId, null, expectedVersion, actor, customer ? "CUSTOMER" : "AGENT", customer, authentication, "TEMPORARY");
    }

    @Transactional
    public LiveCartModels.Cart undo(UUID batchId, long expectedVersion, Authentication authentication) {
        long customerId = customer(authentication);
        long cartId = db.sql("select cart_id from bb_live_cart_request_batch where id=? and customer_id=?").params(batchId.toString(), customerId)
            .query(Long.class).optional().orElseThrow(LiveCartException::forbidden);
        lock(cartId);
        Boolean undone = db.sql("select undone_at is not null from bb_live_cart_request_batch where id=? for update").param(batchId.toString())
            .query(Boolean.class).optional().orElseThrow(LiveCartException::forbidden);
        version(cartId, expectedVersion);
        if (undone) return carts.customerCart(cartId, authentication);
        int changed = db.sql("select count(*) from bb_live_cart_line where request_batch_id=? and (settlement_id is not null or version<>0)")
            .param(batchId.toString()).query(Integer.class).single();
        if (changed > 0) throw LiveCartException.conflict("CART_BATCH_CHANGED");
        db.sql("delete from bb_live_cart_line where request_batch_id=?").param(batchId.toString()).update();
        db.sql("update bb_live_cart_request_batch set undone_at=? where id=?").params(timestamp(clock.now()), batchId.toString()).update();
        event(cartId, null, customerId, "CUSTOMER", "TEXT_BATCH_UNDONE", null, null, null);
        bump(cartId);
        return carts.customerCart(cartId, authentication);
    }

    private TextResult add(long customerId, long merchantId, TextRequest request, long actor, String role,
                           boolean customerView, Authentication authentication, boolean orderAppend) {
        if (request == null || request.operationId() == null) throw LiveCartException.invalid("CART_OPERATION_ID_REQUIRED");
        String hash = hash(customerId, merchantId, request.recognize(), request.text());
        var replay = replay(customerId, merchantId, request.operationId());
        if (replay != null) {
            if (!hash.equals(replay[1])) throw LiveCartException.conflict("CART_IDEMPOTENCY_MISMATCH");
            return new TextResult(UUID.fromString(replay[0]), view(Long.parseLong(replay[2]), customerView, authentication), true, List.of());
        }
        List<TextRequestParser.Item> items = TextRequestParser.parse(request.text(), request.recognize(), llm, json);
        long cartId = ensureCart(customerId, merchantId);
        lock(cartId);
        replay = replay(customerId, merchantId, request.operationId());
        if (replay != null) {
            if (!hash.equals(replay[1])) throw LiveCartException.conflict("CART_IDEMPOTENCY_MISMATCH");
            return new TextResult(UUID.fromString(replay[0]), view(cartId, customerView, authentication), true, List.of());
        }
        // The order form does not display a cart revision. An append takes the current state under this lock.
        if (!orderAppend || request.expectedVersion() != null) {
            version(cartId, request.expectedVersion() == null ? 0 : request.expectedVersion());
        }
        List<CatalogMatcher.ProductView> catalog = catalog(merchantId);
        Map<String, Existing> existing = existing(cartId, catalog);
        int openCount = db.sql("select count(*) from bb_live_cart_line where cart_id=? and settlement_id is null").param(cartId).query(Integer.class).single();
        UUID batchId = UUID.randomUUID();
        db.sql("insert into bb_live_cart_request_batch(id,cart_id,customer_id,merchant_id,operation_id,input_hash,created_at) values(?,?,?,?,?,?,?)")
            .params(batchId.toString(), cartId, customerId, merchantId, request.operationId().toString(), hash, timestamp(clock.now())).update();
        List<AlreadyPresent> already = new ArrayList<>();
        int added = 0;
        for (TextRequestParser.Item item : items) {
            CatalogMatcher.Decision decision = CatalogMatcher.match(item.name(), item.hints(), catalog);
            Existing duplicate = duplicate(existing, decision, item.name());
            if (duplicate != null) {
                already.add(new AlreadyPresent(duplicate.lineId, duplicate.name, item.name(), duplicate.quantity));
                continue;
            }
            if (openCount + added >= 50) throw LiveCartException.invalid("CART_LINE_LIMIT");
            Long lineId = insertItem(cartId, batchId, request.text(), item, decision);
            added++;
            existing.put(decision.productId() == null ? "name:" + CatalogMatcher.normalize(item.name()) : "product:" + decision.productId(),
                new Existing(lineId, names(decision.productId(), catalog, item.name()), item.name(), item.quantity()));
            event(cartId, lineId, actor, role, "TEXT_REQUEST_ADDED", null, item.quantity(), null);
        }
        if (added > 0) bump(cartId);
        return new TextResult(batchId, view(cartId, customerView, authentication), false, already);
    }

    private Long insertItem(long cartId, UUID batchId, String submission, TextRequestParser.Item item, CatalogMatcher.Decision decision) {
        Product product = decision.productId() == null ? null : products.findById(decision.productId()).orElse(null);
        var quote = product == null ? java.util.Optional.<ProductSaleService.Quote>empty() : sales.quote(product);
        Instant now = clock.now();
        db.sql("""
            insert into bb_live_cart_line(cart_id,product_id,quantity,unit_price,currency,price_source,visible_to_customer,added_by,open_key,
              request_batch_id,original_request,original_submission,requested_name,requested_unit,request_constraints,quantity_confirmed,added_at,updated_at)
            values(?,?,?,?,?,?,true,'TEXT_CUSTOMER',0,?,?,?,?,?,?,?,?,?)
            """).params(cartId, decision.productId(), item.quantity(), quote.map(ProductSaleService.Quote::amount).orElse(null),
            quote.map(ProductSaleService.Quote::currency).orElse("JPY"), decision.productId() == null ? "UNMATCHED" : "REFERENCE",
            batchId.toString(), item.fragment(), submission, item.name(), item.unit(), item.constraints(), item.quantityConfirmed(), timestamp(now), timestamp(now)).update();
        long lineId = db.sql("select id from bb_live_cart_line where cart_id=? and request_batch_id=? order by id desc limit 1")
            .params(cartId, batchId.toString()).query(Long.class).single();
        if (decision.kind() == CatalogMatcher.Kind.CANDIDATES) {
            int position = 0;
            for (CatalogMatcher.Candidate candidate : decision.candidates()) {
                db.sql("insert into bb_live_cart_line_candidate(line_id,product_id,score,position) values(?,?,?,?)")
                    .params(lineId, candidate.productId(), candidate.score(), position++).update();
            }
        }
        return lineId;
    }

    private LiveCartModels.Cart resolve(long cartId, long lineId, String productId, long expectedVersion, long actor, String role,
                                        boolean customer, Authentication authentication, String action) {
        lock(cartId);
        if (customer) {
            boolean owned = db.sql("select count(*) from bb_live_cart where id=? and customer_id=?").params(cartId, actor).query(Integer.class).single() > 0;
            if (!owned) throw LiveCartException.forbidden();
        } else if (db.sql("select count(*) from bb_live_cart where id=? and merchant_id=?").params(cartId, actor).query(Integer.class).single() == 0) {
            throw LiveCartException.forbidden();
        }
        version(cartId, expectedVersion);
        var row = db.sql("select product_id, original_request, settlement_id, quantity, unit_price from bb_live_cart_line where id=? and cart_id=? for update")
            .params(lineId, cartId).query((result, index) -> new Object[]{result.getString(1), result.getString(2), result.getObject(3), result.getInt(4), result.getBigDecimal(5)})
            .optional().orElseThrow(LiveCartException::forbidden);
        if (row[1] == null) throw LiveCartException.conflict("CART_LINE_SETTLED");
        if (row[2] != null) throw LiveCartException.conflict("CART_LINE_SETTLED");
        long merchantId = db.sql("select merchant_id from bb_live_cart where id=?").param(cartId).query(Long.class).single();
        if ("LINK".equals(action)) {
            Product product = products.findById(productId).filter(item -> item.publiclyCartEnabled() && Objects.equals(merchantId, item.getMerchantId()))
                .orElseThrow(() -> LiveCartException.invalid("CART_PRODUCT_UNAVAILABLE"));
            var quote = sales.quote(product);
            db.sql("update bb_live_cart_line set product_id=?, unit_price=?, currency=?, price_source='REFERENCE', resolution=null, version=version+1, updated_at=? where id=?")
                .params(productId, quote.map(ProductSaleService.Quote::amount).orElse(null), quote.map(ProductSaleService.Quote::currency).orElse("JPY"), timestamp(clock.now()), lineId).update();
            db.sql("delete from bb_live_cart_line_candidate where line_id=?").param(lineId).update();
        } else if ("TEMPORARY".equals(action)) {
            db.sql("update bb_live_cart_line set product_id=null, unit_price=null, price_source='UNMATCHED', resolution='TEMPORARY', version=version+1, updated_at=? where id=?")
                .params(timestamp(clock.now()), lineId).update();
            db.sql("delete from bb_live_cart_line_candidate where line_id=?").param(lineId).update();
        } else if ("NONE".equals(action)) {
            db.sql("update bb_live_cart_line set product_id=null, unit_price=null, price_source='UNMATCHED', resolution='NONE', version=version+1, updated_at=? where id=?")
                .params(timestamp(clock.now()), lineId).update();
            db.sql("delete from bb_live_cart_line_candidate where line_id=?").param(lineId).update();
        } else {
            db.sql("update bb_live_cart_line set product_id=null, unit_price=null, price_source='UNMATCHED', resolution=null, version=version+1, updated_at=? where id=?")
                .params(timestamp(clock.now()), lineId).update();
            db.sql("delete from bb_live_cart_line_candidate where line_id=?").param(lineId).update();
        }
        event(cartId, lineId, actor, role, "REQUEST_" + action, (Integer) row[3], (Integer) row[3], (java.math.BigDecimal) row[4]);
        bump(cartId);
        return view(cartId, customer, authentication);
    }

    private long customerFromOrder(long orderId, long merchantId) {
        OrderHeader order = orders.findById(orderId).orElseThrow(() -> LiveCartException.invalid("CART_ORDER_NOT_FOUND"));
        Trip trip = order.getTripId() == null ? null : trips.findById(order.getTripId()).orElse(null);
        if (trip == null || !Objects.equals(trip.getAgentId(), merchantId) || order.getCustomerId() == null) {
            throw LiveCartException.invalid("CART_ORDER_NOT_FOUND");
        }
        return order.getCustomerId();
    }

    private List<CatalogMatcher.ProductView> catalog(long merchantId) {
        List<String> ids = db.sql("select id from bb_product where merchant_id=? and deleted_at is null and cart_enabled=true and visibility_status='PUBLIC'")
            .param(merchantId).query(String.class).list();
        List<CatalogMatcher.ProductView> views = new ArrayList<>();
        for (Product product : products.findAllById(ids)) {
            if (!product.publiclyCartEnabled()) continue;
            views.add(new CatalogMatcher.ProductView(product.getId(), product.getItemNumber(),
                product.getName() == null ? Map.of() : product.getName(),
                product.getCatalogData() == null || product.getCatalogData().specification() == null ? Map.of() : product.getCatalogData().specification()));
        }
        return views;
    }

    private Map<String, Existing> existing(long cartId, List<CatalogMatcher.ProductView> catalog) {
        Map<String, Existing> found = new LinkedHashMap<>();
        db.sql("select id, product_id, requested_name, quantity from bb_live_cart_line where cart_id=? and settlement_id is null and visible_to_customer")
            .param(cartId).query((row, index) -> {
                long lineId = row.getLong(1);
                String productId = row.getString(2);
                String requested = row.getString(3);
                int quantity = row.getInt(4);
                Map<String, String> name = names(productId, catalog, requested);
                if (productId != null) found.put("product:" + productId, new Existing(lineId, name, requested, quantity));
                if (requested != null) found.put("name:" + CatalogMatcher.normalize(requested), new Existing(lineId, name, requested, quantity));
                name.values().forEach(value -> found.putIfAbsent("name:" + CatalogMatcher.normalize(value), new Existing(lineId, name, requested == null ? value : requested, quantity)));
                return lineId;
            }).list();
        return found;
    }

    private static Existing duplicate(Map<String, Existing> existing, CatalogMatcher.Decision decision, String requestedName) {
        if (decision.productId() != null && existing.containsKey("product:" + decision.productId())) return existing.get("product:" + decision.productId());
        return existing.get("name:" + CatalogMatcher.normalize(requestedName));
    }

    private static Map<String, String> names(String productId, List<CatalogMatcher.ProductView> catalog, String requested) {
        if (productId != null) {
            for (CatalogMatcher.ProductView product : catalog) {
                if (product.id().equals(productId) && product.name() != null && !product.name().isEmpty()) return product.name();
            }
        }
        return requested == null ? Map.of() : Map.of("zh-CN", requested);
    }

    private long ensureCart(long customerId, long merchantId) {
        users.findById(merchantId).filter(user -> user.getRoles().stream().anyMatch(role -> role.name().equals("AGENT")))
            .orElseThrow(() -> LiveCartException.invalid("CART_MERCHANT_INVALID"));
        Long existing = db.sql("select id from bb_live_cart where customer_id=? and merchant_id=?").params(customerId, merchantId).query(Long.class).optional().orElse(null);
        if (existing != null) return existing;
        Instant now = clock.now();
        try {
            db.sql("insert into bb_live_cart(customer_id,merchant_id,created_at,updated_at,last_activity_at) values(?,?,?,?,?)")
                .params(customerId, merchantId, timestamp(now), timestamp(now), timestamp(now)).update();
        } catch (DataIntegrityViolationException conflict) {
            return db.sql("select id from bb_live_cart where customer_id=? and merchant_id=?").params(customerId, merchantId).query(Long.class).single();
        }
        return db.sql("select id from bb_live_cart where customer_id=? and merchant_id=?").params(customerId, merchantId).query(Long.class).single();
    }

    private String[] replay(long customerId, long merchantId, UUID operationId) {
        return db.sql("select id, input_hash, cart_id from bb_live_cart_request_batch where customer_id=? and merchant_id=? and operation_id=?")
            .params(customerId, merchantId, operationId.toString())
            .query((row, index) -> new String[]{row.getString(1), row.getString(2), Long.toString(row.getLong(3))}).optional().orElse(null);
    }

    private void lock(long cartId) {
        db.sql("select id from bb_live_cart where id=? for update").param(cartId).query(Long.class).optional().orElseThrow(LiveCartException::forbidden);
    }

    private void version(long cartId, long expected) {
        long actual = db.sql("select version from bb_live_cart where id=?").param(cartId).query(Long.class).single();
        if (actual != expected) throw LiveCartException.conflict("CART_VERSION_CONFLICT");
    }

    private void bump(long cartId) {
        Instant now = clock.now();
        db.sql("update bb_live_cart set version=version+1, updated_at=?, last_activity_at=? where id=?").params(timestamp(now), timestamp(now), cartId).update();
    }

    private void event(long cartId, Long lineId, long actor, String role, String action, Integer beforeQuantity, Integer afterQuantity, java.math.BigDecimal beforePrice) {
        db.sql("insert into bb_live_cart_event(cart_id,line_id,actor_id,actor_role,action,before_quantity,after_quantity,before_unit_price,created_at) values(?,?,?,?,?,?,?,?,?)")
            .params(cartId, lineId, actor, role, action, beforeQuantity, afterQuantity, beforePrice, timestamp(clock.now())).update();
    }

    private LiveCartModels.Cart view(long cartId, boolean customer, Authentication authentication) {
        return customer ? carts.customerCart(cartId, authentication) : carts.merchantCart(cartId);
    }

    private static long customer(Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated()) throw new LiveCartException(401, "CART_UNAUTHENTICATED");
        if (!(authentication.getPrincipal() instanceof BobbuyAuthenticatedUser principal) || principal.id() == null
            || authentication.getAuthorities().stream().noneMatch(authority -> authority.getAuthority().equals("ROLE_CUSTOMER"))) {
            throw LiveCartException.forbidden();
        }
        return principal.id();
    }

    private static long merchant() {
        Long id = MerchantScope.current();
        if (id == null) throw LiveCartException.forbidden();
        return id;
    }

    private static String hash(long customerId, long merchantId, boolean recognize, String text) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest((customerId + "\0" + merchantId + "\0" + recognize + "\0" + text).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static Timestamp timestamp(Instant instant) {
        return Timestamp.from(instant);
    }

    private record Existing(long lineId, Map<String, String> name, String requestedName, int quantity) {}
}

package com.bobbuy.livecart;

import com.bobbuy.model.MediaGalleryItem;
import com.bobbuy.model.Product;
import com.bobbuy.repository.ProductRepository;
import com.bobbuy.repository.TripRepository;
import com.bobbuy.repository.UserRepository;
import com.bobbuy.security.BobbuyAuthenticatedUser;
import com.bobbuy.security.MerchantScope;
import com.bobbuy.service.ProductSaleService;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Currency;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class LiveCartService {
    private final JdbcClient db;
    private final UserRepository users;
    private final ProductRepository products;
    private final ProductSaleService sales;
    private final LiveCartClock clock;
    private final TripRepository trips;
    private final LiveCartLineDetails details;

    public LiveCartService(JdbcClient db, UserRepository users, ProductRepository products, ProductSaleService sales,
                           LiveCartClock clock, TripRepository trips, List<LiveCartLineDetails> details) {
        this.db = db;
        this.users = users;
        this.products = products;
        this.sales = sales;
        this.clock = clock;
        this.trips = trips;
        this.details = details.stream().filter(LiveCartLineDetails::extension).findFirst()
            .orElseGet(() -> details.stream().findFirst().orElseThrow());
    }

    public List<LiveCartModels.Cart> customerCarts(Authentication authentication) {
        long customerId = customer(authentication);
        return db.sql("select id from bb_live_cart where customer_id=? order by last_activity_at desc")
            .param(customerId).query(Long.class).list().stream().map(id -> view(id, true)).toList();
    }

    public LiveCartModels.Cart customerCart(long cartId, Authentication authentication) {
        long customerId = customer(authentication);
        scope(cartId, customerId, true);
        return view(cartId, true);
    }

    public LiveCartModels.CartList merchantCarts(String status, long since, Instant activeFrom, Instant activeTo) {
        long owner = merchant();
        String normalized = status == null ? "OPEN" : status.trim().toUpperCase();
        if (!normalized.equals("OPEN") && !normalized.equals("SETTLED") && !normalized.equals("ALL")) {
            throw LiveCartException.invalid("CART_STATUS_INVALID");
        }
        List<Long> ids = db.sql("""
            select c.id from bb_live_cart c
            where c.merchant_id=? and c.version>?
                and (cast(? as timestamp with time zone) is null or c.last_activity_at>=?)
                and (cast(? as timestamp with time zone) is null or c.last_activity_at<?)
              and (?='ALL'
                or (?='OPEN' and exists(select 1 from bb_live_cart_line l where l.cart_id=c.id and l.settlement_id is null))
                or (?='SETTLED' and not exists(select 1 from bb_live_cart_line l where l.cart_id=c.id and l.settlement_id is null)))
            order by c.last_activity_at desc
            """).params(owner, since, timestamp(activeFrom), timestamp(activeFrom), timestamp(activeTo), timestamp(activeTo), normalized, normalized, normalized)
            .query(Long.class).list();
        long max = db.sql("select coalesce(max(version),0) from bb_live_cart where merchant_id=?").param(owner).query(Long.class).single();
        return new LiveCartModels.CartList(ids.stream().map(id -> view(id, false)).toList(), max);
    }

    public LiveCartModels.Cart merchantCart(long cartId) {
        scope(cartId, merchant(), false);
        return view(cartId, false);
    }

    @Transactional
    public LiveCartModels.Cart addCustomer(LiveCartModels.AddLine input, Authentication authentication) {
        long customerId = customer(authentication);
        int quantity = quantity(input == null ? null : input.quantity(), true);
        Product product = cartProduct(input == null ? null : input.productId());
        long cartId = ensureCart(customerId, Objects.requireNonNull(product.getMerchantId()));
        lock(cartId);
        if (input.expectedVersion() != null) version(cartId, input.expectedVersion());
        LiveCartModels.Line existing = visibleOpen(cartId, product.getId()).stream().findFirst().orElse(null);
        Quoted quote = reference(product);
        requireCustomerCurrency(cartId, quote.currency());
        if (existing != null) {
            int next = existing.quantity + quantity;
            if (next > 99) throw LiveCartException.invalid("CART_QUANTITY_INVALID");
            db.sql("update bb_live_cart_line set quantity=?, version=version+1, updated_at=? where id=?")
                .params(next, timestamp(clock.now()), existing.id).update();
            event(cartId, existing.id, customerId, "CUSTOMER", "QUANTITY_CHANGED", existing.quantity, next, existing.unitPrice, existing.unitPrice, null);
        } else {
            requireRoom(cartId, 1);
            long lineId = insertLine(cartId, product.getId(), quantity, quote.price(), quote.currency(), "REFERENCE", true, "CUSTOMER");
            event(cartId, lineId, customerId, "CUSTOMER", "ADDED", null, quantity, null, quote.price(), null);
        }
        bump(cartId);
        return view(cartId, true);
    }

    @Transactional
    public LiveCartModels.Cart importCustomerDraft(LiveCartModels.ImportDraft input, Authentication authentication) {
        long customerId = customer(authentication);
        if (input == null || input.items() == null || input.items().isEmpty() || input.items().size() > 50) {
            throw LiveCartException.invalid("CART_LINE_LIMIT");
        }
        if (input.sourceTripId() == null || input.targetTripId() == null
                || trips.findById(input.sourceTripId()).filter(trip -> Objects.equals(trip.getAgentId(), input.merchantId())).isEmpty()
                || trips.findById(input.targetTripId()).filter(trip -> Objects.equals(trip.getAgentId(), input.merchantId())
                    && trip.bookableOn(LocalDate.now())).isEmpty()) {
            throw LiveCartException.invalid("CART_DRAFT_TRIP_INVALID");
        }
        long cartId = ensureCart(customerId, input.merchantId());
        lock(cartId);
        version(cartId, input.expectedVersion());
        boolean changed = false;
        for (var entry : new java.util.TreeMap<>(input.items()).entrySet()) {
            var product = cartProduct(entry.getKey());
            if (!Objects.equals(product.getMerchantId(), input.merchantId())) throw LiveCartException.forbidden();
            int imported = quantity(entry.getValue(), false);
            var quote = reference(product);
            requireCustomerCurrency(cartId, quote.currency());
            var lines = visibleOpen(cartId, product.getId());
            int difference = imported - lines.stream().mapToInt(line -> line.quantity).sum();
            if (difference <= 0) continue;
            if (lines.isEmpty()) {
                requireRoom(cartId, 1);
                long lineId = insertLine(cartId, product.getId(), imported, quote.price(), quote.currency(), "REFERENCE", true, "CUSTOMER");
                event(cartId, lineId, customerId, "CUSTOMER", "ADDED", null, imported, null, quote.price(), null);
            } else {
                var line = lines.get(0);
                int next = line.quantity + difference;
                db.sql("update bb_live_cart_line set quantity=?, version=version+1, updated_at=? where id=?")
                    .params(next, timestamp(clock.now()), line.id).update();
                event(cartId, line.id, customerId, "CUSTOMER", "QUANTITY_CHANGED", line.quantity, next, line.unitPrice, line.unitPrice, null);
            }
            changed = true;
        }
        if (changed) bump(cartId);
        return view(cartId, true);
    }

    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void consumeStorefrontOrder(long cartId, long expectedVersion, long customerId, long merchantId,
                                       Map<String, Integer> requested) {
        boolean owned = db.sql("select count(*) from bb_live_cart where id=? and customer_id=? and merchant_id=?")
            .params(cartId, customerId, merchantId).query(Integer.class).single() > 0;
        if (!owned) throw LiveCartException.forbidden();
        lock(cartId);
        version(cartId, expectedVersion);
        var open = db.sql("""
            select * from bb_live_cart_line where cart_id=? and settlement_id is null
                and visible_to_customer and added_by<>'TEXT_CUSTOMER'
            """).param(cartId).query(this::map).list();
        // Match the customer cart view: hidden regional lines stay in the cart and are not part of checkout.
        java.util.function.Predicate<String> visible = regions != null ? regions.visibleProducts() : id -> true;
        var lines = open.stream().filter(line -> line.productId == null || visible.test(line.productId)).toList();
        Map<String, Integer> stored = new LinkedHashMap<>();
        for (var line : lines) stored.merge(line.productId, line.quantity, Integer::sum);
        if (!stored.equals(requested)) throw LiveCartException.conflict("CART_VERSION_CONFLICT");
        for (var line : lines) {
            event(cartId, line.id, customerId, "CUSTOMER", "STOREFRONT_CHECKOUT", line.quantity, null, line.unitPrice, null, null);
            db.sql("delete from bb_live_cart_line where id=?").param(line.id).update();
        }
        bump(cartId);
    }

    @Transactional
    public LiveCartModels.Cart customerChangeByLine(long lineId, LiveCartModels.ChangeLine input, Authentication authentication, boolean delete) {
        long customerId = customer(authentication);
        long cartId = db.sql("select c.id from bb_live_cart c join bb_live_cart_line l on l.cart_id=c.id where l.id=? and c.customer_id=?")
            .params(lineId, customerId).query(Long.class).optional().orElseThrow(LiveCartException::forbidden);
        return customerChange(cartId, lineId, input, authentication, delete);
    }

    @Transactional
    public LiveCartModels.Cart customerChange(long cartId, long lineId, LiveCartModels.ChangeLine input, Authentication authentication, boolean delete) {
        long customerId = customer(authentication);
        lock(cartId);
        scope(cartId, customerId, true);
        version(cartId, input.expectedVersion());
        LiveCartModels.Line old = lockedLine(cartId, lineId);
        if (!old.visibleToCustomer) throw LiveCartException.forbidden();
        if (old.settlementId != null) throw LiveCartException.conflict("CART_LINE_SETTLED");
        if (delete) {
            event(cartId, lineId, customerId, "CUSTOMER", "DELETED", old.quantity, null, old.unitPrice, null, null);
            db.sql("delete from bb_live_cart_line where id=?").param(lineId).update();
        } else {
            int quantity = quantity(input.quantity(), false);
            if (quantity > old.quantity && old.productId != null && !"TEXT_CUSTOMER".equals(old.addedBy)) {
                if (regions!=null && !regions.visibleProducts().test(old.productId)) throw LiveCartException.invalid("CART_PRODUCT_UNAVAILABLE");
                requireCustomerCurrency(cartId, old.currency);
            }
            db.sql("update bb_live_cart_line set quantity=?, version=version+1, updated_at=? where id=?")
                .params(quantity, timestamp(clock.now()), lineId).update();
            event(cartId, lineId, customerId, "CUSTOMER", "QUANTITY_CHANGED", old.quantity, quantity, old.unitPrice, old.unitPrice, null);
        }
        bump(cartId);
        return view(cartId, true);
    }

    @Transactional
    public LiveCartModels.Cart merchantAdd(long cartId, LiveCartModels.AddLine input) {
        long actor = merchant();
        lock(cartId);
        scope(cartId, actor, false);
        int quantity = quantity(input == null ? null : input.quantity(), true);
        Product product = products.findById(input == null ? null : input.productId())
            .filter(item -> Objects.equals(actor, item.getMerchantId()) && !item.isDeleted())
            .orElseThrow(() -> LiveCartException.invalid("CART_PRODUCT_UNAVAILABLE"));
        boolean visible = input.hiddenFromCustomer() == null || !input.hiddenFromCustomer();
        if (visible) {
            LiveCartModels.Line existing = visibleOpen(cartId, product.getId()).stream().findFirst().orElse(null);
            if (existing != null) {
                int next = existing.quantity + quantity;
                if (next > 99) throw LiveCartException.invalid("CART_QUANTITY_INVALID");
                BigDecimal price = input.unitPrice() == null ? existing.unitPrice : input.unitPrice();
                validatePrice(price, existing.currency);
                String source = input.unitPrice() == null ? existing.priceSource : "AGENT";
                db.sql("update bb_live_cart_line set quantity=?, unit_price=?, price_source=?, version=version+1, updated_at=? where id=?")
                    .params(next, price, source, timestamp(clock.now()), existing.id).update();
                event(cartId, existing.id, actor, "AGENT", input.unitPrice() == null ? "QUANTITY_CHANGED" : "PRICE_CHANGED", existing.quantity, next, existing.unitPrice, price, null);
                bump(cartId);
                return view(cartId, false);
            }
        }
        requireRoom(cartId, 1);
        Quoted quote = input.unitPrice() == null ? reference(product) : new Quoted(input.unitPrice(), "JPY");
        validatePrice(quote.price(), quote.currency());
        long lineId = insertLine(cartId, product.getId(), quantity, quote.price(), quote.currency(), input.unitPrice() == null ? "REFERENCE" : "AGENT", visible, "AGENT");
        event(cartId, lineId, actor, "AGENT", "AGENT_ADDED", null, quantity, null, quote.price(), null);
        if (!visible) event(cartId, lineId, actor, "AGENT", "HIDDEN", quantity, quantity, quote.price(), quote.price(), null);
        bump(cartId);
        return view(cartId, false);
    }

    @Transactional
    public LiveCartModels.Cart merchantChange(long cartId, long lineId, LiveCartModels.ChangeLine input, boolean delete) {
        long actor = merchant();
        lock(cartId);
        scope(cartId, actor, false);
        version(cartId, input.expectedVersion());
        LiveCartModels.Line old = lockedLine(cartId, lineId);
        if (delete) {
            event(cartId, lineId, actor, "AGENT", "AGENT_DELETED", old.quantity, null, old.unitPrice, null, null);
            db.sql("delete from bb_live_cart_line where id=?").param(lineId).update();
        } else {
            int quantity = input.quantity() == null ? old.quantity : quantity(input.quantity(), false);
            BigDecimal price = input.unitPrice() == null ? old.unitPrice : input.unitPrice();
            validatePrice(price, old.currency);
            boolean visible = input.hiddenFromCustomer() == null ? old.visibleToCustomer : !input.hiddenFromCustomer();
            if (old.settlementId != null && !visible) throw LiveCartException.conflict("CART_SETTLED_CANNOT_HIDE");
            String source = input.unitPrice() == null ? old.priceSource : "AGENT";
            Integer readyQuantity = old.ready && quantity != old.quantity ? quantity : null;
            if (readyQuantity == null) {
                db.sql("update bb_live_cart_line set quantity=?, unit_price=?, price_source=?, visible_to_customer=?, version=version+1, updated_at=? where id=?")
                    .params(quantity, price, source, visible, timestamp(clock.now()), lineId).update();
            } else {
                db.sql("update bb_live_cart_line set quantity=?, unit_price=?, price_source=?, visible_to_customer=?, ready_quantity=?, version=version+1, updated_at=? where id=?")
                    .params(quantity, price, source, visible, readyQuantity, timestamp(clock.now()), lineId).update();
            }
            String action = !Objects.equals(old.unitPrice, price) ? "PRICE_CHANGED"
                : old.visibleToCustomer != visible ? (visible ? "UNHIDDEN" : "HIDDEN") : "QUANTITY_CHANGED";
            event(cartId, lineId, actor, "AGENT", action, old.quantity, quantity, old.unitPrice, price, null);
        }
        bump(cartId);
        return view(cartId, false);
    }

    @Transactional
    public LiveCartModels.Cart ready(long cartId, long lineId, boolean ready) {
        long actor = merchant();
        lock(cartId);
        scope(cartId, actor, false);
        LiveCartModels.Line old = lockedLine(cartId, lineId);
        if (old.ready == ready) return view(cartId, false);
        if (ready && old.productId == null) throw LiveCartException.conflict("CART_REQUEST_UNLINKED");
        if (ready) {
            db.sql("update bb_live_cart_line set ready_by=?, ready_at=?, ready_quantity=?, version=version+1, updated_at=? where id=?")
                .params(actor, timestamp(clock.now()), old.quantity, timestamp(clock.now()), lineId).update();
        } else {
            db.sql("update bb_live_cart_line set ready_by=null, ready_at=null, ready_quantity=null, version=version+1, updated_at=? where id=?")
                .params(timestamp(clock.now()), lineId).update();
        }
        event(cartId, lineId, actor, "AGENT", ready ? "READY" : "UNREADY", old.quantity, old.quantity, old.unitPrice, old.unitPrice, null);
        bump(cartId);
        return view(cartId, false);
    }

    public LiveCartModels.Preview preview(long cartId, List<Long> lineIds) {
        scope(cartId, merchant(), false);
        List<LiveCartModels.Line> open = lines(cartId, false).stream().filter(line -> line.settlementId == null).toList();
        var selected = choose(open, lineIds);
        var selectedIds = new HashSet<>(lineIds);
        return new LiveCartModels.Preview(total(selected), total(open.stream().filter(line -> !selectedIds.contains(line.id)).toList()));
    }

    @Transactional
    public LiveCartModels.Cart settle(long cartId, LiveCartModels.SelectLines input) {
        long actor = merchant();
        lock(cartId);
        scope(cartId, actor, false);
        List<LiveCartModels.Line> chosen = lockedSelection(cartId, input.lineIds());
        if (chosen.stream().allMatch(line -> line.settlementId != null)
            && chosen.stream().map(line -> line.settlementId).distinct().count() == 1
            && !reopened(chosen.get(0).settlementId)) {
            return view(cartId, false);
        }
        version(cartId, input.expectedVersion());
        if (chosen.stream().anyMatch(line -> line.settlementId != null)) throw LiveCartException.invalid("CART_SETTLEMENT_LINES_INVALID");
        if (chosen.stream().anyMatch(line -> line.productId == null)) throw LiveCartException.conflict("CART_REQUEST_UNLINKED");
        LiveCartModels.Total totals = total(chosen);
        db.sql("""
            insert into bb_live_cart_settlement(cart_id,settled_by,settled_at,line_count,item_count,amount,unpriced_item_count,currency)
            values(?,?,?,?,?,?,?,?)
            """).params(cartId, actor, timestamp(clock.now()), totals.lineCount(), totals.itemCount(), totals.amount(), totals.unpricedItemCount(), totals.currency())
            .update();
        long settlementId = db.sql("select id from bb_live_cart_settlement where cart_id=? order by id desc limit 1")
            .param(cartId).query(Long.class).single();
        for (LiveCartModels.Line line : chosen) {
            if (!line.visibleToCustomer) {
                db.sql("update bb_live_cart_line set visible_to_customer=true where id=?").param(line.id).update();
                event(cartId, line.id, actor, "AGENT", "AUTO_UNHIDDEN", line.quantity, line.quantity, line.unitPrice, line.unitPrice, null);
            }
            db.sql("update bb_live_cart_line set settlement_id=?, version=version+1, updated_at=? where id=?")
                .params(settlementId, timestamp(clock.now()), line.id).update();
        }
        event(cartId, null, actor, "AGENT", "SETTLED", null, totals.itemCount(), null, totals.amount(), "settlement=" + settlementId);
        bump(cartId);
        return view(cartId, false);
    }

    @Transactional
    public LiveCartModels.Cart reopen(long cartId, long settlementId, String note) {
        long actor = merchant();
        if (note == null || note.isBlank() || note.trim().length() > 1000) throw LiveCartException.invalid("CART_REOPEN_NOTE_REQUIRED");
        lock(cartId);
        scope(cartId, actor, false);
        Boolean already = db.sql("select reopened_at is not null from bb_live_cart_settlement where id=? and cart_id=? for update")
            .params(settlementId, cartId).query(Boolean.class).optional()
            .orElseThrow(() -> LiveCartException.invalid("CART_SETTLEMENT_INVALID"));
        if (already) return view(cartId, false);
        db.sql("update bb_live_cart_settlement set reopened_by=?, reopened_at=?, reopen_note=? where id=?")
            .params(actor, timestamp(clock.now()), note.trim(), settlementId).update();
        db.sql("""
            update bb_live_cart_line
            set settlement_id=null, visible_to_customer=true, open_key=id, version=version+1, updated_at=?
            where settlement_id=?
            """).params(timestamp(clock.now()), settlementId).update();
        event(cartId, null, actor, "AGENT", "REOPENED", null, null, null, null, "settlement=" + settlementId);
        bump(cartId);
        return view(cartId, false);
    }

    long ensureCart(long customerId, long merchantId) {
        users.findById(merchantId).filter(user -> user.getRoles().stream().anyMatch(role -> role.name().equals("AGENT")))
            .orElseThrow(() -> LiveCartException.invalid("CART_MERCHANT_INVALID"));
        Long existing = db.sql("select id from bb_live_cart where customer_id=? and merchant_id=?")
            .params(customerId, merchantId).query(Long.class).optional().orElse(null);
        if (existing != null) return existing;
        Instant now = clock.now();
        db.sql("insert into bb_live_cart(customer_id,merchant_id,created_at,updated_at,last_activity_at) values(?,?,?,?,?) on conflict do nothing")
            .params(customerId, merchantId, timestamp(now), timestamp(now), timestamp(now)).update();
        return db.sql("select id from bb_live_cart where customer_id=? and merchant_id=?").params(customerId, merchantId).query(Long.class).single();
    }

    private void requireRoom(long cartId, int incoming) {
        int count = db.sql("select count(*) from bb_live_cart_line where cart_id=? and settlement_id is null").param(cartId).query(Integer.class).single();
        if (count + incoming > 50) throw LiveCartException.invalid("CART_LINE_LIMIT");
    }

    private long insertLine(long cartId, String productId, int quantity, BigDecimal price, String currency, String source, boolean visible, String addedBy) {
        Instant now = clock.now();
        db.sql("""
            insert into bb_live_cart_line(cart_id,product_id,quantity,unit_price,currency,price_source,visible_to_customer,added_by,added_at,updated_at)
            values(?,?,?,?,?,?,?,?,?,?)
            """).params(cartId, productId, quantity, price, currency, source, visible, addedBy, timestamp(now), timestamp(now)).update();
        return db.sql("select id from bb_live_cart_line where cart_id=? and added_by=? order by id desc limit 1")
            .params(cartId, addedBy).query(Long.class).single();
    }

    private void requireCustomerCurrency(long cartId, String currency) {
        boolean mixed = db.sql("""
            select count(*) from bb_live_cart_line
            where cart_id=? and product_id is not null and settlement_id is null and visible_to_customer
                and added_by<>'TEXT_CUSTOMER' and currency<>?
            """).params(cartId, currency).query(Integer.class).single() > 0;
        if (mixed) throw LiveCartException.invalid("CART_MIXED_CURRENCY");
    }

    private List<LiveCartModels.Line> visibleOpen(long cartId, String productId) {
        return db.sql("""
            select * from bb_live_cart_line
            where cart_id=? and product_id=? and settlement_id is null and visible_to_customer and added_by<>'TEXT_CUSTOMER'
            order by case when open_key=0 then 0 else 1 end, id
            for update
            """).params(cartId, productId).query(this::map).list();
    }

    private LiveCartModels.Line lockedLine(long cartId, long lineId) {
        return db.sql("select * from bb_live_cart_line where id=? and cart_id=? for update")
            .params(lineId, cartId).query(this::map).optional().orElseThrow(LiveCartException::forbidden);
    }

    private List<LiveCartModels.Line> lockedSelection(long cartId, List<Long> lineIds) {
        if (lineIds == null || lineIds.isEmpty() || lineIds.stream().anyMatch(Objects::isNull)) throw LiveCartException.invalid("CART_SETTLEMENT_EMPTY");
        if (new HashSet<>(lineIds).size() != lineIds.size()) throw LiveCartException.invalid("CART_SETTLEMENT_LINES_INVALID");
        List<LiveCartModels.Line> rows = db.sql("select * from bb_live_cart_line where cart_id=? for update").param(cartId).query(this::map).list();
        return choose(rows, lineIds);
    }

    private List<LiveCartModels.Line> choose(List<LiveCartModels.Line> rows, List<Long> lineIds) {
        if (lineIds == null || lineIds.isEmpty()) throw LiveCartException.invalid("CART_SETTLEMENT_EMPTY");
        Map<Long, LiveCartModels.Line> byId = new LinkedHashMap<>();
        rows.forEach(line -> byId.put(line.id, line));
        List<LiveCartModels.Line> chosen = new ArrayList<>();
        for (Long id : new HashSet<>(lineIds)) {
            LiveCartModels.Line line = byId.get(id);
            if (line == null) throw LiveCartException.invalid("CART_SETTLEMENT_LINES_INVALID");
            chosen.add(line);
        }
        return chosen;
    }

    private boolean reopened(Long settlementId) {
        return db.sql("select reopened_at is not null from bb_live_cart_settlement where id=?").param(settlementId).query(Boolean.class).single();
    }

    private void lock(long cartId) {
        db.sql("select id from bb_live_cart where id=? for update").param(cartId).query(Long.class).optional().orElseThrow(LiveCartException::forbidden);
    }

    private void scope(long cartId, long actor, boolean customer) {
        String column = customer ? "customer_id" : "merchant_id";
        boolean ok = db.sql("select count(*) from bb_live_cart where id=? and " + column + "=?").params(cartId, actor).query(Integer.class).single() > 0;
        if (!ok) throw LiveCartException.forbidden();
    }

    private void version(long cartId, long expected) {
        long actual = db.sql("select version from bb_live_cart where id=?").param(cartId).query(Long.class).single();
        if (actual != expected) throw LiveCartException.conflict("CART_VERSION_CONFLICT");
    }

    private void bump(long cartId) {
        Instant now = clock.now();
        db.sql("update bb_live_cart set version=version+1, updated_at=?, last_activity_at=? where id=?").params(timestamp(now), timestamp(now), cartId).update();
    }

    private void event(long cartId, Long lineId, long actor, String role, String action, Integer beforeQuantity, Integer afterQuantity,
                       BigDecimal beforePrice, BigDecimal afterPrice, String note) {
        db.sql("""
            insert into bb_live_cart_event(cart_id,line_id,actor_id,actor_role,action,before_quantity,after_quantity,before_unit_price,after_unit_price,note,created_at)
            values(?,?,?,?,?,?,?,?,?,?,?)
            """).params(cartId, lineId, actor, role, action, beforeQuantity, afterQuantity, beforePrice, afterPrice, note, timestamp(clock.now())).update();
    }

    private LiveCartModels.Line map(ResultSet row, int ignored) throws SQLException {
        LiveCartModels.Line line = new LiveCartModels.Line();
        line.id = row.getLong("id");
        line.productId = row.getString("product_id");
        line.quantity = row.getInt("quantity");
        line.unitPrice = row.getBigDecimal("unit_price");
        line.currency = row.getString("currency");
        line.priceSource = row.getString("price_source");
        line.ready = row.getTimestamp("ready_at") != null;
        line.visibleToCustomer = row.getBoolean("visible_to_customer");
        line.settlementId = number(row, "settlement_id");
        line.version = row.getLong("version");
        Long readyQuantity = number(row, "ready_quantity");
        line.changedAfterReady = readyQuantity != null && readyQuantity.intValue() != line.quantity;
        line.addedBy = row.getString("added_by");
        Product product = line.productId == null ? null : products.findById(line.productId).orElse(null);
        if (product != null) {
            line.productName = product.getName() == null ? Map.of() : Map.copyOf(product.getName());
            line.itemNumber = product.getItemNumber();
            line.productSpecification = product.getCatalogData() == null || product.getCatalogData().specification() == null
                ? Map.of() : Map.copyOf(product.getCatalogData().specification());
            line.imageUrl = image(product);
        }
        details.read(row, line);
        return line;
    }

    private List<LiveCartModels.Line> lines(long cartId, boolean customer) {
        String filter = customer ? " and visible_to_customer=true" : "";
        return db.sql("select * from bb_live_cart_line where cart_id=?" + filter + " order by id").param(cartId).query(this::map).list();
    }

    private LiveCartModels.Cart view(long cartId, boolean customer) {
        List<LiveCartModels.Line> all = lines(cartId, customer);
        java.util.function.Predicate<String> visible = customer && regions != null ? regions.visibleProducts() : id -> true;
        List<LiveCartModels.Line> open = all.stream().filter(line -> line.settlementId == null)
            .filter(line -> line.productId == null || visible.test(line.productId)).toList();
        if (customer && regions!=null && regions.enabled()) {
            for (var line : open) {
                if (line.extras.get("candidates") instanceof List<?> candidates) {
                    line.put("candidates", candidates.stream()
                        .filter(candidate -> candidate instanceof Map<?,?> item
                            && item.get("productId") instanceof String id && visible.test(id)).toList());
                }
            }
        }
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (LiveCartModels.Line line : open) {
            if (line.productId != null) counts.merge(line.productId, 1, Integer::sum);
        }
        open.forEach(line -> line.duplicateOpenProduct = line.productId != null && counts.getOrDefault(line.productId, 0) > 1);
        List<LiveCartModels.Line> settled = all.stream().filter(line -> line.settlementId != null).toList();
        Object[] head = db.sql("""
            select c.customer_id,c.merchant_id,c.version,u.name,u.phone,u.email,u.email_verified_at,c.last_activity_at
            from bb_live_cart c join bb_user u on u.id=c.customer_id where c.id=?
            """).param(cartId).query((row, index) -> new Object[]{
            row.getLong("customer_id"), row.getLong("merchant_id"), row.getLong("version"), row.getString("name"),
            row.getString("phone"), row.getString("email"), row.getTimestamp("email_verified_at") != null,
            row.getTimestamp("last_activity_at").toInstant()}).single();
        List<LiveCartModels.Settlement> settlements = db.sql("select * from bb_live_cart_settlement where cart_id=? order by settled_at desc")
            .param(cartId).query((row, index) -> {
                long id = row.getLong("id");
                List<LiveCartModels.Line> batch = settled.stream().filter(line -> Objects.equals(line.settlementId, id)).toList();
                Timestamp reopenedAt = row.getTimestamp("reopened_at");
                return new LiveCartModels.Settlement(id, row.getTimestamp("settled_at").toInstant(), reopenedAt == null ? null : reopenedAt.toInstant(), total(batch), batch);
            }).list();
        int readyCount = (int) open.stream().filter(line -> line.ready).count();
        return new LiveCartModels.Cart(cartId, (long) head[0], (long) head[1], (long) head[2], (String) head[3], (String) head[4], (String) head[5],
            (boolean) head[6], readyCount, open, settlements, total(open), total(settled), (Instant) head[7]);
    }

    LiveCartModels.Total total(List<LiveCartModels.Line> rows) {
        int items = 0;
        int unpricedLines = 0;
        int unpricedItems = 0;
        BigDecimal amount = BigDecimal.ZERO;
        String currency = null;
        for (LiveCartModels.Line line : rows) {
            items += line.quantity;
            if (line.unitPrice == null) {
                unpricedLines++;
                unpricedItems += line.quantity;
            } else {
                amount = amount.add(line.unitPrice.multiply(BigDecimal.valueOf(line.quantity)));
                if (currency == null) currency = line.currency;
            }
        }
        int digits = 0;
        if (currency != null) {
            try {
                digits = Math.max(0, Currency.getInstance(currency).getDefaultFractionDigits());
            } catch (IllegalArgumentException ignored) {
                digits = 0;
            }
        }
        return new LiveCartModels.Total(rows.size(), items, amount.setScale(digits, RoundingMode.HALF_UP), unpricedLines, unpricedItems, currency);
    }

    @org.springframework.beans.factory.annotation.Autowired
    private com.bobbuy.service.RegionalShelfService regions;

    private Product cartProduct(String productId) {
        if (regions!=null && !regions.visibleProducts().test(productId)) {
            throw LiveCartException.invalid("CART_PRODUCT_UNAVAILABLE");
        }
        return products.findById(productId).filter(Product::publiclyCartEnabled).orElseThrow(() -> LiveCartException.invalid("CART_PRODUCT_UNAVAILABLE"));
    }

    private Quoted reference(Product product) {
        Optional<ProductSaleService.Quote> quote = sales.quote(product);
        return new Quoted(quote.map(ProductSaleService.Quote::amount).orElse(null), quote.map(ProductSaleService.Quote::currency).orElse(product.getCurrency() == null ? "JPY" : product.getCurrency()));
    }

    private void validatePrice(BigDecimal price, String currency) {
        if (price == null) return;
        int digits;
        try {
            digits = Currency.getInstance(currency == null ? "JPY" : currency).getDefaultFractionDigits();
        } catch (IllegalArgumentException ex) {
            throw LiveCartException.invalid("CART_PRICE_INVALID");
        }
        if (digits < 0) digits = 0;
        if (price.signum() < 0 || price.stripTrailingZeros().scale() > digits) throw LiveCartException.invalid("CART_PRICE_INVALID");
    }

    private static int quantity(Integer quantity, boolean defaultOne) {
        int value = quantity == null && defaultOne ? 1 : quantity == null ? 0 : quantity;
        if (value < 1 || value > 99) throw LiveCartException.invalid("CART_QUANTITY_INVALID");
        return value;
    }

    private long customer(Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated()) throw new LiveCartException(401, "CART_UNAUTHENTICATED");
        if (!(authentication.getPrincipal() instanceof BobbuyAuthenticatedUser principal) || principal.id() == null
            || authentication.getAuthorities().stream().noneMatch(authority -> authority.getAuthority().equals("ROLE_CUSTOMER"))) {
            throw LiveCartException.forbidden();
        }
        return principal.id();
    }

    private long merchant() {
        Long id = MerchantScope.current();
        if (id == null) throw LiveCartException.forbidden();
        return id;
    }

    private static Long number(ResultSet row, String column) throws SQLException {
        Object value = row.getObject(column);
        return value == null ? null : ((Number) value).longValue();
    }

    private static Timestamp timestamp(Instant instant) {
        return instant == null ? null : Timestamp.from(instant);
    }

    private static String image(Product product) {
        if (product.getMediaGallery() != null) {
            for (MediaGalleryItem item : product.getMediaGallery()) {
                if (item != null && item.isVisible() && item.getUrl() != null && !item.getUrl().isBlank()) return item.getUrl();
            }
        }
        return product.getDefaultImageSourceUrl();
    }

    private record Quoted(BigDecimal price, String currency) {}
}

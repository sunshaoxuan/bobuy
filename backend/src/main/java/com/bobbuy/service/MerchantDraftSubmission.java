package com.bobbuy.service;

import com.bobbuy.api.response.ApiException;
import com.bobbuy.api.response.ErrorCode;
import com.bobbuy.model.*;
import com.bobbuy.repository.ProductRepository;
import com.bobbuy.service.MerchantMultiDrafts.*;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class MerchantDraftSubmission {
    public record Input(long revision, Map<UUID,String> ignoredFragments) {}
    private record Request(UUID draftId, long revision, Map<UUID,String> ignoredFragments) {}
    public record Result(UUID draftId, long revision, long orderId, String businessId,
                         Map<UUID,Long> lineIds, List<String> nextActions) {}
    private record Rate(BigDecimal snapshot, String reference, BigDecimal manual) {}
    private static final MerchantOperations.Operation<Request, Result> SUBMIT =
        new MerchantOperations.Operation<>("multi-submit", Result.class);

    // Preserve the original mapping even if a legacy editor later changes the order lines.
    private static final MerchantOperations.Operation<Request, Result> LEGACY_MAPPING =
        new MerchantOperations.Operation<>("legacy-draft-mapping", Result.class);

    interface PieceAdmission {
        boolean allowed(long merchant, Draft draft);
        default boolean legacy(long merchant, Draft draft) { return false; }
    }

    // Policy must independently verify product mode, quote basis and operator gift permission.
    // The legacy admission alone cannot authorize new pricing.
    interface PricingPermission {
        boolean allows(long merchant, Product product, Line line);
    }

    private final Optional<PricingPermission> pricingPermission;
    private final Optional<PieceAdmission> admission;
    private final MerchantOperations operations;
    private final MerchantMultiDrafts drafts;
    private final MerchantOrderDrafts customers;
    private final MerchantWorkScope scopes;
    private final ProductRepository products;
    private final ProductSaleService sales;
    private final BobbuyStore store;
    private final OrderLineReferences refs;
    private final JdbcClient db;
    private final EntityManager entities;

    public MerchantDraftSubmission(Optional<PieceAdmission> admission, Optional<PricingPermission> pricingPermission,
            MerchantOperations operations,
            MerchantMultiDrafts drafts, MerchantOrderDrafts customers, MerchantWorkScope scopes,
            ProductRepository products, ProductSaleService sales, BobbuyStore store,
            OrderLineReferences refs, JdbcClient db, EntityManager entities) {
        this.admission = admission;
        this.pricingPermission = pricingPermission;
        this.operations = operations;
        this.drafts = drafts;
        this.customers = customers;
        this.scopes = scopes;
        this.products = products;
        this.sales = sales;
        this.store = store;
        this.refs = refs;
        this.db = db;
        this.entities = entities;
    }

    public record Capability(UUID draftId, long revision, boolean allowed, String reason) {}

    // Advisory only. Submission still rechecks under the original transaction and locks.
    @Transactional(readOnly = true)
    public Capability capability(UUID id, long revision) {
        Draft draft = drafts.checkRevision(drafts.get(id), revision);
        if (draft.tripId() == null) return new Capability(id, revision, false, "DRAFT_TRIP_REQUIRED");
        long owner = scopes.readPlacement(draft.tripId()).merchantId();
        boolean legacy = admission.isPresent() && admission.get().legacy(owner, draft);
        if (!legacy && (admission.isEmpty() || !admission.get().allowed(owner, draft)))
            return new Capability(id, revision, false, "DRAFT_SUBMISSION_DISABLED");
        customers.draftCustomer(draft.profileId());
        var lines = draft.content().lines();
        if (lines.isEmpty() || lines.stream().anyMatch(l -> l.match() != Match.MATCHED || l.productId() == null))
            return new Capability(id, revision, false, "DRAFT_UNMATCHED");
        var ids = new HashSet<String>();
        lines.forEach(line -> ids.add(line.productId()));
        var catalog = new HashMap<String,Product>();
        for (Product product : products.findAllByMerchantIdAndIdIn(owner, ids)) {
            if (product.isDeleted() || !MerchantProductLookup.enabled(product)) throw forbidden();
            catalog.put(product.getId(), product);
        }
        if (catalog.size() != ids.size()) throw forbidden();
        Instant now = sales.now();
        try {
            for (Line line : lines) rate(catalog.get(line.productId()), line, draft.content().currency(), now, legacy);
        } catch (Conflict conflict) {
            return new Capability(id, revision, false, conflict.getMessage());
        }
        return new Capability(id, revision, true, null);
    }

    @Transactional
    public Result submit(UUID key, UUID id, Input input) {
        var request = new Request(id, input.revision(),
                input.ignoredFragments() == null ? Map.of() : input.ignoredFragments());
        return operations.execute(SUBMIT, key, request, () -> place(request), this::authorize);
    }

    @Transactional(readOnly = true)
    public Result result(UUID key) {
        return operations.result(SUBMIT, key, this::authorize);
    }

    private void authorize(Result result) {
        Draft draft = drafts.get(result.draftId());
        if (!Objects.equals(draft.orderId(), result.orderId())) throw forbidden();
        scopes.order(result.orderId());
    }

    private Result place(Request request) {
        UUID id = request.draftId();
        Draft draft = drafts.lockForSubmissionOrReplay(id, request.revision());
        if (draft.state() == State.SUBMITTED) return replay(draft, request.ignoredFragments());
        long owner = scopes.merchant().merchantId();
        if (draft.tripId() == null) throw new Conflict("DRAFT_TRIP_REQUIRED");
        boolean legacy = admission.isPresent() && admission.get().legacy(owner, draft);
        if (!legacy && (admission.isEmpty() || !admission.get().allowed(owner, draft)))
            throw new Conflict("DRAFT_SUBMISSION_DISABLED");
        Long account = customers.lockDraftCustomer(draft.profileId());
        Content content = draft.content();
        checkFragments(content, request.ignoredFragments());
        var catalog = lockProducts(owner, content);
        var order = new OrderHeader(businessId(id), account, draft.tripId());
        order.setMerchantProfileId(draft.profileId());
        order.setCurrency(content.currency());
        order.setStatus(OrderStatus.NEW);
        order.setPaymentStatus(PaymentStatus.UNPAID);
        order.setDeliveryStatus(DeliveryStatus.PENDING_DELIVERY);
        Instant now = sales.now();
        List<Rate> rates = new ArrayList<>();
        for (Line line : content.lines()) {
            Product product = catalog.get(line.productId());
            Rate rate = rate(product, line, content.currency(), now, legacy);
            rates.add(rate);
            var price = rate.manual() != null ? rate.manual() : rate.snapshot();
            String name = product.getName().getOrDefault("ja-JP",
                    product.getName().values().stream().findFirst().orElse(product.getId()));
            var item = new OrderLine();
            item.setSkuId(product.getId());
            item.setItemName(name);
            item.setQuantity(line.quantity());
            if (line.pricing() == Pricing.GIFT) item.setUnitPrice(0);
            else if (line.mode() == PriceMode.PER_100G || price == null) item.setStoredUnitPrice(null);
            else item.setUnitPrice(price.doubleValue());
            item.setCurrency(content.currency());
            item.setSpec(line.unit());
            OrderProductSnapshot.capture(item, product);
            order.addLine(item);
        }
        OrderHeader saved = store.insertDraftOrder(order);
        var mapping = new LinkedHashMap<Long,String>();
        var items = saved.getLines();
        if (items.size() != content.lines().size()) throw new Conflict("DRAFT_LINE_MAPPING");
        for (int i = 0; i < items.size(); i++) {
            var item = items.get(i);
            var line = content.lines().get(i);
            if (!line.productId().equals(item.getSkuId()) || !item.getId().equals(order.getLines().get(i).getId())
                    || mapping.put(item.getId(), line.draftLineId().toString()) != null)
                throw new Conflict("DRAFT_LINE_MAPPING");
        }
        if (!legacy) {
            refs.registerDraft(saved.getId(), id, mapping);
            for (int i = 0; i < items.size(); i++) {
                Line line = content.lines().get(i);
                Rate rate = rates.get(i);
                db.sql("""
                    insert into bb_draft_order_snapshot
                    (order_id,line_id,draft_id,draft_line_id,product_id,quantity,currency,spec,sale_unit,
                     price_mode,snapshot_rate,quote_ref,manual_rate,actor_id)
                    values (?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                    """).params(saved.getId(), items.get(i).getId(), id, line.draftLineId(), line.productId(),
                        line.quantity(), content.currency(), line.spec(), line.unit(), line.mode().name(), rate.snapshot(),
                        rate.reference(), rate.manual(), owner).update();
                if (line.pricing() == Pricing.GIFT) {
                    db.sql("insert into bb_draft_order_gift(order_id,line_id,actor_id,reason) values (?,?,?,?)")
                        .params(saved.getId(), items.get(i).getId(), owner, line.giftReason().strip()).update();
                }
            }
        }
        request.ignoredFragments().forEach((fragment, reason) -> db.sql("""
            insert into bb_draft_fragment_disposition(draft_id,fragment_id,reason,actor_id) values (?,?,?,?)
            """).params(id, fragment, reason, owner).update());
        var receipt = drafts.markSubmitted(id, request.revision(), saved.getId());
        var ids = new LinkedHashMap<UUID,Long>();
        mapping.forEach((line, source) -> ids.put(UUID.fromString(source), line));
        var result = new Result(id, receipt.revision(), saved.getId(), saved.getBusinessId(), ids, List.of("CONFIRM_ORDER"));
        return legacy ? operations.execute(LEGACY_MAPPING, id, request, () -> result, this::authorize) : result;
    }

    private Map<String,Product> lockProducts(long owner, Content content) {
        var ids = new TreeSet<String>();
        for (Line line : content.lines()) {
            if (line.match() != Match.MATCHED || line.productId() == null) throw new Conflict("DRAFT_UNMATCHED");
            ids.add(line.productId());
        }
        Map<String,Product> result = new HashMap<>();
        for (String id : ids) {
            // The draft validator may already have attached an older version before the lock.
            Product product = products.lockById(id).orElseThrow(this::forbidden);
            entities.refresh(product, LockModeType.PESSIMISTIC_WRITE);
            if (!Objects.equals(product.getMerchantId(), owner) || !MerchantProductLookup.enabled(product))
                throw forbidden();
            result.put(id, product);
        }
        return result;
    }

    private Rate rate(Product product, Line line, String currency, Instant now, boolean legacy) {
        if (legacy) {
            if (line.mode() != PriceMode.PIECE || line.pricing() == Pricing.GIFT)
                throw new Conflict("DRAFT_PRICING_DISABLED");
            if (line.pricing() == Pricing.PENDING) throw new Conflict("DRAFT_PRICE_PENDING");
            var sale = product.getSale();
            var data = product.getCatalogData();
            var specs = data == null ? null : data.specification();
            if (!ordinaryPiece(product, line.unit()) || !"JPY".equals(currency) || !currency.equals(product.getCurrency())
                    || sale != null && (!currency.equals(sale.currency()) || !line.unit().equals(sale.unit()))
                    || (specs != null && specs.values().stream().anyMatch(v -> v != null && !v.isBlank())
                        ? line.spec() == null || !specs.containsValue(line.spec()) : line.spec() != null && !line.spec().isBlank()))
                throw new Conflict("DRAFT_BASIS_MISMATCH");
            if (line.pricing() == Pricing.MANUAL) {
                checkPrice(line.unitPrice(), currency);
                return new Rate(null, null, line.unitPrice());
            }
            return quotedRate(product, line, currency, now);
        }
        var data = product.getCatalogData();
        var sale = product.getSale();
        if (!"JPY".equals(currency) || !currency.equals(product.getCurrency()) || sale == null || !currency.equals(sale.currency())
                || !line.unit().equals(sale.unit()) || line.spec() == null || line.spec().isBlank()
                || data == null || data.specification() == null || !data.specification().containsValue(line.spec()))
            throw new Conflict("DRAFT_BASIS_MISMATCH");
        boolean deferred = line.pricing() == Pricing.PENDING;
        boolean gift = line.pricing() == Pricing.GIFT;
        if (deferred || gift || line.mode() == PriceMode.PER_100G || product.getMerchantBasis()!=null) {
            if (pricingPermission.isEmpty() || !pricingPermission.get().allows(scopes.merchant().merchantId(), product, line))
                throw new Conflict(deferred ? "DRAFT_PRICE_PENDING" : "DRAFT_PRICING_DISABLED");
            // Explicitly deferred and gifted lines must never inherit the catalog quote.
            if (deferred || gift) return new Rate(null, null, null);
        }
        return quotedRate(product, line, currency, now);
    }

    static boolean ordinaryPiece(Product product, String unit) {
        var basis = product.getMerchantBasis();
        return MerchantProductPricing.basisMatches(MerchantProductBasis.Mode.PIECE, unit)
                && (basis == null || basis.mode() == MerchantProductBasis.Mode.PIECE
                    && unit.equals(basis.unit()) && Objects.equals(product.getCurrency(), basis.currency()));
    }

    private Rate quotedRate(Product product, Line line, String currency, Instant now) {
        var quote = sales.quoteAt(product, now).filter(q -> currency.equals(q.currency())
                && line.unit().equals(q.unit())).orElse(null);
        BigDecimal snapshot = quote == null ? null : quote.amount();
        BigDecimal manual = line.unitPrice();
        if (snapshot == null && manual == null) throw new Conflict("DRAFT_PRICE_PENDING");
        if (snapshot != null) checkPrice(snapshot, currency);
        if (manual != null) checkPrice(manual, currency);
        return new Rate(snapshot, quote == null ? null : quote.priceToken(), manual);
    }

    private void checkPrice(BigDecimal price, String currency) {
        if (price.signum() <= 0 || price.compareTo(BigDecimal.valueOf(1_000_000_000)) > 0
                || price.stripTrailingZeros().scale() > Currency.getInstance(currency).getDefaultFractionDigits()
                || BigDecimal.valueOf(price.doubleValue()).compareTo(price) != 0)
            throw new Conflict("DRAFT_PRICE_INVALID");
    }

    private void checkFragments(Content content, Map<UUID,String> reasons) {
        Set<UUID> unused = new HashSet<>();
        content.fragments().forEach(f -> unused.add(f.fragmentId()));
        content.lines().forEach(line -> unused.removeAll(line.fragmentIds()));
        if (!unused.equals(reasons.keySet()) || reasons.values().stream().anyMatch(reason ->
                reason == null || reason.isBlank() || reason.length() > 500))
            throw new Conflict("DRAFT_FRAGMENT_REQUIRED");
    }

    private Result replay(Draft draft, Map<UUID,String> reasons) {
        scopes.order(draft.orderId());
        Map<UUID,String> stored = new HashMap<>();
        db.sql("select fragment_id,reason from bb_draft_fragment_disposition where draft_id=?")
            .param(draft.draftId()).query((row,n) -> Map.entry(row.getObject(1, UUID.class), row.getString(2)))
            .list().forEach(entry -> stored.put(entry.getKey(), entry.getValue()));
        if (!stored.equals(reasons)) throw new MerchantOperations.Conflict();
        Map<UUID,Long> ids = new LinkedHashMap<>();
        db.sql("select draft_line_id,line_id from bb_draft_order_snapshot where draft_id=? and order_id=?")
            .params(draft.draftId(), draft.orderId()).query((row,n) -> Map.entry(row.getObject(1, UUID.class), row.getLong(2)))
            .list().forEach(entry -> ids.put(entry.getKey(), entry.getValue()));
        if (ids.isEmpty()) return operations.result(LEGACY_MAPPING, draft.draftId(), this::authorize);
        ids.keySet().retainAll(draft.content().lines().stream().map(Line::draftLineId).toList());
        if (ids.size() != draft.content().lines().size()) throw new Conflict("DRAFT_LINE_MAPPING");
        return new Result(draft.draftId(), draft.revision(), draft.orderId(), businessId(draft.draftId()),
                ids, List.of("CONFIRM_ORDER"));
    }

    private String businessId(UUID id) { return "multi-" + id; }
    private ApiException forbidden() { return new ApiException(ErrorCode.FORBIDDEN, "error.merchant.customer_scope"); }
}

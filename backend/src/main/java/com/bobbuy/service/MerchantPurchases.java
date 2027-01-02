package com.bobbuy.service;

import com.bobbuy.model.*;
import com.bobbuy.repository.ProductRepository;
import com.bobbuy.service.MerchantOperations.Operation;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Internal D1 boundary. No production admission until trip conversion and C3/D/E protection. */
@Service
public class MerchantPurchases {
    interface Admission {
        boolean allowed(long merchant, Long tripId);
    }
    public enum Mode { PIECE, PER_100G }
    public record Item(String productId, String spec, String unit, String currency, Mode mode) {}
    public record Piece(BigDecimal originalCost, BigDecimal grams) {}
    public record PurchaseLine(Item item, List<Piece> pieces) {
        public PurchaseLine { pieces = List.copyOf(pieces); }
    }
    public record Purchase(Long tripId, Instant purchasedAt, List<PurchaseLine> lines) {
        public Purchase { lines = List.copyOf(lines); }
    }
    public record Selection(UUID stockUnitId, long revision) {}
    public record Batch(UUID batchId, Long tripId, List<Selection> units) {}
    public record Stock(Selection unit, UUID batchId, Long sourceTripId, UUID purchaseLineId, int ordinal,
                        Item item, Instant purchasedAt, Piece piece, String state, UUID allocationId,
                        Long orderId, Long lineId) {
        public UUID packageId() { return item.mode() == Mode.PER_100G ? unit.stockUnitId() : null; }
    }
    public record Target(long orderId, long lineId, long orderRevision, long revision) {}
    public record Change(Target target, List<Selection> units, int shortage, String reason) {
        public Change { units = List.copyOf(units); }
    }
    public record Balance(int requested, int allocated, int shortage) {
        public int pending() { return requested - allocated - shortage; }
    }
    public record Decision(UUID decisionId, Target target, Balance balance, Map<UUID,UUID> allocations) {}
    public record Demand(Target target, UUID profileId, List<MerchantMultiDrafts.Fragment> descriptions,
                         Balance balance) {}
    public record Summary(Item item, Balance total, List<Demand> households) {}
    public static class Conflict extends RuntimeException {
        Conflict(String reason) { super(reason); }
    }
    private static final Operation<Purchase,Batch> BUY = new Operation<>("purchase-buy", Batch.class);
    private static final Operation<Change,Decision> APPLY = new Operation<>("purchase-apply", Decision.class);
    private final MerchantWorkScope scope;
    private final MerchantOperations operations;
    private final MerchantMultiDrafts drafts;
    private final OrderLineReferences references;
    private final OrderWriteCoordinator writers;
    private final EntityManager entities;
    private final ProductRepository products;
    private final JdbcClient db;
    private final Optional<Admission> admission;

    public MerchantPurchases(MerchantWorkScope scope, MerchantOperations operations, MerchantMultiDrafts drafts,
            OrderLineReferences references, OrderWriteCoordinator writers, EntityManager entities,
            ProductRepository products, JdbcClient db, Optional<Admission> admission) {
        this.scope = scope;
        this.operations = operations;
        this.drafts = drafts;
        this.references = references;
        this.writers = writers;
        this.entities = entities;
        this.products = products;
        this.db = db;
        this.admission = admission;
    }

    private static void check(boolean valid, String reason) {
        if (!valid) throw new Conflict(reason);
    }

    private void admit(long owner, Long trip) {
        check(admission.isPresent() && admission.get().allowed(owner, trip), "PURCHASE_DISABLED");
    }

    @Transactional
    public Batch buy(UUID key, Purchase input) {
        long owner = scope.merchant().merchantId();
        return operations.execute(BUY, key, input, () -> {
            admit(owner,input.tripId());
            return register(owner,key,input);
        }, this::authorize);
    }

    private void authorize(Batch batch) {
        if (batch.tripId() != null) scope.legacyTrip(batch.tripId());
        else scope.merchant();
    }

    @Transactional(readOnly = true)
    public Batch batchResult(UUID key) {
        return operations.result(BUY, key, this::authorize);
    }

    // Standalone custody only. No order or trip writes through this boundary.
    @Transactional(propagation = Propagation.MANDATORY)
    Batch registerCustody(UUID key, Purchase input) {
        check(input.tripId() == null, "STOCK_TRIP");
        return register(scope.merchant().merchantId(),key,input);
    }

    private Batch register(long owner, UUID key, Purchase input) {
        if (input.tripId() != null) {
            scope.legacyTrip(input.tripId());
            var trip = writers.trip(input.tripId());
            check(Objects.equals(trip.getAgentId(), owner) && !trip.isDeleted() && trip.getStatus() != null
                    && !trip.isSettlementFrozen(), "PURCHASE_TRIP");
        }

        check(input.purchasedAt() != null && !input.lines().isEmpty()
                && input.lines().stream().mapToLong(l -> l.pieces().size()).sum() <= 500, "PURCHASE_SIZE");
        var catalog = new TreeMap<String,Product>();
        for (var line : input.lines()) {
            check(line.item() != null && line.item().productId() != null && !line.pieces().isEmpty(), "PURCHASE_LINE");
            catalog.put(line.item().productId(), null);
        }
        catalog.replaceAll((id, ignored) -> {
            Product product = products.lockById(id).orElseThrow(() -> new Conflict("PURCHASE_PRODUCT"));
            entities.refresh(product, LockModeType.PESSIMISTIC_WRITE);
            check(Objects.equals(product.getMerchantId(), owner), "PURCHASE_PRODUCT");
            return product;
        });
        UUID batch = UUID.randomUUID();
        db.sql("insert into bb_purchase_batch(id,merchant_id,trip_id,purchased_at,operation_id) values (?,?,?,?,?)")
                .params(batch, owner, input.tripId(), input.purchasedAt().atOffset(ZoneOffset.UTC), key).update();
        var units = new ArrayList<Selection>();
        for (var line : input.lines()) {
            Item item = line.item();
            Product product = catalog.get(item.productId());
            var data = product.getCatalogData();
            check(item.mode() != null && item.currency() != null && item.currency().equals(product.getCurrency())
                    && item.spec() != null && !item.spec().isBlank() && data != null && data.specification() != null
                    && data.specification().containsValue(item.spec()) && item.unit() != null && !item.unit().isBlank()
                    && product.getSale() != null && item.unit().equals(product.getSale().unit()), "PURCHASE_BASIS");
            UUID source = UUID.randomUUID();
            db.sql("""
                insert into bb_purchase_line(id,batch_id,product_id,spec,sale_unit,currency,price_mode)
                values (?,?,?,?,?,?,?)
                """).params(source,batch,item.productId(),item.spec(),item.unit(),item.currency(),item.mode().name()).update();
            int ordinal = 0;
            for (var piece : line.pieces()) {
                var cost = piece.originalCost();
                var grams = piece.grams();
                check(cost == null || (cost.signum() >= 0 && fits(cost,16,8)), "PURCHASE_COST");
                check(item.mode() == Mode.PIECE ? grams == null
                        : grams != null && grams.signum() > 0 && fits(grams,14,4), "PURCHASE_WEIGHT");
                UUID id = UUID.randomUUID();
                db.sql("""
                    insert into bb_stock_unit(id,purchase_line_id,ordinal_no,price_mode,original_cost,grams)
                    values (?,?,?,?,?,?)
                    """).params(id,source,++ordinal,item.mode().name(),cost,grams).update();
                units.add(new Selection(id,1));
            }
        }
        return new Batch(batch, input.tripId(), List.copyOf(units));
    }

    private static boolean fits(BigDecimal value, int whole, int fraction) {
        return value.stripTrailingZeros().scale() <= fraction && (long)value.precision() - value.scale() <= whole;
    }

    @Transactional(readOnly = true)
    public Stock stock(UUID id) {
        return readStock(scope.merchant().merchantId(), id);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<Stock> batchUnits(UUID batchId) {
        long owner = scope.merchant().merchantId();
        return db.sql(STOCK_SQL + " and b.id=? order by l.id,u.ordinal_no")
                .params(owner,batchId).query(MerchantPurchases::mapStock).list();
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<Stock> allocations(long orderId, long lineId) {
        long owner = scope.order(orderId).merchantId();
        return db.sql(STOCK_SQL + " and d.merchant_id=? and d.order_id=? and d.line_id=? order by d.revision,a.id")
                .params(owner,owner,orderId,lineId).query(MerchantPurchases::mapStock).list();
    }

    private static final String STOCK_SQL = """
            select u.*, l.batch_id,l.product_id,l.spec,l.sale_unit,l.currency,b.trip_id,b.purchased_at,
                   a.id as allocation_id,d.order_id,d.line_id
            from bb_stock_unit u join bb_purchase_line l on u.purchase_line_id=l.id
            join bb_purchase_batch b on b.id=l.batch_id
            left join bb_purchase_allocation a on a.stock_unit_id=u.id
            left join bb_purchase_decision d on d.id=a.decision_id
            where b.merchant_id=?
            """;

    Map<UUID,Stock> availableFor(UUID profile, List<UUID> ids) {
        long owner=scope.profile(profile).merchantId();
        var result=new HashMap<UUID,Stock>();
        db.sql(STOCK_SQL.replace("b.merchant_id=?", "b.merchant_id=:owner") + """
             and u.id in (:ids) and a.id is null and ((u.state='AVAILABLE' and u.reserved_profile_id is null)
                 or (u.state='RESERVED' and u.reserved_profile_id=:profile))
            """).param("owner",owner).param("ids",ids).param("profile",profile)
                .query(MerchantPurchases::mapStock).list().forEach(s -> result.put(s.unit().stockUnitId(),s));
        return result;
    }

    private Stock readStock(long owner, UUID id) {
        return db.sql(STOCK_SQL + " and u.id=?").params(owner,id).query(MerchantPurchases::mapStock)
                .optional().orElseThrow(() -> new Conflict("PURCHASE_STOCK"));
    }

    private static Stock mapStock(java.sql.ResultSet r, int row) throws java.sql.SQLException {
        return new Stock(new Selection(r.getObject("id",UUID.class),r.getLong("revision")),
                r.getObject("batch_id",UUID.class),r.getObject("trip_id",Long.class),
                r.getObject("purchase_line_id",UUID.class),r.getInt("ordinal_no"),item(r),
                r.getObject("purchased_at",OffsetDateTime.class).toInstant(),
                new Piece(r.getBigDecimal("original_cost"),r.getBigDecimal("grams")),r.getString("state"),
                r.getObject("allocation_id",UUID.class),r.getObject("order_id",Long.class),r.getObject("line_id",Long.class));
    }

    private static Item item(java.sql.ResultSet r) throws java.sql.SQLException {
        return new Item(r.getString("product_id"),r.getString("spec"),r.getString("sale_unit"),
                r.getString("currency"),Mode.valueOf(r.getString("price_mode")));
    }

    /** D2/D3/D4 acquire order/request locks first. No independent inventory or package identity. */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<Stock> lockStock(List<Selection> selections) {
        long owner = scope.merchant().merchantId();
        var sorted = new TreeMap<UUID,Long>();
        for (var s : selections) {
            check(s.stockUnitId() != null && sorted.put(s.stockUnitId(),s.revision()) == null, "PURCHASE_DUPLICATE");
        }
        var result = new ArrayList<Stock>();
        sorted.forEach((id, revision) -> {
            db.sql("""
                select u.id from bb_stock_unit u where u.id=? and exists
                (select 1 from bb_purchase_line l join bb_purchase_batch b on b.id=l.batch_id
                 where l.id=u.purchase_line_id and b.merchant_id=?) for update
                """).params(id,owner).query(UUID.class).optional().orElseThrow(() -> new Conflict("PURCHASE_STOCK"));
            var stock = readStock(owner,id);
            check(stock.unit().revision() == revision, "PURCHASE_STALE " + id);
            result.add(stock);
        });
        return List.copyOf(result);
    }

    @Transactional
    public Decision apply(UUID key, Change input) {
        long owner = scope.merchant().merchantId();
        return operations.execute(APPLY,key,input,() -> allocate(owner,key,input,false,false),d -> scope.order(d.target().orderId()));
    }

    @Transactional(readOnly = true)
    public Decision decisionResult(UUID key) {
        return operations.result(APPLY,key,d -> scope.order(d.target().orderId()));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    Decision moveStock(UUID key, Change input, boolean release) {
        return allocate(scope.merchant().merchantId(),key,input,release,true);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    int committed(OrderLineRef.Key source) {
        long owner=scope.merchant().merchantId();
        return db.sql("""
            select coalesce(sum(d.shortage),0) + coalesce(sum((select count(*) from bb_purchase_allocation a
              where a.decision_id=d.id)),0) from bb_purchase_decision d
            where d.merchant_id=? and d.order_id=? and d.line_id=?
            """).params(owner,source.orderId(),source.lineId()).query(Integer.class).single();
    }

    private Decision allocate(long owner, UUID key, Change input, boolean release, boolean custody) {
        var t = input.target();
        check(t != null && input.shortage() >= 0 && input.units().size() <= 500
                && (!input.units().isEmpty() || input.shortage() > 0), "PURCHASE_QUANTITY");
        if (input.shortage() > 0) check(input.reason() != null && !input.reason().isBlank()
                && input.reason().length() <= 500, "PURCHASE_REASON");
        var ref = references.requireActive(t.orderId(),t.lineId());
        var order = entities.find(OrderHeader.class,t.orderId());
        admit(owner,order.getTripId());
        check(eligible(order) && Objects.equals(order.getOrderRevision(),t.orderRevision()), "PURCHASE_ORDER");
        var snapshot = snapshots(owner,order.getTripId(),t).stream().findFirst()
                .orElseThrow(() -> new Conflict("PURCHASE_SNAPSHOT"));
        check(snapshot.draftId().equals(ref.draftId()) && snapshot.source().toString().equals(ref.draftLineId())
                && matches(order,snapshot), "PURCHASE_MISMATCH");
        var before = snapshot.balance();
        check(t.revision() == snapshot.revision(), "PURCHASE_REVISION");
        check(release || (long)input.units().size() + input.shortage() <= before.pending(), "PURCHASE_EXCESS");
        var locked = lockStock(input.units());
        UUID decision = UUID.randomUUID();
        db.sql("""
            insert into bb_purchase_decision(id,merchant_id,operation_id,order_id,line_id,order_revision,revision,shortage,reason)
            values (?,?,?,?,?,?,?,?,?)
            """).params(decision,owner,key,t.orderId(),t.lineId(),t.orderRevision(),t.revision()+1,
                input.shortage(),input.reason()).update();
        var ids = new LinkedHashMap<UUID,UUID>();
        for (var stock : locked) {
            UUID id = stock.unit().stockUnitId();
            if (release) {
                check("ALLOCATED".equals(stock.state()) && stock.allocationId() != null
                        && Objects.equals(stock.orderId(),t.orderId()) && Objects.equals(stock.lineId(),t.lineId()),
                        "PURCHASE_UNAVAILABLE " + id);
                check(db.sql("""
                    insert into bb_stock_release(allocation_id,decision_id,stock_unit_id,release_decision_id)
                    select id,decision_id,stock_unit_id,? from bb_purchase_allocation where id=? and stock_unit_id=?
                    """).params(decision,stock.allocationId(),id).update() == 1, "PURCHASE_RELEASE");
                check(db.sql("delete from bb_purchase_allocation where id=? and stock_unit_id=?")
                        .params(stock.allocationId(),id).update() == 1, "PURCHASE_RELEASE");
                ids.put(id,stock.allocationId());
                continue;
            }
            check(stock.item().equals(snapshot.item()) && stock.allocationId() == null
                    && ("AVAILABLE".equals(stock.state()) || custody && "RESERVED".equals(stock.state())
                        && db.sql("select id from bb_stock_unit where id=? and reserved_profile_id=?")
                            .params(id,order.getMerchantProfileId()).query(UUID.class).optional().isPresent()),
                    "PURCHASE_UNAVAILABLE " + id);
            check(db.sql("""
                update bb_stock_unit set state='ALLOCATED',revision=revision+1
                where id=? and revision=? and state=?
                """).params(id,stock.unit().revision(),stock.state()).update() == 1, "PURCHASE_STALE " + id);
            UUID allocation = UUID.randomUUID();
            db.sql("insert into bb_purchase_allocation(id,decision_id,stock_unit_id) values (?,?,?)")
                    .params(allocation,decision,id).update();
            ids.put(id,allocation);
        }
        return new Decision(decision,new Target(t.orderId(),t.lineId(),t.orderRevision(),t.revision()+1),
                new Balance(before.requested(),before.allocated()+(release ? -ids.size() : ids.size()),before.shortage()+input.shortage()),Map.copyOf(ids));
    }

    private record Snapshot(long orderId, long lineId, UUID draftId, UUID source, UUID profile,
                            Item item, long revision, Balance balance, boolean priced) {}

    // Sum shortage independently of the one-to-many allocation join.
    private List<Snapshot> snapshots(long owner, long trip, Target only) {
        return snapshots(owner,trip,only,null);
    }

    record Need(Item item,Target target,int pending,boolean priced) {}

    List<Need> needs(long trip, UUID profile) {
        var result=new ArrayList<Need>();
        for (var s : snapshots(scope.legacyTrip(trip).merchantId(),trip,null,profile)) {
            var order=entities.find(OrderHeader.class,s.orderId());
            if (!eligible(order) || !Objects.equals(order.getTripId(),trip) || !matches(order,s)
                    || s.balance().pending()==0) continue;
            result.add(new Need(s.item(),new Target(s.orderId(),s.lineId(),order.getOrderRevision(),s.revision()),
                    s.balance().pending(),s.priced()));
        }
        return result;
    }

    private List<Snapshot> snapshots(long owner, long trip, Target only, UUID profile) {
        var sql = """
            select s.*,d.profile_id,%s as requested,
                (select coalesce(max(x.revision),0) from bb_purchase_decision x
                    where x.order_id=s.order_id and x.line_id=s.line_id) as current_rev,
                (select coalesce(sum(x.shortage),0) from bb_purchase_decision x
                    where x.order_id=s.order_id and x.line_id=s.line_id) as missing,
                (select count(*) from bb_purchase_decision x join bb_purchase_allocation a on a.decision_id=x.id
                    where x.order_id=s.order_id and x.line_id=s.line_id) as assigned
            from bb_draft_order_snapshot s
            join bb_order_line_ref r on r.order_id=s.order_id and r.line_id=s.line_id and r.draft_id=s.draft_id
                and r.draft_line_id=cast(s.draft_line_id as varchar(128))
            join bb_merchant_multi_draft d on d.id=s.draft_id and d.order_id=s.order_id and d.merchant_id=r.merchant_id
            where d.merchant_id=:owner and d.trip_id=:trip and d.state='SUBMITTED' and r.inactive=false
            """.formatted(MerchantAmendments.QUANTITY);
        if (profile!=null) sql += " and d.profile_id=:profile";
        if (only != null) sql += " and s.order_id=:orderId and s.line_id=:lineId";
        var query = db.sql(sql+" order by s.order_id,s.line_id").param("owner",owner).param("trip",trip);
        if (profile!=null) query.param("profile",profile);
        if (only != null) query.param("orderId",only.orderId()).param("lineId",only.lineId());
        return query.query((r,n) -> new Snapshot(r.getLong("order_id"),r.getLong("line_id"),
                r.getObject("draft_id",UUID.class),r.getObject("draft_line_id",UUID.class),
                r.getObject("profile_id",UUID.class),item(r),r.getLong("current_rev"),
                new Balance(r.getInt("requested"),r.getInt("assigned"),r.getInt("missing")),
                r.getBigDecimal("manual_rate")!=null || r.getBigDecimal("snapshot_rate")!=null)).list();
    }

    private boolean eligible(OrderHeader order) {
        return order.getStatus() == OrderStatus.CONFIRMED && !order.isHeld() && order.getTripId() != null
                && order.getPaymentStatus() == PaymentStatus.UNPAID && order.getBillingConfirmedAt() == null
                && order.getReceiptConfirmedAt() == null && order.getDeliveryStatus() == DeliveryStatus.PENDING_DELIVERY;
    }

    private boolean matches(OrderHeader order, Snapshot s) {
        var lines = order.getLines().stream().filter(l -> Objects.equals(l.getId(),s.lineId())).toList();
        if (lines.size() != 1 || !s.profile().equals(order.getMerchantProfileId())) return false;
        var line = lines.get(0);
        var item = s.item();
        return !line.isPickingConfirmed() && line.getPurchasedQuantity() == 0
                && item.productId().equals(line.getSkuId()) && item.unit().equals(line.getSaleUnit())
                && item.currency().equals(order.getCurrency()) && item.currency().equals(line.getCurrency())
                && s.balance().requested() == line.getQuantity() && s.balance().pending() >= 0;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<Summary> demand(long trip) {
        long owner = scope.legacyTrip(trip).merchantId();
        var groups = new LinkedHashMap<Item,List<Demand>>();
        var sources = new HashMap<UUID,MerchantMultiDrafts.Draft>();
        for (var s : snapshots(owner,trip,null)) {
            var order = entities.find(OrderHeader.class,s.orderId());
            if (!eligible(order) || !Objects.equals(order.getTripId(),trip) || !matches(order,s)) continue;
            var draft = sources.computeIfAbsent(s.draftId(),drafts::get);
            var source = draft.content().lines().stream().filter(l -> l.draftLineId().equals(s.source()))
                    .findFirst().orElse(null);
            if (source == null && db.sql("""
                    select 1 from bb_order_amendment where order_id=? and line_id=? and before_qty=0
                    """).params(s.orderId(),s.lineId()).query(Integer.class).optional().isEmpty())
                throw new Conflict("PURCHASE_SOURCE");
            var descriptions = source == null ? List.<MerchantMultiDrafts.Fragment>of() : draft.content().fragments().stream()
                    .filter(f -> source.fragmentIds().contains(f.fragmentId())).toList();
            var target = new Target(s.orderId(),s.lineId(),order.getOrderRevision(),s.revision());
            groups.computeIfAbsent(s.item(),ignored -> new ArrayList<>())
                    .add(new Demand(target,s.profile(),descriptions,s.balance()));
        }
        return groups.entrySet().stream().map(entry -> {
            var rows = entry.getValue();
            var total = rows.stream().map(Demand::balance).reduce(new Balance(0,0,0),
                    (a,b) -> new Balance(Math.addExact(a.requested(),b.requested()),
                            Math.addExact(a.allocated(),b.allocated()),Math.addExact(a.shortage(),b.shortage())));
            return new Summary(entry.getKey(),total,List.copyOf(rows));
        }).toList();
    }
}

package com.bobbuy.service;

import com.bobbuy.service.MerchantSharePricing.*;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Internal only. D and E must participate in the same order locking protocol as C2. */
@Service
public class MerchantPriceRevisions {
    public record Line(long orderId, long lineId, String productId, Basis basis, int quantity) {}
    public record Unit(UUID allocationId, UUID stockUnitId, long version, BigDecimal grams,
                       Allocation verifiedPayment, String receiptIssue) {
        public Unit(UUID allocationId, UUID stockUnitId, long version, BigDecimal grams, Allocation verifiedPayment) {
            this(allocationId, stockUnitId, version, grams, verifiedPayment, null);
        }
    }
    public record Supply(List<Unit> units, int shortage, Rate merchantRate) {
        public Supply { units = List.copyOf(units); }
    }
    /** Server adapter validates identity, item, currency and receipt reconciliation under the order lock. */
    public interface EvidenceProvider {
        Supply current(long merchantId, Line line);
        /** After the order lock, before reading the evidence used by a write. */
        default void lockTarget(Target target) {}
    }

    public record Target(long orderId, long lineId, UUID allocationId, long revision, long evidenceVersion) {}
    public enum Action { REFRESH, MANUAL, CONFIRM, BILL }
    public record Edit(Target target, BigDecimal rate, boolean packageTotal, String reason) {}
    private record Command(Action action, Edit edit, String statementRef) {}
    public record Receipt(long orderId, long lineId, UUID allocationId, long revision) {}
    public record Evidence(Unit unit, Rate merchantRate, Manual override, Detail detail) {}
    public record Audit(long revision, long actor, OffsetDateTime at, UUID operationId,
                        Action action, String reason, Evidence evidence) {}
    public record Item(Target target, Evidence evidence, boolean needsRefresh) {
        public boolean gift() { return evidence.detail.state() == State.GIFT; }
        public boolean billable() {
            return !needsRefresh && evidence.detail.eligibleForStatement();
        }
    }
    public record OrderPrices(Currency currency, List<Item> items, BigDecimal knownAmount,
                              int pendingCount, int estimatedCount, int shortageCount) {
        public OrderPrices { items = List.copyOf(items); }
        public boolean amountComplete() {
            return pendingCount == 0 && estimatedCount == 0 && items.stream().noneMatch(Item::needsRefresh);
        }
        public boolean legacySettlementAllowed() { return false; }
        public String pricingVersion() { return "C2_V1"; }
    }
    public static class Conflict extends RuntimeException {
        Conflict(String message) { super(message); }
    }

    private record Placement(Line line, Rate snapshot, Manual initial) {}
    private static final MerchantOperations.Operation<Command, Receipt> OP =
            new MerchantOperations.Operation<>("price-revision", Receipt.class);
    private final JdbcClient db;
    private final MerchantWorkScope scope;
    private final MerchantOperations operations;
    private final OrderLineReferences refs;
    private final Optional<EvidenceProvider> provider;
    private final ObjectMapper json;

    public MerchantPriceRevisions(JdbcClient db, MerchantWorkScope scope, MerchantOperations operations,
                                  OrderLineReferences refs, Optional<EvidenceProvider> provider, ObjectMapper json) {
        this.db = db;
        this.scope = scope;
        this.operations = operations;
        this.refs = refs;
        this.provider = provider;
        this.json = json;
    }

    @Transactional
    public Receipt revise(UUID id, Edit edit) {
        if (edit.rate == null && edit.packageTotal) throw new Conflict("Missing package price");
        return execute(id, new Command(edit.rate == null ? Action.REFRESH : Action.MANUAL, edit, null));
    }

    @Transactional
    public Receipt confirm(UUID id, Target target, String reason) {
        return execute(id, new Command(Action.CONFIRM, new Edit(target, null, false, reason), null));
    }

    /** E calls this inside the statement transaction, after checking its own eligibility rules. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Receipt bill(UUID id, Target target, String statementRef) {
        if (blank(statementRef)) throw new Conflict("Missing statement");
        return execute(id, new Command(Action.BILL, new Edit(target, null, false, "statement"), statementRef));
    }

    private Receipt execute(UUID id, Command command) {
        Edit edit = command.edit;
        Target t = edit.target;
        if (id == null || t.allocationId == null || blank(edit.reason) || edit.reason.length() > 500)
            throw new Conflict("Missing target, reason or operation ID");
        return operations.execute(OP, id, command, () -> {
            refs.requireActive(t.orderId, t.lineId);
            long merchant = scope.order(t.orderId).merchantId();
            provider.ifPresent(source -> source.lockTarget(t));
            OrderPrices result = load(t.orderId, merchant, command, id);
            Item current = result.items.stream()
                    .filter(i -> t.equals(i.target)).findFirst().orElseThrow(() -> new Conflict("Stale target"));
            return append(id, merchant, command, current.evidence, result.currency);
        }, receipt -> scope.order(receipt.orderId));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public OrderPrices prices(long orderId) {
        return load(orderId, scope.order(orderId).merchantId(), null, null);
    }

    @Transactional(readOnly = true)
    public Receipt result(UUID id) {
        return operations.result(OP,id,r -> scope.order(r.orderId()));
    }

    @Transactional(readOnly = true)
    public List<Audit> history(long orderId, long lineId, UUID allocationId) {
        long merchant = scope.order(orderId).merchantId();
        return db.sql("""
            select * from bb_merchant_price_revision
            where merchant_id=? and order_id=? and line_id=? and allocation_id=? order by revision
            """).params(merchant, orderId, lineId, allocationId).query(this::audit).list();
    }

    private OrderPrices load(long order, long merchant, Command command, UUID operation) {
        var rows = db.sql("""
            select r.line_id,r.merchant_id,s.*,%s as requested,r.draft_line_id as origin_line,r.draft_id as origin_draft
            from bb_order_line_ref r left join bb_draft_order_snapshot s
                on r.order_id=s.order_id and r.line_id=s.line_id
            where r.order_id=? and not r.inactive order by r.line_id
            """.formatted(MerchantAmendments.QUANTITY)).param(order).query((rs, n) -> placement(rs, merchant)).list();
        if (rows.isEmpty()) throw new Conflict("No active placement");
        Currency currency = rows.get(0).line.basis.currency();
        Map<UUID, Audit> latest = new HashMap<>();
        db.sql("""
            select * from bb_merchant_price_revision where merchant_id=? and order_id=? order by revision
            """).params(merchant, order).query(this::audit).list()
                .forEach(a -> latest.put(a.evidence.unit.allocationId, a));
        // Only a server-recorded V87 decision overrides the pricing chain. Never infer from zero.
        Set<Long> gifts = db.sql("select line_id from bb_draft_order_gift where order_id=?")
                .param(order).query(Long.class).set();
        if (command != null && gifts.contains(command.edit.target.lineId))
            throw new Conflict("GIFT_NOT_CHARGEABLE");
        var items = new ArrayList<Item>();
        var allocations = new HashSet<UUID>();
        var stock = new HashSet<UUID>();
        int shortages = 0;
        for (Placement p : rows) {
            Line line = p.line;
            boolean gift = gifts.contains(line.lineId);
            Supply supply = provider.map(v -> Objects.requireNonNull(v.current(merchant, line)))
                    .orElseGet(() -> new Supply(List.of(), 0, null));
            int remaining = line.quantity - supply.units.size() - supply.shortage;
            if (!line.basis.currency().equals(currency) || remaining < 0 || supply.shortage < 0)
                throw new Conflict("Invalid supply");
            shortages += supply.shortage;
            for (Unit u : supply.units) {
                if (u.allocationId == null || u.stockUnitId == null || !allocations.add(u.allocationId)
                        || !stock.add(u.stockUnitId) || u.version < 0)
                    throw new Conflict("Invalid allocation");
                Audit old = latest.remove(u.allocationId);
                items.add(gift ? gift(line, u, u.allocationId.toString())
                        : resolve(p, supply.merchantRate, u, u.allocationId.toString(), old, command, operation));
            }
            for (int i = 0; i < remaining; i++)
                items.add(gift ? gift(line, null, "pending-" + i)
                        : resolve(p, null, null, "pending-" + i, null, null, null));
        }
        // V84 keeps released shares for audit only. A missing live or billed share is still fatal.
        for (var lost : latest.values()) {
            var evidence = lost.evidence();
            if (evidence.detail().state() == State.BILLED || db.sql("""
                    select r.allocation_id from bb_stock_release r
                    join bb_purchase_decision d on d.id=r.decision_id
                    where d.merchant_id=? and d.order_id=? and d.line_id=?
                      and r.allocation_id=? and r.stock_unit_id=?
                      and not exists (select 1 from bb_purchase_allocation a where a.id=r.allocation_id)
                    """).params(merchant,order,evidence.detail().key().lineId(),evidence.unit().allocationId(),
                        evidence.unit().stockUnitId()).query(UUID.class).optional().isEmpty())
                throw new Conflict("Missing previously priced allocation");
        }
        BigDecimal known = items.stream().allMatch(Item::gift) ? BigDecimal.ZERO : null;
        int pending = 0;
        int estimated = 0;
        for (Item item : items) {
            Detail d = item.evidence.detail;
            if (d.state() == State.PENDING) pending++;
            if (d.state() == State.ESTIMATED) estimated++;
            if (d.finalPrice() != null) {
                BigDecimal amount = d.finalPrice().amount();
                known = known == null ? amount : known.add(amount);
            }
        }
        return new OrderPrices(currency, items, known, pending, estimated, shortages);
    }

    private Item gift(Line line, Unit unit, String shareId) {
        var key = new Key(line.orderId, line.lineId, shareId);
        var target = unit == null ? null : new Target(line.orderId, line.lineId, unit.allocationId, 0, unit.version);
        var detail = new Detail(key, null, null, State.GIFT, null, null, null);
        return new Item(target, new Evidence(unit, null, null, detail), false);
    }

    private Item resolve(Placement p, Rate merchant, Unit unit, String shareId, Audit old,
                         Command command, UUID operation) {
        Line line = p.line;
        Basis basis = line.basis;
        Key key = new Key(line.orderId, line.lineId, shareId);
        Target target = unit == null ? null : new Target(line.orderId, line.lineId, unit.allocationId,
                old == null ? 0 : old.revision, unit.version);
        boolean writing = command != null && command.edit.target.equals(target);
        boolean review = unit != null && unit.receiptIssue != null;
        if (writing && review) throw new Conflict(unit.receiptIssue);
        Detail prior = old == null ? null : old.evidence.detail;
        if (prior != null && (!prior.key().equals(key) || !old.evidence.unit.stockUnitId.equals(unit.stockUnitId)
                || old.evidence.unit.version > unit.version)) throw new Conflict("Allocation changed");
        boolean frozen = prior != null && (prior.state() == State.CONFIRMED || prior.state() == State.BILLED);
        Previous previous = prior == null || prior.finalPrice() == null ? null
                : new Previous(key, basis, prior.finalPrice(), frozen, prior.statementRef());
        Manual override = old == null ? null : old.evidence.override;
        if (writing && command.action == Action.MANUAL) {
            BigDecimal rate = command.edit.rate;
            if (frozen || rate.signum() <= 0 || rate.scale() > 8 || rate.precision() - rate.scale() > 16)
                throw new Conflict("Frozen or invalid rate");
            override = new Manual(new Rate(basis, rate, operation.toString()), command.edit.packageTotal,
                    command.edit.reason);
        }
        Allocation paid = unit == null ? null : unit.verifiedPayment;
        if (paid != null && (!basis.equals(paid.basis()) || !key.equals(paid.key()) || blank(paid.receiptRef())
                || paid.paid() == null || paid.paid().signum() <= 0
                || paid.paid().stripTrailingZeros().scale() > basis.currency().getDefaultFractionDigits()))
            throw new Conflict("Unusable payment");
        Share share = new Share(key, basis, 1, unit == null ? null : unit.grams, paid,
                p.snapshot, merchant, override == null ? p.initial : override, previous);
        Detail detail = MerchantSharePricing.calculate(basis.currency(), List.of(share)).details().get(0);
        // Only an automatic C estimate depends on the current catalog token. For
        // protected prices expose the live difference without invalidating the sale.
        boolean catalogChanged = old != null && !Objects.equals(old.evidence.merchantRate, merchant)
                && (detail.defaultPrice() == null || detail.defaultPrice().source() == Source.MERCHANT);
        boolean stale = review || old == null || !old.evidence.unit.equals(unit)
                || (catalogChanged && !frozen && share.manual() == null);
        if (writing && command.action == Action.MANUAL && detail.finalPrice() == null)
            throw new Conflict("Unusable manual price");
        if (writing && (command.action == Action.CONFIRM || command.action == Action.BILL)) {
            State expected = command.action == Action.CONFIRM ? State.ESTIMATED : State.CONFIRMED;
            if (stale || prior.state() != expected || !Objects.equals(prior.finalPrice(), detail.finalPrice()))
                throw new Conflict("Refresh or review price first");
            detail = new Detail(key, detail.defaultPrice(), detail.finalPrice(),
                    command.action == Action.CONFIRM ? State.CONFIRMED : State.BILLED,
                    null, detail.difference(), command.statementRef);
        } else if (!writing && !stale && !catalogChanged) {
            detail = prior;
        }
        return new Item(target, new Evidence(unit, merchant, override, detail), stale);
    }

    private Placement placement(ResultSet rs, long merchant) throws SQLException {
        if (merchant != rs.getLong("merchant_id") || rs.getObject("draft_id") == null
                || !rs.getObject("draft_id").equals(rs.getObject("origin_draft"))
                || !rs.getString("draft_line_id").equals(rs.getString("origin_line")))
            throw new Conflict("Invalid placement");
        Basis basis = new Basis(Currency.getInstance(rs.getString("currency")), rs.getString("spec"),
                rs.getString("sale_unit"), Mode.valueOf(rs.getString("price_mode")));
        Line line = new Line(rs.getLong("order_id"), rs.getLong("line_id"), rs.getString("product_id"),
                basis, rs.getInt("requested"));
        BigDecimal b = rs.getBigDecimal("snapshot_rate");
        BigDecimal manual = rs.getBigDecimal("manual_rate");
        return new Placement(line, b == null ? null : new Rate(basis, b, rs.getString("quote_ref")),
                manual == null ? null : new Manual(new Rate(basis, manual, rs.getString("draft_line_id")), false, null));
    }

    private Receipt append(UUID id, long merchant, Command command, Evidence evidence, Currency currency) {
        Target t = command.edit.target;
        Detail detail = evidence.detail;
        try {
            db.sql("""
                insert into bb_merchant_price_revision
                (order_id,line_id,allocation_id,revision,merchant_id,operation_id,actor_id,action,reason,
                 currency,minor_digits,state,amount,evidence_json) values (?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                """).params(t.orderId, t.lineId, t.allocationId, t.revision + 1, merchant, id, merchant,
                    command.action.name(), command.edit.reason, currency.getCurrencyCode(),
                    currency.getDefaultFractionDigits(), detail.state().name(),
                    detail.finalPrice() == null ? null : detail.finalPrice().amount(),
                    json.writeValueAsString(evidence)).update();
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Cannot save pricing evidence", ex);
        }
        return new Receipt(t.orderId, t.lineId, t.allocationId, t.revision + 1);
    }

    private Audit audit(ResultSet rs, int index) throws SQLException {
        try {
            return new Audit(rs.getLong("revision"), rs.getLong("actor_id"),
                    rs.getObject("recorded_at", OffsetDateTime.class), rs.getObject("operation_id", UUID.class),
                    Action.valueOf(rs.getString("action")), rs.getString("reason"),
                    json.readValue(rs.getString("evidence_json"), Evidence.class));
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Cannot read pricing evidence", ex);
        }
    }

    private static boolean blank(String value) { return value == null || value.isBlank(); }
}

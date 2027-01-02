package com.bobbuy.service;

import com.bobbuy.model.Product;
import com.bobbuy.model.Trip;
import com.bobbuy.service.MerchantOperations.Operation;
import com.bobbuy.service.MerchantPurchases.*;
import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** D3. Each live V77 allocation identifies one sale unit in every projection. */
@Service
public class MerchantPicking {
    @Service
    static class Admission {
        private final TripAdmission trips;
        Admission(TripAdmission trips) { this.trips = trips; }
        boolean allowed(long merchant, long trip) { return trips.effectiveMode(trip) == TripAdmission.Mode.ACTIVE; }
        void requireActive(long trip) { trips.requireActive(trip); }
    }
    /** Server-side C/D2/E adapter. Absence of a price decision never grants delivery. */
    public interface Evidence {
        Facts current(Stock stock);
    }
    public enum Receipt { UNKNOWN, MISSING, MATCHED, DISPUTED }
    public record Facts(Receipt receipt, boolean priceConfirmed, boolean frozen) {}
    public enum State { READY, PICKED, DIFFERENCE, FROZEN }
    public record Token(long tripId, UUID profileId, Target target, UUID allocationId,
                        Selection unit, long reviewRevision) {}
    public record Change(Token token, boolean picked) {}
    public record Portion(Token token, UUID purchaseLineId, UUID packageId, BigDecimal grams,
                          Receipt receipt, State state, boolean priceConfirmed, boolean deliverable) {}
    public record Row(Demand demand, Item item, String categoryId, List<Portion> portions) {}
    public record Board(List<Row> rows) {
        public Map<UUID,List<Row>> byPerson() { return group(r -> r.demand().profileId()); }
        public Map<String,List<Row>> byCategory() { return group(Row::categoryId); }
        public Map<Item,List<Row>> byItem() { return group(Row::item); }
        private <K> Map<K,List<Row>> group(Function<Row,K> key) {
            return rows.stream().collect(Collectors.groupingBy(key, LinkedHashMap::new, Collectors.toUnmodifiableList()));
        }
    }
    public static class Conflict extends RuntimeException {
        Conflict(String reason, UUID allocation) { super(reason + " " + allocation); }
    }

    private static final Operation<Change,Change> REVIEW = new Operation<>("pick-review",Change.class);
    private final MerchantPurchases purchases;
    private final MerchantWorkScope scope;
    private final OrderLineReferences references;
    private final MerchantOperations operations;
    private final JdbcClient db;
    private final EntityManager entities;
    private final Admission admission;
    private final Evidence evidence;

    public MerchantPicking(MerchantPurchases purchases, MerchantWorkScope scope, OrderLineReferences references,
            MerchantOperations operations, JdbcClient db, EntityManager entities,
            Admission admission, Evidence evidence) {
        this.purchases = purchases;
        this.scope = scope;
        this.references = references;
        this.operations = operations;
        this.db = db;
        this.entities = entities;
        this.admission = admission;
        this.evidence = evidence;
    }

    boolean admitted(long owner, long trip) {
        return admission.allowed(owner,trip);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Board board(long tripId) {
        long owner = scope.legacyTrip(tripId).merchantId();
        Trip trip = entities.find(Trip.class,tripId);
        boolean frozen = !admitted(owner,tripId) || trip.isDeleted() || trip.getStatus() == null || trip.isSettlementFrozen();
        var rows = new ArrayList<Row>();
        for (var summary : purchases.demand(tripId)) {
            Product product = entities.find(Product.class,summary.item().productId());
            String category = product != null && Objects.equals(product.getMerchantId(),owner)
                    ? product.getCategoryId() : null;
            for (var demand : summary.households()) {
                var t = demand.target();
                var stocks = purchases.allocations(t.orderId(),t.lineId());
                if (stocks.size() != demand.balance().allocated()) throw new Conflict("PICK_COUNT",null);
                var portions = stocks.stream().map(s -> portion(owner,tripId,demand,s,
                        frozen || !summary.item().equals(s.item())).portion()).toList();
                rows.add(new Row(demand,summary.item(),Objects.requireNonNullElse(category,""),portions));
            }
        }
        return new Board(List.copyOf(rows));
    }

    boolean removable(long owner, long trip, Demand demand, Stock stock) {
        return admission.isPresent() && admission.get().allowed(owner,trip)
                && portion(owner,trip,demand,stock,false).portion().state()==State.READY;
    }

    private record Review(long revision, UUID stock, long stockRevision, BigDecimal grams, boolean picked) {
        boolean matches(Stock s) {
            return stock.equals(s.unit().stockUnitId()) && stockRevision == s.unit().revision()
                    && Objects.equals(grams,s.piece().grams());
        }
    }
    private record Current(Portion portion, boolean lastPicked) {}

    private Current portion(long owner, long trip, Demand demand, Stock s, boolean frozen) {
        var last = db.sql("""
            select revision,stock_unit_id,stock_revision,grams,picked from bb_pick_review
            where merchant_id=? and allocation_id=? order by revision desc limit 1
            """).params(owner,s.allocationId()).query((r,n) -> new Review(r.getLong(1),r.getObject(2,UUID.class),
                r.getLong(3),r.getBigDecimal(4),r.getBoolean(5))).optional().orElse(null);
        var facts = evidence.current(s);
        var token = new Token(trip,demand.profileId(),demand.target(),s.allocationId(),s.unit(),
                last == null ? 0 : last.revision());
        boolean picked = last != null && last.picked();
        State state = State.READY;
        if (frozen || facts.frozen() || !"ALLOCATED".equals(s.state())) state = State.FROZEN;
        else if (picked) state = last.matches(s) ? State.PICKED : State.DIFFERENCE;
        return new Current(new Portion(token,s.purchaseLineId(),s.packageId(),s.piece().grams(),facts.receipt(),
                state,facts.priceConfirmed(),state == State.PICKED && facts.priceConfirmed()),picked);
    }

    @Transactional
    public Change review(UUID operationId, Change input) {
        return operations.execute(REVIEW,operationId,input,() -> append(operationId,input),this::authorize);
    }

    @Transactional(readOnly = true)
    public Change result(UUID operationId) {
        return operations.result(REVIEW,operationId,this::authorize);
    }

    private void authorize(Change result) {
        scope.order(result.token().target().orderId());
    }

    private Change append(UUID key, Change input) {
        var token = input.token();
        var current = lock(token);
        if (input.picked() == current.lastPicked() && current.portion().state() != State.DIFFERENCE)
            throw new Conflict("PICK_UNCHANGED",token.allocationId());
        var t = token.target();
        long revision = Math.incrementExact(token.reviewRevision());
        db.sql("""
            insert into bb_pick_review(merchant_id,allocation_id,revision,operation_id,trip_id,profile_id,
                order_id,line_id,order_revision,decision_revision,stock_unit_id,stock_revision,grams,picked)
            values (?,?,?,?,?,?,?,?,?,?,?,?,?,?)
            """).params(scope.merchant().merchantId(),token.allocationId(),revision,key,token.tripId(),token.profileId(),
                t.orderId(),t.lineId(),t.orderRevision(),t.revision(),token.unit().stockUnitId(),token.unit().revision(),
                current.portion().grams(),input.picked()).update();
        return new Change(new Token(token.tripId(),token.profileId(),t,token.allocationId(),token.unit(),revision),
                input.picked());
    }

    /** F must commit the delivery in this same transaction. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void requireDeliverable(Token token) {
        if (!lock(token).portion().deliverable()) throw new Conflict("PICK_NOT_DELIVERABLE",token.allocationId());
    }

    /** D4 must archive and release in this transaction. Even invalidated picks require explicit undo. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void requireRemovable(Token token) {
        if (lock(token).lastPicked()) throw new Conflict("PICK_UNDO_REQUIRED",token.allocationId());
    }

    private Current lock(Token token) {
        long owner = scope.merchant().merchantId();
        var t = token.target();
        admission.requireActive(token.tripId());
        references.requireActive(t.orderId(),t.lineId());
        if (!admitted(owner,token.tripId()))
            throw new Conflict("PICK_DISABLED",token.allocationId());
        var stock = purchases.lockStock(List.of(token.unit())).get(0);
        if (stock.allocationId() == null || !stock.allocationId().equals(token.allocationId())
                || !Objects.equals(stock.orderId(),t.orderId()) || !Objects.equals(stock.lineId(),t.lineId()))
            throw new Conflict("PICK_ALLOCATION",token.allocationId());
        var demand = purchases.demand(token.tripId()).stream().filter(s -> s.item().equals(stock.item()))
                .flatMap(s -> s.households().stream())
                .filter(d -> d.target().equals(t) && d.profileId().equals(token.profileId()))
                .findFirst().orElseThrow(() -> new Conflict("PICK_TARGET",token.allocationId()));
        var current = portion(owner,token.tripId(),demand,stock,false);
        if (!token.equals(current.portion().token())) throw new Conflict("PICK_STALE",token.allocationId());
        if (current.portion().state() == State.FROZEN) throw new Conflict("PICK_FROZEN",token.allocationId());
        return current;
    }
}

package com.bobbuy.service;

import com.bobbuy.api.response.ApiException;
import com.bobbuy.api.response.ErrorCode;
import com.bobbuy.model.Trip;
import com.bobbuy.model.TripStatus;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import com.bobbuy.repository.OrderHeaderRepository;
import com.bobbuy.repository.ProcurementReceiptRepository;
import com.bobbuy.security.MerchantScope;
import java.util.HashSet;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeSet;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class TripAdmission {
    // Optional isolated test permit. Deployment settings are independently scoped.
    interface SyntheticPermit { boolean includes(long merchant, long trip); }

    public enum Mode { LEGACY, ACTIVE, READ_ONLY }
    private record Parent(TripStatus status, boolean deleted) {
        boolean open() {
            return !deleted && (status == TripStatus.PUBLISHED || status == TripStatus.IN_PROGRESS);
        }
    }
    public record Review(long orders, long lines, long purchased, long invalidLines,
                         long receipts, long reviewed, long payments, long payouts, long batches,
                         long legacyDrafts, long shopReceipts, Mode mode, boolean published) {
        public boolean eligible() {
            return mode == Mode.LEGACY && published && legacyDrafts == 0 && shopReceipts == 0 && orders == 0
                    && receipts == 0 && payments == 0 && payouts == 0 && batches == 0;
        }
    }

    private final EntityManager entities;
    private final JdbcClient db;
    private final OrderHeaderRepository orders;
    private final ProcurementReceiptRepository receipts;
    private final Optional<SyntheticPermit> permit;
    private final MerchantRollout rollout;

    public TripAdmission(JdbcClient db, OrderHeaderRepository orders, ProcurementReceiptRepository receipts,
                         Optional<SyntheticPermit> permit, MerchantRollout rollout, EntityManager entities) {
        this.entities = entities;
        this.db = db;
        this.orders = orders;
        this.receipts = receipts;
        this.permit = permit;
        this.rollout = rollout;
    }

    @Bean
    MerchantDraftSubmission.PieceAdmission draftAdmission() {
        return new MerchantDraftSubmission.PieceAdmission() {
            public boolean allowed(long merchant, MerchantMultiDrafts.Draft draft) {
                return TripAdmission.this.allowed(merchant, draft.tripId());
            }

            public boolean legacy(long merchant, MerchantMultiDrafts.Draft draft) {
                return owner() == merchant && effectiveMode(draft.tripId()) == Mode.LEGACY;
            }
        };
    }

    @Bean
    MerchantPurchases.Admission purchaseAdmission() {
        return (merchant, trip) -> {
            if (trip == null) return stockAllowed(merchant);
            // D1 buy calls admission before its own trip lock. Serialize against V85 stop.
            return permitted(merchant, trip) && parent(merchant, trip, true).open()
                    && mode(merchant, trip) == Mode.ACTIVE;
        };
    }

    public boolean standaloneStockAllowed() {
        return rollout.stockEnabled(owner());
    }

    private boolean stockAllowed(long merchant) {
        return rollout.stockEnabled(merchant) && owner() == merchant;
    }

    // Advisory only. Writes require the parent lock and their own domain checks.
    @Transactional(readOnly = true)
    public Mode effectiveMode(long trip) {
        long merchant = owner();
        Parent row = parent(merchant, trip, false);
        Mode stored = mode(merchant, trip);
        return stored == Mode.ACTIVE && (!row.open() || !permitted(merchant, trip)) ? Mode.READ_ONLY : stored;
    }

    @Transactional
    Optional<Mode> applyConfigured(MerchantRollout.Pair pair) {
        boolean stop = rollout.stoppedTrips().contains(pair);
        if (!stop && !rollout.active.contains(pair)) throw forbidden();
        long merchant = pair.merchant(), trip = pair.trip();
        var found = findParent(merchant, trip, true);
        if (found.isEmpty()) return Optional.empty();
        if (stop) stop(merchant, trip);
        else if (mode(merchant, trip) == Mode.LEGACY && inspect(trip, found.get(), Mode.LEGACY).eligible())
            insert(merchant, trip);
        Mode stored = mode(merchant, trip);
        return Optional.of(stored == Mode.ACTIVE && !found.get().open() ? Mode.READ_ONLY : stored);
    }

    private boolean allowed(long merchant, Long trip) {
        return trip != null && permitted(merchant, trip) && mode(merchant, trip) == Mode.ACTIVE
                && parent(merchant, trip, false).open();
    }

    private boolean permitted(long merchant, long trip) {
        var pair = new MerchantRollout.Pair(merchant, trip);
        return !rollout.stoppedTrips().contains(pair) && (rollout.active.contains(pair)
                || permit.isPresent() && permit.get().includes(merchant, trip)) && owner() == merchant;
    }

    private long owner() {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated()) throw forbidden();
        Long id = MerchantScope.current();
        if (id == null) throw forbidden();
        return id;
    }

    private Parent parent(long merchant, long trip, boolean lock) {
        return findParent(merchant, trip, lock).orElseThrow(this::forbidden);
    }

    private Optional<Parent> findParent(long merchant, long trip, boolean lock) {
        return db.sql("select status,deleted_at from bb_trip where id=? and agent_id=?"
                + (lock ? " for update" : ""))
                .params(trip, merchant).query((rs,n) -> new Parent(
                        TripStatus.valueOf(rs.getString(1)), rs.getTimestamp(2) != null))
                .optional();
    }

    boolean configuredStop(long merchant, long trip) {
        return rollout.stoppedTrips().contains(new MerchantRollout.Pair(merchant, trip));
    }

    private Mode mode(long merchant, long trip) {
        if (configuredStop(merchant, trip)) return Mode.READ_ONLY;
        return db.sql("select merchant_id,mode from bb_merchant_trip_admission where trip_id=?")
                .param(trip).query((rs,n) -> rs.getLong(1) == merchant && "ACTIVE".equals(rs.getString(2))
                        ? Mode.ACTIVE : Mode.READ_ONLY).optional().orElse(Mode.LEGACY);
    }

    /** D2/D3/E/F call before taking child locks, inside the business transaction. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void requireActive(long trip) {
        long merchant = owner();
        // F2 locks all parents in order before D3 checks each parcel. Reuse only a
        // transaction-held write lock, never a cached status or an earlier permit.
        Trip attached = entities.find(Trip.class, trip);
        boolean locked = attached != null && entities.getLockMode(attached) == LockModeType.PESSIMISTIC_WRITE;
        if (!parent(merchant, trip, !locked).open() || !permitted(merchant, trip)
                || mode(merchant, trip) != Mode.ACTIVE) throw disabled();
    }

    // D4 standalone custody bypasses D1 buy. Check existing stock by its persisted batch,
    // including any trip sources, before acquiring request or stock locks.
    void requireCustody(long merchant, java.util.List<MerchantPurchases.Selection> units) {
        if (!stockAllowed(merchant)) throw forbidden();
        if (units.isEmpty()) return;
        if (units.size() > 500) throw forbidden();
        var ids = units.stream().map(MerchantPurchases.Selection::stockUnitId).toList();
        var sources = db.sql("""
                select b.trip_id from bb_stock_unit u
                join bb_purchase_line l on l.id=u.purchase_line_id
                join bb_purchase_batch b on b.id=l.batch_id
                where b.merchant_id=:merchant and u.id in (:ids)
                """).param("merchant",merchant).param("ids", ids)
                .query((rs,n) -> Optional.ofNullable(rs.getObject(1,Long.class))).list();
        if (sources.size() != ids.size()) throw forbidden();
        sources.stream().flatMap(Optional::stream).distinct().sorted().forEach(this::requireActive);
    }

    // D1 validates the target again under the order lock. A stock unit's batch never changes.
    void lockAllocationSources(long merchant, MerchantPurchases.Change change) {
        if (change.target() == null) return;
        // A merchant stock permit must never authorize a tripless order, even for shortages.
        if (stockAllowed(merchant) && db.sql("""
                select id from bb_order_header where id=? and trip_id is not null
                """).param(change.target().orderId()).query(Long.class).optional().isEmpty()) throw disabled();
        var trips = convertedSources(merchant, change.units());
        if (trips.isEmpty()) return;
        Long target = db.sql("""
                select t.id from bb_order_header o join bb_trip t on t.id=o.trip_id
                where o.id=? and t.agent_id=?
                """).params(change.target().orderId(),merchant).query(Long.class).optional().orElseThrow(this::forbidden);
        trips.add(target);
        for (long trip : trips) requireActive(trip);
    }

    void lockMoveSources(long merchant, MerchantStock.Move move) {
        var trips = convertedSources(merchant, move.units());
        if (trips.isEmpty()) return;
        trips.add(move.tripId());
        for (long trip : trips) requireActive(trip);
    }

    private TreeSet<Long> convertedSources(long merchant, java.util.List<MerchantPurchases.Selection> units) {
        if (units.isEmpty() || units.size() > 500) return new TreeSet<>();
        var ids = units.stream().map(MerchantPurchases.Selection::stockUnitId)
                .filter(Objects::nonNull).toList();
        if (ids.isEmpty()) return new TreeSet<>();
        return new TreeSet<>(db.sql("""
                select distinct b.trip_id from bb_stock_unit u
                join bb_purchase_line l on l.id=u.purchase_line_id
                join bb_purchase_batch b on b.id=l.batch_id
                join bb_merchant_trip_admission a on a.trip_id=b.trip_id
                where b.merchant_id=:merchant and u.id in (:ids)
                """).param("merchant",merchant).param("ids",ids).query(Long.class).list());
    }

    // Called only after the existing trip lock. A missing permit also stops previously activated trips.
    void requireWritable(Long trip) {
        if (trip == null || !legacyBlocked(trip)) return;
        if (!allowed(owner(), trip)) throw disabled();
    }

    void requireLegacy(Long trip) {
        if (trip != null && legacyBlocked(trip)) throw disabled();
    }

    private boolean legacyBlocked(long trip) {
        // Shared writers can run without an agent login. Match the locked trip's actual owner.
        for (var pair : rollout.stoppedTrips()) {
            if (pair.trip() == trip && findParent(pair.merchant(), trip, false).isPresent()) return true;
        }
        return db.sql("select trip_id from bb_merchant_trip_admission where trip_id=?")
                .param(trip).query(Long.class).optional().isPresent();
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Review review(long trip) {
        long merchant = owner();
        return inspect(trip, parent(merchant, trip, false), mode(merchant, trip));
    }

    private Review inspect(long trip, Parent parent, Mode mode) {
        var headers = orders.findByTripId(trip);
        long lines = 0, purchased = 0, invalid = 0;
        for (var order : headers) {
            var ids = new HashSet<Long>();
            for (var line : order.getLines()) {
                lines++;
                if (line == null || line.getId() == null || !ids.add(line.getId())
                        || line.getPurchasedQuantity() < 0 || line.getPurchasedQuantity() > line.getQuantity()) {
                    invalid++;
                } else purchased += line.getPurchasedQuantity();
            }
        }
        var tickets = receipts.findByTripIdOrderByUploadedAtDescIdDesc(trip);
        long reviewed = tickets.stream().filter(r -> r.getReconciliationResult() != null
                && "REVIEWED".equals(r.getReconciliationResult().get("reviewStatus"))).count();
        return new Review(headers.size(), lines, purchased, invalid, tickets.size(), reviewed,
                count("select count(*) from bb_customer_payment_ledger where trip_id=?", trip),
                count("select count(*) from wallet_transactions where trip_id=?", trip),
                count("select count(*) from bb_purchase_batch where trip_id=?", trip),
                count("select count(*) from bb_merchant_order_draft where trip_id=?", trip),
                count("select count(*) from bb_shop_receipt where trip_id=?", trip), mode,
                parent.open() && parent.status() == TripStatus.PUBLISHED);
    }

    private long count(String sql, long trip) {
        return db.sql(sql).param(trip).query(Long.class).single();
    }

    @Transactional
    void activate(long trip) {
        long merchant = owner();
        Parent parent = parent(merchant, trip, true);
        if (!permitted(merchant, trip) || !parent.open()) throw disabled();
        Mode mode = mode(merchant, trip);
        if (mode == Mode.ACTIVE) return;
        if (mode != Mode.LEGACY || !inspect(trip, parent, mode).eligible()) throw disabled();
        insert(merchant, trip);
    }

    private void insert(long merchant, long trip) {
        db.sql("""
                insert into bb_merchant_trip_admission(trip_id,merchant_id,mode,activated_at)
                values (?,?,'ACTIVE',current_timestamp)
                """).params(trip,merchant).update();
    }

    @Transactional
    void stop(long trip) {
        long merchant = owner();
        parent(merchant, trip, true);
        stop(merchant, trip);
    }

    private void stop(long merchant, long trip) {
        db.sql("""
                update bb_merchant_trip_admission set mode='READ_ONLY',stopped_at=current_timestamp
                where trip_id=? and merchant_id=? and mode='ACTIVE'
                """).params(trip,merchant).update();
    }

    // Advisory reads must not acquire the purchase writer's trip lock.
    boolean stockAccessAllowed(long merchant, long trip) {
        return allowed(merchant, trip);
    }

    private ApiException forbidden() {
        return new ApiException(ErrorCode.FORBIDDEN, "error.merchant.trip_scope");
    }

    private ApiException disabled() {
        return new ApiException(ErrorCode.INVALID_STATUS, "error.order.versioned_pricing");
    }
}

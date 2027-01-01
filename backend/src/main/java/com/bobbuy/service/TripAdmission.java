package com.bobbuy.service;

import com.bobbuy.api.response.ApiException;
import com.bobbuy.api.response.ErrorCode;
import com.bobbuy.model.TripStatus;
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
    // No production implementation, HTTP switch or client-provided permit.
    interface SyntheticPermit { boolean includes(long merchant, long trip); }

    public enum Mode { LEGACY, ACTIVE, READ_ONLY }
    private record Parent(TripStatus status, boolean deleted) {
        boolean open() {
            return !deleted && (status == TripStatus.PUBLISHED || status == TripStatus.IN_PROGRESS);
        }
    }
    public record Review(long orders, long lines, long purchased, long invalidLines,
                         long receipts, long reviewed, long payments, long payouts, long batches,
                         long legacyDrafts, Mode mode, boolean published) {
        public boolean eligible() {
            return mode == Mode.LEGACY && published && legacyDrafts == 0 && orders == 0
                    && receipts == 0 && payments == 0 && payouts == 0 && batches == 0;
        }
    }

    private final JdbcClient db;
    private final OrderHeaderRepository orders;
    private final ProcurementReceiptRepository receipts;
    private final Optional<SyntheticPermit> permit;

    public TripAdmission(JdbcClient db, OrderHeaderRepository orders, ProcurementReceiptRepository receipts,
                         Optional<SyntheticPermit> permit) {
        this.db = db;
        this.orders = orders;
        this.receipts = receipts;
        this.permit = permit;
    }

    @Bean
    MerchantDraftSubmission.PieceAdmission draftAdmission() {
        return (merchant, draft) -> allowed(merchant, draft.tripId());
    }

    @Bean
    MerchantPurchases.Admission purchaseAdmission() {
        return this::allowed;
    }

    // Both writers already hold the trip lock. B2 capability is an advisory read only.
    private boolean allowed(long merchant, Long trip) {
        return trip != null && permitted(merchant, trip) && mode(merchant, trip) == Mode.ACTIVE
                && parent(merchant, trip, false).open();
    }

    private boolean permitted(long merchant, long trip) {
        return permit.isPresent() && permit.get().includes(merchant, trip)
                && Objects.equals(owner(), merchant);
    }

    private long owner() {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated()) throw forbidden();
        Long id = MerchantScope.current();
        if (id == null) throw forbidden();
        return id;
    }

    private Parent parent(long merchant, long trip, boolean lock) {
        return db.sql("select status,deleted_at from bb_trip where id=? and agent_id=?"
                + (lock ? " for update" : ""))
                .params(trip, merchant).query((rs,n) -> new Parent(
                        TripStatus.valueOf(rs.getString(1)), rs.getTimestamp(2) != null))
                .optional().orElseThrow(this::forbidden);
    }

    private Mode mode(long merchant, long trip) {
        return db.sql("select merchant_id,mode from bb_merchant_trip_admission where trip_id=?")
                .param(trip).query((rs,n) -> rs.getLong(1) == merchant && "ACTIVE".equals(rs.getString(2))
                        ? Mode.ACTIVE : Mode.READ_ONLY).optional().orElse(Mode.LEGACY);
    }

    /** D2/D3/E/F call before taking child locks, inside the business transaction. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void requireActive(long trip) {
        long merchant = owner();
        if (!parent(merchant, trip, true).open() || !permitted(merchant, trip)
                || mode(merchant, trip) != Mode.ACTIVE) throw disabled();
    }

    // D1 validates the target again under the order lock. A stock unit's batch never changes.
    void lockAllocationSources(long merchant, MerchantPurchases.Change change) {
        if (change.target() == null || change.units().isEmpty() || change.units().size() > 500) return;
        var ids = change.units().stream().map(MerchantPurchases.Selection::stockUnitId)
                .filter(Objects::nonNull).toList();
        if (ids.isEmpty()) return;
        var trips = new TreeSet<>(db.sql("""
                select distinct b.trip_id from bb_stock_unit u
                join bb_purchase_line l on l.id=u.purchase_line_id
                join bb_purchase_batch b on b.id=l.batch_id
                join bb_merchant_trip_admission a on a.trip_id=b.trip_id
                where b.merchant_id=:merchant and u.id in (:ids)
                """).param("merchant",merchant).param("ids",ids).query(Long.class).list());
        if (trips.isEmpty()) return;
        Long target = db.sql("""
                select t.id from bb_order_header o join bb_trip t on t.id=o.trip_id
                where o.id=? and t.agent_id=?
                """).params(change.target().orderId(),merchant).query(Long.class).optional().orElseThrow(this::forbidden);
        trips.add(target);
        for (long trip : trips) requireActive(trip);
    }

    // Called only after the existing trip lock. A missing permit also stops previously activated trips.
    void requireWritable(Long trip) {
        if (trip == null || !converted(trip)) return;
        if (!allowed(owner(), trip)) throw disabled();
    }

    void requireLegacy(Long trip) {
        if (trip != null && converted(trip)) throw disabled();
    }

    private boolean converted(long trip) {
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
                count("select count(*) from bb_merchant_order_draft where trip_id=?", trip), mode,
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
        db.sql("""
                insert into bb_merchant_trip_admission(trip_id,merchant_id,mode,activated_at)
                values (?,?,'ACTIVE',current_timestamp)
                """).params(trip,merchant).update();
    }

    @Transactional
    void stop(long trip) {
        long merchant = owner();
        parent(merchant, trip, true);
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

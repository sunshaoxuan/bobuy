package com.bobbuy.statements;

import com.bobbuy.api.response.ApiException;
import com.bobbuy.api.response.ErrorCode;
import com.bobbuy.model.*;
import com.bobbuy.repository.OrderHeaderRepository;
import com.bobbuy.service.*;
import com.bobbuy.service.MerchantPurchases.Stock;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly=true, isolation=Isolation.REPEATABLE_READ)
public class ProcurementSummary {
    public record Candidate(long orderId, UUID allocationId, String name, LocalDate purchaseDate,
                            Long finalYen, boolean eligible) {}
    public record Candidates(UUID profileId, long merchantId, String currency, List<Candidate> rows) {}

    /** A future D3/F2 reader must revalidate current pricing, receipt, picking, visit and admission.
     * Never call StatementEligibility.lock from a GET. Issue still requires its own locked proof. */
    public interface CandidateProof {
        default Optional<Boolean> delivered(long merchant, UUID profile, Stock stock) { return Optional.empty(); }
        boolean verified(long merchant, UUID profile, MerchantPriceRevisions.Target target, UUID stockId);
    }

    public record Line(long orderId, Long tripId, UUID profileId, Long lineId, String state, String unit,
                       String currency, int ordered, boolean gift, BigDecimal recorded, List<UUID> allocated, int picked, Integer shortage, Integer delivered) {}
    public record Piece(UUID stockId, Long tripId, UUID profileId, String unit, String state,
                        String currency, UUID receiptId, BigDecimal paid) {}
    public record Ticket(UUID receiptId, Long tripId, String currency, BigDecimal paid,
                         BigDecimal personal, boolean reconciled) {}
    public record Quantity(int ordered, int cancelled, int allocated, int picked, int bought, int reserved, Integer shortage, Integer delivered) {}
    public record Pending(UUID requestId, UUID profileId, Long orderId, Long lineId, String unit) {}
    public record Recording(String currency, String state, BigDecimal known, int pendingLines) {}
    public record Paid(String currency, BigDecimal known, int pending) {}
    public record Result(long merchantId, Set<Long> tripIds, UUID profileId, Instant asOf,
                         long drafts, List<Recording> recordings, List<Line> lines,
                         Map<String,Quantity> quantities, List<Piece> purchases, List<Ticket> tickets,
                         List<Paid> storePaid, List<Pending> pendingRequests, StatementSummary.Result statements) {}

    private final MerchantWorkScope scope;
    private final OrderHeaderRepository orders;
    private final MerchantPurchases purchases;
    private final MerchantReceipts receipts;
    private final JdbcClient db;
    private final StatementSummary bills;
    private final Optional<CandidateProof> proof;

    public ProcurementSummary(MerchantWorkScope scope, OrderHeaderRepository orders, MerchantPurchases purchases,
                              MerchantReceipts receipts, JdbcClient db, StatementSummary bills, Optional<CandidateProof> proof) {
        this.scope = scope;
        this.orders = orders;
        this.purchases = purchases;
        this.receipts = receipts;
        this.db = db;
        this.bills = bills;
        this.proof = proof;
    }

    private List<Pending> pending(long merchant, Set<Long> trips, UUID profile) {
        var query = db.sql("""
            select u.id,u.profile_id,u.source_order_id,u.source_line_id,u.sale_unit from bb_request_unit u
            left join bb_order_header o on o.id=u.source_order_id
            where u.merchant_id=:m and u.state='PENDING'
            """ + (trips.isEmpty() ? "" : " and o.trip_id in (:t)")
                + (profile == null ? "" : " and u.profile_id=:p") + " order by u.id").param("m",merchant);
        if (!trips.isEmpty()) query.param("t",trips);
        if (profile != null) query.param("p",profile);
        return query.query((r,n) -> new Pending(r.getObject(1,UUID.class),r.getObject(2,UUID.class),
                r.getObject(3,Long.class),r.getObject(4,Long.class),r.getString(5))).list();
    }

    private List<OrderHeader> orders(Set<Long> trips, UUID profile) {
        var selected = trips.isEmpty() ? orders.findByMerchantProfileId(profile)
                : trips.stream().flatMap(id -> orders.findByTripId(id).stream()).toList();
        return selected.stream().filter(o -> profile == null || profile.equals(o.getMerchantProfileId()))
                .sorted(Comparator.comparing(OrderHeader::getId)).peek(o -> scope.order(o.getId())).toList();
    }

    private record Price(long revision, String state, BigDecimal amount, String currency) {
        Long yen() {
            if (!"JPY".equals(currency) || !Set.of("CONFIRMED","BILLED").contains(state)
                    || amount == null || amount.signum() <= 0 || amount.stripTrailingZeros().scale() > 0
                    || amount.compareTo(BigDecimal.valueOf(9007199254740991L)) > 0) return null;
            return amount.longValueExact();
        }
    }

    private Optional<Price> latest(long merchant, Stock stock) {
        return db.sql("""
            select revision,state,amount,currency from bb_merchant_price_revision
            where merchant_id=? and order_id=? and line_id=? and allocation_id=? order by revision desc limit 1
            """).params(merchant,stock.orderId(),stock.lineId(),stock.allocationId())
            .query((r,n) -> new Price(r.getLong(1),r.getString(2),r.getBigDecimal(3),r.getString(4))).optional();
    }

    private record Placement(String unit, int quantity, boolean inactive, boolean gift) {
        boolean current(OrderLine line) {
            return !inactive && quantity > 0 && quantity == line.getQuantity();
        }
    }

    private Optional<Placement> placement(long merchant, OrderHeader order, OrderLine line) {
        if (line.getId() == null) return Optional.empty();
        return db.sql("""
            select s.sale_unit,%s,r.inactive,g.line_id is not null
            from bb_draft_order_snapshot s join bb_order_line_ref r
              on r.order_id=s.order_id and r.line_id=s.line_id
            left join bb_draft_order_gift g on g.order_id=s.order_id and g.line_id=s.line_id
            where r.merchant_id=? and s.order_id=? and s.line_id=?
            """.formatted(MerchantAmendments.QUANTITY)).params(merchant,order.getId(),line.getId())
                .query((r,n) -> new Placement(r.getString(1),r.getInt(2),r.getBoolean(3),r.getBoolean(4))).optional();
    }

    public Candidates candidates(UUID profile) {
        long merchant = scope.profile(profile).merchantId();
        List<Candidate> rows = new ArrayList<>();
        for (var order : orders(Set.of(),profile)) {
            for (var line : order.getLines()) {
                if (line.getId() == null) continue;
                var source = placement(merchant,order,line).filter(p -> p.current(line) && !p.gift());
                for (Stock stock : purchases.allocations(order.getId(),line.getId())) {
                    var price = latest(merchant,stock);
                    Long yen = source.isPresent() && "JPY".equals(order.getCurrency()) && "JPY".equals(stock.item().currency())
                            ? price.map(Price::yen).orElse(null) : null;
                    boolean available = yen != null && order.getTripId() != null && !order.isHeld()
                            && order.getBillingConfirmedAt() == null && order.getPaymentStatus() == PaymentStatus.UNPAID
                            && EnumSet.of(OrderStatus.CONFIRMED,OrderStatus.PURCHASED,OrderStatus.DELIVERED).contains(order.getStatus())
                            && "ALLOCATED".equals(stock.state()) && "CONFIRMED".equals(price.get().state())
                            && db.sql("select count(*) from bb_statement_share where allocation_id=? or stock_id=?")
                                .params(stock.allocationId(),stock.unit().stockUnitId()).query(Long.class).single() == 0
                            && proof.filter(p -> p.verified(merchant,profile,new MerchantPriceRevisions.Target(
                                order.getId(),line.getId(),stock.allocationId(),price.get().revision(),stock.unit().revision()),
                                stock.unit().stockUnitId())).isPresent();
                    rows.add(new Candidate(order.getId(),stock.allocationId(),
                            Objects.requireNonNullElse(line.getItemName(),stock.item().productId()),
                            stock.purchasedAt().atZone(ZoneId.of("Asia/Tokyo")).toLocalDate(),yen,available));
                }
            }
        }
        return new Candidates(profile,merchant,"JPY",rows);
    }

    private Line line(long merchant, OrderHeader order, OrderLine line) {
        List<Stock> stocks = line.getId() == null ? List.of() : purchases.allocations(order.getId(),line.getId());
        int picked = 0;
        for (var stock : stocks) {
            if (db.sql("""
                select picked and stock_revision=? and stock_unit_id=? from bb_pick_review
                where merchant_id=? and allocation_id=? and order_id=? and line_id=? and trip_id=? and profile_id=?
                order by revision desc limit 1
                """).params(stock.unit().revision(),stock.unit().stockUnitId(),merchant,stock.allocationId(),
                    order.getId(),line.getId(),order.getTripId(),order.getMerchantProfileId())
                    .query(Boolean.class).optional().orElse(false)) picked++;
        }
        var snapshot = placement(merchant,order,line);
        Integer shortage = snapshot.isEmpty() ? null : db.sql("""
            select coalesce(sum(shortage),0) from bb_purchase_decision where merchant_id=? and order_id=? and line_id=?
            """).params(merchant,order.getId(),line.getId()).query(Integer.class).optional().orElse(null);
        BigDecimal amount = null;
        if (snapshot.isPresent()) {
            var placement = snapshot.get();
            if (placement.current(line) && placement.gift()) {
                amount = BigDecimal.ZERO;
            } else if (placement.current(line)
                    && shortage != null && (long) stocks.size() + shortage == placement.quantity()) {
                amount = BigDecimal.ZERO;
                for (Stock stock : stocks) {
                    var price = latest(merchant,stock).filter(p -> p.currency.equals(order.getCurrency())
                            && Set.of("CONFIRMED","BILLED").contains(p.state));
                    if (price.isEmpty()) { amount = null; break; }
                    amount = amount.add(price.get().amount);
                }
            }
        } else if (line.getUnitPrice() != null && Double.isFinite(line.getUnitPrice()) && line.getUnitPrice() > 0
                && (line.getCurrency() == null || line.getCurrency().equals(order.getCurrency()))) {
            amount = BigDecimal.valueOf(line.getUnitPrice()).multiply(BigDecimal.valueOf(line.getQuantity()));
        }
        // Order-level delivery is insufficient proof of an individual package handoff.
        Integer delivered = stocks.isEmpty() ? null : 0;
        for (var stock : stocks) {
            var handoff = proof.flatMap(p -> p.delivered(merchant,order.getMerchantProfileId(),stock));
            if (handoff.isEmpty()) { delivered = null; break; }
            if (handoff.get()) delivered++;
        }
        return new Line(order.getId(),order.getTripId(),order.getMerchantProfileId(),line.getId(),
                order.getStatus().name(),snapshot.map(Placement::unit).orElse(line.getSaleUnit()),order.getCurrency(),
                snapshot.map(Placement::quantity).orElse(line.getQuantity()),snapshot.map(Placement::gift).orElse(false),
                amount,stocks.stream().map(Stock::allocationId).toList(),picked,shortage,delivered);
    }

    public Result summary(Set<Long> trips, UUID profile) {
        if (trips.isEmpty() && profile == null) throw new ApiException(ErrorCode.INVALID_REQUEST,"error.validation.failed");
        long merchant = profile == null ? scope.merchant().merchantId() : scope.profile(profile).merchantId();
        trips.forEach(scope::legacyTrip);
        Instant asOf = Instant.now();
        var selected = orders(trips,profile);
        var lines = selected.stream().flatMap(o -> o.getLines().stream().map(l -> line(merchant,o,l))).toList();
        var pieces = pieces(merchant,trips,profile);
        var tickets = new ArrayList<Ticket>();
        if (profile == null) {
            for (var id : db.sql("select id from bb_shop_receipt where merchant_id=:m and trip_id in (:t) order by id")
                    .param("m",merchant).param("t",trips).query(UUID.class).list()) {
                var detail = receipts.detail(id);
                var t = detail.ticket();
                boolean valid = detail.status().reconciled();
                tickets.add(new Ticket(id,t.tripId(),t.currency(),valid ? t.paid() : null,
                        valid ? detail.review().lines().stream().filter(MerchantReceipts.Line::personal)
                                .map(MerchantReceipts.Line::net).reduce(BigDecimal.ZERO,BigDecimal::add) : null,valid));
            }
        }
        String filter = " where merchant_id=:m" + (profile == null ? "" : " and profile_id=:p")
                + (trips.isEmpty() ? "" : " and trip_id in (:t)");
        var drafts = db.sql("select count(*) from bb_merchant_multi_draft" + filter + " and state='DRAFT'").param("m",merchant);
        var legacy = db.sql("select count(*) from bb_merchant_order_draft" + filter + " and order_id is null").param("m",merchant);
        if (profile != null) { drafts.param("p",profile); legacy.param("p",profile); }
        if (!trips.isEmpty()) { drafts.param("t",trips); legacy.param("t",trips); }
        return new Result(merchant,trips,profile,asOf,drafts.query(Long.class).single()+legacy.query(Long.class).single(),
                recordings(lines),lines,quantities(lines,pieces),pieces,tickets,paid(pieces,tickets,profile),
                pending(merchant,trips,profile),bills.read(merchant,trips,profile,selected,lines));
    }

    // Purchase time and cost belong to the original batch even after a later reallocation.
    private List<Piece> pieces(long merchant, Set<Long> trips, UUID profile) {
        var sql = db.sql("""
            select u.id,b.trip_id,coalesce(o.merchant_profile_id,u.reserved_profile_id),l.sale_unit,u.state,
                   l.currency,r.id,s.net
            from bb_purchase_batch b join bb_purchase_line l on l.batch_id=b.id
            join bb_stock_unit u on u.purchase_line_id=l.id
            left join bb_purchase_allocation a on a.stock_unit_id=u.id
            left join bb_purchase_decision d on d.id=a.decision_id and d.merchant_id=b.merchant_id
            left join bb_order_header o on o.id=d.order_id
            left join bb_shop_share s on s.stock_unit_id=u.id and s.purchase_line_id=l.id
            left join bb_shop_receipt r on r.id=s.receipt_id and r.merchant_id=b.merchant_id
                 and r.currency=l.currency and r.trip_id is not distinct from b.trip_id
            where b.merchant_id=:m
            """ + (trips.isEmpty() ? "" : " and b.trip_id in (:t)")
                + (profile == null ? "" : " and coalesce(o.merchant_profile_id,u.reserved_profile_id)=:p")
                + " order by b.purchased_at,u.id").param("m",merchant);
        if (!trips.isEmpty()) sql.param("t",trips);
        if (profile != null) sql.param("p",profile);
        return sql.query((r,n) -> new Piece(r.getObject(1,UUID.class),r.getObject(2,Long.class),
                r.getObject(3,UUID.class),r.getString(4),r.getString(5),r.getString(6),
                r.getObject(7,UUID.class),r.getObject(7)==null ? null : r.getBigDecimal(8))).list();
    }

    private static List<Paid> paid(List<Piece> pieces, List<Ticket> tickets, UUID profile) {
        Map<String,List<BigDecimal>> groups = new TreeMap<>();
        for (var t : tickets) groups.computeIfAbsent(t.currency,k -> new ArrayList<>()).add(t.paid);
        for (var p : pieces) {
            if (profile != null || p.receiptId == null)
                groups.computeIfAbsent(p.currency,k -> new ArrayList<>()).add(p.paid);
        }
        return groups.entrySet().stream().map(e -> {
            var amounts = e.getValue().stream().filter(Objects::nonNull).toList();
            return new Paid(e.getKey(),amounts.isEmpty() ? null : amounts.stream().reduce(BigDecimal.ZERO,BigDecimal::add),
                    e.getValue().size()-amounts.size());
        }).toList();
    }

    private static List<Recording> recordings(List<Line> lines) {
        record Key(String currency, String state) {}
        Map<Key,Recording> groups = new LinkedHashMap<>();
        for (Line l : lines) {
            var key = new Key(l.currency,l.state);
            var old = groups.getOrDefault(key,new Recording(l.currency,l.state,BigDecimal.ZERO,0));
            groups.put(key,new Recording(l.currency,l.state,l.recorded == null ? old.known : old.known.add(l.recorded),
                    old.pendingLines + (l.recorded == null ? 1 : 0)));
        }
        return List.copyOf(groups.values());
    }

    private static Map<String,Quantity> quantities(List<Line> lines,List<Piece> pieces) {
        Map<String,Quantity> result = new TreeMap<>();
        var zero = new Quantity(0,0,0,0,0,0,0,null);
        for (var l : lines) {
            if (l.unit == null || l.unit.isBlank()) continue;
            var old = result.getOrDefault(l.unit,zero);
            boolean cancelled = "CANCELLED".equals(l.state);
            result.put(l.unit,new Quantity(Math.addExact(old.ordered,cancelled ? 0 : l.ordered),
                    Math.addExact(old.cancelled,cancelled ? l.ordered : 0),old.allocated+l.allocated.size(),
                    old.picked+l.picked,0,0,
                    old.shortage == null || l.shortage == null ? null : Math.addExact(old.shortage,l.shortage),
                    l.delivered == null || (result.containsKey(l.unit) && old.delivered == null) ? null :
                            Math.addExact(Objects.requireNonNullElse(old.delivered,0),l.delivered)));
        }
        for (var p : pieces) {
            var old = result.getOrDefault(p.unit,zero);
            result.put(p.unit,new Quantity(old.ordered,old.cancelled,old.allocated,old.picked,
                    old.bought+1,old.reserved+("RESERVED".equals(p.state) ? 1 : 0),old.shortage,old.delivered));
        }
        return result;
    }
}

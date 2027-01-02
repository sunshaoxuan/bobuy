package com.bobbuy.service;

import com.bobbuy.api.response.ApiException;
import com.bobbuy.api.response.ErrorCode;
import com.bobbuy.service.MerchantOperations.Operation;
import com.bobbuy.service.MerchantPurchases.Item;
import com.bobbuy.service.MerchantPurchases.Selection;
import com.bobbuy.service.MerchantPurchases.Stock;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** D2. Only explicitly reviewed shares can supply purchase price A. */
@Service
public class MerchantReceipts {
    public interface Admission {
        boolean allowed(long merchantId, Long tripId);
        void requireActive(long tripId);
    }
    public static class Conflict extends RuntimeException {
        Conflict(String reason) { super(reason); }
    }
    public record Ticket(Long tripId, String number, String store, Instant soldAt, String currency, BigDecimal paid) {}
    public record Upload(Ticket ticket, String fileName, String imageBase64) {}
    public record Saved(UUID receiptId, boolean reused, List<UUID> possibleDuplicates) {}
    public record Candidate(UUID receiptId, UUID candidateId, long baseRevision) {}
    public record Recognition(Candidate candidate, JsonNode raw) {}
    public record Share(UUID purchaseLineId, Selection unit, BigDecimal net, BigDecimal discount) {}
    // One normalized line per item basis. Split mixed/private items before confirmation.
    public record Line(UUID lineId, String label, Item item, int quantity, BigDecimal grams,
                       BigDecimal gross, BigDecimal discount, boolean personal, List<Share> shares) {
        public Line { shares = List.copyOf(shares); }
        public BigDecimal net() { return gross.subtract(discount); }
    }
    public record Review(UUID receiptId, long revision, List<Line> lines, Set<UUID> distinctFrom) {
        public Review { lines = List.copyOf(lines); distinctFrom = Collections.unmodifiableSortedSet(new TreeSet<>(distinctFrom)); }
    }
    public record Difference(UUID lineId, int remaining, BigDecimal unassigned, BigDecimal unassignedDiscount) {}
    public record Result(UUID receiptId, long revision, List<Difference> differences, BigDecimal totalDifference,
                         boolean reconciled) {}
    public record Detail(Ticket ticket, Review review, Result status, List<UUID> possibleDuplicates) {}
    public record Verified(UUID receiptId, UUID lineId, long revision, UUID purchaseLineId,
                           UUID stockUnitId, String currency, BigDecimal net, BigDecimal discount) {}

    private static final Operation<Upload,Saved> UPLOAD = new Operation<>("receipt-upload", Saved.class);
    private static final Operation<UUID,Candidate> OCR = new Operation<>("receipt-recognize", Candidate.class);
    private static final Operation<Review,Result> REVIEW = new Operation<>("receipt-review", Result.class);
    private final MerchantWorkScope scope;
    private final MerchantOperations operations;
    private final OrderWriteCoordinator writers;
    private final MerchantPurchases purchases;
    private final ProcurementReceiptRecognitionService recognizer;
    private final Optional<Admission> admission;
    private final JdbcClient db;
    private final ObjectMapper json;

    public MerchantReceipts(MerchantWorkScope scope, MerchantOperations operations, OrderWriteCoordinator writers,
            MerchantPurchases purchases, ProcurementReceiptRecognitionService recognizer,
            Optional<Admission> admission, JdbcClient db, ObjectMapper json) {
        this.scope = scope;
        this.operations = operations;
        this.writers = writers;
        this.purchases = purchases;
        this.recognizer = recognizer;
        this.admission = admission;
        this.db = db;
        this.json = json;
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new Conflict(message);
    }

    private void admit(long owner, Long trip, boolean lock) {
        if (trip != null) {
            scope.legacyTrip(trip);
            if (lock) {
                var target = writers.trip(trip);
                check(Objects.equals(target.getAgentId(), owner) && !target.isDeleted()
                        && target.getStatus() != null && !target.isSettlementFrozen(), "RECEIPT_TRIP");
            }
        }
        Admission gate = admission.orElseThrow(() -> new Conflict("RECEIPT_DISABLED"));
        check(gate.allowed(owner, trip), "RECEIPT_DISABLED");
        if (lock && trip != null) gate.requireActive(trip);
    }

    private record Header(Ticket ticket, long revision) {}
    private Header header(UUID id) {
        long owner = scope.merchant().merchantId();
        var h = db.sql("""
                select trip_id,ticket_no,store_name,sold_at,currency,paid,revision
                from bb_shop_receipt where merchant_id=? and id=?
                """).params(owner,id).query((r,n) -> {
            var time = r.getObject(4,OffsetDateTime.class);
            return new Header(new Ticket(r.getObject(1,Long.class),r.getString(2),r.getString(3),
                    time == null ? null : time.toInstant(),r.getString(5),r.getBigDecimal(6)),r.getLong(7));
        }).optional().orElseThrow(() -> new Conflict("RECEIPT_UNKNOWN"));
        if (h.ticket.tripId != null) scope.legacyTrip(h.ticket.tripId);
        return h;
    }

    private static String digest(String image) {
        String payload = image.startsWith("data:") ? image.substring(image.indexOf(',') + 1) : image;
        try {
            byte[] bytes = Base64.getDecoder().decode(payload.replaceAll("\\s",""));
            check(bytes.length > 0, "RECEIPT_IMAGE");
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (IllegalArgumentException ex) {
            throw new Conflict("RECEIPT_IMAGE");
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private List<UUID> duplicates(UUID id, Ticket t) {
        if (t.number == null || t.store == null || t.soldAt == null) return List.of();
        return db.sql("""
                select id from bb_shop_receipt where merchant_id=? and id<>? and ticket_no=?
                and store_name=? and sold_at=? and currency=? and paid=? order by id
                """).params(scope.merchant().merchantId(),id,t.number,t.store,t.soldAt.truncatedTo(ChronoUnit.MICROS).atOffset(ZoneOffset.UTC),
                        t.currency,t.paid).query(UUID.class).list();
    }

    @Transactional
    public Saved upload(UUID key, Upload input) {
        long owner = scope.merchant().merchantId();
        return operations.execute(UPLOAD,key,input,() -> {
            Ticket t = input.ticket;
            admit(owner,t.tripId,true);
            money(t.paid,t.currency);
            String hash = digest(input.imageBase64);
            UUID id = UUID.randomUUID();
            int added = db.sql("""
                    insert into bb_shop_receipt(id,merchant_id,trip_id,image_digest,image_base64,file_name,
                        ticket_no,store_name,sold_at,currency,paid) values (?,?,?,?,?,?,?,?,?,?,?) on conflict do nothing
                    """).params(id,owner,t.tripId,hash,input.imageBase64,input.fileName,t.number,t.store,
                            t.soldAt == null ? null : t.soldAt.truncatedTo(ChronoUnit.MICROS).atOffset(ZoneOffset.UTC),
                            t.currency,t.paid).update();
            if (added == 0) {
                id = db.sql("select id from bb_shop_receipt where merchant_id=? and image_digest=?")
                        .params(owner,hash).query(UUID.class).single();
                t = header(id).ticket;
            }
            return new Saved(id,added == 0,duplicates(id,t));
        }, saved -> header(saved.receiptId));
    }

    public Saved uploadResult(UUID key) {
        return operations.result(UPLOAD,key,r -> header(r.receiptId));
    }

    // No transaction or stock locks during external recognition. Late results are evidence only.
    @Transactional(propagation = Propagation.NEVER)
    public Candidate recognize(UUID key, UUID id) {
        long owner = scope.merchant().merchantId();
        Header h = header(id);
        try {
            var saved = recognitionResult(key);
            if (!id.equals(saved.receiptId)) throw new MerchantOperations.Conflict();
            return saved;
        } catch (ApiException ex) {
            if (ex.getErrorCode() != ErrorCode.RESOURCE_NOT_FOUND) throw ex;
        }
        admit(owner,h.ticket.tripId,false);
        var raw = db.sql("select image_base64,file_name from bb_shop_receipt where merchant_id=? and id=?")
                .params(owner,id).query((r,n) -> List.of(r.getString(1),r.getString(2))).single();
        String candidate = encode(recognizer.recognize(raw.get(0),raw.get(1),List.of()));
        return operations.execute(OCR,key,id,() -> {
            admit(owner,h.ticket.tripId,true);
            UUID candidateId = UUID.randomUUID();
            db.sql("insert into bb_shop_candidate(id,receipt_id,base_revision,recognition) values (?,?,?,?)")
                    .params(candidateId,id,h.revision,candidate).update();
            return new Candidate(id,candidateId,h.revision);
        }, c -> header(c.receiptId));
    }

    public Candidate recognitionResult(UUID key) {
        return operations.result(OCR,key,c -> header(c.receiptId));
    }

    public List<Recognition> candidates(UUID id) {
        header(id);
        return db.sql("select id,base_revision,recognition from bb_shop_candidate where receipt_id=? order by created_at,id")
                .param(id).query((r,n) -> new Recognition(new Candidate(id,r.getObject(1,UUID.class),r.getLong(2)),
                        decode(r.getString(3),JsonNode.class))).list();
    }

    private String encode(Object value) {
        try { return json.writeValueAsString(value); }
        catch (JsonProcessingException ex) { throw new IllegalStateException("Invalid receipt data",ex); }
    }

    private <T> T decode(String value, Class<T> type) {
        try { return json.readValue(value,type); }
        catch (JsonProcessingException ex) { throw new IllegalStateException("Unreadable receipt data",ex); }
    }

    private static void money(BigDecimal value, String currency) {
        check(currency != null && currency.matches("[A-Z]{3}") && value != null && value.signum() >= 0
                && value.stripTrailingZeros().scale() <= ("JPY".equals(currency) ? 0 : 8)
                && (long)value.precision() - value.scale() <= 16, "RECEIPT_MONEY");
    }

    private static Result balance(Review review, Ticket t) {
        var unresolved = new ArrayList<Difference>();
        BigDecimal delta = t.paid;
        Set<UUID> ids = new HashSet<>();
        for (Line l : review.lines) {
            check(l.lineId != null && ids.add(l.lineId) && l.quantity > 0 && l.label != null && !l.label.isBlank(),
                    "RECEIPT_LINE");
            money(l.gross,t.currency);
            money(l.discount,t.currency);
            BigDecimal net = l.net();
            money(net,t.currency);
            delta = delta.subtract(net);
            if (l.personal) {
                check(l.shares.isEmpty(), "RECEIPT_PRIVATE");
                continue;
            }
            check(l.shares.size() <= l.quantity, "RECEIPT_QUANTITY");
            BigDecimal discount = l.discount;
            for (Share share : l.shares) {
                money(share.net,t.currency);
                money(share.discount,t.currency);
                net = net.subtract(share.net);
                discount = discount.subtract(share.discount);
            }
            int remaining = l.quantity - l.shares.size();
            check(net.signum() >= 0 && discount.signum() >= 0 &&
                    (remaining > 0 || (net.signum() == 0 && discount.signum() == 0)), "RECEIPT_BALANCE");
            if (remaining > 0) unresolved.add(new Difference(l.lineId,remaining,net,discount));
        }
        return new Result(review.receiptId,review.revision,List.copyOf(unresolved),delta,
                !review.lines.isEmpty() && unresolved.isEmpty() && delta.signum() == 0);
    }

    private Review snapshot(UUID id, long revision) {
        if (revision == 0) return new Review(id,0,List.of(),Set.of());
        return decode(db.sql("select snapshot from bb_shop_review where receipt_id=? and revision=?")
                .params(id,revision).query(String.class).single(),Review.class);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Detail detail(UUID id) {
        Header h = header(id);
        Review review = snapshot(id,h.revision);
        return new Detail(h.ticket,review,balance(review,h.ticket),duplicates(id,h.ticket));
    }

    public Optional<Verified> verified(UUID stockUnitId) {
        return db.sql("""
                select s.receipt_id,s.line_id,s.revision,s.purchase_line_id,r.currency,s.net,s.discount
                from bb_shop_share s join bb_shop_receipt r on r.id=s.receipt_id
                where r.merchant_id=? and s.stock_unit_id=?
                """).params(scope.merchant().merchantId(),stockUnitId)
                .query((r,n) -> new Verified(r.getObject(1,UUID.class),r.getObject(2,UUID.class),r.getLong(3),
                        r.getObject(4,UUID.class),stockUnitId,r.getString(5),r.getBigDecimal(6),r.getBigDecimal(7))).optional();
    }

    private static boolean compatible(Ticket t, Line line, Stock stock) {
        return Objects.equals(t.tripId,stock.sourceTripId()) && t.currency.equals(stock.item().currency())
                && (line.item == null || stock.item().equals(line.item)) && !"FROZEN".equals(stock.state())
                && (stock.piece().grams() == null ? line.grams == null :
                    line.quantity == 1 && line.grams != null && line.grams.compareTo(stock.piece().grams()) == 0);
    }

    /** Match printed ITEM against merchant catalog, retain ambiguous variants for human selection. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<Stock> suggest(UUID receiptId, String itemNumber, Line line, List<UUID> batches) {
        Ticket t = header(receiptId).ticket;
        if (line.personal || line.quantity <= line.shares.size()) return List.of();
        if (batches.isEmpty()) return List.of();
        long owner = scope.merchant().merchantId();
        Set<String> products = new HashSet<>(db.sql("""
                select id from bb_product where merchant_id=? and item_number=? and deleted_at is null
                """).params(owner,itemNumber).query(String.class).list());
        Set<UUID> matched = new HashSet<>(db.sql("""
                select s.stock_unit_id from bb_shop_share s join bb_purchase_line l on l.id=s.purchase_line_id
                join bb_purchase_batch b on b.id=l.batch_id where b.merchant_id=:owner and b.id in (:ids)
                """).param("owner",owner).param("ids",batches).query(UUID.class).list());
        line.shares.forEach(share -> matched.add(share.unit.stockUnitId()));
        return batches.stream().distinct().flatMap(batch -> purchases.batchUnits(batch).stream())
                .filter(s -> products.contains(s.item().productId()) && !matched.contains(s.unit().stockUnitId()))
                .filter(s -> compatible(t,line,s))
                .sorted(Comparator.comparing((Stock s) -> s.piece().originalCost() == null ? null :
                        s.piece().originalCost().multiply(BigDecimal.valueOf(line.quantity)).subtract(line.gross).abs(),
                        Comparator.nullsLast(Comparator.naturalOrder())))
                .toList();
    }

    public Result reviewResult(UUID key) {
        return operations.result(REVIEW,key,r -> header(r.receiptId));
    }

    @Transactional
    public Result confirm(UUID key, Review input) {
        long owner = scope.merchant().merchantId();
        return operations.execute(REVIEW,key,input,() -> {
            UUID id = input.receiptId;
            Ticket t = header(id).ticket;
            admit(owner,t.tripId,true);
            check(db.sql("update bb_shop_receipt set revision=revision+1 where id=? and merchant_id=? and revision=?")
                    .params(id,owner,input.revision).update() == 1, "RECEIPT_STALE");
            check(input.distinctFrom.equals(new HashSet<>(duplicates(id,t))), "RECEIPT_DUPLICATE_REVIEW");
            var next = new Review(id,input.revision+1,input.lines,input.distinctFrom);
            Result result = balance(next,t);
            Review prior = snapshot(id,input.revision);
            var additions = additions(prior,next);
            var locked = purchases.lockStock(additions.keySet().stream().map(Share::unit).toList());
            Map<UUID,Stock> stock = new HashMap<>();
            for (Stock s : locked) {
                check(verified(s.unit().stockUnitId()).isEmpty(), "RECEIPT_ALREADY_MATCHED");
                stock.put(s.unit().stockUnitId(),s);
            }
            db.sql("insert into bb_shop_review(receipt_id,revision,operation_id,actor_id,snapshot) values (?,?,?,?,?)")
                    .params(id,next.revision,key,owner,encode(next)).update();
            for (Line l : next.lines) {
                db.sql("insert into bb_shop_line(receipt_id,line_id) values (?,?) on conflict do nothing")
                        .params(id,l.lineId).update();
            }
            additions.forEach((share,line) -> {
                Stock s = stock.get(share.unit.stockUnitId());
                check(line.item != null && s.purchaseLineId().equals(share.purchaseLineId) && compatible(t,line,s), "RECEIPT_BASIS");
                db.sql("""
                        insert into bb_shop_share(stock_unit_id,purchase_line_id,receipt_id,line_id,revision,net,discount)
                        values (?,?,?,?,?,?,?)
                        """).params(share.unit.stockUnitId(),share.purchaseLineId,id,line.lineId,next.revision,
                                share.net,share.discount).update();
            });
            return result;
        }, r -> header(r.receiptId));
    }

    // A later review can complete pending lines. It cannot repurpose a previously confirmed unit.
    private static Map<Share,Line> additions(Review prior, Review next) {
        Map<UUID,Line> previous = new HashMap<>();
        prior.lines.forEach(l -> previous.put(l.lineId,l));
        var added = new LinkedHashMap<Share,Line>();
        var seen = new HashSet<UUID>();
        for (Line line : next.lines) {
            Line old = previous.remove(line.lineId);
            Map<UUID,Share> confirmed = new HashMap<>();
            if (old != null && !old.shares.isEmpty()) {
                old.shares.forEach(s -> confirmed.put(s.unit.stockUnitId(),s));
                check(old.item.equals(line.item)
                        && Objects.compare(old.grams,line.grams,Comparator.nullsFirst(BigDecimal::compareTo)) == 0
                        && old.quantity == line.quantity && old.gross.compareTo(line.gross) == 0
                        && old.discount.compareTo(line.discount) == 0,
                        "RECEIPT_CONFIRMED");
            }
            for (Share share : line.shares) {
                check(seen.add(share.unit.stockUnitId()), "RECEIPT_DUPLICATE_UNIT");
                Share priorShare = confirmed.remove(share.unit.stockUnitId());
                if (priorShare == null) {
                    added.put(share,line);
                } else {
                    check(priorShare.purchaseLineId.equals(share.purchaseLineId) && priorShare.unit.equals(share.unit)
                            && priorShare.net.compareTo(share.net) == 0 && priorShare.discount.compareTo(share.discount) == 0,
                            "RECEIPT_CONFIRMED");
                }
            }
            check(confirmed.isEmpty(), "RECEIPT_CONFIRMED");
        }
        check(previous.values().stream().allMatch(l -> l.shares.isEmpty()), "RECEIPT_CONFIRMED");
        return added;
    }
}

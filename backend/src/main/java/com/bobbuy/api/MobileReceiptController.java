package com.bobbuy.api;

import com.bobbuy.api.response.ApiError;
import com.bobbuy.api.response.ApiResponse;
import com.bobbuy.repository.ProductRepository;
import com.bobbuy.repository.TripRepository;
import com.bobbuy.service.*;
import com.bobbuy.service.MerchantReceipts.*;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.*;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@RestController
@RequestMapping("/api/merchant/trips/{trip}/receipts")
public class MobileReceiptController {
    private final MerchantReceipts receipts;
    private final MerchantPurchases purchases;
    private final MerchantWorkScope scope;
    private final Optional<Admission> gate;
    private final JdbcClient db;
    private final ProductRepository products;
    private final TripRepository trips;

    public MobileReceiptController(MerchantReceipts receipts, MerchantPurchases purchases, MerchantWorkScope scope,
            Optional<Admission> gate, JdbcClient db, ProductRepository products, TripRepository trips) {
        this.receipts = receipts;
        this.purchases = purchases;
        this.scope = scope;
        this.gate = gate;
        this.db = db;
        this.products = products;
        this.trips = trips;
    }

    @GetMapping("/enabled")
    public ApiResponse<Boolean> enabled(@PathVariable long trip) {
        long owner = scope.legacyTrip(trip).merchantId();
        return ApiResponse.success(gate.filter(g -> g.allowed(owner,trip)).isPresent()
                && trips.findById(trip).filter(t -> !t.isDeleted() && t.getStatus()!=null && !t.isSettlementFrozen()).isPresent());
    }

    private long admitted(long trip) {
        if (!enabled(trip).getData()) throw new ResponseStatusException(FORBIDDEN);
        return scope.merchant().merchantId();
    }

    private void requireTrip(long trip, UUID id) {
        if (db.sql("select id from bb_shop_receipt where merchant_id=? and trip_id=? and id=?")
                .params(scope.legacyTrip(trip).merchantId(),trip,id).query(UUID.class).optional().isEmpty())
            throw new ResponseStatusException(NOT_FOUND);
    }

    public record Entry(UUID id, String store, String number, String currency, java.math.BigDecimal paid) {}
    public record Unit(MerchantPurchases.Stock stock, String code, Map<String,String> name, UUID receiptId) {}
    public record Workspace(List<Entry> tickets, List<Unit> units) {}

    @GetMapping
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public ApiResponse<Workspace> workspace(@PathVariable long trip) {
        long owner = admitted(trip);
        var entries = db.sql("""
                select id,store_name,ticket_no,currency,paid from bb_shop_receipt
                where merchant_id=? and trip_id=? order by sold_at desc,id
                """).params(owner,trip).query((r,n) -> new Entry(r.getObject(1,UUID.class),r.getString(2),
                        r.getString(3),r.getString(4),r.getBigDecimal(5))).list();
        var stocks = db.sql("select id from bb_purchase_batch where merchant_id=? and trip_id=? order by purchased_at,id")
                .params(owner,trip).query(UUID.class).list().stream().flatMap(id -> purchases.batchUnits(id).stream()).toList();
        Map<UUID,UUID> used = new HashMap<>();
        db.sql("""
                select s.stock_unit_id,s.receipt_id from bb_shop_share s join bb_shop_receipt r on r.id=s.receipt_id
                where r.merchant_id=? and r.trip_id=?
                """).params(owner,trip).query((r,n) -> used.put(r.getObject(1,UUID.class),r.getObject(2,UUID.class))).list();
        var ids = stocks.stream().map(s -> s.item().productId()).distinct().toList();
        Map<String,com.bobbuy.model.Product> catalog = new HashMap<>();
        if (!ids.isEmpty()) products.findAllByMerchantIdAndIdIn(owner,ids).forEach(p -> catalog.put(p.getId(),p));
        return ApiResponse.success(new Workspace(entries,stocks.stream().map(s -> {
            var p = catalog.get(s.item().productId());
            return new Unit(s,p == null ? null : p.getItemNumber(),p == null ? Map.of() : p.getName(),
                    used.get(s.unit().stockUnitId()));
        }).toList()));
    }

    public record Scan(UUID id, JsonNode items) {}
    public record View(Detail detail, String image, List<Scan> scans) {}

    @GetMapping("/{id}")
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public ApiResponse<View> view(@PathVariable long trip, @PathVariable UUID id) {
        admitted(trip);
        requireTrip(trip,id);
        var image = db.sql("select image_base64 from bb_shop_receipt where id=?").param(id).query(String.class).single();
        var scans = receipts.candidates(id).stream().map(c ->
                new Scan(c.candidate().candidateId(),c.raw().path("receiptItems"))).toList();
        return ApiResponse.success(new View(receipts.detail(id),image,scans));
    }

    @PostMapping("/upload")
    public ApiResponse<Saved> upload(@PathVariable long trip, @RequestHeader("X-Operation-Id") UUID key,
                                     @RequestBody Upload input) {
        // The domain checks admission after operation replay. Always authorize the URL first.
        scope.legacyTrip(trip);
        var t = input.ticket();
        String image = input.imageBase64();
        if (t == null || !Objects.equals(t.tripId(),trip) || t.soldAt()==null || t.store()==null || t.store().isBlank()
                || t.store().length()>160 || t.number()==null || t.number().isBlank() || t.number().length()>120
                || input.fileName()==null || input.fileName().length()>160 || image==null || image.length()>8_388_608
                || !(image.startsWith("data:image/jpeg;base64,/9j/") || image.startsWith("data:image/png;base64,iVBORw0KGgo")))
            throw new ResponseStatusException(BAD_REQUEST);
        var result = receipts.upload(key,input);
        requireTrip(trip,result.receiptId());
        return ApiResponse.success(result);
    }

    @PostMapping("/recognize")
    public ApiResponse<Candidate> recognize(@PathVariable long trip, @RequestHeader("X-Operation-Id") UUID key,
                                             @RequestBody UUID id) {
        requireTrip(trip,id);
        return ApiResponse.success(receipts.recognize(key,id));
    }

    @PostMapping("/confirm")
    public ApiResponse<Result> confirm(@PathVariable long trip, @RequestHeader("X-Operation-Id") UUID key,
                                        @RequestBody Review review) {
        requireTrip(trip,review.receiptId());
        if (review.lines().isEmpty() || review.lines().size()>500 || review.lines().stream().anyMatch(l ->
                l.shares().stream().anyMatch(s -> s.unit()==null || s.unit().stockUnitId()==null)))
            throw new ResponseStatusException(BAD_REQUEST);
        return ApiResponse.success(receipts.confirm(key,review));
    }

    @GetMapping("/operations/{action}/{key}")
    public ApiResponse<?> result(@PathVariable long trip,@PathVariable String action,@PathVariable UUID key) {
        scope.legacyTrip(trip);
        return switch(action) {
            case "upload" -> checked(trip,receipts.uploadResult(key),Saved::receiptId);
            case "recognize" -> checked(trip,receipts.recognitionResult(key),Candidate::receiptId);
            case "confirm" -> checked(trip,receipts.reviewResult(key),Result::receiptId);
            default -> throw new ResponseStatusException(BAD_REQUEST);
        };
    }

    private <T> ApiResponse<T> checked(long trip,T result,java.util.function.Function<T,UUID> id) {
        requireTrip(trip,id.apply(result));
        return ApiResponse.success(result);
    }

    @ExceptionHandler({MerchantReceipts.Conflict.class,MerchantPurchases.Conflict.class,MerchantOperations.Conflict.class})
    ResponseEntity<ApiError> conflict(RuntimeException failure) {
        // Domain messages can include a stock UUID. Expose only known condition codes.
        String reason = Objects.toString(failure.getMessage(),"").split(" ",2)[0];
        String code = failure instanceof MerchantOperations.Conflict ? "OPERATION_CONFLICT" : switch (reason) {
            case "PURCHASE_STALE", "PURCHASE_STOCK", "PURCHASE_DUPLICATE",
                 "RECEIPT_DUPLICATE_REVIEW", "RECEIPT_ALREADY_MATCHED", "RECEIPT_DUPLICATE_UNIT",
                 "RECEIPT_STALE", "RECEIPT_CONFIRMED", "RECEIPT_BASIS", "RECEIPT_QUANTITY",
                 "RECEIPT_MONEY", "RECEIPT_BALANCE", "RECEIPT_LINE", "RECEIPT_PRIVATE",
                 "RECEIPT_TRIP", "RECEIPT_DISABLED", "RECEIPT_UNKNOWN", "RECEIPT_IMAGE" -> reason;
            default -> "RECEIPT_CONFLICT";
        };
        return ResponseEntity.status(409).body(new ApiError(code,"Check receipt and stock"));
    }
}

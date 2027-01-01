package com.bobbuy.api;

import com.bobbuy.api.response.ApiError;
import com.bobbuy.api.response.ApiResponse;
import com.bobbuy.service.*;
import com.bobbuy.service.MerchantStock.*;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/merchant/stock")
public class MerchantStockController {
    private final MerchantStock stock;

    private final StockDispositions dispositions;

    private final MerchantStockEntry entry;

    private final MerchantStockAccess access;

    @GetMapping("/trips/{tripId}/access")
    public ApiResponse<MerchantStockAccess.Snapshot> access(@PathVariable long tripId) {
        return ApiResponse.success(access.snapshot(tripId));
    }

    public MerchantStockController(MerchantStock stock, StockDispositions dispositions, MerchantStockEntry entry,
                                   MerchantStockAccess access) {
        this.access=access;
        this.entry=entry;
        this.stock=stock;
        this.dispositions=dispositions;
    }

    @PostMapping("/entry/preview")
    public ApiResponse<MerchantStockEntry.Preview> preview(@RequestBody MerchantStockEntry.SelectionInput input) {
        return ApiResponse.success(entry.preview(input));
    }

    @PostMapping("/entry/confirm")
    public ApiResponse<MerchantStockEntry.Result> confirm(@RequestHeader("X-Operation-Id") UUID key,
            @RequestBody MerchantStockEntry.Preview expected) {
        return ApiResponse.success(entry.confirm(key,expected));
    }

    @GetMapping("/operations/entry/{key}")
    public ApiResponse<MerchantStockEntry.Result> entryResult(@PathVariable UUID key) {
        return ApiResponse.success(entry.result(key));
    }

    @PostMapping("/dispositions")
    public ApiResponse<StockDispositions.Result> dispose(@RequestHeader("X-Operation-Id") UUID key,
            @RequestBody StockDispositions.Input input) {
        return ApiResponse.success(dispositions.dispose(key,input));
    }

    @GetMapping("/operations/disposition/{key}")
    public ApiResponse<StockDispositions.Result> disposition(@PathVariable UUID key) {
        return ApiResponse.success(dispositions.result(key));
    }

    @GetMapping("/{id}/origin")
    public ApiResponse<StockDispositions.Origin> origin(@PathVariable UUID id) {
        return ApiResponse.success(dispositions.origin(id));
    }

    @PostMapping("/receive")
    public ApiResponse<Receipt> receive(@RequestHeader("X-Operation-Id") UUID key, @RequestBody Intake input) {
        return ApiResponse.success(stock.receive(key,input));
    }

    @PostMapping("/assign")
    public ApiResponse<Receipt> assign(@RequestHeader("X-Operation-Id") UUID key, @RequestBody Assign input) {
        return ApiResponse.success(stock.assign(key,input));
    }

    @PostMapping("/move")
    public ApiResponse<Receipt> move(@RequestHeader("X-Operation-Id") UUID key, @RequestBody Move input) {
        return ApiResponse.success(stock.move(key,input));
    }

    @PostMapping("/withdraw")
    public ApiResponse<MerchantRequests.Receipt> withdraw(@RequestHeader("X-Operation-Id") UUID key,
            @RequestBody RequestLineBridge.Withdraw input) {
        return ApiResponse.success(stock.withdraw(key,input));
    }

    @GetMapping("/operations/{action}/{key}")
    public ApiResponse<Receipt> result(@PathVariable String action, @PathVariable UUID key) {
        return ApiResponse.success(stock.result(action,key));
    }

    @GetMapping("/counts")
    public ApiResponse<Counts> counts(@RequestParam long tripId) {
        return ApiResponse.success(stock.counts(tripId));
    }

    @GetMapping
    public ApiResponse<List<Entry>> list(@RequestParam(required=false) Long tripId,
            @RequestParam(required=false) UUID profileId, @RequestParam(defaultValue="0") int offset) {
        return ApiResponse.success(stock.list(tripId,profileId,offset));
    }

    @GetMapping("/{id}")
    public ApiResponse<Trace> trace(@PathVariable UUID id) {
        return ApiResponse.success(stock.trace(id));
    }

    @ExceptionHandler({org.springframework.web.bind.MissingRequestHeaderException.class,
            org.springframework.web.method.annotation.MethodArgumentTypeMismatchException.class,
            org.springframework.http.converter.HttpMessageNotReadableException.class})
    ResponseEntity<ApiError> invalid() {
        return ResponseEntity.badRequest().body(new ApiError("INVALID_REQUEST","Invalid request"));
    }

    @ExceptionHandler(MerchantOperations.Conflict.class)
    ResponseEntity<ApiError> replayConflict() {
        return ResponseEntity.status(409).body(new ApiError("OPERATION_CONFLICT","Operation content changed"));
    }

    @ExceptionHandler({MerchantPurchases.Conflict.class,MerchantRequests.Conflict.class,
            MerchantMultiDrafts.Conflict.class,MerchantPicking.Conflict.class,MerchantPriceRevisions.Conflict.class,MerchantAmendments.Conflict.class})
    ResponseEntity<ApiError> conflict(RuntimeException conflict) {
        return ResponseEntity.status(409).body(new ApiError("STOCK_CONFLICT",conflict.getMessage()));
    }
}

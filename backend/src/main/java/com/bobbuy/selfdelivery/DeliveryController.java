package com.bobbuy.selfdelivery;

import com.bobbuy.api.response.ApiResponse;
import com.bobbuy.service.MerchantOperations;
import com.bobbuy.service.MerchantPicking;
import com.bobbuy.service.MerchantPurchases;
import java.util.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/merchant/delivery")
@ConditionalOnProperty(name="bobbuy.delivery.enabled",havingValue="true")
public class DeliveryController {
    private final DeliveryWork work;
    private final DeliveryLedger ledger;

    public DeliveryController(DeliveryWork work, DeliveryLedger ledger) {
        this.work = work;
        this.ledger = ledger;
    }

    private <T> ResponseEntity<ApiResponse<T>> ok(T value) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ApiResponse.success(value));
    }

    @GetMapping("/trips/{trip}")
    public ResponseEntity<?> route(@PathVariable long trip) { return ok(work.route(trip)); }

    @GetMapping("/trips/{trip}/orders/{order}/companions")
    public ResponseEntity<?> companions(@PathVariable long trip, @PathVariable long order) {
        return ok(work.companions(trip,order));
    }

    @GetMapping("/profiles/{profile}")
    public ResponseEntity<?> history(@PathVariable UUID profile) { return ok(ledger.history(profile)); }

    @PostMapping("/addresses/{operation}")
    public ResponseEntity<?> fill(@PathVariable UUID operation, @RequestBody DeliveryWork.Fill input) {
        return ok(work.fill(operation,input));
    }

    @PostMapping("/sort/{operation}")
    public ResponseEntity<?> reorder(@PathVariable UUID operation, @RequestBody DeliveryWork.Sort input) {
        return ok(work.reorder(operation,input));
    }

    @PostMapping("/attempts/{operation}")
    public ResponseEntity<?> record(@PathVariable UUID operation, @RequestBody DeliveryWork.Attempt input) {
        return ok(work.record(operation,input));
    }

    @GetMapping("/results/{operation}")
    public ResponseEntity<?> result(@PathVariable UUID operation, @RequestParam(defaultValue="false") boolean sort) {
        return ok(work.result(operation,sort));
    }

    @ExceptionHandler(DeliveryWork.Conflict.class)
    ResponseEntity<?> conflict(DeliveryWork.Conflict e) {
        return ResponseEntity.status(409).body(Map.of("code",e.getMessage()));
    }

    @ExceptionHandler({MerchantPicking.Conflict.class, MerchantPurchases.Conflict.class, MerchantOperations.Conflict.class})
    ResponseEntity<?> stale() {
        return ResponseEntity.status(409).body(Map.of("code","DELIVERY_RECHECK"));
    }
}

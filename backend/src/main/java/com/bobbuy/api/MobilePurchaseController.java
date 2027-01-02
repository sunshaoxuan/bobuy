package com.bobbuy.api;

import com.bobbuy.api.response.ApiResponse;
import com.bobbuy.service.MerchantOperations;
import com.bobbuy.service.MerchantPurchases;
import com.bobbuy.service.MobilePurchases;
import com.bobbuy.service.MobileDemand;
import com.bobbuy.service.MerchantMultiDrafts;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/merchant/trips/{trip}/purchases")
public class MobilePurchaseController {
    private final MobilePurchases service;

    public MobilePurchaseController(MobilePurchases service) { this.service = service; }

    @GetMapping
    public ApiResponse<?> board(@PathVariable long trip) {
        return ApiResponse.success(service.board(trip));
    }

    @GetMapping("/listing-categories")
    public ApiResponse<?> listingCategories(@PathVariable long trip) {
        return ApiResponse.success(service.listingCategories(trip));
    }

    @GetMapping("/{operation}")
    public ApiResponse<?> result(@PathVariable long trip, @PathVariable UUID operation) {
        return ApiResponse.success(service.result(trip,operation));
    }

    @PostMapping("/{operation}")
    public ApiResponse<?> save(@PathVariable long trip, @PathVariable UUID operation,
                               @RequestBody MobilePurchases.Input input) {
        return ApiResponse.success(service.save(trip,operation,input));
    }

    @PostMapping("/sources/{operation}")
    public ApiResponse<?> link(@PathVariable long trip, @PathVariable UUID operation,
                               @RequestBody MobileDemand.Link input) {
        return ApiResponse.success(service.link(trip,operation,input));
    }

    @ExceptionHandler({MerchantMultiDrafts.Conflict.class,MerchantPurchases.Conflict.class,MerchantOperations.Conflict.class})
    @ResponseStatus(HttpStatus.CONFLICT)
    public ApiResponse<?> conflict() {
        return ApiResponse.error("PURCHASE_CHANGED");
    }
}

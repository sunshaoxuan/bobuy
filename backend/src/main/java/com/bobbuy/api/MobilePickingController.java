package com.bobbuy.api;

import com.bobbuy.api.response.ApiError;
import com.bobbuy.api.response.ApiResponse;
import com.bobbuy.service.*;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/merchant/picking")
public class MobilePickingController {
    private final MobilePicking mobile;
    private final MerchantPicking picking;

    public MobilePickingController(MobilePicking mobile, MerchantPicking picking) {
        this.mobile = mobile;
        this.picking = picking;
    }

    @GetMapping("/trips/{trip}")
    public ApiResponse<MobilePicking.View> view(@PathVariable long trip) {
        return ApiResponse.success(mobile.view(trip));
    }

    public record Request(MerchantPicking.Token token, Boolean picked) {}

    @PostMapping("/review")
    public ApiResponse<MerchantPicking.Change> review(@RequestHeader("X-Operation-Id") UUID key,
                                                      @RequestBody Request request) {
        var token = request.token();
        if (request.picked() == null || token == null || token.profileId() == null || token.target() == null
                || token.allocationId() == null || token.unit() == null || token.unit().stockUnitId() == null)
            throw new IllegalArgumentException();
        return ApiResponse.success(picking.review(key,new MerchantPicking.Change(token,request.picked())));
    }

    @GetMapping("/operations/{key}")
    public ApiResponse<MerchantPicking.Change> result(@PathVariable UUID key) {
        return ApiResponse.success(picking.result(key));
    }

    @ExceptionHandler({IllegalArgumentException.class, org.springframework.web.bind.MissingRequestHeaderException.class,
            org.springframework.http.converter.HttpMessageNotReadableException.class,
            org.springframework.web.method.annotation.MethodArgumentTypeMismatchException.class})
    ResponseEntity<ApiError> invalid() {
        return ResponseEntity.badRequest().body(new ApiError("INVALID_REQUEST","Invalid picking request"));
    }

    @ExceptionHandler({MerchantPicking.Conflict.class, MerchantPurchases.Conflict.class, MerchantOperations.Conflict.class})
    ResponseEntity<ApiError> conflict() {
        return ResponseEntity.status(409).body(new ApiError("PICK_CONFLICT","Refresh picking board"));
    }
}

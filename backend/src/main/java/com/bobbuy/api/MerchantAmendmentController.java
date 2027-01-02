package com.bobbuy.api;

import com.bobbuy.api.response.ApiResponse;
import com.bobbuy.service.MerchantAmendments;
import com.bobbuy.service.MerchantAmendments.*;
import com.bobbuy.service.MerchantOperations;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/merchant/order-amendments")
public class MerchantAmendmentController {
    private final MerchantAmendments service;

    public MerchantAmendmentController(MerchantAmendments service) { this.service=service; }

    @GetMapping("/{orderId}")
    public ApiResponse<State> state(@PathVariable long orderId) {
        return ApiResponse.success(service.state(orderId));
    }

    @GetMapping("/{orderId}/capability")
    public ApiResponse<Boolean> available(@PathVariable long orderId) {
        return ApiResponse.success(service.available(orderId));
    }

    @PostMapping
    public ApiResponse<Receipt> amend(@RequestHeader("X-Operation-Id") UUID key,@RequestBody Input input) {
        return ApiResponse.success(service.amend(key,input));
    }

    @GetMapping("/operations/{key}")
    public ApiResponse<Receipt> result(@PathVariable UUID key) {
        return ApiResponse.success(service.result(key));
    }

    @ExceptionHandler(MerchantOperations.Conflict.class)
    ResponseEntity<?> conflict() {
        return ResponseEntity.status(409).body(Map.of("code","OPERATION_CONFLICT"));
    }

    @ExceptionHandler({org.springframework.web.bind.MissingRequestHeaderException.class,
        org.springframework.web.method.annotation.MethodArgumentTypeMismatchException.class,
        org.springframework.http.converter.HttpMessageNotReadableException.class})
    ResponseEntity<Void> malformed() {
        return ResponseEntity.badRequest().build();
    }

    @ExceptionHandler(com.bobbuy.service.MerchantAmendments.Conflict.class)
    ResponseEntity<?> amendmentConflict(com.bobbuy.service.MerchantAmendments.Conflict conflict) {
        return ResponseEntity.status(409).body(Map.of("code",conflict.getMessage()));
    }
}

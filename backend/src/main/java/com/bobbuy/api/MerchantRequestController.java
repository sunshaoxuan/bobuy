package com.bobbuy.api;

import com.bobbuy.api.response.ApiError;
import com.bobbuy.api.response.ApiResponse;
import com.bobbuy.service.MerchantOperations;
import com.bobbuy.service.MerchantRequests;
import com.bobbuy.service.MerchantRequests.*;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/merchant/requests")
public class MerchantRequestController {
    private final MerchantRequests requests;

    public MerchantRequestController(MerchantRequests requests) { this.requests = requests; }

    @PostMapping
    public ApiResponse<Receipt> create(@RequestHeader("X-Operation-Id") UUID key, @RequestBody Create input) {
        return ApiResponse.success(requests.create(key,input));
    }

    @PostMapping("/changes")
    public ApiResponse<Receipt> change(@RequestHeader("X-Operation-Id") UUID key, @RequestBody Change input) {
        return ApiResponse.success(requests.change(key,input));
    }

    @GetMapping
    public ApiResponse<List<Unit>> list(@RequestParam(defaultValue="PENDING") State state,
            @RequestParam(required=false) UUID profileId, @RequestParam(defaultValue="0") int offset) {
        return ApiResponse.success(requests.list(state,profileId,offset));
    }

    @GetMapping("/{id}")
    public ApiResponse<Unit> get(@PathVariable UUID id) { return ApiResponse.success(requests.get(id)); }

    @GetMapping("/{id}/history")
    public ApiResponse<List<Event>> history(@PathVariable UUID id) { return ApiResponse.success(requests.history(id)); }

    @GetMapping("/operations/{action}/{key}")
    public ApiResponse<Receipt> result(@PathVariable String action, @PathVariable UUID key) {
        return ApiResponse.success(requests.result(action,key));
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

    @ExceptionHandler(Conflict.class)
    ResponseEntity<ApiError> conflict(Conflict conflict) {
        return ResponseEntity.status(409).body(new ApiError("REQUEST_CONFLICT",conflict.getMessage()));
    }
}

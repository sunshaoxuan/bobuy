package com.bobbuy.api;

import com.bobbuy.api.response.ApiResponse;
import com.bobbuy.service.MerchantOperations;
import com.bobbuy.service.MerchantPreview;
import com.bobbuy.service.MerchantPreviewConfirmation;
import com.bobbuy.service.MerchantPreviewConfirmation.*;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/merchant/order-preview")
public class MerchantPreviewConfirmationController {
    private final MerchantPreviewConfirmation service;

    private final MerchantPreview previews;

    public MerchantPreviewConfirmationController(MerchantPreviewConfirmation service, MerchantPreview previews) {
        this.previews = previews;
        this.service = service;
    }

    @PostMapping("/paste-events")
    public ApiResponse<Map<String,UUID>> register(@RequestHeader("X-Operation-Id") UUID key,
                                                  @RequestBody MerchantPreview.Request request) {
        return ApiResponse.success(Map.of("pasteEventId",previews.registerPaste(key,request)));
    }

    @PostMapping("/confirm")
    public ApiResponse<Receipt> confirm(@RequestHeader("X-Operation-Id") UUID key, @RequestBody Input input) {
        return ApiResponse.success(service.confirm(key,input));
    }

    @GetMapping("/operations/{key}")
    public ApiResponse<History> history(@PathVariable UUID key) {
        return ApiResponse.success(service.history(key));
    }

    @ExceptionHandler(Review.class)
    ResponseEntity<?> review(Review e) {
        return ResponseEntity.status(409).body(Map.of("code",e.getMessage(),"current",e.current));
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

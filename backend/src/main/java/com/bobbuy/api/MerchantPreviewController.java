package com.bobbuy.api;

import com.bobbuy.api.response.ApiResponse;
import com.bobbuy.service.MerchantPreview;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.*;

@RestController
public class MerchantPreviewController {
    private final MerchantPreview previews;

    public MerchantPreviewController(MerchantPreview previews) {
        this.previews = previews;
    }

    @PostMapping("/api/merchant/order-preview")
    public ApiResponse<MerchantPreview.Result> preview(@RequestBody MerchantPreview.Request request) {
        return ApiResponse.success(previews.preview(request));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<Void> malformed() {
        return ResponseEntity.badRequest().build();
    }
}

package com.bobbuy.selfdelivery;

import com.bobbuy.api.response.ApiResponse;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class SelfDeliveryController {
    private final SelfDeliveryService service;

    public SelfDeliveryController(SelfDeliveryService service) {
        this.service = service;
    }

    @GetMapping("/api/merchant/trips/{tripId}/self-delivery")
    public ResponseEntity<ApiResponse<SelfDeliveryService.Overview>> overview(@PathVariable long tripId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(ApiResponse.success(service.overview(tripId)));
    }
}

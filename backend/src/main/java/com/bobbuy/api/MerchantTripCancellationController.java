package com.bobbuy.api;

import com.bobbuy.api.response.ApiResponse;
import com.bobbuy.service.MerchantTripCancellation;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/merchant/trip-cancellations")
public class MerchantTripCancellationController {
    private final MerchantTripCancellation cancellations;

    public MerchantTripCancellationController(MerchantTripCancellation cancellations) {
        this.cancellations = cancellations;
    }

    public record Cancel(String reason, MerchantTripCancellation.Action action) {}
    public record Resolve(Long targetTripId) {}

    @GetMapping("/{id}")
    public ApiResponse<MerchantTripCancellation.Impact> impact(@PathVariable Long id) {
        return ApiResponse.success(cancellations.impact(id));
    }

    @PostMapping("/{id}")
    public ApiResponse<MerchantTripCancellation.Impact> cancel(@PathVariable Long id, @RequestBody Cancel input) {
        return ApiResponse.success(cancellations.cancel(id, input.reason(), input.action()));
    }

    @PostMapping("/{id}/orders/{orderId}")
    public ApiResponse<MerchantTripCancellation.Impact> resolve(@PathVariable Long id, @PathVariable Long orderId,
                                                               @RequestBody Resolve input) {
        return ApiResponse.success(cancellations.resolve(id, orderId, input.targetTripId()));
    }
}

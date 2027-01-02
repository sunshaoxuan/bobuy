package com.bobbuy.api;

import com.bobbuy.api.response.ApiResponse;
import com.bobbuy.service.TripCustomers;
import com.bobbuy.service.MerchantProductLookup;
import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/merchant/trips/{tripId}/customers")
public class TripCustomerController {
    private final TripCustomers customers;
    public TripCustomerController(TripCustomers customers) { this.customers = customers; }

    @GetMapping
    public ApiResponse<TripCustomers.View> view(@PathVariable long tripId) {
        return ApiResponse.success(customers.view(tripId));
    }

    @GetMapping("/products")
    public ApiResponse<List<TripCustomers.Choice>> choices(@PathVariable long tripId) {
        return ApiResponse.success(customers.choices(tripId));
    }

    @GetMapping("/product-lookup")
    public ApiResponse<MerchantProductLookup.Page> search(@PathVariable long tripId,
            @RequestParam(defaultValue="") String q, @RequestParam(defaultValue="0") int page,
            @RequestParam(defaultValue="24") int size, @RequestParam(required=false) String currency,
            @RequestParam(required=false) String productId) {
        return ApiResponse.success(customers.search(tripId,q,page,size,currency,productId));
    }

    @PostMapping("/join/{profileId}")
    public ApiResponse<Void> join(@PathVariable long tripId, @PathVariable UUID profileId) {
        customers.join(tripId,profileId);
        return ApiResponse.success(null);
    }

    @PostMapping("/order-drafts")
    public ApiResponse<com.bobbuy.service.MerchantOrderDrafts.Draft> accountDraft(@PathVariable long tripId,
            @RequestBody TripCustomers.Create input) {
        return ApiResponse.success(customers.accountDraft(tripId,input));
    }

    @PostMapping("/orders")
    public ApiResponse<Void> create(@PathVariable long tripId, @RequestBody TripCustomers.Create input) {
        customers.create(tripId,input);
        return ApiResponse.success(null);
    }

    @PostMapping("/orders/{orderId}")
    public ApiResponse<Void> change(@PathVariable long tripId, @PathVariable long orderId,
                                    @RequestBody TripCustomers.Change input) {
        customers.change(tripId,orderId,input);
        return ApiResponse.success(null);
    }
}

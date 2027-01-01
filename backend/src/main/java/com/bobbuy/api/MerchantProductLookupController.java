package com.bobbuy.api;

import com.bobbuy.api.response.ApiResponse;
import com.bobbuy.service.MerchantProductLookup;
import org.springframework.web.bind.annotation.*;

@RestController
public class MerchantProductLookupController {
    private final MerchantProductLookup lookup;

    public MerchantProductLookupController(MerchantProductLookup lookup) {
        this.lookup = lookup;
    }

    @GetMapping("/api/merchant/product-lookup")
    public ApiResponse<MerchantProductLookup.Page> search(
            @RequestParam(defaultValue="") String q, @RequestParam(defaultValue="0") int page,
            @RequestParam(defaultValue="24") int size, @RequestParam(required=false) String currency,
            @RequestParam(required=false) String productId) {
        return ApiResponse.success(lookup.search(q,page,size,currency,productId));
    }
}

package com.bobbuy.api;

import com.bobbuy.api.response.ApiResponse;
import com.bobbuy.service.MerchantOperations;
import com.bobbuy.service.MerchantPriceDesk;
import com.bobbuy.service.MerchantPriceRevisions.*;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/merchant")
public class MerchantPriceController {
    private final MerchantPriceDesk desk;
    public MerchantPriceController(MerchantPriceDesk desk) { this.desk = desk; }

    @GetMapping("/share-prices/{order}/enabled")
    public ApiResponse<Boolean> enabled(@PathVariable long order) {
        return ApiResponse.success(desk.enabled(order));
    }

    @GetMapping("/share-prices/{order}")
    public ApiResponse<MerchantPriceDesk.View> view(@PathVariable long order) {
        return ApiResponse.success(desk.view(order));
    }

    @GetMapping("/share-prices/{order}/{line}/{allocation}")
    public ApiResponse<List<Audit>> history(@PathVariable long order, @PathVariable long line,
                                             @PathVariable UUID allocation) {
        return ApiResponse.success(desk.history(order,line,allocation));
    }

    @PostMapping("/share-prices")
    public ApiResponse<Receipt> write(@RequestHeader("X-Operation-Id") UUID key,
                                      @RequestBody MerchantPriceDesk.Input input) {
        return ApiResponse.success(desk.write(key,input));
    }

    @GetMapping("/operations/price-revision/{id}")
    public ApiResponse<Receipt> result(@PathVariable UUID id) {
        return ApiResponse.success(desk.result(id));
    }

    @ExceptionHandler({Conflict.class, MerchantOperations.Conflict.class, com.bobbuy.service.MerchantPurchases.Conflict.class})
    ResponseEntity<Void> conflict() { return ResponseEntity.status(409).build(); }

    @ExceptionHandler({IllegalArgumentException.class, org.springframework.web.bind.MissingRequestHeaderException.class,
            org.springframework.http.converter.HttpMessageNotReadableException.class,
            org.springframework.web.method.annotation.MethodArgumentTypeMismatchException.class})
    ResponseEntity<Void> invalid() { return ResponseEntity.badRequest().build(); }
}

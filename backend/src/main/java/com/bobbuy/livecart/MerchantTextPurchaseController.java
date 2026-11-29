package com.bobbuy.livecart;

import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/merchant/live-carts")
public class MerchantTextPurchaseController {
    private final TextPurchaseService service;

    public MerchantTextPurchaseController(TextPurchaseService service) {
        this.service = service;
    }

    @PostMapping("/text-requests")
    public TextPurchaseService.TextResult addForCustomer(@RequestBody TextPurchaseService.TextRequest request) {
        return service.addMerchantTarget(request);
    }

    @PostMapping("/{cartId}/text-requests")
    public TextPurchaseService.TextResult add(@PathVariable long cartId, @RequestBody TextPurchaseService.TextRequest request) {
        return service.addMerchantCart(cartId, request);
    }

    @PostMapping("/{cartId}/lines/{lineId}/link")
    public LiveCartModels.Cart link(@PathVariable long cartId, @PathVariable long lineId, @RequestBody CustomerTextPurchaseController.LinkRequest request) {
        return service.link(cartId, lineId, request.productId(), request.expectedVersion(), null, false);
    }

    @DeleteMapping("/{cartId}/lines/{lineId}/link")
    public LiveCartModels.Cart unlink(@PathVariable long cartId, @PathVariable long lineId, @RequestParam long expectedVersion) {
        return service.unlink(cartId, lineId, expectedVersion, null, false);
    }

    @PostMapping("/{cartId}/lines/{lineId}/dismiss")
    public LiveCartModels.Cart dismiss(@PathVariable long cartId, @PathVariable long lineId, @RequestBody CustomerTextPurchaseController.VersionRequest request) {
        return service.dismiss(cartId, lineId, request.expectedVersion(), null, false);
    }

    @PostMapping("/{cartId}/lines/{lineId}/temporary")
    public LiveCartModels.Cart temporary(@PathVariable long cartId, @PathVariable long lineId, @RequestBody CustomerTextPurchaseController.VersionRequest request, Authentication ignored) {
        return service.temporary(cartId, lineId, request.expectedVersion(), null, false);
    }
}

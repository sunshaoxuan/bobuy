package com.bobbuy.livecart;

import java.util.UUID;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/cart")
public class CustomerTextPurchaseController {
    private final TextPurchaseService service;

    public CustomerTextPurchaseController(TextPurchaseService service) {
        this.service = service;
    }

    @PostMapping("/text-requests")
    public TextPurchaseService.TextResult add(@RequestBody TextPurchaseService.TextRequest request, Authentication authentication) {
        return service.addCustomer(request, authentication);
    }

    @DeleteMapping("/text-requests/{batchId}")
    public LiveCartModels.Cart undo(@PathVariable UUID batchId, @RequestParam long expectedVersion, Authentication authentication) {
        return service.undo(batchId, expectedVersion, authentication);
    }

    @PostMapping("/{cartId}/lines/{lineId}/link")
    public LiveCartModels.Cart link(@PathVariable long cartId, @PathVariable long lineId, @RequestBody LinkRequest request, Authentication authentication) {
        return service.link(cartId, lineId, request.productId(), request.expectedVersion(), authentication, true);
    }

    @DeleteMapping("/{cartId}/lines/{lineId}/link")
    public LiveCartModels.Cart unlink(@PathVariable long cartId, @PathVariable long lineId, @RequestParam long expectedVersion, Authentication authentication) {
        return service.unlink(cartId, lineId, expectedVersion, authentication, true);
    }

    @PostMapping("/{cartId}/lines/{lineId}/dismiss")
    public LiveCartModels.Cart dismiss(@PathVariable long cartId, @PathVariable long lineId, @RequestBody VersionRequest request, Authentication authentication) {
        return service.dismiss(cartId, lineId, request.expectedVersion(), authentication, true);
    }

    @PostMapping("/{cartId}/lines/{lineId}/temporary")
    public LiveCartModels.Cart temporary(@PathVariable long cartId, @PathVariable long lineId, @RequestBody VersionRequest request, Authentication authentication) {
        return service.temporary(cartId, lineId, request.expectedVersion(), authentication, true);
    }

    public record LinkRequest(String productId, long expectedVersion) {}
    public record VersionRequest(long expectedVersion) {}
}

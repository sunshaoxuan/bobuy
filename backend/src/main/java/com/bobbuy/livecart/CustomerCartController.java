package com.bobbuy.livecart;

import java.util.List;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/cart")
public class CustomerCartController {
    private final LiveCartService service;

    public CustomerCartController(LiveCartService service) {
        this.service = service;
    }

    @GetMapping
    public List<LiveCartModels.Cart> get(Authentication authentication) {
        return service.customerCarts(authentication);
    }

    @GetMapping("/{cartId}")
    public LiveCartModels.Cart get(@PathVariable long cartId, Authentication authentication) {
        return service.customerCart(cartId, authentication);
    }

    @PostMapping("/lines")
    public LiveCartModels.Cart add(@RequestBody LiveCartModels.AddLine input, Authentication authentication) {
        return service.addCustomer(input, authentication);
    }

    @PostMapping("/import-draft")
    public LiveCartModels.Cart importDraft(@RequestBody LiveCartModels.ImportDraft input, Authentication authentication) {
        return service.importCustomerDraft(input, authentication);
    }

    @PatchMapping("/{cartId}/lines/{lineId}")
    public LiveCartModels.Cart change(@PathVariable long cartId, @PathVariable long lineId,
                                      @RequestBody LiveCartModels.ChangeLine input, Authentication authentication) {
        return service.customerChange(cartId, lineId, input, authentication, false);
    }

    @DeleteMapping("/{cartId}/lines/{lineId}")
    public LiveCartModels.Cart delete(@PathVariable long cartId, @PathVariable long lineId,
                                      @RequestParam long expectedVersion, Authentication authentication) {
        return service.customerChange(cartId, lineId, new LiveCartModels.ChangeLine(null, null, null, expectedVersion), authentication, true);
    }

    @PatchMapping("/lines/{lineId}")
    public LiveCartModels.Cart changeCanonical(@PathVariable long lineId, @RequestBody LiveCartModels.ChangeLine input,
                                               Authentication authentication) {
        return service.customerChangeByLine(lineId, input, authentication, false);
    }

    @DeleteMapping("/lines/{lineId}")
    public LiveCartModels.Cart deleteCanonical(@PathVariable long lineId, @RequestParam long expectedVersion,
                                               Authentication authentication) {
        return service.customerChangeByLine(lineId, new LiveCartModels.ChangeLine(null, null, null, expectedVersion), authentication, true);
    }
}

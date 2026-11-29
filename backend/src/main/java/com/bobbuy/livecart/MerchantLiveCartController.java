package com.bobbuy.livecart;

import java.time.Instant;
import org.springframework.format.annotation.DateTimeFormat;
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
@RequestMapping("/api/merchant/live-carts")
public class MerchantLiveCartController {
    private final LiveCartService service;

    public MerchantLiveCartController(LiveCartService service) {
        this.service = service;
    }

    @GetMapping
    public LiveCartModels.CartList list(@RequestParam(defaultValue = "OPEN") String status,
                                        @RequestParam(defaultValue = "0") long since,
                                        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant activeFrom,
                                        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant activeTo) {
        return service.merchantCarts(status, since, activeFrom, activeTo);
    }

    @GetMapping("/{cartId}")
    public LiveCartModels.Cart get(@PathVariable long cartId) {
        return service.merchantCart(cartId);
    }

    @PostMapping("/{cartId}/lines")
    public LiveCartModels.Cart add(@PathVariable long cartId, @RequestBody LiveCartModels.AddLine input) {
        return service.merchantAdd(cartId, input);
    }

    @PatchMapping("/{cartId}/lines/{lineId}")
    public LiveCartModels.Cart change(@PathVariable long cartId, @PathVariable long lineId, @RequestBody LiveCartModels.ChangeLine input) {
        return service.merchantChange(cartId, lineId, input, false);
    }

    @DeleteMapping("/{cartId}/lines/{lineId}")
    public LiveCartModels.Cart delete(@PathVariable long cartId, @PathVariable long lineId, @RequestParam long expectedVersion) {
        return service.merchantChange(cartId, lineId, new LiveCartModels.ChangeLine(null, null, null, expectedVersion), true);
    }

    @PostMapping("/{cartId}/lines/{lineId}/ready")
    public LiveCartModels.Cart ready(@PathVariable long cartId, @PathVariable long lineId) {
        return service.ready(cartId, lineId, true);
    }

    @DeleteMapping("/{cartId}/lines/{lineId}/ready")
    public LiveCartModels.Cart unready(@PathVariable long cartId, @PathVariable long lineId) {
        return service.ready(cartId, lineId, false);
    }

    @PostMapping("/{cartId}/settlement-preview")
    public LiveCartModels.Preview preview(@PathVariable long cartId, @RequestBody LiveCartModels.SelectLines input) {
        return service.preview(cartId, input.lineIds());
    }

    @PostMapping("/{cartId}/settlements")
    public LiveCartModels.Cart settle(@PathVariable long cartId, @RequestBody LiveCartModels.SelectLines input) {
        return service.settle(cartId, input);
    }

    @PostMapping("/{cartId}/settlements/{sid}/reopen")
    public LiveCartModels.Cart reopen(@PathVariable long cartId, @PathVariable long sid, @RequestBody LiveCartModels.Reopen input) {
        return service.reopen(cartId, sid, input.note());
    }
}

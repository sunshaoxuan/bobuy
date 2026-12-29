package com.bobbuy.api;

import com.bobbuy.api.response.ApiResponse;
import com.bobbuy.service.MerchantOrderDrafts;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/merchant")
public class MerchantOrderDraftController {
    private final MerchantOrderDrafts workflow;

    public MerchantOrderDraftController(MerchantOrderDrafts workflow) { this.workflow = workflow; }
    public record LinkInput(Long accountId) {}
    public record SubmitInput(@NotBlank String productId, @NotNull Integer quantity, @NotNull Double unitPrice) {}

    @GetMapping("/customer-profiles")
    public ApiResponse<List<MerchantOrderDrafts.Profile>> profiles() { return ApiResponse.success(workflow.profiles()); }

    @PostMapping("/customer-profiles")
    public ApiResponse<MerchantOrderDrafts.Profile> createProfile(@RequestBody MerchantOrderDrafts.ProfileInput input) {
        return ApiResponse.success(workflow.createProfile(input));
    }

    @PutMapping("/customer-profiles/{id}")
    public ApiResponse<MerchantOrderDrafts.Profile> updateProfile(@PathVariable UUID id,
            @RequestBody MerchantOrderDrafts.ProfileInput input) {
        return ApiResponse.success(workflow.updateProfile(id, input));
    }

    @PostMapping("/customer-profiles/{id}/link")
    public ApiResponse<MerchantOrderDrafts.Profile> link(@PathVariable UUID id,@RequestBody LinkInput input) {
        return ApiResponse.success(workflow.link(id,input.accountId()));
    }

    @GetMapping("/order-drafts")
    public ApiResponse<List<MerchantOrderDrafts.Draft>> drafts() { return ApiResponse.success(workflow.drafts()); }

    @PostMapping("/order-drafts")
    public ApiResponse<MerchantOrderDrafts.Draft> createDraft(@RequestBody MerchantOrderDrafts.Create input) {
        return ApiResponse.success(workflow.create(input));
    }
    @PostMapping("/order-drafts/{id}/submit")
    public ApiResponse<com.bobbuy.model.OrderHeader> submit(@PathVariable UUID id, @Valid @RequestBody SubmitInput input) {
        return ApiResponse.success(workflow.submit(id,input.productId(),input.quantity(),input.unitPrice()));
    }
}

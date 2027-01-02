package com.bobbuy.api;

import com.bobbuy.api.response.ApiResponse;
import com.bobbuy.service.MerchantOrderDrafts;
import com.bobbuy.service.MerchantOperations;
import com.bobbuy.api.response.ApiError;
import org.springframework.http.ResponseEntity;
import static com.bobbuy.service.MerchantOperations.SAVE_DRAFT;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/merchant")
public class MerchantOrderDraftController {
    private final MerchantOrderDrafts workflow;

    private final MerchantOperations operations;

    public MerchantOrderDraftController(MerchantOrderDrafts workflow, MerchantOperations operations) {
        this.workflow = workflow;
        this.operations = operations;
    }

    @ExceptionHandler(MerchantOperations.Conflict.class)
    ResponseEntity<ApiError> conflict() {
        return ResponseEntity.status(409).body(new ApiError("OPERATION_CONFLICT", "Operation content changed"));
    }
    public record LinkInput(Long accountId) {}
    public record SubmitInput(String productId, Integer quantity, Double unitPrice, Long revision) {
        @AssertTrue public boolean isValid() {
            if (revision!=null) return revision>0 && productId==null && quantity==null && unitPrice==null;
            return productId != null && !productId.isBlank() && quantity != null && unitPrice != null;
        }
    }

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
    public ApiResponse<MerchantOrderDrafts.Draft> createDraft(@RequestBody MerchantOrderDrafts.Create input,
            @RequestHeader(value="X-Operation-Id", required=false) String key) {
        if (key == null) return ApiResponse.success(workflow.create(input));
        UUID id;
        try {
            id = UUID.fromString(key);
            if (!id.toString().equalsIgnoreCase(key)) throw new IllegalArgumentException();
        } catch (IllegalArgumentException ex) {
            throw new com.bobbuy.api.response.ApiException(com.bobbuy.api.response.ErrorCode.INVALID_REQUEST,
                "error.merchant.draft_invalid");
        }
        return ApiResponse.success(operations.execute(SAVE_DRAFT, id, input, () -> workflow.create(input),
            workflow::authorizeReceipt));
    }

    @GetMapping("/operations/save-draft/{id}")
    public ApiResponse<MerchantOrderDrafts.Draft> result(@PathVariable UUID id) {
        return ApiResponse.success(operations.result(SAVE_DRAFT, id, workflow::authorizeReceipt));
    }
    @PutMapping("/order-drafts/{id}/content")
    public ApiResponse<MerchantOrderDrafts.Draft> saveContent(@PathVariable UUID id,
            @RequestBody MerchantOrderDrafts.Save input) {
        return ApiResponse.success(workflow.saveContent(id,input));
    }

    @PostMapping("/order-drafts/{id}/submit")
    public ApiResponse<com.bobbuy.model.OrderHeader> submit(@PathVariable UUID id, @Valid @RequestBody SubmitInput input) {
        if (input.revision()!=null) return ApiResponse.success(workflow.submitSaved(id,input.revision()));
        return ApiResponse.success(workflow.submit(id,input.productId(),input.quantity(),input.unitPrice()));
    }
}

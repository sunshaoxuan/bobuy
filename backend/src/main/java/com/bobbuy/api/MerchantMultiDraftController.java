package com.bobbuy.api;

import com.bobbuy.api.response.ApiError;
import com.bobbuy.api.response.ApiResponse;
import com.bobbuy.service.MerchantMultiDrafts;
import com.bobbuy.service.MerchantMultiDrafts.*;
import com.bobbuy.service.MerchantOperations;
import com.bobbuy.service.MerchantDraftSubmission;
import com.bobbuy.service.MerchantDraftPricing;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/merchant/multi-drafts")
public class MerchantMultiDraftController {
    private final MerchantMultiDrafts drafts;

    private final MerchantDraftSubmission submission;

    private final MerchantDraftPricing pricing;

    public MerchantMultiDraftController(MerchantMultiDrafts drafts, MerchantDraftSubmission submission,
                                        MerchantDraftPricing pricing) {
        this.pricing = pricing;
        this.submission = submission;
        this.drafts = drafts;
    }

    @PostMapping
    public ApiResponse<Receipt> create(@RequestHeader("X-Operation-Id") UUID key, @RequestBody Create input) {
        return ApiResponse.success(drafts.create(key, input));
    }

    @PutMapping("/{id}")
    public ApiResponse<Receipt> edit(@RequestHeader("X-Operation-Id") UUID key, @PathVariable UUID id,
                                     @RequestBody Edit input) {
        return ApiResponse.success(drafts.edit(key, id, input));
    }

    @GetMapping("/trips/{tripId}/pricing")
    public ApiResponse<MerchantDraftPricing.Trip> pricing(@PathVariable long tripId) {
        return ApiResponse.success(pricing.trip(tripId));
    }

    @GetMapping("/{id}/submission-capability")
    public ApiResponse<MerchantDraftSubmission.Capability> capability(@PathVariable UUID id,
            @RequestParam long revision) {
        return ApiResponse.success(submission.capability(id, revision));
    }

    @PostMapping("/{id}/submit")
    public ApiResponse<MerchantDraftSubmission.Result> submit(@RequestHeader("X-Operation-Id") UUID key,
            @PathVariable UUID id, @RequestBody MerchantDraftSubmission.Input input) {
        return ApiResponse.success(submission.submit(key, id, input));
    }

    @GetMapping("/operations/submit/{key}")
    public ApiResponse<MerchantDraftSubmission.Result> submitted(@PathVariable UUID key) {
        return ApiResponse.success(submission.result(key));
    }

    @PostMapping("/{id}/void")
    public ApiResponse<Receipt> voidDraft(@RequestHeader("X-Operation-Id") UUID key, @PathVariable UUID id,
                                          @RequestBody VoidInput input) {
        return ApiResponse.success(drafts.voidDraft(key, id, input));
    }

    @GetMapping
    public ApiResponse<List<Summary>> list(@RequestParam(defaultValue = "DRAFT") State state,
                                           @RequestParam(required = false) UUID profileId) {
        return ApiResponse.success(drafts.list(state, profileId));
    }

    @GetMapping("/{id}")
    public ApiResponse<Draft> get(@PathVariable UUID id) {
        return ApiResponse.success(drafts.get(id));
    }

    @GetMapping("/operations/{action}/{key}")
    public ApiResponse<Receipt> result(@PathVariable String action, @PathVariable UUID key) {
        return ApiResponse.success(drafts.result(action, key));
    }

    @ExceptionHandler({org.springframework.web.bind.MissingRequestHeaderException.class,
            org.springframework.web.method.annotation.MethodArgumentTypeMismatchException.class,
            org.springframework.http.converter.HttpMessageNotReadableException.class})
    ResponseEntity<ApiError> invalid() {
        return ResponseEntity.badRequest().body(new ApiError("INVALID_REQUEST", "Invalid draft request"));
    }

    @ExceptionHandler(MerchantOperations.Conflict.class)
    ResponseEntity<ApiError> replayConflict() {
        return ResponseEntity.status(409).body(new ApiError("OPERATION_CONFLICT", "Operation content changed"));
    }

    @ExceptionHandler(Conflict.class)
    ResponseEntity<ApiError> conflict(Conflict conflict) {
        return ResponseEntity.status(409).body(new ApiError(conflict.getMessage(), "Reload draft before writing"));
    }
}

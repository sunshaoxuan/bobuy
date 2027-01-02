package com.bobbuy.api;

import com.bobbuy.api.response.*;
import com.bobbuy.service.*;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/product-photo-intake/labels")
@ConditionalOnProperty(name="bobbuy.field-label.enabled", havingValue="true")
public class FieldLabelController {
    private final FieldLabelService labels;
    private final FieldLabelImages images;
    public FieldLabelController(FieldLabelService labels,FieldLabelImages images){this.labels=labels;this.images=images;}

    @PostMapping("/{operation}/listing")
    public ApiResponse<?> listing(@PathVariable UUID operation,@RequestBody FieldLabelListing.Details details){
        return ApiResponse.success(labels.supplement(operation,details));
    }

    @PostMapping("/{operation}/front")
    public ApiResponse<?> front(@PathVariable UUID operation,@RequestParam long productVersion,
                                @RequestParam boolean confirmedSafeFront,@RequestPart MultipartFile file) throws java.io.IOException {
        if(file.isEmpty() || file.getSize()>RecommendationImageValidator.MAX_BYTES)
            throw new ApiException(ErrorCode.INVALID_REQUEST,"error.recommendation.image");
        images.front(labels.read(operation),productVersion,confirmedSafeFront,file.getBytes());
        return ApiResponse.success(labels.read(operation));
    }

    @PostMapping("/{operation}")
    public ApiResponse<?> capture(@PathVariable UUID operation, @RequestPart FieldLabelService.Capture capture,
                                  @RequestPart MultipartFile file) throws java.io.IOException {
        if(file.isEmpty() || file.getSize()>RecommendationImageValidator.MAX_BYTES)
            throw new ApiException(ErrorCode.INVALID_REQUEST,"error.recommendation.image");
        return ApiResponse.success(labels.capture(operation,capture,file.getBytes()));
    }

    @PostMapping("/{operation}/retry")
    public ApiResponse<?> retry(@PathVariable UUID operation){
        return ApiResponse.success(labels.capture(operation,null,null));
    }
}

// Global shutdown removes write routes. Existing receipts remain scoped by merchant and operation.
@RestController
@RequestMapping("/api/product-photo-intake/labels")
class FieldLabelHistoryController {
    private final FieldLabelService labels;
    FieldLabelHistoryController(FieldLabelService labels){this.labels=labels;}

    @GetMapping("/{operation}")
    public ApiResponse<?> read(@PathVariable UUID operation){
        return ApiResponse.success(labels.read(operation));
    }
}

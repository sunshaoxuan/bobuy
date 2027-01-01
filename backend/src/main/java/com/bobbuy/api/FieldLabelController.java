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
    public FieldLabelController(FieldLabelService labels){this.labels=labels;}

    @PostMapping("/{operation}")
    public ApiResponse<?> capture(@PathVariable UUID operation, @RequestPart FieldLabelService.Capture capture,
                                  @RequestPart MultipartFile file) throws java.io.IOException {
        if(file.isEmpty() || file.getSize()>RecommendationImageValidator.MAX_BYTES)
            throw new ApiException(ErrorCode.INVALID_REQUEST,"error.recommendation.image");
        return ApiResponse.success(labels.capture(operation,capture,file.getBytes()));
    }

    @GetMapping("/{operation}")
    public ApiResponse<?> read(@PathVariable UUID operation){
        return ApiResponse.success(labels.read(operation));
    }

    @PostMapping("/{operation}/retry")
    public ApiResponse<?> retry(@PathVariable UUID operation){
        return ApiResponse.success(labels.capture(operation,null,null));
    }
}

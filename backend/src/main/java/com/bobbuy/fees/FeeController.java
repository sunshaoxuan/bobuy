package com.bobbuy.fees;

import com.bobbuy.api.response.ApiResponse;
import com.bobbuy.fees.FeeRules.Change;
import com.bobbuy.fees.FeeRules.Selection;
import com.bobbuy.fees.FeeRules.FreightSheet;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/fees")
public class FeeController {
    private final FeeRules rules;
    private final FeePreview preview;

    public FeeController(FeeRules rules, FeePreview preview) {
        this.rules = rules;
        this.preview = preview;
    }

    @GetMapping("/freight")
    public ResponseEntity<ApiResponse<FreightSheet>> freight(@RequestParam String prefecture) {
        return response(rules.freight(prefecture));
    }

    @PutMapping("/freight")
    public ResponseEntity<ApiResponse<FreightSheet>> saveFreight(@RequestBody FreightSheet changes) {
        return response(rules.saveFreight(changes));
    }

    @GetMapping("/rules")
    public ResponseEntity<ApiResponse<Selection>> read(@RequestParam(required = false) UUID profileId,
                                                       @RequestParam(required = false) String areaCode) {
        return response(rules.read(profileId, areaCode));
    }

    @PutMapping("/base")
    public ResponseEntity<ApiResponse<Selection>> base(@RequestParam(required = false) String areaCode,
                                                       @RequestBody Change change) {
        return response(rules.save(null, areaCode, change));
    }

    @PutMapping("/customers/{profileId}")
    public ResponseEntity<ApiResponse<Selection>> agreement(@PathVariable UUID profileId,
            @RequestParam(required = false) String areaCode, @RequestBody Change change) {
        return response(rules.save(profileId, areaCode, change));
    }

    @PostMapping("/customers/{profileId}/preview")
    public ResponseEntity<ApiResponse<FeePreview.Result>> preview(@PathVariable UUID profileId,
            @RequestBody FeePreview.Input input) {
        return response(preview.calculate(profileId, input, new FeePreview.Charged(Set.of(), Set.of())));
    }

    private static <T> ResponseEntity<ApiResponse<T>> response(T data) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ApiResponse.success(data));
    }
}

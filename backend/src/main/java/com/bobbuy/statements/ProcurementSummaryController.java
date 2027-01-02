package com.bobbuy.statements;

import com.bobbuy.api.response.ApiResponse;
import java.util.Set;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/merchant")
@ConditionalOnProperty(name="bobbuy.procurement.summary.enabled", havingValue="true")
public class ProcurementSummaryController {
    private final ProcurementSummary service;

    public ProcurementSummaryController(ProcurementSummary service) { this.service = service; }

    @GetMapping("/statements/{profile}/candidates")
    public ResponseEntity<?> candidates(@PathVariable UUID profile) {
        return read(service.candidates(profile));
    }

    @GetMapping("/procurement/summary")
    public ResponseEntity<?> summary(@RequestParam(required=false) Set<Long> tripIds,
                                     @RequestParam(required=false) UUID profileId) {
        return read(service.summary(tripIds == null ? Set.of() : tripIds, profileId));
    }

    private static ResponseEntity<?> read(Object data) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ApiResponse.success(data));
    }
}

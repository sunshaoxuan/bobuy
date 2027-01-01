package com.bobbuy.statements;

import com.bobbuy.api.response.ApiResponse;
import com.bobbuy.service.MerchantOperations;
import com.bobbuy.service.MerchantPriceRevisions;
import com.bobbuy.statements.Statements.*;
import java.util.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/merchant/statements")
@ConditionalOnProperty(name="bobbuy.statements.enabled", havingValue="true")
public class StatementController {
    private final Statements service;
    public StatementController(Statements service) { this.service = service; }

    @PostMapping("/{profile}/preview")
    public ResponseEntity<?> preview(@PathVariable UUID profile, @RequestBody Draft draft) {
        return ok(service.preview(profile,draft));
    }

    @PostMapping("/issue/{operation}")
    public ResponseEntity<?> issue(@PathVariable UUID operation, @RequestBody Issue issue) {
        return ok(service.issue(operation,issue));
    }

    @PostMapping("/payments/{operation}")
    public ResponseEntity<?> payment(@PathVariable UUID operation, @RequestBody Post post) {
        return ok(service.post(operation,post));
    }

    @GetMapping("/results/{operation}")
    public ResponseEntity<?> result(@PathVariable UUID operation, @RequestParam boolean payment) {
        return ok(service.result(operation,payment));
    }

    @GetMapping("/{profile}")
    public ResponseEntity<?> list(@PathVariable UUID profile) { return ok(service.list(profile)); }

    @GetMapping("/{profile}/{id}")
    public ResponseEntity<?> detail(@PathVariable UUID profile, @PathVariable UUID id) {
        return ok(service.detail(profile,id));
    }

    private static ResponseEntity<?> ok(Object data) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ApiResponse.success(data));
    }

    @ExceptionHandler({Conflict.class, MerchantPriceRevisions.Conflict.class, MerchantOperations.Conflict.class,
            DuplicateKeyException.class})
    public ResponseEntity<?> conflict(RuntimeException error) {
        return ResponseEntity.status(409).body(Map.of("code",error instanceof Conflict ? error.getMessage() : "REFRESH_SOURCE"));
    }

    @ExceptionHandler({ArithmeticException.class, IllegalArgumentException.class})
    public ResponseEntity<?> invalid() { return ResponseEntity.badRequest().body(Map.of("code","INVALID_AMOUNT")); }
}

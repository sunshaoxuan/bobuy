package com.bobbuy.livecart;

import java.util.Map;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@Order(Ordered.HIGHEST_PRECEDENCE)
@RestControllerAdvice(assignableTypes = {CustomerCartController.class, MerchantLiveCartController.class})
public final class LiveCartExceptionHandler {
    @ExceptionHandler(LiveCartException.class)
    public ResponseEntity<Map<String, String>> handle(LiveCartException error) {
        return ResponseEntity.status(error.status()).body(Map.of("code", error.code()));
    }
}

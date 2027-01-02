package com.bobbuy.service;

import com.bobbuy.api.response.ApiException;
import com.bobbuy.api.response.ErrorCode;
import com.bobbuy.security.MerchantScope;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class FieldLabelPilot {
    private final boolean enabled;
    private final Set<String> merchants;

    public FieldLabelPilot(@Value("${bobbuy.field-label.enabled:false}") boolean enabled,
                           @Value("${bobbuy.field-label.merchants:}") Set<String> merchants) {
        this.enabled = enabled;
        this.merchants = Set.copyOf(merchants);
    }

    // Background image lookup receives the verified owner, without a request security context.
    public boolean allowed(long owner) {
        return enabled && owner > 0 && merchants.contains(Long.toString(owner));
    }

    void requireWrite() {
        Long owner = MerchantScope.current();
        if (owner == null || !allowed(owner))
            throw new ApiException(ErrorCode.FORBIDDEN, "error.auth.forbidden");
    }
}

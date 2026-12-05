package com.bobbuy.api;

import com.bobbuy.api.response.ApiError;
import com.bobbuy.api.response.ApiException;
import com.bobbuy.api.response.ApiResponse;
import com.bobbuy.api.response.ErrorCode;
import com.bobbuy.security.AuthCookieService;
import com.bobbuy.security.TrustedClientIpResolver;
import com.bobbuy.service.AuthAbuseService;
import com.bobbuy.service.AuthService;
import com.bobbuy.service.CustomerSsoService;
import com.bobbuy.service.FirebaseCustomerIdentity;
import com.bobbuy.service.FirebaseCustomerIdentity.Provider;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.function.Supplier;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/auth/customer-sso")
public class CustomerSsoController {
    private final FirebaseCustomerIdentity firebase;
    private final CustomerSsoService sso;
    private final AuthCookieService cookies;
    private final AuthAbuseService abuse;
    private final TrustedClientIpResolver ips;

    public CustomerSsoController(FirebaseCustomerIdentity firebase, CustomerSsoService sso,
            AuthCookieService cookies, AuthAbuseService abuse, TrustedClientIpResolver ips) {
        this.firebase = firebase;
        this.sso = sso;
        this.cookies = cookies;
        this.abuse = abuse;
        this.ips = ips;
    }

    @GetMapping("/config")
    public ResponseEntity<ApiResponse<FirebaseCustomerIdentity.PublicConfig>> config() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ApiResponse.success(firebase.config()));
    }

    @PostMapping(path = "/session", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<ApiResponse<AuthService.SessionResult>> session(@Valid @RequestBody Exchange body,
            HttpServletRequest request, HttpServletResponse response) {
        Provider provider = Provider.parse(body.provider());
        firebase.requireEnabled(provider);
        String ip = ips.resolve(request);
        var attempt = abuse.begin(AuthAbuseService.Purpose.CUSTOMER_SSO, ip, ip);
        var session = rateLimited(attempt, () -> sso.exchange(provider, body.idToken(), request.getHeader(HttpHeaders.USER_AGENT)));
        cookies.writeRefreshAndCsrfCookies(response, session.refreshToken(), session.refreshTokenExpiresAt());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ApiResponse.success(session));
    }

    @PostMapping(path = "/link", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<ApiResponse<Boolean>> link(@Valid @RequestBody Link body, Authentication authentication,
            HttpServletRequest request) {
        Provider provider = Provider.parse(body.provider());
        firebase.requireEnabled(provider);
        Long userId = sso.bindingCustomer(authentication);
        if (cookies.resolveRefreshToken(request) != null && !cookies.isCsrfValid(request)) {
            throw new ApiException(ErrorCode.FORBIDDEN, "error.auth.invalid_csrf_token");
        }
        var attempt = abuse.begin(AuthAbuseService.Purpose.CUSTOMER_SSO_LINK, ips.resolve(request), userId.toString());
        rateLimited(attempt, () -> {
            Provider prior = body.currentProvider() == null ? null : Provider.parse(body.currentProvider());
            sso.link(provider, body.idToken(), new CustomerSsoService.LinkProof(body.password(), prior, body.currentIdToken()), userId);
            return true;
        });
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ApiResponse.success(true));
    }

    private <T> T rateLimited(AuthAbuseService.Attempt attempt, Supplier<T> action) {
        T result;
        try {
            result = action.get();
        } catch (ApiException failure) {
            abuse.failed(attempt);
            throw failure;
        }
        abuse.succeeded(attempt);
        return result;
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ApiError> malformedRequest() {
        return ResponseEntity.badRequest().body(new ApiError("INVALID_REQUEST", "Invalid request"));
    }

    public record Exchange(@NotBlank @Size(max = 16) String provider,
                           @NotBlank @Size(max = 8192) String idToken) {
        @Override public String toString() { return "CustomerSsoExchange[REDACTED]"; }
    }

    public record Link(@NotBlank @Size(max = 16) String provider,
                       @NotBlank @Size(max = 8192) String idToken,
                       @Size(max = 72) String password,
                       @Size(max = 16) String currentProvider,
                       @Size(max = 8192) String currentIdToken) {
        @Override public String toString() { return "CustomerSsoLink[REDACTED]"; }
    }
}

package com.bobbuy.service;

import com.bobbuy.api.response.ApiException;
import com.bobbuy.service.FirebaseCustomerIdentity.Provider;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.*;

class FirebaseCustomerIdentityTest {
    private final Instant now = Instant.parse("2026-12-05T00:00:00Z");

    @Test
    void flagsAndCredentialsFailClosedIndependently() {
        var missing = new FirebaseCustomerIdentity(new FirebaseCustomerIdentity.Settings(true,false,null,null,null,null,null));
        assertThat(missing.config().googleEnabled()).isFalse();
        assertThatThrownBy(() -> missing.requireEnabled(Provider.GOOGLE)).isInstanceOf(ApiException.class);
        var unreadable = new FirebaseCustomerIdentity(new FirebaseCustomerIdentity.Settings(false,true,
                "synthetic-project","synthetic-public-key","synthetic.example.test","synthetic-app",""));
        assertThat(unreadable.config().appleEnabled()).isFalse();
        assertThatThrownBy(() -> unreadable.requireEnabled(Provider.APPLE)).isInstanceOf(ApiException.class);
    }

    @Test
    void selectsExactlyOneStableProviderSubjectFromFreshMatchingSignIn() {
        var token = claims("apple.com",List.of("stable-apple"),now.minusSeconds(15));
        assertThat(FirebaseCustomerIdentity.providerSubject(token,Provider.APPLE,now)).isEqualTo("stable-apple");
        assertThatThrownBy(() -> FirebaseCustomerIdentity.providerSubject(token,Provider.GOOGLE,now)).isInstanceOf(ApiException.class);
        for (var invalid : List.of(claims("google.com", List.of("stable"),now),
                claims("apple.com", List.of("one","two"),now),
                claims("apple.com", List.of("stable"),now.minusSeconds(301)),
                claims("apple.com", List.of("stable"),now.plusSeconds(31)))) {
            assertThatThrownBy(() -> FirebaseCustomerIdentity.providerSubject(invalid,Provider.APPLE,now))
                    .isInstanceOf(ApiException.class);
        }
    }

    @Test
    void rejectsDifferentIssuerAudienceAndExpiryWithoutClockSkew() {
        var valid = Map.<String,Object>of("iss","https://securetoken.google.com/bobuy-fixture","aud","bobuy-fixture",
                "exp",now.plusSeconds(60).getEpochSecond(),"iat",now.minusSeconds(10).getEpochSecond());
        FirebaseCustomerIdentity.verifyProjectClaims(valid,"bobuy-fixture",now);
        for (var change : List.of(Map.of("iss","https://issuer.example.test"), Map.of("aud","unrelated-project"),
                Map.of("aud",List.of("bobuy-fixture","unrelated-project")),
                Map.of("exp",now.getEpochSecond()), Map.of("iat",now.plusSeconds(31).getEpochSecond()))) {
            var invalid = new java.util.HashMap<>(valid);
            invalid.putAll(change);
            assertThatThrownBy(() -> FirebaseCustomerIdentity.verifyProjectClaims(invalid,"bobuy-fixture",now))
                    .isInstanceOf(ApiException.class);
        }
    }

    private Map<String,Object> claims(String provider, List<String> subjects, Instant authentication) {
        return Map.of("sub","firebase-user-id", "auth_time", authentication.getEpochSecond(),
                "firebase",Map.of("sign_in_provider",provider,"identities",Map.of("apple.com", subjects)));
    }
}

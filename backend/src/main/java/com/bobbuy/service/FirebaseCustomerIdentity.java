package com.bobbuy.service;

import com.bobbuy.api.response.ApiException;
import com.bobbuy.api.response.ErrorCode;
import com.google.auth.oauth2.ServiceAccountCredentials;
import com.google.firebase.FirebaseApp;
import com.google.firebase.FirebaseOptions;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseAuthException;
import com.google.firebase.auth.FirebaseToken;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;

@Component
@EnableConfigurationProperties(FirebaseCustomerIdentity.Settings.class)
public class FirebaseCustomerIdentity {
    @ConfigurationProperties("bobbuy.customer-sso")
    public record Settings(boolean googleEnabled, boolean appleEnabled, String projectId,
                           String apiKey, String authDomain, String appId, String credentialsFile) {}

    public enum Provider {
        GOOGLE("google.com"), APPLE("apple.com");

        private final String id;

        Provider(String id) { this.id = id; }
        public String id() { return id; }

        public static Provider parse(String id) {
            for (Provider provider : values()) {
                if (provider.id.equals(id)) return provider;
            }
            throw invalidIdentity();
        }
    }

    public record PublicConfig(boolean googleEnabled, boolean appleEnabled, String projectId,
                               String apiKey, String authDomain, String appId) {}
    record Identity(Provider provider, String subject, String name, String email, boolean emailVerified) {}
    private final Settings settings;
    private final FirebaseApp app;

    public FirebaseCustomerIdentity(Settings settings) {
        this.settings = settings;
        this.app = initialize(settings);
    }

    private static FirebaseApp initialize(Settings settings) {
        if (!(settings.googleEnabled() || settings.appleEnabled())
                || System.getenv("FIREBASE_AUTH_EMULATOR_HOST") != null
                || java.util.stream.Stream.of(settings.projectId(), settings.apiKey(), settings.authDomain(),
                       settings.appId(), settings.credentialsFile()).anyMatch(value -> value == null || value.isBlank())) {
            return null;
        }
        try {
            Path file = Path.of(settings.credentialsFile());
            if (!Files.isRegularFile(file) || Files.size(file) > 65_536) return null;
            try (var input = Files.newInputStream(file)) {
                return initializeFromCredential(settings, input);
            }
        } catch (IOException | RuntimeException ignored) {
            // A credential file can contain secrets. Expose only readiness.
            return null;
        }
    }

    private static FirebaseApp initializeFromCredential(Settings settings, java.io.InputStream input) throws IOException {
        var credentials = ServiceAccountCredentials.fromStream(input);
        if (!settings.projectId().equals(credentials.getProjectId())) return null;
        return FirebaseApp.initializeApp(FirebaseOptions.builder()
                .setProjectId(settings.projectId()).setCredentials(credentials)
                .setConnectTimeout(5000).setReadTimeout(5000).build(),
                "bobuy-customer-sso-" + java.util.UUID.randomUUID());
    }

    @PreDestroy
    void close() {
        if (app != null) app.delete();
    }

    public PublicConfig config() {
        if (app == null) return new PublicConfig(false, false, null, null, null, null);
        return new PublicConfig(settings.googleEnabled(), settings.appleEnabled(), settings.projectId(),
                settings.apiKey(), settings.authDomain(), settings.appId());
    }

    public void requireEnabled(Provider provider) {
        if (app == null || !(provider == Provider.GOOGLE ? settings.googleEnabled() : settings.appleEnabled())) {
            throw new ApiException(ErrorCode.RESOURCE_NOT_FOUND, "error.sso.unavailable");
        }
    }

    Identity verify(Provider provider, String idToken) {
        requireEnabled(provider);
        try {
            var auth = FirebaseAuth.getInstance(app);
            // The SDK verifies signature, expected project issuer/audience, lifetime and Firebase revocation.
            FirebaseToken token = auth.verifyIdToken(idToken, true);
            Instant now = Instant.now();
            var claims = token.getClaims();
            verifyProjectClaims(claims, settings.projectId(), now);
            String subject = providerSubject(claims, provider, now);
            var profile = java.util.Arrays.stream(auth.getUser(token.getUid()).getProviderData())
                    .filter(record -> provider.id().equals(record.getProviderId()) && subject.equals(record.getUid()))
                    .findFirst().orElseThrow(FirebaseCustomerIdentity::invalidIdentity);
            String email = profile.getEmail();
            boolean verified = email != null && email.equalsIgnoreCase(token.getEmail()) && token.isEmailVerified();
            return new Identity(provider, subject, token.getName(), email, verified);
        } catch (FirebaseAuthException | IllegalArgumentException ignored) {
            throw invalidIdentity();
        }
    }

    static void verifyProjectClaims(Map<String, Object> claims, String project, Instant now) {
        if (!project.equals(claims.get("aud"))
                || !("https://securetoken.google.com/" + project).equals(claims.get("iss"))
                || !(claims.get("exp") instanceof Number expiration)
                || expiration.longValue() <= now.getEpochSecond()
                || !(claims.get("iat") instanceof Number issued)
                || issued.longValue() > now.getEpochSecond() + 30) {
            throw invalidIdentity();
        }
    }

    static String providerSubject(Map<String, Object> claims, Provider provider, Instant now) {
        if (!(claims.get("auth_time") instanceof Number authTime)
                || authTime.longValue() < now.minusSeconds(300).getEpochSecond()
                || authTime.longValue() > now.getEpochSecond() + 30
                || !(claims.get("firebase") instanceof Map<?, ?> firebase)
                || firebase.containsKey("tenant")
                || !provider.id().equals(firebase.get("sign_in_provider"))
                || !(firebase.get("identities") instanceof Map<?, ?> identities)
                || !(identities.get(provider.id()) instanceof List<?> subjects)
                || subjects.size() != 1
                || !(subjects.get(0) instanceof String subject)
                || subject.isBlank() || subject.length() > 255 || subject.chars().anyMatch(Character::isISOControl)) {
            throw invalidIdentity();
        }
        return subject;
    }

    static ApiException invalidIdentity() {
        return new ApiException(ErrorCode.UNAUTHORIZED, "error.sso.invalid_identity");
    }
}

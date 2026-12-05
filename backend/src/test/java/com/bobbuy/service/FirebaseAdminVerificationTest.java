package com.bobbuy.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.api.client.testing.http.MockHttpTransport;
import com.google.api.client.testing.http.MockLowLevelHttpRequest;
import com.google.api.client.testing.http.MockLowLevelHttpResponse;
import com.google.auth.oauth2.AccessToken;
import com.google.auth.oauth2.GoogleCredentials;
import com.google.firebase.FirebaseApp;
import com.google.firebase.FirebaseOptions;
import com.google.firebase.auth.AuthErrorCode;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseAuthException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.Signature;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.*;

class FirebaseAdminVerificationTest {
    private static final String PROJECT = "bobuy-sso-fixture";
    private static final String ISSUER = "https://securetoken.google.com/" + PROJECT;
    private static final String FIXTURE_PASSWORD = "temporary-fixture";
    private static final ObjectMapper JSON = new ObjectMapper();
    @TempDir Path temp;

    @Test
    void sdkChecksSignatureProjectLifetimeAndFirebaseRevocationWithoutNetwork() throws Exception {
        Path keyStoreFile = temp.resolve("signing-fixture.p12");
        boolean windows = System.getProperty("os.name").startsWith("Windows");
        Path keytool = Path.of(System.getProperty("java.home"),"bin",windows ? "keytool.exe" : "keytool");
        Process generated = new ProcessBuilder(keytool.toString(), "-genkeypair", "-alias", "fixture",
                "-keystore", keyStoreFile.toString(), "-storepass", FIXTURE_PASSWORD,
                "-dname", "CN=Bobuy Synthetic Test", "-keyalg", "RSA", "-validity", "2", "-noprompt")
                .redirectErrorStream(true).start();
        assertThat(generated.waitFor(25, TimeUnit.SECONDS)).isTrue();
        assertThat(generated.exitValue()).isZero();
        var keyStore = KeyStore.getInstance("PKCS12");
        try (var input = Files.newInputStream(keyStoreFile)) {
            keyStore.load(input, FIXTURE_PASSWORD.toCharArray());
        }
        var privateKey = (PrivateKey) keyStore.getKey("fixture",FIXTURE_PASSWORD.toCharArray());
        String certificate = "-----BEGIN CERTIFICATE-----\n"
                + Base64.getMimeEncoder(64, new byte[]{'\n'}).encodeToString(keyStore.getCertificate("fixture").getEncoded())
                + "\n-----END CERTIFICATE-----";
        String certificateResponse = JSON.writeValueAsString(Map.of("fixture",certificate));
        var now = Instant.now();
        var revoked = new java.util.concurrent.atomic.AtomicBoolean(false);
        var transport = new MockHttpTransport() {
            @Override
            public MockLowLevelHttpRequest buildRequest(String method, String url) {
                return new MockLowLevelHttpRequest(url) {
                    @Override
                    public MockLowLevelHttpResponse execute() {
                        String body;
                        if ("GET".equals(method) && url.startsWith("https://www.googleapis.com/robot/v1/metadata/x509/")) {
                            body = certificateResponse;
                        } else if ("POST".equals(method) && url.endsWith("/accounts:lookup")) {
                            long validSince = now.getEpochSecond() + (revoked.get() ? 30 : -300);
                            body = "{\"users\":[{\"localId\":\"synthetic-uid\",\"validSince\":\"" + validSince + "\"}]}";
                        } else {
                            throw new AssertionError("Unexpected Firebase fixture request " + method);
                        }
                        return new MockLowLevelHttpResponse().setContentType("application/json")
                                .addHeader("Cache-Control","public, max-age=3600").setContent(body);
                    }
                };
            }
        };
        var app = FirebaseApp.initializeApp(FirebaseOptions.builder().setProjectId(PROJECT).setHttpTransport(transport)
                .setCredentials(GoogleCredentials.create(new AccessToken("synthetic",Date.from(now.plusSeconds(3600)))))
                .build(), "fixture-" + UUID.randomUUID());
        try {
            var auth = FirebaseAuth.getInstance(app);
            String good = signed(privateKey, PROJECT, ISSUER, now, now.plusSeconds(600));
            assertThat(auth.verifyIdToken(good,true).getUid()).isEqualTo("synthetic-uid");
            assertRejected(auth, signed(privateKey,"wrong-audience",ISSUER,now,now.plusSeconds(600)),AuthErrorCode.INVALID_ID_TOKEN);
            assertRejected(auth, signed(privateKey,PROJECT,"https://issuer.example.test",now,now.plusSeconds(600)),AuthErrorCode.INVALID_ID_TOKEN);
            assertRejected(auth, signed(privateKey,PROJECT,ISSUER,now.minusSeconds(1200),now.minusSeconds(600)),AuthErrorCode.EXPIRED_ID_TOKEN);
            var segments = good.split("\\.");
            var badSignature = new byte[256];
            assertRejected(auth, segments[0] + "." + segments[1] + "." + encode(badSignature),AuthErrorCode.INVALID_ID_TOKEN);
            revoked.set(true);
            assertRejected(auth, good, AuthErrorCode.REVOKED_ID_TOKEN);
        } finally {
            app.delete();
        }
    }

    private static String signed(PrivateKey key, String audience, String issuer, Instant minted, Instant expires) throws Exception {
        String header = encode(JSON.writeValueAsBytes(Map.of("alg","RS256","kid","fixture")));
        String payload = encode(JSON.writeValueAsBytes(Map.of("aud",audience,"iss",issuer,"sub","synthetic-uid",
                "iat",minted.getEpochSecond(),"exp",expires.getEpochSecond(),"auth_time",minted.getEpochSecond())));
        String signingInput = header + "." + payload;
        Signature signer = Signature.getInstance("SHA256withRSA");
        signer.initSign(key);
        signer.update(signingInput.getBytes(StandardCharsets.UTF_8));
        return signingInput + "." + encode(signer.sign());
    }

    private static String encode(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static void assertRejected(FirebaseAuth auth, String token, AuthErrorCode reason) {
        assertThatThrownBy(() -> auth.verifyIdToken(token,true)).isInstanceOfSatisfying(FirebaseAuthException.class,
                failure -> assertThat(failure.getAuthErrorCode()).isEqualTo(reason));
    }
}

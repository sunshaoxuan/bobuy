package com.bobbuy.service;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AiBaselineConfigurationTest {
    @Test void deploymentBaselineUsesOneModelAndLeavesFeatureGatesOff() throws Exception {
        assertTrue(AiSystemSettingsService.BASELINE_MODEL.equals("gpt-6.3-astra"));
        String routes = Files.readString(repo("backend/src/main/resources/application.yml"));
        String properties = Files.readString(repo("backend/src/main/resources/application.properties"));
        String nacos = Files.readString(repo("infra/nacos/config/ai-service.yaml"));
        String compose = Files.readString(repo("compose.production.yml"));
        String localCompose = Files.readString(repo("docker-compose.yml"));
        String env = Files.readString(repo(".env.template"));
        for (String source : new String[]{routes, properties, nacos, compose, localCompose, env}) {
            assertTrue(source.contains("gpt-6.3-astra"), source);
            assertFalse(source.contains("gpt-6.1-terra"), source);
        }
        assertTrue(routes.contains("image-generation-enabled: false"));
        assertFalse(routes.contains("gemini-"));
        assertFalse(routes.contains("claude-"));
        assertFalse(routes.contains("deepseek-"));
        assertFalse(routes.contains("Qwen"));
        assertTrue(properties.contains("bobbuy.cart-audio.approved=${BOBBUY_CART_AUDIO_APPROVED:false}"));
        assertTrue(properties.contains("bobbuy.cart-audio.verified=${BOBBUY_CART_AUDIO_VERIFIED:false}"));
        assertTrue(properties.contains("bobbuy.cart-audio.provider=${BOBBUY_CART_AUDIO_PROVIDER:}"));
    }

    private static Path repo(String relative) {
        Path dir = Path.of("").toAbsolutePath();
        for (int i = 0; i < 5 && dir != null; i++) {
            Path candidate = dir.resolve(relative);
            if (Files.exists(candidate)) return candidate;
            dir = dir.getParent();
        }
        throw new IllegalStateException(relative);
    }
}

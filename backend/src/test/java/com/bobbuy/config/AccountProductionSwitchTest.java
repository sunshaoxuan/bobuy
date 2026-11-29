package com.bobbuy.config;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

class AccountProductionSwitchTest {
  @Test void productionSwitchesStayOverridableAndDefaultClosed() throws Exception {
    Path root = Path.of("").toAbsolutePath();
    while (root != null && !root.resolve("compose.production.yml").toFile().isFile()) root = root.getParent();
    if (root == null) throw new IllegalStateException("repository root missing");
    String properties = Files.readString(root.resolve("backend/src/main/resources/application-prod.properties"));
    String compose = Files.readString(root.resolve("compose.production.yml"));

    assertTrue(properties.contains("bobbuy.account-mail.password-reset-enabled=${BOBBUY_ACCOUNT_PASSWORD_RESET_ENABLED:false}"));
    assertFalse(properties.contains("bobbuy.account-mail.password-reset-enabled=false\n")
        || properties.contains("bobbuy.account-mail.password-reset-enabled=true"));
    assertTrue(properties.contains("bobbuy.account-mail.delivery-enabled=${BOBBUY_ACCOUNT_MAIL_DELIVERY_ENABLED:false}"));
    assertTrue(properties.contains("bobbuy.account-mail.require-verified-email-for-checkout=${BOBBUY_ACCOUNT_REQUIRE_VERIFIED_EMAIL_FOR_CHECKOUT:false}"));
    assertTrue(properties.contains("bobbuy.registration.enabled=${BOBBUY_ACCOUNT_REGISTRATION_ENABLED:false}"));
    assertTrue(properties.contains("bobbuy.account-edge.registration-marker=${BOBBUY_ACCOUNT_REGISTRATION_MARKER:/var/www/acme/.customer-registration-open}"));
    assertTrue(properties.contains("bobbuy.account-edge.password-reset-marker=${BOBBUY_ACCOUNT_PASSWORD_RESET_MARKER:/var/www/acme/.password-reset-open}"));

    assertTrue(compose.contains("BOBBUY_ACCOUNT_PASSWORD_RESET_ENABLED: ${BOBBUY_ACCOUNT_PASSWORD_RESET_ENABLED:-false}"));
    assertTrue(compose.contains("BOBBUY_ACCOUNT_PASSWORD_RESET_ENABLED: 'false'"));
    assertTrue(compose.contains("BOBBUY_ACCOUNT_REGISTRATION_ENABLED: ${BOBBUY_ACCOUNT_REGISTRATION_ENABLED:-false}"));
    assertTrue(compose.contains("BOBBUY_ACCOUNT_MAIL_DELIVERY_ENABLED: ${BOBBUY_ACCOUNT_MAIL_DELIVERY_ENABLED:-false}"));
    assertTrue(compose.contains("BOBBUY_ACCOUNT_REQUIRE_VERIFIED_EMAIL_FOR_CHECKOUT: ${BOBBUY_ACCOUNT_REQUIRE_VERIFIED_EMAIL_FOR_CHECKOUT:-false}"));
    assertTrue(compose.contains("./data/acme:/var/www/acme:ro"));
    assertFalse(compose.contains("BOBBUY_ACCOUNT_PASSWORD_RESET_ENABLED: 'true'"));
    assertFalse(compose.contains("BOBBUY_ACCOUNT_REGISTRATION_ENABLED:-true"));
    assertFalse(properties.contains("password") && properties.contains("secret-value"));
  }
}

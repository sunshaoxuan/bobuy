package com.bobbuy.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AccountCapabilitiesServiceTest {
  private final MailSettingsService mail = mock(MailSettingsService.class);
  private final AccountMailProperties properties = new AccountMailProperties();

  @Test void combinationsStayBooleanAndDoNotLeakConfiguration(@TempDir Path dir) throws Exception {
    Path registrationMarker = dir.resolve(".customer-registration-open");
    Path resetMarker = dir.resolve(".password-reset-open");
    Files.writeString(registrationMarker, "");
    Files.writeString(resetMarker, "");
    when(mail.protectedDeliveryReady()).thenReturn(true);
    properties.setDeliveryEnabled(true);
    properties.setPasswordResetEnabled(true);
    properties.setRequireVerifiedEmailForCheckout(false);

    var open = service(true, false, false, false, registrationMarker, resetMarker).current();
    assertTrue(open.registrationOpen());
    assertTrue(open.passwordResetAvailable());
    assertFalse(open.emailVerificationRequired());

    var testOnly = service(false, true, false, false, registrationMarker, resetMarker).current();
    assertFalse(testOnly.registrationOpen());

    var missingRegistrationMarker = service(true, false, false, false, dir.resolve("absent-registration"), resetMarker).current();
    assertFalse(missingRegistrationMarker.registrationOpen());
    assertTrue(missingRegistrationMarker.passwordResetAvailable());

    var missingResetMarker = service(true, false, false, false, registrationMarker, dir.resolve("absent-reset")).current();
    assertTrue(missingResetMarker.registrationOpen());
    assertFalse(missingResetMarker.passwordResetAvailable());

    properties.setPasswordResetEnabled(false);
    assertFalse(service(true, false, false, false, registrationMarker, resetMarker).current().passwordResetAvailable());
    properties.setPasswordResetEnabled(true);
    properties.setDeliveryEnabled(false);
    assertFalse(service(true, false, false, false, registrationMarker, resetMarker).current().passwordResetAvailable());
    properties.setDeliveryEnabled(true);
    when(mail.protectedDeliveryReady()).thenReturn(false);
    assertFalse(service(true, false, false, false, registrationMarker, resetMarker).current().passwordResetAvailable());
    assertFalse(service(true, false, true, true, registrationMarker, resetMarker).current().registrationOpen());

    when(mail.protectedDeliveryReady()).thenThrow(new IllegalStateException("key material unavailable"));
    var failedMail = service(true, false, false, false, registrationMarker, resetMarker).current();
    assertFalse(failedMail.passwordResetAvailable());
    assertTrue(failedMail.registrationOpen());

    properties.setRequireVerifiedEmailForCheckout(true);
    assertTrue(service(false, false, false, false, registrationMarker, resetMarker).current().emailVerificationRequired());

    String json = new ObjectMapper().writeValueAsString(open);
    assertEquals("{\"registrationOpen\":true,\"passwordResetAvailable\":true,\"emailVerificationRequired\":false}", json);
    assertFalse(json.contains(dir.toString()));
    assertFalse(json.contains("postmaster"));
    assertFalse(json.contains("mail."));
    assertFalse(json.contains("key"));
  }

  @Test void protectedRegistrationStaysClosedUntilAbuseAndMailAreReady(@TempDir Path dir) throws Exception {
    Path marker = dir.resolve(".customer-registration-open");
    Files.writeString(marker, "");
    properties.setDeliveryEnabled(false);
    when(mail.protectedDeliveryReady()).thenReturn(false);
    assertFalse(service(true, false, true, false, marker, dir.resolve("no-reset")).current().registrationOpen());
    properties.setDeliveryEnabled(true);
    when(mail.protectedDeliveryReady()).thenReturn(true);
    assertFalse(service(true, false, true, false, marker, dir.resolve("no-reset")).current().registrationOpen());
    assertTrue(service(true, false, true, true, marker, dir.resolve("no-reset")).current().registrationOpen());
  }

  private AccountCapabilitiesService service(boolean registration, boolean test, boolean protectedDelivery, boolean abuse,
      Path registrationMarker, Path resetMarker) {
    return new AccountCapabilitiesService(properties, mail, registration, test, protectedDelivery, abuse,
        registrationMarker.toString(), resetMarker.toString());
  }
}

package com.bobbuy.service;

import java.nio.file.Files;
import java.nio.file.Path;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
public class AccountCapabilitiesService {
    private final AccountMailProperties mailProperties;
    private final MailSettingsService mailSettings;
    private final boolean registrationEnabled;
    private final boolean testRegistrationEnabled;
    private final boolean requireProtectedDelivery;
    private final boolean registrationAbuseEnabled;
    private final String registrationMarker;
    private final String passwordResetMarker;

    public AccountCapabilitiesService(AccountMailProperties mailProperties, MailSettingsService mailSettings,
            @Value("${bobbuy.registration.enabled:true}") boolean registrationEnabled,
            @Value("${bobbuy.registration.test-enabled:false}") boolean testRegistrationEnabled,
            @Value("${bobbuy.registration.require-protected-delivery:false}") boolean requireProtectedDelivery,
            @Value("${bobbuy.auth-abuse.enabled:false}") boolean registrationAbuseEnabled,
            @Value("${bobbuy.account-edge.registration-marker:}") String registrationMarker,
            @Value("${bobbuy.account-edge.password-reset-marker:}") String passwordResetMarker) {
        this.mailProperties = mailProperties;
        this.mailSettings = mailSettings;
        this.registrationEnabled = registrationEnabled;
        this.testRegistrationEnabled = testRegistrationEnabled;
        this.requireProtectedDelivery = requireProtectedDelivery;
        this.registrationAbuseEnabled = registrationAbuseEnabled;
        this.registrationMarker = registrationMarker;
        this.passwordResetMarker = passwordResetMarker;
    }

    public Capabilities current() {
        boolean mailReady = protectedMailReady();
        boolean registrationOpen = registrationEnabled
                && markerPresent(registrationMarker)
                && !(testRegistrationEnabled && !registrationEnabled)
                && protectedRegistrationReady(mailReady);
        boolean passwordResetAvailable = mailProperties.isPasswordResetEnabled()
                && mailProperties.isDeliveryEnabled()
                && mailReady
                && markerPresent(passwordResetMarker);
        return new Capabilities(registrationOpen, passwordResetAvailable, mailProperties.isRequireVerifiedEmailForCheckout());
    }

    private boolean protectedRegistrationReady(boolean mailReady) {
        if (!requireProtectedDelivery) return true;
        return registrationAbuseEnabled && mailProperties.isDeliveryEnabled() && mailReady;
    }

    private boolean protectedMailReady() {
        try {
            return mailSettings.protectedDeliveryReady();
        } catch (RuntimeException unavailable) {
            return false;
        }
    }

    static boolean markerPresent(String configuredPath) {
        if (configuredPath == null || configuredPath.isBlank()) return false;
        try {
            return Files.isRegularFile(Path.of(configuredPath));
        } catch (RuntimeException unavailable) {
            return false;
        }
    }

    public record Capabilities(boolean registrationOpen, boolean passwordResetAvailable, boolean emailVerificationRequired) {}
}

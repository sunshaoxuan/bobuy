package com.bobbuy.service;

import com.bobbuy.repository.MailSettingsEventRepository;
import com.bobbuy.repository.MailSettingsRepository;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.PropertySource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class ProductionMailSettingsConfigurationTest {
    private final ApplicationContextRunner context = new ApplicationContextRunner()
            .withUserConfiguration(ProductionProperties.class, MailSettingsService.class)
            .withBean(MailSettingsRepository.class, () -> mock(MailSettingsRepository.class))
            .withBean(MailSettingsEventRepository.class, () -> mock(MailSettingsEventRepository.class))
            .withBean(MailSecretCipher.class, () -> mock(MailSecretCipher.class))
            .withBean(SmtpDelivery.class, () -> mock(SmtpDelivery.class))
            .withBean(AuthService.class, () -> mock(AuthService.class));

    @Configuration(proxyBeanMethods = false)
    @PropertySource("classpath:application-prod.properties")
    static class ProductionProperties {}

    @Test
    void defaultsToExistingHostAndPostmaster() {
        context.run(ctx -> {
            var view = ctx.getBean(MailSettingsService.class).view();
            assertThat(view.allowedHosts()).containsExactly("mail.briconbric.com");
            assertThat(view.testRecipients()).containsExactly("postmaster@bobuy.cc");
        });
    }

    @Test
    void acceptsOnlyExplicitHostsAndRecipientsFromRuntimeConfiguration() {
        context.withPropertyValues(
                "BOBUY_MAIL_ALLOWED_HOSTS=mail.briconbric.com, SMTP.MX.CLOUDFLARE.NET",
                "BOBUY_MAIL_TEST_RECIPIENTS= Fixture@Example.Test, second@example.test, fixture@example.test"
        ).run(ctx -> {
            var view = ctx.getBean(MailSettingsService.class).view();
            assertThat(view.allowedHosts()).containsExactly("mail.briconbric.com", "smtp.mx.cloudflare.net");
            assertThat(view.testRecipients()).containsExactly("fixture@example.test", "second@example.test");
        });
    }
}

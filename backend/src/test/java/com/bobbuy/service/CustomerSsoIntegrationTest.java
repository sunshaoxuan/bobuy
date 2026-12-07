package com.bobbuy.service;

import com.bobbuy.api.response.ApiException;
import com.bobbuy.model.Role;
import com.bobbuy.model.User;
import com.bobbuy.repository.CustomerLoginIdentityRepository;
import com.bobbuy.repository.UserRepository;
import com.bobbuy.security.BearerTokenAuthenticationService;
import com.bobbuy.security.JwtTokenService;
import com.bobbuy.service.FirebaseCustomerIdentity.Identity;
import com.bobbuy.service.CustomerSsoService.LinkProof;
import com.bobbuy.service.FirebaseCustomerIdentity.Provider;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(classes = com.bobbuy.api.BobbuyApplication.class, properties = "spring.datasource.url=jdbc:h2:mem:customer-sso;MODE=PostgreSQL;DB_CLOSE_DELAY=-1")
@AutoConfigureMockMvc
class CustomerSsoIntegrationTest {
    private static final String BASE = "/api/auth/customer-sso";
    private static final String CURRENT_PASSWORD = "synthetic-password";
    @Autowired CustomerSsoService sso;
    @Autowired AuthService auth;
    @Autowired UserRepository users;
    @Autowired CustomerLoginIdentityRepository identities;
    @Autowired BearerTokenAuthenticationService bearer;
    @Autowired JwtTokenService jwt;
    @Autowired PasswordEncoder passwords;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @MockBean FirebaseCustomerIdentity firebase;
    @MockBean AuthAbuseService abuse;

    @BeforeEach
    void fixture() {
        when(abuse.begin(any(), anyString(), anyString())).thenAnswer(call ->
            new AuthAbuseService.Attempt(call.getArgument(0), "fixture-ip", "fixture-target"));
    }

    @Test
    void manualReviewBlocksNewSsoIdentityButAllowsExistingLink() {
        when(firebase.verify(Provider.GOOGLE, "synthetic-linked")).thenReturn(
            new Identity(Provider.GOOGLE, "review-existing", "Fixture", null, false));
        when(firebase.verify(Provider.GOOGLE, "synthetic-new")).thenReturn(
            new Identity(Provider.GOOGLE, "review-new", "Fixture", null, false));
        long linked = sso.exchange(Provider.GOOGLE, "synthetic-linked", null).user().id();
        long initial = users.count();
        org.springframework.test.util.ReflectionTestUtils.setField(sso, "requireManualApproval", true);
        try {
            assertThatThrownBy(() -> sso.exchange(Provider.GOOGLE, "synthetic-new", null))
                .isInstanceOf(ApiException.class);
            assertThat(users.count()).isEqualTo(initial);
            assertThat(sso.exchange(Provider.GOOGLE, "synthetic-linked", null).user().id()).isEqualTo(linked);
        } finally {
            org.springframework.test.util.ReflectionTestUtils.setField(sso, "requireManualApproval", false);
        }
    }

    @Test
    void appleCreatesCustomerWithRelayEmailAndLogsInAgainWithoutFirstUseProfile() throws Exception {
        String relay = "synthetic@privaterelay.appleid.com";
        when(firebase.verify(Provider.APPLE, "synthetic-first")).thenReturn(
            new Identity(Provider.APPLE, "stable-apple-a", null, relay, true));
        when(firebase.verify(Provider.APPLE, "synthetic-return")).thenReturn(
            new Identity(Provider.APPLE, "stable-apple-a", null, null, false));
        var first = mvc.perform(post(BASE + "/session").contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsString(Map.of("provider","apple.com","idToken","synthetic-first"))))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().exists("Set-Cookie"))
                .andExpect(jsonPath("$.data.user.roles[0]").value("CUSTOMER"))
                .andExpect(jsonPath("$.data.user.email").value(relay))
                .andExpect(jsonPath("$.data.user.emailVerified").value(true))
                .andExpect(jsonPath("$.data.user.platformAdmin").value(false))
                .andExpect(jsonPath("$.data.refreshToken").doesNotExist()).andReturn();
        var profile = json.readTree(first.getResponse().getContentAsString()).path("data").path("user");
        var second = sso.exchange(Provider.APPLE, "synthetic-return", null);
        assertThat(second.user().id()).isEqualTo(profile.path("id").asLong());
        assertThat(second.user().name()).isNotBlank();
        assertThat(second.user().email()).isEqualTo(relay);
        assertThatThrownBy(() -> auth.login(second.user().username(), "timing-only-password-value", null))
                .isInstanceOf(ApiException.class);
        assertThat(jwt.verify(second.accessToken()).customerSso()).isTrue();
        verify(abuse).begin(eq(AuthAbuseService.Purpose.CUSTOMER_SSO), anyString(), anyString());
    }

    @Test
    void firstAppleSignInWithoutEmailCreatesOnlyOneAccountAndKeepsEmailUnverified() {
        when(firebase.verify(Provider.APPLE, "synthetic-no-email")).thenReturn(
            new Identity(Provider.APPLE, "stable-apple-missing", null, null, false));
        var session = sso.exchange(Provider.APPLE, "synthetic-no-email", null);
        assertThat(session.user().email()).isNull();
        assertThat(session.user().emailVerified()).isFalse();
        assertThat(sso.exchange(Provider.APPLE, "synthetic-no-email", null).user().id()).isEqualTo(session.user().id());
    }

    @Test
    void duplicateConcurrentExchangesProduceOneIdentityAndOneAccount() throws Exception {
        when(firebase.verify(Provider.GOOGLE,"synthetic-race")).thenReturn(
            new Identity(Provider.GOOGLE, "stable-google-race", "Fixture Customer", null, false));
        var start = new CountDownLatch(1);
        var ready = new CountDownLatch(2);
        var executor = Executors.newFixedThreadPool(2);
        try {
            var call = (java.util.concurrent.Callable<Long>) () -> {
                ready.countDown();
                assertThat(start.await(10, TimeUnit.SECONDS)).isTrue();
                return sso.exchange(Provider.GOOGLE, "synthetic-race", null).user().id();
            };
            var first = executor.submit(call);
            var second = executor.submit(call);
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            long count = users.count();
            start.countDown();
            assertThat(first.get(15, TimeUnit.SECONDS)).isEqualTo(second.get(15, TimeUnit.SECONDS));
            assertThat(users.count()).isEqualTo(count + 1);
            assertThat(identities.findByProviderAndSubject("google.com",CustomerSsoService.subjectKey("stable-google-race"))).isPresent();
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void emailConflictNeedsAuthenticatedCustomerPasswordAndExplicitLink() throws Exception {
        var buyer = person(8401L,"link_buyer","buyer@example.test",Role.CUSTOMER,false);
        var other = person(8402L,"link_other","other@example.test",Role.CUSTOMER,false);
        when(firebase.verify(Provider.GOOGLE,"synthetic-link")).thenReturn(
            new Identity(Provider.GOOGLE, "stable-google-link", "Different Name", "BUYER@EXAMPLE.TEST", true));
        assertThatThrownBy(() -> sso.exchange(Provider.GOOGLE,"synthetic-link",null))
                .hasMessage("error.sso.identity_conflict");
        String wrong = linkBody("wrong-password");
        mvc.perform(post(BASE + "/link").contentType(MediaType.APPLICATION_JSON).content(wrong))
                .andExpect(status().isUnauthorized());
        mvc.perform(post(BASE + "/link").header("Authorization","Bearer "+jwt.createAccessToken(buyer))
                .contentType(MediaType.APPLICATION_JSON).content(wrong)).andExpect(status().isUnauthorized());
        assertThat(identities.findByProviderAndSubject("google.com",CustomerSsoService.subjectKey("stable-google-link"))).isEmpty();
        assertThatThrownBy(() -> sso.link(Provider.GOOGLE,"synthetic-link",new LinkProof(CURRENT_PASSWORD,null,null),other.getId()))
                .hasMessage("error.sso.identity_conflict");
        mvc.perform(post(BASE + "/link").header("Authorization","Bearer "+jwt.createAccessToken(buyer))
                .contentType(MediaType.APPLICATION_JSON).content(linkBody(CURRENT_PASSWORD))).andExpect(status().isOk());
        sso.link(Provider.GOOGLE,"synthetic-link",new LinkProof(CURRENT_PASSWORD,null,null),buyer.getId());
        assertThat(sso.exchange(Provider.GOOGLE,"synthetic-link",null).user().id()).isEqualTo(buyer.getId());
        assertThat(users.findById(buyer.getId()).orElseThrow().getName()).isEqualTo("link_buyer");
        assertThat(users.findById(buyer.getId()).orElseThrow().getEmailVerifiedAt()).isNull();
    }

    @Test
    void aFreshExistingProviderCanExplicitlyLinkAnotherForAnSsoOnlyCustomer() {
        when(firebase.verify(Provider.GOOGLE,"synthetic-original")).thenReturn(
            new Identity(Provider.GOOGLE,"original-google-subject",null,"same@example.test",true));
        when(firebase.verify(Provider.GOOGLE,"synthetic-unrelated")).thenReturn(
            new Identity(Provider.GOOGLE,"incorrect-google-subject",null,"same@example.test",true));
        when(firebase.verify(Provider.APPLE,"synthetic-add-apple")).thenReturn(
            new Identity(Provider.APPLE,"new-apple-subject",null,"same@example.test",true));
        var session = sso.exchange(Provider.GOOGLE,"synthetic-original",null);
        Long id = session.user().id();
        assertThatThrownBy(() -> sso.link(Provider.APPLE,"synthetic-add-apple",
                new LinkProof(null,Provider.GOOGLE,"synthetic-unrelated"),id)).hasMessage("error.sso.invalid_link_proof");
        assertThatThrownBy(() -> sso.link(Provider.APPLE,"synthetic-add-apple",
                new LinkProof(null,Provider.APPLE,"synthetic-add-apple"),id)).hasMessage("error.sso.invalid_link_proof");
        sso.link(Provider.APPLE,"synthetic-add-apple",new LinkProof(null,Provider.GOOGLE,"synthetic-original"),id);
        assertThat(sso.exchange(Provider.APPLE,"synthetic-add-apple",null).user().id()).isEqualTo(id);
    }

    @Test
    void rolePromotionCannotElevateExistingSsoAccessOrRefreshTokens() throws Exception {
        var agent = person(8411L,"sso_agent","agent@example.test",Role.AGENT,false);
        var admin = person(8412L,"sso_admin","admin@example.test",Role.CUSTOMER,true);
        for (User privileged : List.of(agent, admin)) {
            mvc.perform(post(BASE + "/link").header("Authorization","Bearer "+jwt.createAccessToken(privileged))
                    .contentType(MediaType.APPLICATION_JSON).content(linkBody(CURRENT_PASSWORD)))
                .andExpect(status().isForbidden());
        }
        when(firebase.verify(Provider.GOOGLE,"synthetic-promotion")).thenReturn(
            new Identity(Provider.GOOGLE, "stable-google-role", null, null, false));
        var session = sso.exchange(Provider.GOOGLE,"synthetic-promotion",null);
        var renewed = auth.refresh(session.refreshToken(), null);
        assertThat(jwt.verify(renewed.accessToken()).customerSso()).isTrue();
        var account = users.findById(renewed.user().id()).orElseThrow();
        account.setRoles(Set.of(Role.CUSTOMER,Role.AGENT));
        users.saveAndFlush(account);
        assertThatThrownBy(() -> bearer.authenticate(renewed.accessToken())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> auth.refresh(renewed.refreshToken(),null)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> sso.exchange(Provider.GOOGLE,"synthetic-promotion",null))
                .hasMessage("error.sso.customer_only");
    }

    @Test
    void disabledAndWrongProviderRequestsFailBeforeVerificationAndHideConfiguration() throws Exception {
        when(firebase.config()).thenReturn(new FirebaseCustomerIdentity.PublicConfig(false,false,null,null,null,null));
        doThrow(new ApiException(com.bobbuy.api.response.ErrorCode.RESOURCE_NOT_FOUND,"error.sso.unavailable"))
                .when(firebase).requireEnabled(Provider.APPLE);
        mvc.perform(get(BASE + "/config")).andExpect(status().isOk()).andExpect(jsonPath("$.data.appleEnabled").value(false));
        for (String provider : List.of("apple.com","password")) {
            mvc.perform(post(BASE + "/session").contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsString(Map.of("provider",provider,"idToken","synthetic-disabled"))))
                .andExpect(status().is(provider.equals("apple.com") ? 404 : 401));
        }
        verify(firebase, never()).verify(any(), anyString());
        verifyNoInteractions(abuse);
    }

    private String linkBody(String password) throws Exception {
        return json.writeValueAsString(Map.of("provider","google.com","idToken","synthetic-link","password",password));
    }

    private User person(long id, String username, String email, Role role, boolean admin) {
        var account = new User(id,username,role,0);
        account.setUsername(username);
        account.setEmail(email);
        account.setPlatformAdmin(admin);
        account.setPasswordHash(passwords.encode(CURRENT_PASSWORD));
        return users.saveAndFlush(account);
    }
}

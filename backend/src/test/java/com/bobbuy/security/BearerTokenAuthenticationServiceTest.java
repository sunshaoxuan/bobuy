package com.bobbuy.security;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bobbuy.model.User;
import com.bobbuy.repository.UserRepository;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class BearerTokenAuthenticationServiceTest {
    @Test
    void previouslyIssuedAccessTokenIsRejectedAfterAccountIsDisabled() {
        JwtTokenService tokens = mock(JwtTokenService.class);
        UserRepository users = mock(UserRepository.class);
        User disabled = mock(User.class);
        when(tokens.verify("old-access-token")).thenReturn(new JwtTokenService.VerifiedToken(42L, "buyer", false));
        when(users.findById(42L)).thenReturn(Optional.of(disabled));
        when(disabled.isEnabled()).thenReturn(false);

        BearerTokenAuthenticationService service = new BearerTokenAuthenticationService(tokens, users);
        assertThatThrownBy(() -> service.authenticate("old-access-token"))
            .isInstanceOf(IllegalArgumentException.class);
    }
}

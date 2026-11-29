package com.bobbuy.api;

import com.bobbuy.model.Role;
import com.bobbuy.model.User;
import com.bobbuy.repository.UserRepository;
import com.bobbuy.security.JwtTokenService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {"bobbuy.security.header-auth.enabled=false", "bobbuy.seed.enabled=false", "bobbuy.seed.force-reset-on-invoke=false"})
@AutoConfigureMockMvc
class CartAudioAuthorizationIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired JwtTokenService tokens;
    @Autowired UserRepository users;
    private String customer;
    private String agent;

    @BeforeEach
    void users() {
        customer = token(91021201L, Role.CUSTOMER);
        agent = token(91021202L, Role.AGENT);
    }

    @Test
    void capabilityRequiresACustomerAndStaysDisabled() throws Exception {
        mvc.perform(get("/api/cart/audio-transcription")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/cart/audio-transcription").header("Authorization", "Bearer " + agent)).andExpect(status().isForbidden());
        mvc.perform(get("/api/cart/audio-transcription").header("Authorization", "Bearer " + customer))
            .andExpect(status().isOk()).andExpect(jsonPath("$.enabled").value(false)).andExpect(jsonPath("$.mimeTypes").isEmpty());
    }

    private String token(long id, Role role) {
        User user = users.findById(id).orElseGet(() -> new User(id, role.name(), role, 0));
        user.setUsername("audio-" + id);
        users.saveAndFlush(user);
        return tokens.createAccessToken(user);
    }
}

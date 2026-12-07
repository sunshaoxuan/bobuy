package com.bobbuy.service;

import com.bobbuy.api.response.ApiException;
import com.bobbuy.api.response.ErrorCode;
import com.bobbuy.model.CheckoutIdentity;
import com.bobbuy.model.CustomerLoginIdentity;
import com.bobbuy.model.Role;
import com.bobbuy.model.User;
import com.bobbuy.repository.CheckoutIdentityRepository;
import com.bobbuy.repository.CustomerLoginIdentityRepository;
import com.bobbuy.repository.UserRepository;
import com.bobbuy.service.FirebaseCustomerIdentity.Identity;
import com.bobbuy.service.FirebaseCustomerIdentity.Provider;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Locale;
import java.util.Set;
import java.util.function.Supplier;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.core.Authentication;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class CustomerSsoService {
    @org.springframework.beans.factory.annotation.Value("${bobbuy.registration.require-manual-approval:false}")
    private boolean requireManualApproval;

    private final FirebaseCustomerIdentity firebase;
    private final UserRepository users;
    private final CustomerLoginIdentityRepository identities;
    private final CheckoutIdentityRepository sequence;
    private final AuthService auth;
    private final PasswordEncoder passwords;
    private final TransactionTemplate transactions;

    public CustomerSsoService(FirebaseCustomerIdentity firebase, UserRepository users,
            CustomerLoginIdentityRepository identities, CheckoutIdentityRepository sequence,
            AuthService auth, PasswordEncoder passwords, TransactionTemplate transactions) {
        this.firebase = firebase;
        this.users = users;
        this.identities = identities;
        this.sequence = sequence;
        this.auth = auth;
        this.passwords = passwords;
        this.transactions = transactions;
    }

    public AuthService.SessionResult exchange(Provider provider, String token, String fingerprint) {
        Identity identity = firebase.verify(provider, token);
        return concurrentMutation(() -> auth.issueCustomerSsoSession(findOrCreate(identity), fingerprint));
    }

    public record LinkProof(String password, Provider provider, String idToken) {
        @Override public String toString() { return "CustomerSsoLinkProof[REDACTED]"; }
    }

    public void link(Provider provider, String token, LinkProof proof, Long userId) {
        Identity previousIdentity = verifyLinkProof(provider, proof);
        Identity identity = firebase.verify(provider, token);
        concurrentMutation(() -> {
            User user = customer(userId);
            if (previousIdentity == null) {
                if (user.getPasswordHash() == null || !passwords.matches(proof.password(), user.getPasswordHash())) {
                    throw invalidProof();
                }
            } else if (identities.findByProviderAndSubject(previousIdentity.provider().id(), subjectKey(previousIdentity.subject()))
                    .filter(link -> userId.equals(link.getUserId())).isEmpty()) {
                throw invalidProof();
            }
            var existing = identities.findByProviderAndSubject(provider.id(), subjectKey(identity.subject()));
            if (existing.isPresent()) {
                if (existing.get().getUserId().equals(userId)) return true;
                throw identityConflict();
            }
            if (identities.findByUserIdAndProvider(userId, provider.id()).isPresent()) throw identityConflict();
            String email = normalizedEmail(identity.email());
            if (email != null && users.findByEmailIgnoreCase(email).filter(owner -> !userId.equals(owner.getId())).isPresent()) {
                throw identityConflict();
            }
            identities.saveAndFlush(new CustomerLoginIdentity(provider.id(), subjectKey(identity.subject()), userId));
            return true;
        });
    }

    private Identity verifyLinkProof(Provider target, LinkProof proof) {
        if (proof.password() != null && !proof.password().isBlank() && proof.provider() == null && proof.idToken() == null
                && proof.password().getBytes(StandardCharsets.UTF_8).length <= 72) {
            return null;
        }
        if (proof.password() == null && proof.provider() != null && proof.provider() != target
                && proof.idToken() != null && !proof.idToken().isBlank()) {
            return firebase.verify(proof.provider(), proof.idToken());
        }
        throw invalidProof();
    }

    private static ApiException invalidProof() {
        return new ApiException(ErrorCode.UNAUTHORIZED, "error.sso.invalid_link_proof");
    }

    public Long bindingCustomer(Authentication authentication) {
        var profile = auth.currentUser(authentication);
        if (profile.platformAdmin() || !profile.roles().equals(Set.of(Role.CUSTOMER))) throw invalidCustomer();
        return profile.id();
    }

    private User findOrCreate(Identity identity) {
        var link = identities.findByProviderAndSubject(identity.provider().id(), subjectKey(identity.subject()));
        if (link.isPresent()) return customer(link.get().getUserId());
        if (requireManualApproval) {
            throw new ApiException(ErrorCode.FORBIDDEN, "error.registration.unavailable");
        }
        String email = normalizedEmail(identity.email());
        if (email != null && users.existsByEmailIgnoreCase(email)) throw identityConflict();
        long id = sequence.saveAndFlush(new CheckoutIdentity()).id;
        String username = "customer_" + id;
        String name = identity.name() == null ? "" : identity.name().replaceAll("[\\p{Cntrl}]", "").strip();
        if (name.codePointCount(0, name.length()) > 100) name = name.substring(0, name.offsetByCodePoints(0, 100));
        User user = new User(id, name.isBlank() ? username : name, Role.CUSTOMER, 0);
        user.setUsername(username);
        // Older application versions must never treat an SSO-only user as having the dummy login password.
        user.setPasswordHash(passwords.encode(java.util.UUID.randomUUID().toString()));
        if (email != null && identity.emailVerified()) {
            user.setEmail(email);
            user.setEmailVerifiedAt(Instant.now());
        }
        users.saveAndFlush(user);
        identities.saveAndFlush(new CustomerLoginIdentity(identity.provider().id(), subjectKey(identity.subject()), id));
        return user;
    }

    private User customer(Long id) {
        return users.lockById(id).filter(user -> user.isEnabled() && user.isUnprivilegedCustomer()).orElseThrow(CustomerSsoService::invalidCustomer);
    }

    private <T> T concurrentMutation(Supplier<T> mutation) {
        try {
            return transactions.execute(status -> mutation.get());
        } catch (DataIntegrityViolationException first) {
            // Retry from a fresh transaction after either identity or email uniqueness arbitrates a race.
            try {
                return transactions.execute(status -> mutation.get());
            } catch (DataIntegrityViolationException second) {
                throw identityConflict();
            }
        }
    }

    static String subjectKey(String subject) {
        try {
            return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                    .digest(subject.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static String normalizedEmail(String email) {
        if (email == null) return null;
        String value = email.strip().toLowerCase(Locale.ROOT);
        return value.length() <= 254 && value.matches("[^\\s@]+@[^\\s@]+") ? value : null;
    }

    private static ApiException invalidCustomer() {
        return new ApiException(ErrorCode.FORBIDDEN, "error.sso.customer_only");
    }

    private static ApiException identityConflict() {
        return new ApiException(ErrorCode.INVALID_REQUEST, "error.sso.identity_conflict");
    }
}

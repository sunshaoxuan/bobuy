package com.bobbuy.model;

import jakarta.persistence.*;
import java.util.UUID;

@Entity
@Table(name = "bb_customer_login_identity", uniqueConstraints = {
        @UniqueConstraint(columnNames = {"provider", "provider_subject"}),
        @UniqueConstraint(columnNames = {"user_id", "provider"})
})
public class CustomerLoginIdentity {
    @Id
    @Column(length = 36)
    private String id = UUID.randomUUID().toString();
    @Column(nullable = false, length = 16)
    private String provider;
    @Column(name = "provider_subject", nullable = false, length = 255)
    private String subject;
    @Column(name = "user_id", nullable = false)
    private Long userId;

    protected CustomerLoginIdentity() {}

    public CustomerLoginIdentity(String provider, String subject, Long userId) {
        this.provider = provider;
        this.subject = subject;
        this.userId = userId;
    }

    public Long getUserId() { return userId; }
    public String getSubject() { return subject; }
}

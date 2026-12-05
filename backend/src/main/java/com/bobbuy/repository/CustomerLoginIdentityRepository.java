package com.bobbuy.repository;

import com.bobbuy.model.CustomerLoginIdentity;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface CustomerLoginIdentityRepository extends JpaRepository<CustomerLoginIdentity, String> {
    Optional<CustomerLoginIdentity> findByProviderAndSubject(String provider, String subject);
    Optional<CustomerLoginIdentity> findByUserIdAndProvider(Long userId, String provider);
}

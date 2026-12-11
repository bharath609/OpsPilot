package com.opspilot.identity.repo;

import com.opspilot.identity.domain.ExternalIdentity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ExternalIdentityRepository extends JpaRepository<ExternalIdentity, UUID> {

    Optional<ExternalIdentity> findByIssuerAndSubject(String issuer, String subject);

    Optional<ExternalIdentity> findByTenantIdAndUserIdAndIssuer(UUID tenantId, UUID userId,
                                                                String issuer);

    List<ExternalIdentity> findByTenantIdAndUserId(UUID tenantId, UUID userId);
}

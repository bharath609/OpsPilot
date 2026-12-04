package com.opspilot.identity.repo;

import com.opspilot.identity.domain.AppUser;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface AppUserRepository extends JpaRepository<AppUser, UUID> {

    Optional<AppUser> findByTenantIdAndEmailIgnoreCase(UUID tenantId, String email);

    List<AppUser> findByTenantIdOrderByDisplayNameAsc(UUID tenantId);

    Optional<AppUser> findByTenantIdAndId(UUID tenantId, UUID id);
}

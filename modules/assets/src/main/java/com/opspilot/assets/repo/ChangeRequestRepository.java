package com.opspilot.assets.repo;

import com.opspilot.assets.domain.ChangeRequest;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ChangeRequestRepository extends JpaRepository<ChangeRequest, UUID> {

    List<ChangeRequest> findByTenantIdOrderByCreatedAtDesc(UUID tenantId);

    Optional<ChangeRequest> findByTenantIdAndId(UUID tenantId, UUID id);

    long countByTenantId(UUID tenantId);
}

package com.opspilot.sla.repo;

import com.opspilot.sla.domain.SlaPolicy;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface SlaPolicyRepository extends JpaRepository<SlaPolicy, UUID> {

    List<SlaPolicy> findByTenantIdOrderByPriorityAscCreatedAtAsc(UUID tenantId);

    List<SlaPolicy> findByTenantIdAndActiveTrueAndPriorityOrderByCreatedAtAsc(UUID tenantId, String priority);

    Optional<SlaPolicy> findByTenantIdAndId(UUID tenantId, UUID id);
}

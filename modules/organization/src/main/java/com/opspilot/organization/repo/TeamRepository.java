package com.opspilot.organization.repo;

import com.opspilot.organization.domain.Team;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface TeamRepository extends JpaRepository<Team, UUID> {

    List<Team> findByTenantIdOrderByNameAsc(UUID tenantId);

    List<Team> findByTenantIdAndId(UUID tenantId, UUID id);
}

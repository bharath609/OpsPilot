package com.opspilot.organization.repo;

import com.opspilot.organization.domain.TeamMember;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface TeamMemberRepository extends JpaRepository<TeamMember, UUID> {

    List<TeamMember> findByTenantIdAndTeamId(UUID tenantId, UUID teamId);

    List<TeamMember> findByTenantIdAndUserId(UUID tenantId, UUID userId);

    boolean existsByTeamIdAndUserId(UUID teamId, UUID userId);

    long countByTeamId(UUID teamId);
}

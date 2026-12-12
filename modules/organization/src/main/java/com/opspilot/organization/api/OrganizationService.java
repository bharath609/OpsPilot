package com.opspilot.organization.api;

import com.opspilot.common.error.ApiException;
import com.opspilot.organization.domain.Department;
import com.opspilot.organization.domain.Team;
import com.opspilot.organization.domain.TeamMember;
import com.opspilot.organization.domain.Tenant;
import com.opspilot.organization.repo.DepartmentRepository;
import com.opspilot.organization.repo.TeamMemberRepository;
import com.opspilot.organization.repo.TeamRepository;
import com.opspilot.organization.repo.TenantRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

@Service
@Transactional
public class OrganizationService implements OrganizationApi {

    private final TenantRepository tenants;
    private final TeamRepository teams;
    private final TeamMemberRepository members;
    private final DepartmentRepository departments;

    public OrganizationService(TenantRepository tenants, TeamRepository teams,
                               TeamMemberRepository members, DepartmentRepository departments) {
        this.tenants = tenants;
        this.teams = teams;
        this.members = members;
        this.departments = departments;
    }

    @Override
    public TenantView createTenant(String slug, String name, String plan) {
        if (tenants.existsBySlug(slug)) {
            throw ApiException.conflict("Tenant slug already exists: " + slug);
        }
        return toView(tenants.save(new Tenant(slug, name, plan)));
    }

    @Override
    @Transactional(readOnly = true)
    public TenantView requireTenantBySlug(String slug) {
        return tenants.findBySlug(slug)
                .map(this::toView)
                .orElseThrow(() -> ApiException.unauthorized("Unknown tenant or invalid credentials"));
    }

    @Override
    @Transactional(readOnly = true)
    public TenantView requireTenant(UUID tenantId) {
        return tenants.findById(tenantId)
                .map(this::toView)
                .orElseThrow(() -> ApiException.notFound("Tenant not found"));
    }

    @Override
    public TenantView setMfaRequired(UUID tenantId, boolean requireMfa) {
        Tenant tenant = tenants.findById(tenantId)
                .orElseThrow(() -> ApiException.notFound("Tenant not found"));
        tenant.setRequireMfa(requireMfa, Instant.now());
        return toView(tenants.save(tenant));
    }

    @Override
    public TenantView setSsoPolicy(UUID tenantId, SsoMode mode, String defaultRole,
                                   boolean passwordLoginEnabled) {
        Tenant tenant = tenants.findById(tenantId)
                .orElseThrow(() -> ApiException.notFound("Tenant not found"));
        return setSsoPolicy(tenantId, mode, defaultRole, passwordLoginEnabled,
                tenant.getSsoEmailDomain());
    }

    @Override
    public TenantView setSsoPolicy(UUID tenantId, SsoMode mode, String defaultRole,
                                   boolean passwordLoginEnabled, String emailDomain) {
        Tenant tenant = tenants.findById(tenantId)
                .orElseThrow(() -> ApiException.notFound("Tenant not found"));
        if (mode == null) {
            throw ApiException.badRequest("SSO mode is required");
        }
        if (defaultRole == null || defaultRole.isBlank()) {
            throw ApiException.badRequest("A default role is required for auto-provisioning");
        }
        if (emailDomain != null) {
            tenants.findBySsoEmailDomain(emailDomain)
                    .filter(other -> !other.getId().equals(tenantId))
                    .ifPresent(other -> {
                        throw ApiException.conflict(
                                "That email domain is already claimed by tenant "
                                        + other.getSlug());
                    });
        }
        tenant.setSsoPolicy(mode.name(), defaultRole.trim().toUpperCase(Locale.ROOT),
                passwordLoginEnabled, Instant.now());
        tenant.setSsoEmailDomain(emailDomain, Instant.now());
        return toView(tenants.save(tenant));
    }

    @Override
    @Transactional(readOnly = true)
    public List<TeamView> listTeams(UUID tenantId) {
        return teams.findByTenantIdOrderByNameAsc(tenantId).stream().map(this::toView).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public List<TeamView> teamsForUser(UUID tenantId, UUID userId) {
        List<UUID> teamIds = members.findByTenantIdAndUserId(tenantId, userId).stream()
                .map(TeamMember::getTeamId)
                .toList();
        return teams.findByTenantIdOrderByNameAsc(tenantId).stream()
                .filter(team -> teamIds.contains(team.getId()))
                .map(this::toView)
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public TeamView requireTeam(UUID tenantId, UUID teamId) {
        return teams.findByTenantIdAndId(tenantId, teamId).stream().findFirst()
                .map(this::toView)
                .orElseThrow(() -> ApiException.notFound("Team not found"));
    }

    @Override
    public TeamView createTeam(UUID tenantId, String name, UUID leadId) {
        return toView(teams.save(new Team(tenantId, null, name, leadId)));
    }

    @Override
    public void addMember(UUID tenantId, UUID teamId, UUID userId) {
        requireTeam(tenantId, teamId);
        if (!members.existsByTeamIdAndUserId(teamId, userId)) {
            members.save(new TeamMember(tenantId, teamId, userId));
        }
    }

    @Override
    @Transactional(readOnly = true)
    public boolean isMember(UUID tenantId, UUID teamId, UUID userId) {
        return members.existsByTeamIdAndUserId(teamId, userId);
    }

    @Override
    @Transactional(readOnly = true)
    public List<MemberView> listMembers(UUID tenantId, UUID teamId) {
        return members.findByTenantIdAndTeamId(tenantId, teamId).stream()
                .map(member -> new MemberView(member.getUserId()))
                .toList();
    }

    @Override
    public UUID createDepartment(UUID tenantId, String name) {
        return departments.save(new Department(tenantId, name)).getId();
    }

    private TenantView toView(Tenant tenant) {
        return new TenantView(tenant.getId(), tenant.getSlug(), tenant.getName(), tenant.getStatus(),
                tenant.getPlan(), tenant.isRequireMfa(), parseMode(tenant.getSsoMode()),
                tenant.getSsoDefaultRole(), tenant.isPasswordLoginEnabled(),
                tenant.getSsoEmailDomain());
    }

    private SsoMode parseMode(String value) {
        try {
            return SsoMode.valueOf(value);
        } catch (IllegalArgumentException | NullPointerException ex) {
            return SsoMode.DISABLED;
        }
    }

    private TeamView toView(Team team) {
        return new TeamView(team.getId(), team.getTenantId(), team.getName(), team.getLeadId(),
                (int) members.countByTeamId(team.getId()));
    }
}

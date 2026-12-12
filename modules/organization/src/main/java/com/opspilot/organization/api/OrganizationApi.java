package com.opspilot.organization.api;

import java.util.List;
import java.util.UUID;

/**
 * Published interface of the organization module. Other modules depend on
 * this contract only, never on organization repositories or entities.
 */
public interface OrganizationApi {

    TenantView createTenant(String slug, String name, String plan);

    TenantView requireTenantBySlug(String slug);

    TenantView requireTenant(UUID tenantId);

    TenantView setMfaRequired(UUID tenantId, boolean requireMfa);

    /** Per-tenant federation policy; see {@link SsoMode}. */
    TenantView setSsoPolicy(UUID tenantId, SsoMode mode, String defaultRole,
                            boolean passwordLoginEnabled);

    /**
     * Updates the federation policy and the optional email-domain fallback in
     * one transaction. A {@code null} domain clears the fallback.
     */
    TenantView setSsoPolicy(UUID tenantId, SsoMode mode, String defaultRole,
                            boolean passwordLoginEnabled, String emailDomain);

    List<TeamView> listTeams(UUID tenantId);

    List<TeamView> teamsForUser(UUID tenantId, UUID userId);

    TeamView requireTeam(UUID tenantId, UUID teamId);

    TeamView createTeam(UUID tenantId, String name, UUID leadId);

    void addMember(UUID tenantId, UUID teamId, UUID userId);

    boolean isMember(UUID tenantId, UUID teamId, UUID userId);

    List<MemberView> listMembers(UUID tenantId, UUID teamId);

    UUID createDepartment(UUID tenantId, String name);

    record TenantView(UUID id, String slug, String name, String status, String plan,
                      boolean requireMfa, SsoMode ssoMode, String ssoDefaultRole,
                      boolean passwordLoginEnabled, String ssoEmailDomain) {
    }

    /** How a tenant uses an external identity provider. */
    enum SsoMode {
        /** Federation is not offered. */
        DISABLED,
        /** Only users with an existing linked identity may sign in. */
        LINK_ONLY,
        /** Unknown identities are provisioned with the tenant's default role. */
        AUTO_PROVISION
    }

    record TeamView(UUID id, UUID tenantId, String name, UUID leadId, int memberCount) {
    }

    record MemberView(UUID userId) {
    }
}

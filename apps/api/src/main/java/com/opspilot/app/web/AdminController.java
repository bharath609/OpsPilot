package com.opspilot.app.web;

import com.opspilot.app.security.StepUpGuard;
import com.opspilot.audit.api.AuditService;
import com.opspilot.common.error.ApiException;
import com.opspilot.common.security.CurrentUser;
import com.opspilot.common.security.CurrentUserContext;
import com.opspilot.common.tenant.TenantContext;
import com.opspilot.identity.api.AuthService;
import com.opspilot.identity.api.IdentityApi;
import com.opspilot.identity.api.IdentityService;
import com.opspilot.identity.api.OidcApi;
import com.opspilot.organization.api.OrganizationApi;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

@RestController
@RequestMapping("/api/v1")
public class AdminController {

    /** Bare email domain: lowercase labels, at least one dot, no scheme or path. */
    private static final Pattern DOMAIN_PATTERN = Pattern.compile(
            "^(?=.{1,253}$)([a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\\.)+[a-z]{2,63}$");

    private final IdentityApi identity;
    private final IdentityService identityService;
    private final OrganizationApi organization;
    private final AuthService authService;
    private final AuditService audit;
    private final OidcApi oidc;
    private final StepUpGuard stepUpGuard;

    public AdminController(IdentityApi identity, IdentityService identityService,
                           OrganizationApi organization, AuthService authService,
                           AuditService audit, OidcApi oidc, StepUpGuard stepUpGuard) {
        this.identity = identity;
        this.identityService = identityService;
        this.organization = organization;
        this.authService = authService;
        this.audit = audit;
        this.oidc = oidc;
        this.stepUpGuard = stepUpGuard;
    }

    @GetMapping("/users")
    public List<UserView> users() {
        requireUserRead();
        UUID tenantId = TenantContext.require();
        return identity.listUsers(tenantId).stream().map(this::toView).toList();
    }

    @PostMapping("/users")
    public UserView createUser(@RequestBody CreateUserRequest request) {
        CurrentUser caller = CurrentUserContext.require();
        if (!caller.isAdmin()) {
            throw ApiException.forbidden("Only tenant administrators may create users");
        }
        if (request.roles() == null || request.roles().isEmpty()) {
            throw ApiException.badRequest("At least one role is required");
        }
        IdentityApi.UserView user = identity.createUser(TenantContext.require(), request.email(),
                request.displayName(), request.password(), request.roles());
        return toView(user);
    }

    @GetMapping("/teams")
    public List<OrganizationApi.TeamView> teams() {
        requireUserRead();
        return organization.listTeams(TenantContext.require());
    }

    @PostMapping("/teams")
    public OrganizationApi.TeamView createTeam(@RequestBody CreateTeamRequest request) {
        if (!CurrentUserContext.require().hasPermission("team:manage")) {
            throw ApiException.forbidden("You are not allowed to manage teams");
        }
        UUID tenantId = TenantContext.require();
        if (request.leadId() != null) {
            identity.requireUser(tenantId, request.leadId());
        }
        OrganizationApi.TeamView team = organization.createTeam(tenantId, request.name(), request.leadId());
        if (request.leadId() != null) {
            organization.addMember(tenantId, team.id(), request.leadId());
        }
        return organization.requireTeam(tenantId, team.id());
    }

    @GetMapping("/teams/{id}/members")
    public List<UserView> members(@PathVariable UUID id) {
        requireUserRead();
        UUID tenantId = TenantContext.require();
        organization.requireTeam(tenantId, id);
        return organization.listMembers(tenantId, id).stream()
                .map(member -> identity.requireUser(tenantId, member.userId()))
                .map(this::toView)
                .toList();
    }

    @PostMapping("/teams/{id}/members")
    public List<UserView> addMember(@PathVariable UUID id, @RequestBody MemberRequest request) {
        if (!CurrentUserContext.require().hasPermission("team:manage")) {
            throw ApiException.forbidden("You are not allowed to manage teams");
        }
        UUID tenantId = TenantContext.require();
        identity.requireUser(tenantId, request.userId());
        organization.addMember(tenantId, id, request.userId());
        return organization.listMembers(tenantId, id).stream()
                .map(member -> identity.requireUser(tenantId, member.userId()))
                .map(this::toView)
                .toList();
    }

    @GetMapping("/tenant")
    public OrganizationApi.TenantView tenant() {
        return organization.requireTenant(TenantContext.require());
    }

    /**
     * Turns the tenant-wide MFA requirement on or off. An administrator must
     * already have MFA active before enabling it, otherwise they would lock
     * themselves out of their own tenant.
     */
    @PutMapping("/tenant/mfa-policy")
    public OrganizationApi.TenantView updateMfaPolicy(@RequestBody MfaPolicyRequest request,
            @RequestHeader(value = "X-Step-Up-Token", required = false) String stepUpToken) {
        CurrentUser caller = CurrentUserContext.require();
        if (!caller.isAdmin()) {
            throw ApiException.forbidden("Only tenant administrators may change the MFA policy");
        }
        stepUpGuard.require(caller, stepUpToken);
        UUID tenantId = TenantContext.require();
        if (request.requireMfa() && !authService.mfaStatus(tenantId, caller.id()).enabled()) {
            throw ApiException.badRequest(
                    "Enable two-factor authentication on your own account before requiring it for the tenant");
        }
        OrganizationApi.TenantView tenant = organization.setMfaRequired(tenantId, request.requireMfa());
        audit.record("tenant.mfa_policy", "tenant", tenantId,
                "Tenant MFA requirement set to " + request.requireMfa() + " by " + caller.email());
        return tenant;
    }

    /**
     * Updates the tenant's federation policy. Password login may only be
     * disabled once at least one tenant administrator has a linked federated
     * identity, so a provider outage cannot lock everybody out.
     */
    @PutMapping("/tenant/sso-policy")
    public OrganizationApi.TenantView updateSsoPolicy(@RequestBody SsoPolicyRequest request,
            @RequestHeader(value = "X-Step-Up-Token", required = false) String stepUpToken) {
        CurrentUser caller = CurrentUserContext.require();
        if (!caller.isAdmin()) {
            throw ApiException.forbidden("Only tenant administrators may change the SSO policy");
        }
        stepUpGuard.require(caller, stepUpToken);
        UUID tenantId = TenantContext.require();
        if (request.mode() == null || request.mode().isBlank()) {
            throw ApiException.badRequest("SSO mode is required");
        }
        OrganizationApi.SsoMode mode;
        try {
            mode = OrganizationApi.SsoMode.valueOf(request.mode().trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw ApiException.badRequest("Unknown SSO mode: " + request.mode());
        }
        String defaultRole = request.defaultRole() == null || request.defaultRole().isBlank()
                ? "EMPLOYEE" : request.defaultRole().trim().toUpperCase(Locale.ROOT);
        if (!identityService.roleExists(defaultRole)) {
            throw ApiException.badRequest("Unknown role: " + defaultRole);
        }
        boolean passwordLogin = request.passwordLoginEnabled() == null
                || request.passwordLoginEnabled();
        if (!passwordLogin && mode == OrganizationApi.SsoMode.DISABLED) {
            throw ApiException.badRequest(
                    "Password login cannot be disabled while single sign-on is disabled");
        }
        if (!passwordLogin && !oidc.hasLinkedAdmin(tenantId)) {
            throw ApiException.badRequest(
                    "Link an administrator and complete one single sign-on sign-in "
                            + "before disabling passwords");
        }
        String emailDomain = normalizeDomain(request.emailDomain());
        OrganizationApi.TenantView tenant = organization.setSsoPolicy(tenantId, mode, defaultRole,
                passwordLogin, emailDomain);
        audit.record("tenant.sso_policy", "tenant", tenantId,
                "SSO mode set to " + mode + ", default role " + defaultRole
                        + ", password login " + (passwordLogin ? "enabled" : "disabled")
                        + (emailDomain == null ? "" : ", email domain " + emailDomain)
                        + " by " + caller.email());
        return tenant;
    }

    private String normalizeDomain(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String domain = value.trim().toLowerCase(Locale.ROOT);
        if (!DOMAIN_PATTERN.matcher(domain).matches()) {
            throw ApiException.badRequest("Enter a bare email domain such as example.com");
        }
        return domain;
    }

    /**
     * Clears a user's TOTP secret and recovery codes so a lost authenticator
     * does not lock them out permanently. Tenant admins only; the reset is
     * audited and revokes the target's refresh tokens.
     */
    @PostMapping("/users/{id}/mfa/reset")
    public ResponseEntity<Void> resetMfa(@PathVariable UUID id,
            @RequestHeader(value = "X-Step-Up-Token", required = false) String stepUpToken) {
        CurrentUser caller = CurrentUserContext.require();
        if (!caller.isAdmin()) {
            throw ApiException.forbidden("Only tenant administrators may reset two-factor authentication");
        }
        stepUpGuard.require(caller, stepUpToken);
        UUID tenantId = TenantContext.require();
        authService.resetMfa(tenantId, id);
        audit.record("user.mfa.reset", "user", id,
                "Two-factor authentication reset by administrator " + caller.email());
        return ResponseEntity.noContent().build();
    }

    private void requireUserRead() {
        if (!CurrentUserContext.require().hasPermission("user:read")
                && !CurrentUserContext.require().isAdmin()) {
            throw ApiException.forbidden("You are not allowed to read users");
        }
    }

    private UserView toView(IdentityApi.UserView user) {
        return new UserView(user.id(), user.email(), user.displayName(), user.status(), user.roles(),
                user.mfaEnabled());
    }

    public record UserView(UUID id, String email, String displayName, String status, Set<String> roles,
                           boolean mfaEnabled) {
    }

    public record CreateUserRequest(String email, String displayName, String password,
                                    Set<String> roles) {
    }

    public record CreateTeamRequest(String name, UUID leadId) {
    }

    public record MemberRequest(UUID userId) {
    }

    public record MfaPolicyRequest(boolean requireMfa) {
    }

    public record SsoPolicyRequest(String mode, String defaultRole,
                                   Boolean passwordLoginEnabled, String emailDomain) {
    }
}

package com.opspilot.identity.api;

import com.opspilot.audit.api.AuditService;
import com.opspilot.common.error.ApiException;
import com.opspilot.identity.domain.AppUser;
import com.opspilot.identity.domain.ExternalIdentity;
import com.opspilot.identity.domain.OidcExchangeCode;
import com.opspilot.identity.domain.OidcLoginState;
import com.opspilot.identity.domain.Role;
import com.opspilot.identity.oidc.OidcProperties;
import com.opspilot.identity.oidc.OidcProviderClient;
import com.opspilot.identity.oidc.OidcVerificationException;
import com.opspilot.identity.repo.AppUserRepository;
import com.opspilot.identity.repo.ExternalIdentityRepository;
import com.opspilot.identity.repo.OidcExchangeCodeRepository;
import com.opspilot.identity.repo.OidcLoginStateRepository;
import com.opspilot.identity.repo.RoleRepository;
import com.opspilot.organization.api.OrganizationApi;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Authorization-code + PKCE sign-in against an OpenID Connect provider.
 * OpsPilot keeps issuing its own tokens; the provider only proves who the
 * human is.
 */
@Service
public class OidcLoginService implements OidcApi {

    private static final Logger log = LoggerFactory.getLogger(OidcLoginService.class);
    private static final SecureRandom RANDOM = new SecureRandom();

    private final OidcProperties properties;
    private final OidcProviderClient provider;
    private final OrganizationApi organization;
    private final AppUserRepository users;
    private final RoleRepository roles;
    private final ExternalIdentityRepository identities;
    private final OidcLoginStateRepository states;
    private final OidcExchangeCodeRepository exchangeCodes;
    private final AuthService authService;
    private final AuditService audit;
    private final PasswordEncoder passwordEncoder;
    private final Clock clock;

    public OidcLoginService(OidcProperties properties, OidcProviderClient provider,
                            OrganizationApi organization, AppUserRepository users,
                            RoleRepository roles, ExternalIdentityRepository identities,
                            OidcLoginStateRepository states,
                            OidcExchangeCodeRepository exchangeCodes, AuthService authService,
                            AuditService audit, PasswordEncoder passwordEncoder, Clock clock) {
        this.properties = properties;
        this.provider = provider;
        this.organization = organization;
        this.users = users;
        this.roles = roles;
        this.identities = identities;
        this.states = states;
        this.exchangeCodes = exchangeCodes;
        this.authService = authService;
        this.audit = audit;
        this.passwordEncoder = passwordEncoder;
        this.clock = clock;
    }

    @Override
    public boolean enabled() {
        return properties.isConfigured();
    }

    @Override
    @Transactional
    public Start start(String tenantSlug) {
        requireConfigured();
        OrganizationApi.TenantView tenant = organization.requireTenantBySlug(tenantSlug);
        if (tenant.ssoMode() == OrganizationApi.SsoMode.DISABLED) {
            throw ApiException.badRequest("Single sign-on is not enabled for this tenant");
        }
        return begin(tenant, null);
    }

    @Override
    @Transactional
    public Start startLink(UUID userId) {
        requireConfigured();
        AppUser user = activeUser(userId);
        OrganizationApi.TenantView tenant = organization.requireTenant(user.getTenantId());
        if (tenant.ssoMode() == OrganizationApi.SsoMode.DISABLED) {
            throw ApiException.badRequest("Single sign-on is not enabled for this tenant");
        }
        if (!identities.findByTenantIdAndUserId(tenant.id(), user.getId()).isEmpty()) {
            throw ApiException.badRequest("This account is already linked to single sign-on");
        }
        return begin(tenant, user.getId());
    }

    private Start begin(OrganizationApi.TenantView tenant, UUID linkUserId) {
        Instant now = clock.instant();
        String state = randomToken();
        String nonce = randomToken();
        String verifier = randomToken();
        String browserToken = randomToken();
        states.save(new OidcLoginState(tenant.id(), tenant.slug(), linkUserId, hash(state),
                hash(nonce), hash(browserToken), verifier, now.plus(properties.getStateTtl()), now));
        String challenge = base64Url(sha256(verifier.getBytes(StandardCharsets.US_ASCII)));
        String url;
        try {
            url = provider.authorizationUrl(state, nonce, challenge);
        } catch (OidcVerificationException ex) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "provider_unavailable",
                    "The identity provider is unavailable", java.util.Map.of());
        }
        audit.record(tenant.id(), linkUserId == null ? "auth.oidc.start" : "auth.oidc.link_start",
                "tenant", tenant.id(), linkUserId == null
                        ? "Federated sign-in started"
                        : "Federated account linking started");
        return new Start(url, browserToken, properties.getStateTtl());
    }

    @Override
    @Transactional(noRollbackFor = OidcFlowException.class)
    public Callback complete(String state, String code, String browserToken) {
        requireConfigured();
        if (isBlank(state) || isBlank(code) || isBlank(browserToken)) {
            throw new OidcFlowException("invalid_state", "This sign-in link is not valid");
        }
        Instant now = clock.instant();
        String stateHash = hash(state);
        OidcLoginState stored = states.findByStateHash(stateHash)
                .orElseThrow(() -> new OidcFlowException("invalid_state",
                        "This sign-in link is not valid"));
        UUID tenantId = stored.getTenantId();
        String tenantSlug = stored.getTenantSlug();
        UUID linkUserId = stored.getLinkUserId();
        String nonceHash = stored.getNonceHash();
        String verifier = stored.getCodeVerifier();
        try {
            if (!constantTimeEquals(hash(browserToken), stored.getBrowserHash())) {
                throw new OidcFlowException("invalid_state",
                        "This sign-in did not start in this browser");
            }
            if (states.consume(stateHash, now) != 1) {
                throw new OidcFlowException("invalid_state",
                        "This sign-in link has already been used or has expired");
            }

            OidcProviderClient.IdTokenClaims claims;
            try {
                String idToken = provider.exchangeCode(code, verifier);
                claims = provider.verifyIdToken(idToken, nonceHash);
            } catch (OidcVerificationException ex) {
                throw new OidcFlowException(ex.getReason(), ex.getMessage());
            }
            OrganizationApi.TenantView tenant = organization.requireTenant(tenantId);
            if (tenant.ssoMode() == OrganizationApi.SsoMode.DISABLED) {
                throw new OidcFlowException("sso_disabled",
                        "Single sign-on is not enabled for this tenant");
            }
            String tenantClaim = claims.tenant();
            if (tenantClaim == null || tenantClaim.isBlank()) {
                // No tenant claim: fall back to the tenant's configured email
                // domain. This only routes the sign-in; the account is still
                // keyed by (issuer, subject), never by email.
                if (!emailDomainMatches(tenant, claims)) {
                    throw new OidcFlowException("tenant_mismatch",
                            "The identity provider account does not belong to this tenant");
                }
            } else if (!tenantClaim.trim().equalsIgnoreCase(tenantSlug)) {
                throw new OidcFlowException("tenant_mismatch",
                        "The identity provider account does not belong to this tenant");
            }

            if (linkUserId != null) {
                AppUser user = users.findByTenantIdAndId(tenantId, linkUserId)
                        .filter(candidate -> "ACTIVE".equals(candidate.getStatus()))
                        .orElseThrow(() -> new OidcFlowException("account_disabled",
                                "This account is not active"));
                linkIdentity(tenant, user, claims, now);
                return new Callback(null, properties.getExchangeTtl(), true);
            }

            AppUser user = resolveUser(tenant, claims, now);
            String rawCode = randomToken();
            exchangeCodes.save(new OidcExchangeCode(tenantId, user.getId(), hash(rawCode),
                    now.plus(properties.getExchangeTtl()), now));
            return new Callback(rawCode, properties.getExchangeTtl(), false);
        } catch (OidcFlowException ex) {
            audit.record(tenantId, "auth.oidc.reject", "tenant", tenantId,
                    "Federated sign-in rejected: " + ex.getReason());
            throw ex;
        }
    }

    @Override
    @Transactional(noRollbackFor = ApiException.class)
    public AuthService.LoginResult exchange(String exchangeCode) {
        requireConfigured();
        if (isBlank(exchangeCode)) {
            throw ApiException.unauthorized("Invalid sign-in code");
        }
        Instant now = clock.instant();
        String codeHash = hash(exchangeCode);
        OidcExchangeCode stored = exchangeCodes.findByCodeHash(codeHash)
                .orElseThrow(() -> ApiException.unauthorized("Invalid sign-in code"));
        UUID tenantId = stored.getTenantId();
        UUID userId = stored.getUserId();
        if (exchangeCodes.consume(codeHash, now) != 1) {
            throw ApiException.unauthorized("Sign-in code has already been used or has expired");
        }
        return authService.federatedLogin(tenantId, userId);
    }

    @Override
    @Transactional(readOnly = true)
    public boolean hasLinkedAdmin(UUID tenantId) {
        return hasLinkedAdminExcluding(tenantId, null);
    }

    @Override
    @Transactional(readOnly = true)
    public List<LinkedIdentity> linkedIdentities(UUID userId) {
        AppUser user = activeUser(userId);
        return identities.findByTenantIdAndUserId(user.getTenantId(), user.getId()).stream()
                .map(identity -> new LinkedIdentity(identity.getId(), identity.getIssuer(),
                        identity.getEmail(), identity.getLinkedAt(), identity.getLastLoginAt()))
                .toList();
    }

    @Override
    @Transactional
    public void unlink(UUID userId) {
        AppUser user = activeUser(userId);
        UUID tenantId = user.getTenantId();
        List<ExternalIdentity> links = identities.findByTenantIdAndUserId(tenantId, user.getId());
        if (links.isEmpty()) {
            throw ApiException.badRequest("No federated identity is linked to this account");
        }
        OrganizationApi.TenantView tenant = organization.requireTenant(tenantId);
        if (isAdmin(user) && !tenant.passwordLoginEnabled()
                && !hasLinkedAdminExcluding(tenantId, user.getId())) {
            throw ApiException.badRequest(
                    "Link another administrator before removing the last federated administrator");
        }
        identities.deleteAll(links);
        for (ExternalIdentity identity : links) {
            audit.record(tenantId, "auth.oidc.unlink", "user", user.getId(),
                    "Federated identity " + describe(identity.getIssuer(), identity.getSubject())
                            + " unlinked from " + user.getEmail());
        }
    }

    private boolean hasLinkedAdminExcluding(UUID tenantId, UUID excludedUserId) {
        for (AppUser user : users.findByTenantIdOrderByDisplayNameAsc(tenantId)) {
            if (excludedUserId != null && excludedUserId.equals(user.getId())) {
                continue;
            }
            boolean completedLogin = identities.findByTenantIdAndUserId(tenantId, user.getId())
                    .stream().anyMatch(identity -> identity.getLastLoginAt() != null);
            if (completedLogin && isAdmin(user)) {
                return true;
            }
        }
        return false;
    }

    private boolean isAdmin(AppUser user) {
        return user.getRoles().stream().anyMatch(role -> "ADMIN".equals(role.getCode()));
    }

    private AppUser activeUser(UUID userId) {
        return users.findById(userId)
                .filter(candidate -> "ACTIVE".equals(candidate.getStatus()))
                .orElseThrow(() -> ApiException.unauthorized("This account is not active"));
    }

    /**
     * Domain fallback for providers that cannot emit a tenant claim. The email
     * must be verified, and when the provider emits a hosted-domain claim it
     * must agree with the configured domain.
     */
    private boolean emailDomainMatches(OrganizationApi.TenantView tenant,
                                       OidcProviderClient.IdTokenClaims claims) {
        String configured = tenant.ssoEmailDomain();
        if (configured == null || configured.isBlank() || claims.email() == null
                || !claims.emailVerified()) {
            return false;
        }
        int at = claims.email().lastIndexOf('@');
        if (at <= 0 || at == claims.email().length() - 1) {
            return false;
        }
        String domain = claims.email().substring(at + 1).trim();
        if (!domain.equalsIgnoreCase(configured)) {
            return false;
        }
        String hosted = claims.hostedDomain();
        return hosted == null || hosted.isBlank() || hosted.trim().equalsIgnoreCase(configured);
    }

    private AppUser resolveUser(OrganizationApi.TenantView tenant,
                                OidcProviderClient.IdTokenClaims claims, Instant now) {
        Optional<ExternalIdentity> existing =
                identities.findByIssuerAndSubject(claims.issuer(), claims.subject());
        if (existing.isPresent()) {
            ExternalIdentity identity = existing.get();
            if (!identity.getTenantId().equals(tenant.id())) {
                throw new OidcFlowException("tenant_mismatch",
                        "This federated identity belongs to another tenant");
            }
            AppUser user = users.findByTenantIdAndId(tenant.id(), identity.getUserId())
                    .filter(candidate -> "ACTIVE".equals(candidate.getStatus()))
                    .orElseThrow(() -> new OidcFlowException("account_disabled",
                            "This account is not active"));
            identity.recordLogin(claims.email(), now);
            identities.save(identity);
            audit.record(tenant.id(), "auth.oidc.login", "user", user.getId(),
                    "Federated sign-in via " + describe(claims) + " for " + user.getEmail());
            return user;
        }

        if (tenant.ssoMode() == OrganizationApi.SsoMode.LINK_ONLY) {
            throw new OidcFlowException("link_required",
                    "Your account is not linked to single sign-on yet. "
                            + "Ask an administrator to link it.");
        }

        AppUser user = provision(tenant, claims);
        identities.save(new ExternalIdentity(tenant.id(), user.getId(), claims.issuer(),
                claims.subject(), claims.email(), now));
        return user;
    }

    /**
     * Attaches a provider identity to an account the caller already controls.
     * This is the only way an existing local account gains a federated login;
     * a matching email claim is never sufficient on its own.
     */
    private void linkIdentity(OrganizationApi.TenantView tenant, AppUser user,
                              OidcProviderClient.IdTokenClaims claims, Instant now) {
        Optional<ExternalIdentity> bySubject =
                identities.findByIssuerAndSubject(claims.issuer(), claims.subject());
        if (bySubject.isPresent()) {
            ExternalIdentity identity = bySubject.get();
            if (!identity.getTenantId().equals(tenant.id())
                    || !identity.getUserId().equals(user.getId())) {
                throw new OidcFlowException("identity_conflict",
                        "This provider identity is already linked to another account");
            }
            identity.recordLogin(claims.email(), now);
            identities.save(identity);
            audit.record(tenant.id(), "auth.oidc.link", "user", user.getId(),
                    "Federated identity " + describe(claims) + " refreshed for "
                            + user.getEmail());
            return;
        }
        if (identities.findByTenantIdAndUserIdAndIssuer(tenant.id(), user.getId(),
                claims.issuer()).isPresent()) {
            throw new OidcFlowException("identity_conflict",
                    "This account is already linked to a different provider identity");
        }
        identities.save(new ExternalIdentity(tenant.id(), user.getId(), claims.issuer(),
                claims.subject(), claims.email(), now));
        log.info("Linked federated identity {} to user {} in tenant {}",
                claims.subject(), user.getId(), tenant.slug());
        audit.record(tenant.id(), "auth.oidc.link", "user", user.getId(),
                "Federated identity " + describe(claims) + " linked to " + user.getEmail());
    }

    private AppUser provision(OrganizationApi.TenantView tenant,
                              OidcProviderClient.IdTokenClaims claims) {
        if (claims.email() == null || claims.email().isBlank()) {
            throw new OidcFlowException("missing_email",
                    "The identity provider did not return an email address");
        }
        if (users.findByTenantIdAndEmailIgnoreCase(tenant.id(), claims.email()).isPresent()) {
            throw new OidcFlowException("link_required",
                    "An account with this email already exists. Sign in with your password "
                            + "and link single sign-on from the Security page.");
        }

        Role role = roles.findByCode(tenant.ssoDefaultRole())
                .orElseThrow(() -> new OidcFlowException("invalid_policy",
                        "The tenant's default SSO role does not exist"));
        String displayName = claims.displayName() != null && !claims.displayName().isBlank()
                ? claims.displayName() : claims.email();
        AppUser user = new AppUser(tenant.id(), claims.email(), displayName,
                passwordEncoder.encode(randomToken()), java.util.Set.of(role));
        AppUser saved = users.save(user);
        log.info("Provisioned federated user {} in tenant {} from issuer {}",
                saved.getId(), tenant.slug(), claims.issuer());
        audit.record(tenant.id(), "auth.oidc.provision", "user", saved.getId(),
                "Federated account provisioned for " + saved.getEmail() + " from "
                        + describe(claims));
        return saved;
    }

    private void requireConfigured() {
        if (!properties.isConfigured()) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "sso_not_configured",
                    "Single sign-on is not configured", java.util.Map.of());
        }
    }

    /** Issuer and subject are useful in the audit trail, but the column is 500 chars. */
    private String describe(OidcProviderClient.IdTokenClaims claims) {
        return describe(claims.issuer(), claims.subject());
    }

    private String describe(String issuer, String subject) {
        String text = issuer + "#" + subject;
        return text.length() <= 160 ? text : text.substring(0, 159) + "…";
    }

    private String randomToken() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return base64Url(bytes);
    }

    private String base64Url(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private boolean constantTimeEquals(String left, String right) {
        if (left == null || right == null) {
            return false;
        }
        return MessageDigest.isEqual(left.getBytes(StandardCharsets.US_ASCII),
                right.getBytes(StandardCharsets.US_ASCII));
    }

    private String hash(String value) {
        return HexFormat.of().formatHex(sha256(value.getBytes(StandardCharsets.UTF_8)));
    }

    private byte[] sha256(byte[] value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    /** Provider or policy rejected the sign-in; safe to show to a browser. */
    public static class OidcFlowException extends RuntimeException {

        private final String reason;

        public OidcFlowException(String reason, String message) {
            super(message);
            this.reason = reason;
        }

        public String getReason() {
            return reason;
        }
    }
}

package com.opspilot.identity.api;

import com.opspilot.common.error.ApiException;
import com.opspilot.audit.api.AuditService;
import com.opspilot.identity.domain.AppUser;
import com.opspilot.identity.domain.MfaChallenge;
import com.opspilot.identity.domain.MfaRecoveryCode;
import com.opspilot.identity.domain.RefreshToken;
import com.opspilot.identity.mfa.TotpService;
import com.opspilot.identity.repo.AppUserRepository;
import com.opspilot.identity.repo.MfaChallengeRepository;
import com.opspilot.identity.repo.MfaRecoveryCodeRepository;
import com.opspilot.identity.repo.RefreshTokenRepository;
import com.opspilot.organization.api.OrganizationApi;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * Local credential authentication with rotating refresh tokens and an optional
 * TOTP second factor. Access tokens are short lived and signed by the
 * composition root via {@link TokenIssuer}.
 */
@Service
public class AuthService {

    private static final Logger log = LoggerFactory.getLogger(AuthService.class);
    private static final Duration REFRESH_TTL = Duration.ofDays(30);
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final char[] RECOVERY_ALPHABET =
            "ABCDEFGHJKLMNPQRSTUVWXYZ23456789".toCharArray();

    private final AppUserRepository users;
    private final RefreshTokenRepository refreshTokens;
    private final MfaChallengeRepository challenges;
    private final MfaRecoveryCodeRepository recoveryCodes;
    private final OrganizationApi organization;
    private final PasswordEncoder passwordEncoder;
    private final TokenIssuer tokenIssuer;
    private final AuditService audit;
    private final TotpService totp;
    private final Clock clock;
    private final int maxFailedAttempts;
    private final Duration lockDuration;
    private final Duration mfaChallengeTtl;
    private final int recoveryCodeCount;
    private final String mfaIssuer;

    public AuthService(AppUserRepository users, RefreshTokenRepository refreshTokens,
                       MfaChallengeRepository challenges, MfaRecoveryCodeRepository recoveryCodes,
                       OrganizationApi organization, PasswordEncoder passwordEncoder,
                       TokenIssuer tokenIssuer, AuditService audit, TotpService totp, Clock clock,
                       @Value("${opspilot.auth.max-failed-attempts:5}") int maxFailedAttempts,
                       @Value("${opspilot.auth.lock-duration:PT15M}") Duration lockDuration,
                       @Value("${opspilot.mfa.challenge-ttl:PT5M}") Duration mfaChallengeTtl,
                       @Value("${opspilot.mfa.recovery-code-count:10}") int recoveryCodeCount,
                       @Value("${opspilot.mfa.issuer:OpsPilot}") String mfaIssuer) {
        this.users = users;
        this.refreshTokens = refreshTokens;
        this.challenges = challenges;
        this.recoveryCodes = recoveryCodes;
        this.organization = organization;
        this.passwordEncoder = passwordEncoder;
        this.tokenIssuer = tokenIssuer;
        this.audit = audit;
        this.totp = totp;
        this.clock = clock;
        this.maxFailedAttempts = maxFailedAttempts;
        this.lockDuration = lockDuration;
        this.mfaChallengeTtl = mfaChallengeTtl;
        this.recoveryCodeCount = Math.max(1, Math.min(recoveryCodeCount, 20));
        this.mfaIssuer = mfaIssuer;
    }

    /**
     * Failed attempts commit even though the request fails, so lockout state
     * survives. Successful logins clear the failure counter. Accounts with MFA
     * enabled receive a short-lived challenge instead of tokens.
     */
    @Transactional(noRollbackFor = ApiException.class)
    public LoginResult login(String tenantSlug, String email, String password) {
        OrganizationApi.TenantView tenant = organization.requireTenantBySlug(tenantSlug);
        if (!tenant.passwordLoginEnabled()) {
            throw ApiException.unauthorized("Password sign-in is disabled for this tenant");
        }
        AppUser user = users.findByTenantIdAndEmailIgnoreCase(tenant.id(), email)
                .orElseThrow(() -> ApiException.unauthorized("Unknown tenant or invalid credentials"));
        Instant now = clock.instant();
        if (user.isLocked(now)) {
            throw ApiException.unauthorized("Unknown tenant or invalid credentials");
        }
        if (!"ACTIVE".equals(user.getStatus()) || !passwordEncoder.matches(password, user.getPasswordHash())) {
            user.recordFailedLogin(now, maxFailedAttempts, lockDuration);
            users.save(user);
            throw ApiException.unauthorized("Unknown tenant or invalid credentials");
        }
        if (user.isMfaEnabled()) {
            return LoginResult.mfaRequired(createChallenge(user, now, MfaChallenge.PURPOSE_VERIFY));
        }
        if (tenant.requireMfa()) {
            return LoginResult.mfaEnrollmentRequired(
                    createChallenge(user, now, MfaChallenge.PURPOSE_ENROLL));
        }
        user.recordSuccessfulLogin(now);
        users.save(user);
        return authenticated(user, now);
    }

    /**
     * Re-confirms the signed-in user before a sensitive action and returns a
     * short-lived step-up token. An account with MFA enabled proves possession
     * of the second factor; otherwise the account password is required. A
     * tenant policy that disables password sign-in does not block this check:
     * it confirms the person at the keyboard, it does not create a session.
     */
    @Transactional(noRollbackFor = ApiException.class)
    public StepUpGrant stepUp(UUID tenantId, UUID userId, String secret) {
        Instant now = clock.instant();
        AppUser user = users.findByTenantIdAndId(tenantId, userId)
                .filter(candidate -> "ACTIVE".equals(candidate.getStatus()))
                .orElseThrow(() -> ApiException.unauthorized("Account is not active"));
        if (user.isLocked(now)) {
            throw ApiException.unauthorized("Account is temporarily locked");
        }
        boolean valid;
        if (user.isMfaEnabled()) {
            valid = secret != null && !secret.isBlank()
                    && (totp.verify(user.getMfaSecret(), secret, now)
                            || consumeRecoveryCode(tenantId, userId, secret, now));
        } else {
            valid = secret != null && !secret.isBlank()
                    && passwordEncoder.matches(secret, user.getPasswordHash());
        }
        if (!valid) {
            user.recordFailedLogin(now, maxFailedAttempts, lockDuration);
            users.save(user);
            audit.record(tenantId, "auth.step_up.reject", "user", userId,
                    "Sensitive-action confirmation failed");
            throw ApiException.unauthorized(user.isMfaEnabled()
                    ? "Invalid authentication code" : "Invalid password");
        }
        user.recordSuccessfulLogin(now);
        users.save(user);
        audit.record(tenantId, "auth.step_up", "user", userId,
                "Sensitive-action confirmation succeeded");
        return new StepUpGrant(tokenIssuer.issueStepUp(userId, tenantId, now),
                tokenIssuer.stepUpTtlSeconds());
    }

    /**
     * Completes an MFA login. A TOTP code or a one-time recovery code is
     * accepted. Failed attempts are counted against the challenge and the
     * challenge is invalidated after {@link MfaChallenge#MAX_ATTEMPTS}.
     */
    @Transactional(noRollbackFor = ApiException.class)
    public LoginResult verifyMfa(String rawChallengeToken, String code) {
        Instant now = clock.instant();
        MfaChallenge challenge = challenges.findByTokenHash(hash(rawChallengeToken))
                .orElseThrow(() -> ApiException.unauthorized("Invalid verification challenge"));
        if (!MfaChallenge.PURPOSE_VERIFY.equals(challenge.getPurpose()) || !challenge.isUsable(now)) {
            throw ApiException.unauthorized("Verification challenge expired or invalid");
        }
        AppUser user = users.findById(challenge.getUserId())
                .filter(candidate -> candidate.getTenantId().equals(challenge.getTenantId()))
                .filter(candidate -> "ACTIVE".equals(candidate.getStatus()))
                .orElseGet(() -> {
                    challenge.consume(now);
                    challenges.save(challenge);
                    throw ApiException.unauthorized("User is not active");
                });
        if (!user.isMfaEnabled()) {
            challenge.consume(now);
            challenges.save(challenge);
            throw ApiException.unauthorized("MFA is not enabled for this account");
        }

        boolean valid = totp.verify(user.getMfaSecret(), code, now);
        if (!valid) {
            valid = consumeRecoveryCode(user.getTenantId(), user.getId(), code, now);
        }
        if (!valid) {
            challenge.recordFailedAttempt(now);
            challenges.save(challenge);
            throw ApiException.unauthorized("Invalid verification code");
        }

        challenge.consume(now);
        challenges.save(challenge);
        user.recordSuccessfulLogin(now);
        users.save(user);
        return authenticated(user, now);
    }

    /**
     * Refresh tokens rotate on every use. Presenting an already-revoked token
     * is treated as replay and revokes the whole token family for that user.
     */
    @Transactional(noRollbackFor = ApiException.class)
    public LoginResult refresh(String rawRefreshToken) {
        Instant now = clock.instant();
        RefreshToken existing = refreshTokens.findByTokenHash(hash(rawRefreshToken))
                .orElseThrow(() -> ApiException.unauthorized("Invalid refresh token"));
        if (existing.getRevokedAt() != null) {
            int revoked = refreshTokens.revokeAllForUser(existing.getUserId(), now);
            log.warn("Refresh token reuse detected for user {}; revoked {} active tokens",
                    existing.getUserId(), revoked);
            throw ApiException.unauthorized("Refresh token expired or revoked");
        }
        if (!existing.getExpiresAt().isAfter(now)) {
            throw ApiException.unauthorized("Refresh token expired or revoked");
        }
        AppUser user = users.findById(existing.getUserId())
                .filter(candidate -> "ACTIVE".equals(candidate.getStatus()))
                .orElseGet(() -> {
                    refreshTokens.revokeAllForUser(existing.getUserId(), now);
                    throw ApiException.unauthorized("User is not active");
                });
        if (organization.requireTenant(user.getTenantId()).requireMfa() && !user.isMfaEnabled()) {
            existing.revoke(now);
            return LoginResult.mfaEnrollmentRequired(
                    createChallenge(user, now, MfaChallenge.PURPOSE_ENROLL));
        }
        existing.revoke(now);
        String rotated = createRefreshToken(user, now);
        return LoginResult.authenticated(tokenIssuer.issue(toView(user), now),
                tokenIssuer.accessTokenTtlSeconds(), rotated, toView(user));
    }

    /**
     * Issues an OpsPilot session for a user who has already been authenticated
     * by an external identity provider. Local TOTP is not required: the
     * provider owns the second factor and the tenant's federation policy.
     */
    @Transactional(noRollbackFor = ApiException.class)
    public LoginResult federatedLogin(UUID tenantId, UUID userId) {
        Instant now = clock.instant();
        AppUser user = users.findByTenantIdAndId(tenantId, userId)
                .filter(candidate -> "ACTIVE".equals(candidate.getStatus()))
                .orElseThrow(() -> ApiException.unauthorized("Account is not active"));
        user.recordSuccessfulLogin(now);
        users.save(user);
        return authenticated(user, now);
    }

    @Transactional
    public void logout(String rawRefreshToken) {        if (rawRefreshToken == null || rawRefreshToken.isBlank()) {
            return;
        }
        refreshTokens.findByTokenHash(hash(rawRefreshToken)).ifPresent(token -> {
            if (token.getRevokedAt() == null) {
                token.revoke(clock.instant());
            }
        });
    }

    /** Starts enrollment by storing a pending secret; MFA is not active yet. */
    @Transactional
    public MfaEnrollment enrollMfa(UUID tenantId, UUID userId) {
        AppUser user = requireUser(tenantId, userId);
        if (user.isMfaEnabled()) {
            throw ApiException.badRequest("Two-factor authentication is already enabled");
        }
        String secret = totp.generateSecret();
        user.beginMfaEnrollment(secret, clock.instant());
        users.save(user);
        return new MfaEnrollment(secret, totp.otpauthUri(mfaIssuer, user.getEmail(), secret));
    }

    /** Activates MFA after the first valid code and returns recovery codes once. */
    @Transactional
    public List<String> activateMfa(UUID tenantId, UUID userId, String code) {
        AppUser user = requireUser(tenantId, userId);
        if (user.isMfaEnabled()) {
            throw ApiException.badRequest("Two-factor authentication is already enabled");
        }
        if (user.getMfaSecret() == null) {
            throw ApiException.badRequest("Start two-factor enrollment first");
        }
        Instant now = clock.instant();
        if (!totp.verify(user.getMfaSecret(), code, now)) {
            throw ApiException.badRequest("Invalid verification code");
        }
        user.enableMfa(now);
        users.save(user);
        recoveryCodes.deleteForUser(tenantId, userId);
        return issueRecoveryCodes(user, now);
    }

    /** Disables MFA. Requires both the account password and a valid second factor. */
    @Transactional
    public void disableMfa(UUID tenantId, UUID userId, String password, String code) {
        AppUser user = requireUser(tenantId, userId);
        if (!user.isMfaEnabled()) {
            throw ApiException.badRequest("Two-factor authentication is not enabled");
        }
        if (organization.requireTenant(tenantId).requireMfa()) {
            throw ApiException.badRequest(
                    "Your tenant requires two-factor authentication; disable the tenant policy first");
        }
        Instant now = clock.instant();
        if (!passwordEncoder.matches(password, user.getPasswordHash())) {
            throw ApiException.unauthorized("Invalid credentials");
        }
        boolean valid = totp.verify(user.getMfaSecret(), code, now)
                || consumeRecoveryCode(tenantId, userId, code, now);
        if (!valid) {
            throw ApiException.badRequest("Invalid verification code");
        }
        user.disableMfa(now);
        users.save(user);
        recoveryCodes.deleteForUser(tenantId, userId);
        refreshTokens.revokeAllForUser(userId, now);
    }

    /** Starts enrollment for a user who was issued an enrollment challenge. */
    @Transactional
    public MfaEnrollment beginRequiredEnrollment(String rawChallengeToken) {
        Instant now = clock.instant();
        MfaChallenge challenge = requireChallenge(rawChallengeToken, MfaChallenge.PURPOSE_ENROLL, now);
        AppUser user = requireActiveUser(challenge);
        if (user.isMfaEnabled()) {
            challenge.consume(now);
            challenges.save(challenge);
            throw ApiException.badRequest("Two-factor authentication is already enabled");
        }
        String secret = totp.generateSecret();
        user.beginMfaEnrollment(secret, now);
        users.save(user);
        return new MfaEnrollment(secret, totp.otpauthUri(mfaIssuer, user.getEmail(), secret));
    }

    /**
     * Completes forced enrollment and returns a logged-in session together with
     * the one-time recovery codes. Invalid codes count against the challenge.
     */
    @Transactional(noRollbackFor = ApiException.class)
    public EnrollmentCompleted completeRequiredEnrollment(String rawChallengeToken, String code) {
        Instant now = clock.instant();
        MfaChallenge challenge = requireChallenge(rawChallengeToken, MfaChallenge.PURPOSE_ENROLL, now);
        AppUser user = requireActiveUser(challenge);
        if (user.isMfaEnabled()) {
            challenge.consume(now);
            challenges.save(challenge);
            throw ApiException.badRequest("Two-factor authentication is already enabled");
        }
        if (user.getMfaSecret() == null) {
            throw ApiException.badRequest("Start two-factor enrollment first");
        }
        if (!totp.verify(user.getMfaSecret(), code, now)) {
            challenge.recordFailedAttempt(now);
            challenges.save(challenge);
            throw ApiException.badRequest("Invalid verification code");
        }
        user.enableMfa(now);
        users.save(user);
        recoveryCodes.deleteForUser(user.getTenantId(), user.getId());
        List<String> plaintext = issueRecoveryCodes(user, now);
        challenge.consume(now);
        challenges.save(challenge);
        user.recordSuccessfulLogin(now);
        users.save(user);
        return new EnrollmentCompleted(authenticated(user, now), plaintext);
    }

    /**
     * Administrative recovery path for a lost authenticator. Clears the secret,
     * recovery codes, and any pending challenge, and revokes refresh tokens so
     * existing sessions cannot outlive the reset. The caller must be a tenant
     * administrator; authorization is enforced by the web layer.
     */
    @Transactional
    public void resetMfa(UUID tenantId, UUID userId) {
        AppUser user = requireUser(tenantId, userId);
        if (!user.isMfaEnabled() && !user.isMfaPending()) {
            throw ApiException.badRequest("Two-factor authentication is not enabled");
        }
        Instant now = clock.instant();
        user.disableMfa(now);
        users.save(user);
        recoveryCodes.deleteForUser(tenantId, userId);
        challenges.deleteForUser(tenantId, userId);
        refreshTokens.revokeAllForUser(userId, now);
    }

    @Transactional(readOnly = true)
    public MfaStatus mfaStatus(UUID tenantId, UUID userId) {
        AppUser user = requireUser(tenantId, userId);
        return new MfaStatus(user.isMfaEnabled(), user.isMfaPending(), user.getMfaEnrolledAt());
    }

    private String createChallenge(AppUser user, Instant now, String purpose) {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String raw = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        challenges.save(new MfaChallenge(user.getTenantId(), user.getId(), hash(raw), purpose,
                now.plus(mfaChallengeTtl), now));
        return raw;
    }

    private MfaChallenge requireChallenge(String rawToken, String purpose, Instant now) {
        MfaChallenge challenge = challenges.findByTokenHash(hash(rawToken))
                .orElseThrow(() -> ApiException.unauthorized("Invalid enrollment challenge"));
        if (!purpose.equals(challenge.getPurpose()) || !challenge.isUsable(now)) {
            throw ApiException.unauthorized("Enrollment challenge expired or invalid");
        }
        return challenge;
    }

    private AppUser requireActiveUser(MfaChallenge challenge) {
        return users.findById(challenge.getUserId())
                .filter(candidate -> candidate.getTenantId().equals(challenge.getTenantId()))
                .filter(candidate -> "ACTIVE".equals(candidate.getStatus()))
                .orElseGet(() -> {
                    challenge.consume(clock.instant());
                    challenges.save(challenge);
                    throw ApiException.unauthorized("User is not active");
                });
    }

    private LoginResult authenticated(AppUser user, Instant now) {
        String refresh = createRefreshToken(user, now);
        IdentityApi.UserView view = toView(user);
        return LoginResult.authenticated(tokenIssuer.issue(view, now),
                tokenIssuer.accessTokenTtlSeconds(), refresh, view);
    }

    private String createRefreshToken(AppUser user, Instant now) {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String raw = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        refreshTokens.save(new RefreshToken(user.getTenantId(), user.getId(), hash(raw),
                now.plus(REFRESH_TTL), now));
        return raw;
    }

    private List<String> issueRecoveryCodes(AppUser user, Instant now) {
        List<String> plaintext = new ArrayList<>(recoveryCodeCount);
        for (int index = 0; index < recoveryCodeCount; index++) {
            String code = newRecoveryCode();
            plaintext.add(code);
            recoveryCodes.save(new MfaRecoveryCode(user.getTenantId(), user.getId(),
                    hash(normalizeRecoveryCode(code)), now));
        }
        return plaintext;
    }

    private boolean consumeRecoveryCode(UUID tenantId, UUID userId, String code, Instant now) {
        if (code == null || code.isBlank()) {
            return false;
        }
        String candidateHash = hash(normalizeRecoveryCode(code));
        for (MfaRecoveryCode stored : recoveryCodes.findByTenantIdAndUserIdAndUsedAtIsNull(tenantId, userId)) {
            if (MessageDigest.isEqual(stored.getCodeHash().getBytes(StandardCharsets.US_ASCII),
                    candidateHash.getBytes(StandardCharsets.US_ASCII))) {
                stored.use(now);
                recoveryCodes.save(stored);
                return true;
            }
        }
        return false;
    }

    private String newRecoveryCode() {
        StringBuilder builder = new StringBuilder(10);
        for (int index = 0; index < 10; index++) {
            builder.append(RECOVERY_ALPHABET[RANDOM.nextInt(RECOVERY_ALPHABET.length)]);
        }
        return builder.substring(0, 5) + "-" + builder.substring(5);
    }

    private String normalizeRecoveryCode(String code) {
        return code.replace("-", "").replace(" ", "").toUpperCase(Locale.ROOT);
    }

    private AppUser requireUser(UUID tenantId, UUID userId) {
        return users.findByTenantIdAndId(tenantId, userId)
                .orElseThrow(() -> ApiException.notFound("User not found"));
    }

    private String hash(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private IdentityApi.UserView toView(AppUser user) {
        Set<String> roles = new LinkedHashSet<>();
        user.getRoles().forEach(role -> roles.add(role.getCode()));
        return new IdentityApi.UserView(user.getId(), user.getTenantId(), user.getEmail(),
                user.getDisplayName(), user.getStatus(), roles, user.isMfaEnabled());
    }

    public record LoginResult(String accessToken, long expiresInSeconds, String refreshToken,
                              IdentityApi.UserView user, boolean mfaRequired,
                              boolean mfaEnrollmentRequired, String mfaToken) {
        static LoginResult authenticated(String accessToken, long expiresInSeconds, String refreshToken,
                                         IdentityApi.UserView user) {
            return new LoginResult(accessToken, expiresInSeconds, refreshToken, user, false, false, null);
        }

        static LoginResult mfaRequired(String mfaToken) {
            return new LoginResult(null, 0, null, null, true, false, mfaToken);
        }

        static LoginResult mfaEnrollmentRequired(String mfaToken) {
            return new LoginResult(null, 0, null, null, false, true, mfaToken);
        }
    }

    public record StepUpGrant(String stepUpToken, long expiresInSeconds) {
    }

    public record EnrollmentCompleted(LoginResult login, List<String> recoveryCodes) {
    }

    public record MfaEnrollment(String secret, String otpauthUri) {
    }

    public record MfaStatus(boolean enabled, boolean pending, Instant enrolledAt) {
    }

    public static UUID newId() {
        return UUID.randomUUID();
    }
}

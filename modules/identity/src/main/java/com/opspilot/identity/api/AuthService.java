package com.opspilot.identity.api;

import com.opspilot.common.error.ApiException;
import com.opspilot.identity.domain.AppUser;
import com.opspilot.identity.domain.RefreshToken;
import com.opspilot.identity.repo.AppUserRepository;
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
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;

/**
 * Local credential authentication with rotating refresh tokens. Access tokens
 * are short lived and signed by the composition root via {@link TokenIssuer}.
 */
@Service
public class AuthService {

    private static final Logger log = LoggerFactory.getLogger(AuthService.class);
    private static final Duration REFRESH_TTL = Duration.ofDays(30);
    private static final SecureRandom RANDOM = new SecureRandom();

    private final AppUserRepository users;
    private final RefreshTokenRepository refreshTokens;
    private final OrganizationApi organization;
    private final PasswordEncoder passwordEncoder;
    private final TokenIssuer tokenIssuer;
    private final Clock clock;
    private final int maxFailedAttempts;
    private final Duration lockDuration;

    public AuthService(AppUserRepository users, RefreshTokenRepository refreshTokens,
                       OrganizationApi organization, PasswordEncoder passwordEncoder,
                       TokenIssuer tokenIssuer, Clock clock,
                       @Value("${opspilot.auth.max-failed-attempts:5}") int maxFailedAttempts,
                       @Value("${opspilot.auth.lock-duration:PT15M}") Duration lockDuration) {
        this.users = users;
        this.refreshTokens = refreshTokens;
        this.organization = organization;
        this.passwordEncoder = passwordEncoder;
        this.tokenIssuer = tokenIssuer;
        this.clock = clock;
        this.maxFailedAttempts = maxFailedAttempts;
        this.lockDuration = lockDuration;
    }

    /**
     * Failed attempts commit even though the request fails, so lockout state
     * survives. Successful logins clear the failure counter.
     */
    @Transactional(noRollbackFor = ApiException.class)
    public LoginResult login(String tenantSlug, String email, String password) {
        OrganizationApi.TenantView tenant = organization.requireTenantBySlug(tenantSlug);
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
        user.recordSuccessfulLogin(now);
        users.save(user);
        String refresh = createRefreshToken(user, now);
        return new LoginResult(tokenIssuer.issue(toView(user), now), tokenIssuer.accessTokenTtlSeconds(),
                refresh, toView(user));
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
        existing.revoke(now);
        String rotated = createRefreshToken(user, now);
        return new LoginResult(tokenIssuer.issue(toView(user), now), tokenIssuer.accessTokenTtlSeconds(),
                rotated, toView(user));
    }

    @Transactional
    public void logout(String rawRefreshToken) {
        if (rawRefreshToken == null || rawRefreshToken.isBlank()) {
            return;
        }
        refreshTokens.findByTokenHash(hash(rawRefreshToken)).ifPresent(token -> {
            if (token.getRevokedAt() == null) {
                token.revoke(clock.instant());
            }
        });
    }

    private String createRefreshToken(AppUser user, Instant now) {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String raw = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        refreshTokens.save(new RefreshToken(user.getTenantId(), user.getId(), hash(raw),
                now.plus(REFRESH_TTL), now));
        return raw;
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
                user.getDisplayName(), user.getStatus(), roles);
    }

    public record LoginResult(String accessToken, long expiresInSeconds, String refreshToken,
                              IdentityApi.UserView user) {
    }

    public static UUID newId() {
        return UUID.randomUUID();
    }
}

package com.opspilot.app.security;

import com.opspilot.identity.api.IdentityApi;
import com.opspilot.identity.api.Permissions;
import com.opspilot.identity.api.TokenIssuer;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

@Service
public class JwtService implements TokenIssuer {

    private final SecretKey key;
    private final Duration accessTtl;
    private final Duration stepUpTtl;
    private final String issuer;

    public JwtService(@Value("${opspilot.jwt.secret}") String secret,
                      @Value("${opspilot.jwt.access-ttl:PT15M}") Duration accessTtl,
                      @Value("${opspilot.auth.step-up-ttl:PT5M}") Duration stepUpTtl,
                      @Value("${opspilot.jwt.issuer:opspilot}") String issuer) {
        if (secret == null || secret.getBytes(StandardCharsets.UTF_8).length < 32) {
            throw new IllegalStateException("opspilot.jwt.secret must be at least 32 bytes");
        }
        this.key = Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
        this.accessTtl = accessTtl;
        this.stepUpTtl = stepUpTtl;
        this.issuer = issuer;
    }

    @Override
    public String issue(IdentityApi.UserView user, Instant now) {
        return Jwts.builder()
                .issuer(issuer)
                .subject(user.id().toString())
                .claim("tenantId", user.tenantId().toString())
                .claim("email", user.email())
                .claim("name", user.displayName())
                .claim("roles", List.copyOf(user.roles()))
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plus(accessTtl)))
                .signWith(key)
                .compact();
    }

    @Override
    public long accessTokenTtlSeconds() {
        return accessTtl.toSeconds();
    }

    @Override
    public String issueStepUp(UUID userId, UUID tenantId, Instant now) {
        return Jwts.builder()
                .issuer(issuer)
                .subject(userId.toString())
                .claim("tenantId", tenantId.toString())
                .claim("purpose", "step_up")
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plus(stepUpTtl)))
                .signWith(key)
                .compact();
    }

    @Override
    public long stepUpTtlSeconds() {
        return stepUpTtl.toSeconds();
    }

    public TokenPrincipal parse(String token) {
        Claims claims = Jwts.parser().verifyWith(key).requireIssuer(issuer).build()
                .parseSignedClaims(token).getPayload();
        if (claims.get("purpose") != null) {
            throw new IllegalArgumentException("not an access token");
        }
        Set<String> roles = new LinkedHashSet<>();
        Object rawRoles = claims.get("roles");
        if (rawRoles instanceof List<?> list) {
            list.forEach(role -> roles.add(String.valueOf(role)));
        }
        return new TokenPrincipal(UUID.fromString(claims.getSubject()),
                UUID.fromString(claims.get("tenantId", String.class)),
                claims.get("email", String.class),
                claims.get("name", String.class),
                roles, Permissions.forRoles(roles));
    }

    public StepUpPrincipal parseStepUp(String token) {
        Claims claims = Jwts.parser().verifyWith(key).requireIssuer(issuer).build()
                .parseSignedClaims(token).getPayload();
        if (!"step_up".equals(claims.get("purpose"))) {
            throw new IllegalArgumentException("not a step-up token");
        }
        return new StepUpPrincipal(UUID.fromString(claims.getSubject()),
                UUID.fromString(claims.get("tenantId", String.class)));
    }

    public record StepUpPrincipal(UUID userId, UUID tenantId) {
    }

    public record TokenPrincipal(UUID userId, UUID tenantId, String email, String displayName,
                                 Set<String> roles, Set<String> permissions) {
    }
}

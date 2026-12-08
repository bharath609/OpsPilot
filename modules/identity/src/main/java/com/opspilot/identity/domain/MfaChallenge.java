package com.opspilot.identity.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

/**
 * A short-lived, single-use challenge issued after a correct password when the
 * account has MFA enabled. Only the SHA-256 hash of the raw token is stored.
 */
@Entity
@Table(name = "mfa_challenge")
public class MfaChallenge {

    public static final int MAX_ATTEMPTS = 5;
    public static final String PURPOSE_VERIFY = "VERIFY";
    public static final String PURPOSE_ENROLL = "ENROLL";

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "tenant_id", nullable = false)
    private UUID tenantId;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(name = "token_hash", nullable = false, unique = true, length = 64)
    private String tokenHash;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "consumed_at")
    private Instant consumedAt;

    @Column(nullable = false)
    private int attempts;

    @Column(nullable = false, length = 20)
    private String purpose = PURPOSE_VERIFY;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected MfaChallenge() {
    }

    public MfaChallenge(UUID tenantId, UUID userId, String tokenHash, String purpose,
                        Instant expiresAt, Instant createdAt) {
        this.tenantId = tenantId;
        this.userId = userId;
        this.tokenHash = tokenHash;
        this.purpose = purpose;
        this.expiresAt = expiresAt;
        this.createdAt = createdAt;
    }

    public UUID getId() {
        return id;
    }

    public UUID getTenantId() {
        return tenantId;
    }

    public UUID getUserId() {
        return userId;
    }

    public String getTokenHash() {
        return tokenHash;
    }

    public String getPurpose() {
        return purpose;
    }

    public Instant getExpiresAt() {
        return expiresAt;
    }

    public Instant getConsumedAt() {
        return consumedAt;
    }

    public int getAttempts() {
        return attempts;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public boolean isUsable(Instant now) {
        return consumedAt == null && expiresAt.isAfter(now) && attempts < MAX_ATTEMPTS;
    }

    public void recordFailedAttempt(Instant now) {
        attempts++;
        if (attempts >= MAX_ATTEMPTS) {
            consumedAt = now;
        }
    }

    public void consume(Instant now) {
        this.consumedAt = now;
    }
}

package com.opspilot.identity.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

import java.time.Instant;
import java.util.UUID;

/**
 * Short-lived state for one authorization-code flow. The row is consumed
 * exactly once; only hashes of the state, nonce, and browser binding token are
 * stored. The PKCE verifier must be presented to the token endpoint, so it is
 * kept in plaintext for the lifetime of the row only.
 */
@Entity
@Table(name = "oidc_login_state", uniqueConstraints = {
        @UniqueConstraint(name = "uk_oidc_login_state", columnNames = "state_hash")
})
public class OidcLoginState {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "tenant_id", nullable = false)
    private UUID tenantId;

    @Column(name = "tenant_slug", nullable = false, length = 80)
    private String tenantSlug;

    /** Set for account-linking requests started from an authenticated session. */
    @Column(name = "link_user_id")
    private UUID linkUserId;

    @Column(name = "state_hash", nullable = false, length = 64)
    private String stateHash;

    @Column(name = "nonce_hash", nullable = false, length = 64)
    private String nonceHash;

    @Column(name = "browser_hash", nullable = false, length = 64)
    private String browserHash;

    @Column(name = "code_verifier", nullable = false, length = 128)
    private String codeVerifier;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "consumed_at")
    private Instant consumedAt;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected OidcLoginState() {
    }

    public OidcLoginState(UUID tenantId, String tenantSlug, UUID linkUserId, String stateHash,
                          String nonceHash, String browserHash, String codeVerifier,
                          Instant expiresAt, Instant now) {
        this.tenantId = tenantId;
        this.tenantSlug = tenantSlug;
        this.linkUserId = linkUserId;
        this.stateHash = stateHash;
        this.nonceHash = nonceHash;
        this.browserHash = browserHash;
        this.codeVerifier = codeVerifier;
        this.expiresAt = expiresAt;
        this.createdAt = now;
    }

    public UUID getTenantId() {
        return tenantId;
    }

    public String getTenantSlug() {
        return tenantSlug;
    }

    public UUID getLinkUserId() {
        return linkUserId;
    }

    public String getNonceHash() {
        return nonceHash;
    }

    public String getBrowserHash() {
        return browserHash;
    }

    public String getCodeVerifier() {
        return codeVerifier;
    }

    public Instant getExpiresAt() {
        return expiresAt;
    }

    public Instant getConsumedAt() {
        return consumedAt;
    }

    public boolean isUsable(Instant now) {
        return consumedAt == null && expiresAt.isAfter(now);
    }
}

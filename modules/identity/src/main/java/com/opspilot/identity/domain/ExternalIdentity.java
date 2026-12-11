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
 * A federated identity asserted by an OpenID Connect provider. The pair
 * (issuer, subject) is the identifier; the email is descriptive metadata and
 * is never used to link or merge accounts.
 */
@Entity
@Table(name = "external_identity", uniqueConstraints = {
        @UniqueConstraint(name = "uk_external_identity_subject",
                columnNames = {"issuer", "subject"}),
        @UniqueConstraint(name = "uk_external_identity_user",
                columnNames = {"tenant_id", "user_id", "issuer"})
})
public class ExternalIdentity {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "tenant_id", nullable = false)
    private UUID tenantId;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(nullable = false, length = 255)
    private String issuer;

    @Column(nullable = false, length = 255)
    private String subject;

    @Column(length = 240)
    private String email;

    @Column(name = "linked_at", nullable = false)
    private Instant linkedAt;

    @Column(name = "last_login_at")
    private Instant lastLoginAt;

    protected ExternalIdentity() {
    }

    public ExternalIdentity(UUID tenantId, UUID userId, String issuer, String subject,
                            String email, Instant now) {
        this.tenantId = tenantId;
        this.userId = userId;
        this.issuer = issuer;
        this.subject = subject;
        this.email = email;
        this.linkedAt = now;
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

    public String getIssuer() {
        return issuer;
    }

    public String getSubject() {
        return subject;
    }

    public String getEmail() {
        return email;
    }

    public Instant getLinkedAt() {
        return linkedAt;
    }

    public Instant getLastLoginAt() {
        return lastLoginAt;
    }

    public void recordLogin(String email, Instant now) {
        this.email = email;
        this.lastLoginAt = now;
    }
}

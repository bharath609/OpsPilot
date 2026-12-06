package com.opspilot.identity.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import jakarta.persistence.Version;

import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

@Entity
@Table(name = "app_user", uniqueConstraints = {
        @UniqueConstraint(name = "uk_user_tenant_email", columnNames = {"tenant_id", "email"})
})
public class AppUser {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "tenant_id", nullable = false)
    private UUID tenantId;

    @Column(name = "external_subject", length = 200)
    private String externalSubject;

    @Column(nullable = false, length = 240)
    private String email;

    @Column(name = "display_name", nullable = false, length = 160)
    private String displayName;

    @Column(name = "password_hash", nullable = false, length = 240)
    private String passwordHash;

    @Column(nullable = false, length = 40)
    private String status;

    @Column(name = "failed_login_attempts", nullable = false)
    private int failedLoginAttempts;

    @Column(name = "locked_until")
    private Instant lockedUntil;

    @Column(name = "mfa_secret", length = 120)
    private String mfaSecret;

    @Column(name = "mfa_enabled", nullable = false)
    private boolean mfaEnabled;

    @Column(name = "mfa_enrolled_at")
    private Instant mfaEnrolledAt;

    @ManyToMany(fetch = FetchType.EAGER)
    @JoinTable(name = "user_role",
            joinColumns = @JoinColumn(name = "user_id"),
            inverseJoinColumns = @JoinColumn(name = "role_id"))
    private Set<Role> roles = new HashSet<>();

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    @Column(nullable = false)
    private long version;

    protected AppUser() {
    }

    public AppUser(UUID tenantId, String email, String displayName, String passwordHash, Set<Role> roles) {
        this.tenantId = tenantId;
        this.email = email.toLowerCase();
        this.displayName = displayName;
        this.passwordHash = passwordHash;
        this.roles = new HashSet<>(roles);
        this.status = "ACTIVE";
        this.createdAt = Instant.now();
        this.updatedAt = this.createdAt;
    }

    public UUID getId() {
        return id;
    }

    public UUID getTenantId() {
        return tenantId;
    }

    public String getEmail() {
        return email;
    }

    public String getDisplayName() {
        return displayName;
    }

    public String getPasswordHash() {
        return passwordHash;
    }

    public String getStatus() {
        return status;
    }

    public Set<Role> getRoles() {
        return roles;
    }

    public int getFailedLoginAttempts() {
        return failedLoginAttempts;
    }

    public Instant getLockedUntil() {
        return lockedUntil;
    }

    public String getMfaSecret() {
        return mfaSecret;
    }

    public boolean isMfaEnabled() {
        return mfaEnabled;
    }

    public boolean isMfaPending() {
        return mfaSecret != null && !mfaEnabled;
    }

    public Instant getMfaEnrolledAt() {
        return mfaEnrolledAt;
    }

    /** Stores a new, not-yet-verified TOTP secret. */
    public void beginMfaEnrollment(String secret, Instant now) {
        this.mfaSecret = secret;
        this.mfaEnabled = false;
        this.mfaEnrolledAt = null;
        this.updatedAt = now;
    }

    /** Activates the pending secret after the first valid authenticator code. */
    public void enableMfa(Instant now) {
        if (mfaSecret == null || mfaSecret.isBlank()) {
            throw new IllegalStateException("No MFA secret has been enrolled");
        }
        this.mfaEnabled = true;
        this.mfaEnrolledAt = now;
        this.updatedAt = now;
    }

    public void disableMfa(Instant now) {
        this.mfaSecret = null;
        this.mfaEnabled = false;
        this.mfaEnrolledAt = null;
        this.updatedAt = now;
    }

    public boolean isLocked(Instant now) {
        return lockedUntil != null && lockedUntil.isAfter(now);
    }

    /**
     * Records a failed credential attempt. The lock expires automatically; a
     * failure after expiry starts a fresh counting window.
     */
    public void recordFailedLogin(Instant now, int maxAttempts, Duration lockDuration) {
        if (lockedUntil != null && !lockedUntil.isAfter(now)) {
            failedLoginAttempts = 0;
            lockedUntil = null;
        }
        failedLoginAttempts++;
        if (failedLoginAttempts >= maxAttempts) {
            lockedUntil = now.plus(lockDuration);
        }
        updatedAt = now;
    }

    public void recordSuccessfulLogin(Instant now) {
        failedLoginAttempts = 0;
        lockedUntil = null;
        updatedAt = now;
    }

    public void addRole(Role role) {
        roles.add(role);
    }

    public void updatePassword(String passwordHash) {
        this.passwordHash = passwordHash;
        this.updatedAt = Instant.now();
    }
}

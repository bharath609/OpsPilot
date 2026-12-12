package com.opspilot.organization.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "tenant")
public class Tenant {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(nullable = false, unique = true, length = 80)
    private String slug;

    @Column(nullable = false, length = 200)
    private String name;

    @Column(nullable = false, length = 40)
    private String status;

    @Column(nullable = false, length = 40)
    private String plan;

    @Column(name = "require_mfa", nullable = false)
    private boolean requireMfa;

    @Column(name = "sso_mode", nullable = false, length = 20)
    private String ssoMode;

    @Column(name = "sso_default_role", nullable = false, length = 60)
    private String ssoDefaultRole;

    @Column(name = "password_login_enabled", nullable = false)
    private boolean passwordLoginEnabled;

    @Column(name = "sso_email_domain", length = 255)
    private String ssoEmailDomain;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Tenant() {
    }

    public Tenant(String slug, String name, String plan) {
        this.slug = slug;
        this.name = name;
        this.plan = plan;
        this.status = "ACTIVE";
        this.ssoMode = "DISABLED";
        this.ssoDefaultRole = "EMPLOYEE";
        this.passwordLoginEnabled = true;
        this.createdAt = Instant.now();
        this.updatedAt = this.createdAt;
    }

    public UUID getId() {
        return id;
    }

    public String getSlug() {
        return slug;
    }

    public String getName() {
        return name;
    }

    public String getStatus() {
        return status;
    }

    public String getPlan() {
        return plan;
    }

    public boolean isRequireMfa() {
        return requireMfa;
    }

    public String getSsoMode() {
        return ssoMode;
    }

    public String getSsoDefaultRole() {
        return ssoDefaultRole;
    }

    public boolean isPasswordLoginEnabled() {
        return passwordLoginEnabled;
    }

    public String getSsoEmailDomain() {
        return ssoEmailDomain;
    }

    public void setRequireMfa(boolean requireMfa, Instant now) {
        this.requireMfa = requireMfa;
        this.updatedAt = now;
    }

    public void setSsoPolicy(String ssoMode, String ssoDefaultRole, boolean passwordLoginEnabled,
                             Instant now) {
        this.ssoMode = ssoMode;
        this.ssoDefaultRole = ssoDefaultRole;
        this.passwordLoginEnabled = passwordLoginEnabled;
        this.updatedAt = now;
    }

    public void setSsoEmailDomain(String ssoEmailDomain, Instant now) {
        this.ssoEmailDomain = ssoEmailDomain;
        this.updatedAt = now;
    }
}

package com.opspilot.sla.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "sla_policy")
public class SlaPolicy {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "tenant_id", nullable = false)
    private UUID tenantId;

    @Column(nullable = false, length = 160)
    private String name;

    @Column(nullable = false, length = 40)
    private String kind;

    @Column(nullable = false, length = 8)
    private String priority;

    @Column(name = "response_minutes", nullable = false)
    private long responseMinutes;

    @Column(name = "resolution_minutes", nullable = false)
    private long resolutionMinutes;

    @Column(name = "calendar_id", nullable = false)
    private UUID calendarId;

    @Column(nullable = false)
    private boolean active;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected SlaPolicy() {
    }

    public SlaPolicy(UUID tenantId, String name, String kind, String priority, long responseMinutes,
                     long resolutionMinutes, UUID calendarId) {
        this.tenantId = tenantId;
        this.name = name;
        this.kind = kind;
        this.priority = priority;
        this.responseMinutes = responseMinutes;
        this.resolutionMinutes = resolutionMinutes;
        this.calendarId = calendarId;
        this.active = true;
        this.createdAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public UUID getTenantId() {
        return tenantId;
    }

    public String getName() {
        return name;
    }

    public String getKind() {
        return kind;
    }

    public String getPriority() {
        return priority;
    }

    public long getResponseMinutes() {
        return responseMinutes;
    }

    public long getResolutionMinutes() {
        return resolutionMinutes;
    }

    public UUID getCalendarId() {
        return calendarId;
    }

    public boolean isActive() {
        return active;
    }

    public void update(String name, long responseMinutes, long resolutionMinutes, boolean active) {
        this.name = name;
        this.responseMinutes = responseMinutes;
        this.resolutionMinutes = resolutionMinutes;
        this.active = active;
    }
}

package com.opspilot.sla.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import jakarta.persistence.Version;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "sla_clock", uniqueConstraints = {
        @UniqueConstraint(name = "uk_sla_clock_ticket", columnNames = "ticket_id")
})
public class SlaClock {

    public static final String RUNNING = "RUNNING";
    public static final String PAUSED = "PAUSED";
    public static final String MET = "MET";
    public static final String BREACHED = "BREACHED";
    public static final String CANCELLED = "CANCELLED";

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "tenant_id", nullable = false)
    private UUID tenantId;

    @Column(name = "ticket_id", nullable = false)
    private UUID ticketId;

    @Column(name = "policy_id", nullable = false)
    private UUID policyId;

    @Column(name = "response_due_at", nullable = false)
    private Instant responseDueAt;

    @Column(name = "resolution_due_at", nullable = false)
    private Instant resolutionDueAt;

    @Column(name = "first_response_at")
    private Instant firstResponseAt;

    @Column(name = "response_breached_at")
    private Instant responseBreachedAt;

    @Column(name = "resolution_breached_at")
    private Instant resolutionBreachedAt;

    @Column(name = "response_warning_at")
    private Instant responseWarningAt;

    @Column(name = "resolution_warning_at")
    private Instant resolutionWarningAt;

    @Column(nullable = false, length = 20)
    private String status;

    @Column(name = "paused_at")
    private Instant pausedAt;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    @Column(nullable = false)
    private long version;

    protected SlaClock() {
    }

    public SlaClock(UUID tenantId, UUID ticketId, UUID policyId, Instant responseDueAt,
                    Instant resolutionDueAt, Instant createdAt) {
        this.tenantId = tenantId;
        this.ticketId = ticketId;
        this.policyId = policyId;
        this.responseDueAt = responseDueAt;
        this.resolutionDueAt = resolutionDueAt;
        this.createdAt = createdAt;
        this.updatedAt = createdAt;
        this.status = RUNNING;
    }

    public UUID getId() {
        return id;
    }

    public UUID getTenantId() {
        return tenantId;
    }

    public UUID getTicketId() {
        return ticketId;
    }

    public UUID getPolicyId() {
        return policyId;
    }

    public Instant getResponseDueAt() {
        return responseDueAt;
    }

    public Instant getResolutionDueAt() {
        return resolutionDueAt;
    }

    public Instant getFirstResponseAt() {
        return firstResponseAt;
    }

    public Instant getResponseBreachedAt() {
        return responseBreachedAt;
    }

    public Instant getResolutionBreachedAt() {
        return resolutionBreachedAt;
    }

    public Instant getResponseWarningAt() {
        return responseWarningAt;
    }

    public Instant getResolutionWarningAt() {
        return resolutionWarningAt;
    }

    public String getStatus() {
        return status;
    }

    public Instant getPausedAt() {
        return pausedAt;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void markFirstResponse(Instant at, Instant dueAt) {
        if (firstResponseAt == null) {
            firstResponseAt = at;
            if (at.isAfter(dueAt) && responseBreachedAt == null) {
                responseBreachedAt = at;
            }
            updatedAt = at;
        }
    }

    public void breachResponse(Instant at) {
        if (responseBreachedAt == null) {
            responseBreachedAt = at;
            updatedAt = at;
        }
    }

    public void breachResolution(Instant at) {
        if (resolutionBreachedAt == null) {
            resolutionBreachedAt = at;
            updatedAt = at;
        }
    }

    public void warnResponse(Instant at) {
        this.responseWarningAt = at;
        updatedAt = at;
    }

    public void warnResolution(Instant at) {
        this.resolutionWarningAt = at;
        updatedAt = at;
    }

    public void pause(Instant at) {
        if (RUNNING.equals(status)) {
            this.pausedAt = at;
            this.status = PAUSED;
            this.updatedAt = at;
        }
    }

    public void resume(Instant at, long pausedWorkingMinutes, Instant newResponseDue, Instant newResolutionDue) {
        if (PAUSED.equals(status)) {
            this.pausedAt = null;
            this.responseDueAt = newResponseDue;
            this.resolutionDueAt = newResolutionDue;
            this.status = RUNNING;
            this.updatedAt = at;
        }
    }

    public void resolve(Instant at) {
        if (firstResponseAt == null) {
            firstResponseAt = at;
        }
        if (responseBreachedAt == null && at.isAfter(responseDueAt)) {
            responseBreachedAt = at;
        }
        if (resolutionBreachedAt == null && at.isAfter(resolutionDueAt)) {
            resolutionBreachedAt = at;
        }
        this.status = resolutionBreachedAt == null ? MET : BREACHED;
        this.updatedAt = at;
    }

    public void cancel(Instant at) {
        this.status = CANCELLED;
        this.updatedAt = at;
    }

    public void reopen(Instant at, Instant responseDueAt, Instant resolutionDueAt) {
        this.status = RUNNING;
        this.responseDueAt = responseDueAt;
        this.resolutionDueAt = resolutionDueAt;
        this.firstResponseAt = null;
        this.responseBreachedAt = null;
        this.resolutionBreachedAt = null;
        this.responseWarningAt = null;
        this.resolutionWarningAt = null;
        this.pausedAt = null;
        this.updatedAt = at;
    }
}

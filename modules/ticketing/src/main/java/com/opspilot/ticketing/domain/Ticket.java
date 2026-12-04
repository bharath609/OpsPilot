package com.opspilot.ticketing.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "ticket", indexes = {
        @Index(name = "idx_ticket_tenant_status_updated", columnList = "tenant_id, status, updated_at"),
        @Index(name = "idx_ticket_tenant_assignee_status", columnList = "tenant_id, assignee_id, status")
})
public class Ticket {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "tenant_id", nullable = false)
    private UUID tenantId;

    @Column(nullable = false)
    private long number;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private TicketKind kind;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private TicketStatus status;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 8)
    private TicketPriority priority;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 12)
    private Impact impact;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 12)
    private Urgency urgency;

    @Column(name = "requester_id", nullable = false)
    private UUID requesterId;

    @Column(name = "assignee_id")
    private UUID assigneeId;

    @Column(name = "team_id")
    private UUID teamId;

    @Column(nullable = false, length = 240)
    private String summary;

    @Column(nullable = false, columnDefinition = "text")
    private String description;

    @Column(name = "major_incident", nullable = false)
    private boolean majorIncident;

    @Column(name = "catalog_item_id")
    private UUID catalogItemId;

    @Column(name = "first_response_at")
    private Instant firstResponseAt;

    @Column(name = "resolved_at")
    private Instant resolvedAt;

    @Column(name = "closed_at")
    private Instant closedAt;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    @Column(nullable = false)
    private long version;

    protected Ticket() {
    }

    public Ticket(UUID tenantId, long number, TicketKind kind, TicketPriority priority, Impact impact,
                  Urgency urgency, UUID requesterId, String summary, String description, UUID catalogItemId) {
        this.tenantId = tenantId;
        this.number = number;
        this.kind = kind;
        this.priority = priority;
        this.impact = impact;
        this.urgency = urgency;
        this.requesterId = requesterId;
        this.summary = summary;
        this.description = description;
        this.catalogItemId = catalogItemId;
        this.status = TicketStatus.NEW;
        this.createdAt = Instant.now();
        this.updatedAt = this.createdAt;
    }

    public UUID getId() {
        return id;
    }

    public UUID getTenantId() {
        return tenantId;
    }

    public long getNumber() {
        return number;
    }

    public TicketKind getKind() {
        return kind;
    }

    public TicketStatus getStatus() {
        return status;
    }

    public TicketPriority getPriority() {
        return priority;
    }

    public Impact getImpact() {
        return impact;
    }

    public Urgency getUrgency() {
        return urgency;
    }

    public UUID getRequesterId() {
        return requesterId;
    }

    public UUID getAssigneeId() {
        return assigneeId;
    }

    public UUID getTeamId() {
        return teamId;
    }

    public String getSummary() {
        return summary;
    }

    public String getDescription() {
        return description;
    }

    public boolean isMajorIncident() {
        return majorIncident;
    }

    public UUID getCatalogItemId() {
        return catalogItemId;
    }

    public Instant getFirstResponseAt() {
        return firstResponseAt;
    }

    public Instant getResolvedAt() {
        return resolvedAt;
    }

    public Instant getClosedAt() {
        return closedAt;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public long getVersion() {
        return version;
    }

    public void assign(UUID assigneeId, UUID teamId) {
        this.assigneeId = assigneeId;
        if (teamId != null) {
            this.teamId = teamId;
        }
        if (status == TicketStatus.NEW || status == TicketStatus.TRIAGED) {
            this.status = TicketStatus.ASSIGNED;
        }
        touch();
    }

    public void transitionTo(TicketStatus target, Instant at) {
        this.status = target;
        if (target == TicketStatus.RESOLVED) {
            this.resolvedAt = at;
        }
        if (target == TicketStatus.CLOSED) {
            this.closedAt = at;
        }
        if (target == TicketStatus.IN_PROGRESS) {
            this.resolvedAt = null;
            this.closedAt = null;
        }
        touch();
    }

    public void markFirstResponse(Instant at) {
        if (firstResponseAt == null) {
            this.firstResponseAt = at;
        }
    }

    public void markMajorIncident() {
        this.majorIncident = true;
        touch();
    }

    private void touch() {
        this.updatedAt = Instant.now();
    }
}

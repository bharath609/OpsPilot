package com.opspilot.assets.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "change_request")
public class ChangeRequest {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "tenant_id", nullable = false)
    private UUID tenantId;

    @Column(nullable = false)
    private long number;

    @Column(nullable = false, length = 240)
    private String title;

    @Column(nullable = false, columnDefinition = "text")
    private String description;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private ChangeRisk risk;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private ChangeStatus status;

    @Column(name = "scheduled_start")
    private Instant scheduledStart;

    @Column(name = "scheduled_end")
    private Instant scheduledEnd;

    @Column(name = "implementation_plan", columnDefinition = "text")
    private String implementationPlan;

    @Column(name = "rollback_plan", columnDefinition = "text")
    private String rollbackPlan;

    @Column(name = "requester_id", nullable = false)
    private UUID requesterId;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    @Column(nullable = false)
    private long version;

    protected ChangeRequest() {
    }

    public ChangeRequest(UUID tenantId, long number, String title, String description, ChangeRisk risk,
                         Instant scheduledStart, Instant scheduledEnd, String implementationPlan,
                         String rollbackPlan, UUID requesterId) {
        this.tenantId = tenantId;
        this.number = number;
        this.title = title;
        this.description = description;
        this.risk = risk;
        this.scheduledStart = scheduledStart;
        this.scheduledEnd = scheduledEnd;
        this.implementationPlan = implementationPlan;
        this.rollbackPlan = rollbackPlan;
        this.requesterId = requesterId;
        this.status = ChangeStatus.DRAFT;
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

    public String getTitle() {
        return title;
    }

    public String getDescription() {
        return description;
    }

    public ChangeRisk getRisk() {
        return risk;
    }

    public ChangeStatus getStatus() {
        return status;
    }

    public Instant getScheduledStart() {
        return scheduledStart;
    }

    public Instant getScheduledEnd() {
        return scheduledEnd;
    }

    public String getImplementationPlan() {
        return implementationPlan;
    }

    public String getRollbackPlan() {
        return rollbackPlan;
    }

    public UUID getRequesterId() {
        return requesterId;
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

    public void submit() {
        if (status != ChangeStatus.DRAFT) {
            throw new IllegalStateException("Only draft changes can be submitted");
        }
        this.status = ChangeStatus.SUBMITTED;
        touch();
    }

    public void decide(boolean approved) {
        this.status = approved ? ChangeStatus.APPROVED : ChangeStatus.REJECTED;
        touch();
    }

    public void implement() {
        if (status != ChangeStatus.APPROVED) {
            throw new IllegalStateException("Only approved changes can be implemented");
        }
        this.status = ChangeStatus.IMPLEMENTED;
        touch();
    }

    private void touch() {
        this.updatedAt = Instant.now();
    }
}

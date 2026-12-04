package com.opspilot.assets.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "change_approval", uniqueConstraints = {
        @UniqueConstraint(name = "uk_change_approver", columnNames = {"change_id", "approver_id"})
})
public class ChangeApproval {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "tenant_id", nullable = false)
    private UUID tenantId;

    @Column(name = "change_id", nullable = false)
    private UUID changeId;

    @Column(name = "approver_id", nullable = false)
    private UUID approverId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private ApprovalDecision decision;

    @Column(length = 1000)
    private String comment;

    @Column(name = "decided_at")
    private Instant decidedAt;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected ChangeApproval() {
    }

    public ChangeApproval(UUID tenantId, UUID changeId, UUID approverId) {
        this.tenantId = tenantId;
        this.changeId = changeId;
        this.approverId = approverId;
        this.decision = ApprovalDecision.PENDING;
        this.createdAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public UUID getChangeId() {
        return changeId;
    }

    public UUID getApproverId() {
        return approverId;
    }

    public ApprovalDecision getDecision() {
        return decision;
    }

    public String getComment() {
        return comment;
    }

    public Instant getDecidedAt() {
        return decidedAt;
    }

    public void decide(ApprovalDecision decision, String comment, Instant at) {
        this.decision = decision;
        this.comment = comment;
        this.decidedAt = at;
    }
}

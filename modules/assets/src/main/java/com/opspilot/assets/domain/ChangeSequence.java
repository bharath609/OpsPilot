package com.opspilot.assets.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.util.UUID;

@Entity
@Table(name = "change_sequence")
public class ChangeSequence {

    @Id
    @Column(name = "tenant_id")
    private UUID tenantId;

    @Column(name = "next_number", nullable = false)
    private long nextNumber;

    protected ChangeSequence() {
    }

    public ChangeSequence(UUID tenantId, long nextNumber) {
        this.tenantId = tenantId;
        this.nextNumber = nextNumber;
    }

    public long next() {
        long current = nextNumber;
        nextNumber = current + 1;
        return current;
    }
}

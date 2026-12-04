package com.opspilot.ticketing.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.util.UUID;

/** Per-tenant ticket number allocator, locked pessimistically during creation. */
@Entity
@Table(name = "ticket_sequence")
public class TicketSequence {

    @Id
    @Column(name = "tenant_id")
    private UUID tenantId;

    @Column(name = "next_number", nullable = false)
    private long nextNumber;

    protected TicketSequence() {
    }

    public TicketSequence(UUID tenantId, long nextNumber) {
        this.tenantId = tenantId;
        this.nextNumber = nextNumber;
    }

    public UUID getTenantId() {
        return tenantId;
    }

    public long next() {
        long current = nextNumber;
        nextNumber = current + 1;
        return current;
    }
}

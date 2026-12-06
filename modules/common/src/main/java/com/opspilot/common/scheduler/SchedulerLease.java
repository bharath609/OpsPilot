package com.opspilot.common.scheduler;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

/**
 * TTL lease that lets one API replica run a background scheduler at a time.
 * The row is seeded by migration; {@link SchedulerLeaseService} updates it with
 * a conditional statement so acquisition is atomic across replicas.
 */
@Entity
@Table(name = "scheduler_lease")
public class SchedulerLease {

    @Id
    @Column(length = 100)
    private String name;

    @Column(nullable = false, length = 100)
    private String owner;

    @Column(name = "locked_until", nullable = false)
    private Instant lockedUntil;

    protected SchedulerLease() {
    }

    public SchedulerLease(String name, String owner, Instant lockedUntil) {
        this.name = name;
        this.owner = owner;
        this.lockedUntil = lockedUntil;
    }

    public String getName() {
        return name;
    }

    public String getOwner() {
        return owner;
    }

    public void setOwner(String owner) {
        this.owner = owner;
    }

    public Instant getLockedUntil() {
        return lockedUntil;
    }

    public void setLockedUntil(Instant lockedUntil) {
        this.lockedUntil = lockedUntil;
    }
}

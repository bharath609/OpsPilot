package com.opspilot.common.scheduler;

import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

/**
 * Coordinates background schedulers across API replicas. Each JVM gets a
 * random owner id; a scheduler may run only while it owns a non-expired lease.
 * The lease is renewed on every successful acquisition, and expires after the
 * configured TTL if the owner crashes.
 */
@Service
public class SchedulerLeaseService {

    private static final Logger log = LoggerFactory.getLogger(SchedulerLeaseService.class);

    private final SchedulerLeaseRepository leases;
    private final MeterRegistry meterRegistry;
    private final Clock clock;
    private final String owner;

    @Autowired
    public SchedulerLeaseService(SchedulerLeaseRepository leases, MeterRegistry meterRegistry,
                                 Clock clock) {
        this(leases, meterRegistry, clock, UUID.randomUUID().toString());
    }

    public SchedulerLeaseService(SchedulerLeaseRepository leases, MeterRegistry meterRegistry,
                                 Clock clock, String owner) {
        if (owner == null || owner.isBlank()) {
            throw new IllegalArgumentException("Scheduler lease owner must not be blank");
        }
        this.leases = leases;
        this.meterRegistry = meterRegistry;
        this.clock = clock;
        this.owner = owner;
    }

    /**
     * Takes or renews the named lease. Runs in its own transaction so the
     * lease is committed before the caller starts the expensive work.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean tryAcquire(String name, Duration ttl) {
        if (ttl.isNegative() || ttl.isZero()) {
            throw new IllegalArgumentException("Scheduler lease TTL must be positive");
        }
        Instant now = clock.instant();
        int updated = leases.acquire(name, owner, now, now.plus(ttl));
        if (updated == 0) {
            meterRegistry.counter("opspilot.scheduler.lease.skipped", "name", name).increment();
            return false;
        }
        meterRegistry.counter("opspilot.scheduler.lease.acquired", "name", name).increment();
        log.debug("Scheduler lease '{}' held by {}", name, owner);
        return true;
    }

    public String owner() {
        return owner;
    }
}

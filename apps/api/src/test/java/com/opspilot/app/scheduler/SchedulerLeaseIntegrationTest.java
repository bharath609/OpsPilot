package com.opspilot.app.scheduler;

import com.opspilot.common.scheduler.SchedulerLease;
import com.opspilot.common.scheduler.SchedulerLeaseRepository;
import com.opspilot.common.scheduler.SchedulerLeaseService;
import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Verifies the cross-replica scheduler lease is atomic and expires correctly. */
@SpringBootTest
@ActiveProfiles("test")
class SchedulerLeaseIntegrationTest {

    @Autowired
    private SchedulerLeaseRepository leases;

    @Autowired
    private MeterRegistry meterRegistry;

    @Autowired
    private Clock clock;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Test
    void migrationSeedsKnownSchedulerLeases() {
        assertTrue(leases.findById("outbox-relay").isPresent());
        assertTrue(leases.findById("sla-evaluator").isPresent());
    }

    @Test
    void oneOwnerHoldsTheLeaseUntilItExpires() {
        String name = "test-" + UUID.randomUUID();
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        tx.executeWithoutResult(status ->
                leases.saveAndFlush(new SchedulerLease(name, "", Instant.EPOCH)));

        SchedulerLeaseService first = new SchedulerLeaseService(
                leases, meterRegistry, clock, "owner-a");
        SchedulerLeaseService second = new SchedulerLeaseService(
                leases, meterRegistry, clock, "owner-b");

        assertTrue(acquire(tx, first, name));
        assertTrue(acquire(tx, first, name));
        assertFalse(acquire(tx, second, name));

        tx.executeWithoutResult(status -> {
            SchedulerLease lease = leases.findById(name).orElseThrow();
            lease.setOwner("expired-owner");
            lease.setLockedUntil(Instant.now(clock).minusSeconds(1));
            leases.saveAndFlush(lease);
        });

        assertTrue(acquire(tx, second, name));
        assertFalse(acquire(tx, first, name));
    }

    private boolean acquire(TransactionTemplate tx, SchedulerLeaseService service, String name) {
        return Boolean.TRUE.equals(
                tx.execute(status -> service.tryAcquire(name, Duration.ofSeconds(60))));
    }
}

package com.opspilot.sla.api;

import com.opspilot.common.scheduler.SchedulerLeaseService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

/**
 * Bounded batch evaluation of SLA clocks. Runs every minute by default and
 * publishes warning/breach events exactly once per clock phase. A database
 * lease keeps evaluation single-active across API replicas.
 */
@Component
public class SlaBreachScheduler {

    private final SlaService slaService;
    private final SchedulerLeaseService leases;
    private final Clock clock;
    private final Duration leaseTtl;

    public SlaBreachScheduler(SlaService slaService, SchedulerLeaseService leases, Clock clock,
                              @Value("${opspilot.sla.lease-ttl:PT5M}") Duration leaseTtl) {
        this.slaService = slaService;
        this.leases = leases;
        this.clock = clock;
        this.leaseTtl = leaseTtl;
    }

    @Scheduled(fixedDelayString = "${opspilot.sla.evaluate-ms:60000}",
            initialDelayString = "${opspilot.sla.initial-delay-ms:20000}")
    public void evaluate() {
        if (!leases.tryAcquire("sla-evaluator", leaseTtl)) {
            return;
        }
        slaService.evaluate(Instant.now(clock));
    }
}

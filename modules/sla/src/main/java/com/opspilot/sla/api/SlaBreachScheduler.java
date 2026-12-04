package com.opspilot.sla.api;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;

/**
 * Bounded batch evaluation of SLA clocks. Runs every minute by default and
 * publishes warning/breach events exactly once per clock phase.
 */
@Component
public class SlaBreachScheduler {

    private final SlaService slaService;
    private final Clock clock;

    public SlaBreachScheduler(SlaService slaService, Clock clock) {
        this.slaService = slaService;
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${opspilot.sla.evaluate-ms:60000}",
            initialDelayString = "${opspilot.sla.initial-delay-ms:20000}")
    public void evaluate() {
        slaService.evaluate(Instant.now(clock));
    }
}

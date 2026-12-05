package com.opspilot.app.metrics;

import com.opspilot.common.outbox.OutboxRepository;
import com.opspilot.sla.domain.SlaClock;
import com.opspilot.sla.repo.SlaClockRepository;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.util.List;

/**
 * Business gauges that expose operational risk: outbox backlog and SLA clock
 * state. HTTP/JVM metrics are provided automatically by Actuator.
 */
@Component
public class OpsPilotMetrics {

    public OpsPilotMetrics(MeterRegistry registry, OutboxRepository outbox,
                           SlaClockRepository clocks, Clock clock) {
        Gauge.builder("opspilot.outbox.pending", outbox, OutboxRepository::countByPublishedAtIsNull)
                .description("Committed outbox events waiting for the relay")
                .register(registry);

        Gauge.builder("opspilot.outbox.oldest.pending.age.seconds", outbox,
                        repository -> repository.findFirstByPublishedAtIsNullOrderByOccurredAtAsc()
                                .map(event -> (double) Math.max(0,
                                        Duration.between(event.getOccurredAt(), clock.instant()).toSeconds()))
                                .orElse(0.0))
                .description("Age in seconds of the oldest unpublished outbox event")
                .register(registry);

        for (String state : List.of(SlaClock.RUNNING, SlaClock.PAUSED, SlaClock.BREACHED, SlaClock.MET)) {
            Gauge.builder("opspilot.sla.clocks", clocks, repository -> repository.countByStatus(state))
                    .description("SLA clocks by current state")
                    .tag("state", state.toLowerCase())
                    .register(registry);
        }
    }
}

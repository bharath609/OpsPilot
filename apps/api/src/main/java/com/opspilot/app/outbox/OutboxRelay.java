package com.opspilot.app.outbox;

import com.opspilot.common.outbox.OutboxEvent;
import com.opspilot.common.outbox.OutboxRepository;
import com.opspilot.common.scheduler.SchedulerLeaseService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * Relays committed outbox rows to the broker. A database lease ensures only one
 * replica relays at a time; failed events remain unpublished with an
 * incremented attempt count so a later tick retries them.
 */
@Component
public class OutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);

    private final OutboxRepository events;
    private final MessageBroker broker;
    private final SchedulerLeaseService leases;
    private final Clock clock;
    private final Duration leaseTtl;

    public OutboxRelay(OutboxRepository events, MessageBroker broker,
                       SchedulerLeaseService leases, Clock clock,
                       @Value("${opspilot.outbox.lease-ttl:PT30S}") Duration leaseTtl) {
        this.events = events;
        this.broker = broker;
        this.leases = leases;
        this.clock = clock;
        this.leaseTtl = leaseTtl;
    }

    @Scheduled(fixedDelayString = "${opspilot.outbox.relay-ms:5000}",
            initialDelayString = "${opspilot.outbox.initial-delay-ms:10000}")
    @Transactional
    public void relay() {
        if (!leases.tryAcquire("outbox-relay", leaseTtl)) {
            return;
        }
        List<OutboxEvent> batch = events.findByPublishedAtIsNullOrderByOccurredAtAsc(
                PageRequest.of(0, 50));
        if (batch.isEmpty()) {
            return;
        }
        Instant now = Instant.now(clock);
        for (OutboxEvent event : batch) {
            try {
                broker.publish(event);
                event.markPublished(now);
            } catch (RuntimeException ex) {
                event.markFailed(ex.getMessage());
                log.warn("Outbox publish failed for {} ({}): {}", event.getId(),
                        event.getEventType(), ex.getMessage());
            }
        }
        events.saveAll(batch);
    }
}

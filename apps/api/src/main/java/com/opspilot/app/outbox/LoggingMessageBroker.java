package com.opspilot.app.outbox;

import com.opspilot.common.outbox.OutboxEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Default local transport: logs the event envelope. Keeps the outbox pattern
 * demonstrable without requiring a Kafka cluster for local development.
 */
@Component
@ConditionalOnProperty(name = "opspilot.kafka.enabled", havingValue = "false", matchIfMissing = true)
public class LoggingMessageBroker implements MessageBroker {

    private static final Logger log = LoggerFactory.getLogger(LoggingMessageBroker.class);

    @Override
    public void publish(OutboxEvent event) {
        log.info("outbox -> broker topic=opspilot.{}.v1 key={} type={} tenant={} correlation={}",
                event.getEventType(), event.getAggregateId(), event.getEventType(),
                event.getTenantId(), event.getCorrelationId());
    }
}

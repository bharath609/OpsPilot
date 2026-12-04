package com.opspilot.app.outbox;

import com.opspilot.common.outbox.OutboxEvent;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

/** Kafka transport, enabled with OPSPILOT_KAFKA_ENABLED=true. */
@Component
@ConditionalOnProperty(name = "opspilot.kafka.enabled", havingValue = "true")
public class KafkaMessageBroker implements MessageBroker {

    private final KafkaTemplate<String, String> kafkaTemplate;

    public KafkaMessageBroker(KafkaTemplate<String, String> kafkaTemplate) {
        this.kafkaTemplate = kafkaTemplate;
    }

    @Override
    public void publish(OutboxEvent event) {
        String topic = "opspilot." + event.getEventType() + ".v1";
        kafkaTemplate.send(topic, event.getAggregateId().toString(), event.getPayload());
    }
}

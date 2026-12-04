package com.opspilot.common.outbox;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opspilot.common.security.CurrentUser;
import com.opspilot.common.security.CurrentUserContext;
import com.opspilot.common.tenant.TenantContext;
import org.slf4j.MDC;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Writes domain events to the outbox inside the caller's transaction. The
 * relay is the only component that talks to the broker.
 */
@Service
public class OutboxService {

    private final OutboxRepository repository;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public OutboxService(OutboxRepository repository, ObjectMapper objectMapper, Clock clock) {
        this.repository = repository;
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    @Transactional
    public void publish(String eventType, String aggregateType, UUID aggregateId, Object data) {
        publish(TenantContext.require(), eventType, aggregateType, aggregateId, data);
    }

    /** Explicit-tenant overload used by schedulers that run without a request. */
    @Transactional
    public void publish(UUID tenantId, String eventType, String aggregateType, UUID aggregateId, Object data) {
        Instant now = clock.instant();
        String correlationId = MDC.get("correlationId");

        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("eventType", eventType);
        envelope.put("schemaVersion", 1);
        envelope.put("occurredAt", now.toString());
        envelope.put("tenantId", tenantId.toString());
        envelope.put("aggregateType", aggregateType);
        envelope.put("aggregateId", aggregateId.toString());
        envelope.put("correlationId", correlationId);
        CurrentUser actor = CurrentUserContext.get();
        envelope.put("actorId", actor == null ? null : actor.id().toString());
        envelope.put("data", data);

        String payload;
        try {
            payload = objectMapper.writeValueAsString(envelope);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Unable to serialise outbox event " + eventType, ex);
        }
        repository.save(new OutboxEvent(tenantId, eventType, aggregateType, aggregateId, payload, correlationId, now));
    }
}

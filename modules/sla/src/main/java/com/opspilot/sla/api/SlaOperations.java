package com.opspilot.sla.api;

import java.time.Instant;
import java.util.UUID;

/**
 * Published SLA contract used by ticketing. Ticketing calls these methods at
 * lifecycle points; SLA never reaches into ticketing state.
 */
public interface SlaOperations {

    void startClock(TicketSnapshot snapshot);

    void markFirstResponse(UUID tenantId, UUID ticketId, Instant at);

    void resolve(UUID tenantId, UUID ticketId, Instant at);

    void pause(UUID tenantId, UUID ticketId, Instant at);

    void resume(UUID tenantId, UUID ticketId, Instant at);

    void reopen(UUID tenantId, UUID ticketId, Instant at);

    void cancel(UUID tenantId, UUID ticketId);

    record TicketSnapshot(UUID tenantId, UUID ticketId, String kind, String priority, Instant openedAt) {
    }
}

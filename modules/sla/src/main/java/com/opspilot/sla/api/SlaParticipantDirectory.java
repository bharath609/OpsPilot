package com.opspilot.sla.api;

import java.util.List;
import java.util.UUID;

/**
 * Implemented by ticketing so the SLA scheduler can notify the people who own
 * a ticket without SLA depending on the ticketing module.
 */
public interface SlaParticipantDirectory {

    default List<UUID> responders(UUID tenantId, UUID ticketId) {
        return List.of();
    }

    default UUID requester(UUID tenantId, UUID ticketId) {
        return null;
    }
}

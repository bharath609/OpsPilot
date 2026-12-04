package com.opspilot.ticketing.api;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Read contract exported for reporting; no repository access across modules. */
public interface TicketQueryApi {

    TicketStats stats(UUID tenantId);

    List<RecentTicket> recent(UUID tenantId, int limit);

    record TicketStats(long total, long open, long unassigned, long majorIncidents,
                       Map<String, Long> byStatus, Map<String, Long> byPriority,
                       double averageResolutionHours) {
    }

    record RecentTicket(UUID id, long number, String summary, String kind, String status,
                        String priority, Instant updatedAt) {
    }
}

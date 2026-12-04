package com.opspilot.sla.api;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface SlaQueryApi {

    ClockView clockFor(UUID tenantId, UUID ticketId);

    List<ClockView> clocks(UUID tenantId, int limit);

    SlaStats stats(UUID tenantId);

    List<PolicyView> policies(UUID tenantId);

    record ClockView(
            UUID id,
            UUID ticketId,
            UUID policyId,
            String policyName,
            Instant responseDueAt,
            Instant resolutionDueAt,
            Instant firstResponseAt,
            Instant responseBreachedAt,
            Instant resolutionBreachedAt,
            long responseRemainingMinutes,
            long resolutionRemainingMinutes,
            String responseState,
            String resolutionState,
            String status,
            Instant pausedAt,
            Instant createdAt) {
    }

    record PolicyView(UUID id, String name, String kind, String priority, long responseMinutes,
                      long resolutionMinutes, UUID calendarId, boolean active) {
    }

    record SlaStats(long running, long atRisk, long breached, long met, double compliancePercent) {
    }
}

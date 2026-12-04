package com.opspilot.ticketing.api;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class TicketingDtos {

    private TicketingDtos() {
    }

    public record CreateTicketCommand(String kind, String summary, String description, String impact,
                                      String urgency, UUID catalogItemId, Boolean majorIncident) {
    }

    public record AssignCommand(UUID assigneeId, UUID teamId, Long expectedVersion) {
    }

    public record TransitionCommand(String status, String note, Long expectedVersion) {
    }

    public record CommentCommand(String body, String visibility) {
    }

    public record TicketFilter(String status, String kind, String priority, UUID assigneeId,
                               UUID teamId, String search, boolean mine) {
    }

    public record CommentView(UUID id, UUID authorId, String authorName, String body,
                              String visibility, Instant createdAt) {
    }

    public record TicketSummary(UUID id, long number, String kind, String status, String priority,
                                String impact, String urgency,
                                UUID requesterId, String requesterName,
                                UUID assigneeId, String assigneeName,
                                UUID teamId, String teamName,
                                String summary, boolean majorIncident,
                                Instant createdAt, Instant updatedAt, long version,
                                String slaState, Instant responseDueAt, Instant resolutionDueAt,
                                Long responseRemainingMinutes, Long resolutionRemainingMinutes) {
    }

    public record TicketDetail(UUID id, long number, String kind, String status, String priority,
                               String impact, String urgency,
                               UUID requesterId, String requesterName,
                               UUID assigneeId, String assigneeName,
                               UUID teamId, String teamName,
                               String summary, String description, boolean majorIncident,
                               UUID catalogItemId,
                               Instant firstResponseAt, Instant resolvedAt, Instant closedAt,
                               Instant createdAt, Instant updatedAt, long version,
                               List<CommentView> comments, List<String> nextStates,
                               com.opspilot.sla.api.SlaQueryApi.ClockView sla) {
    }

    public record CatalogItemView(UUID id, String code, String name, String description,
                                  String category, boolean active) {
    }
}

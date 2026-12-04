package com.opspilot.ticketing.domain;

/**
 * Derives priority from impact x urgency, following the standard ITIL matrix.
 */
public final class PriorityMatrix {

    private PriorityMatrix() {
    }

    public static TicketPriority derive(Impact impact, Urgency urgency) {
        return switch (impact) {
            case HIGH -> switch (urgency) {
                case HIGH -> TicketPriority.P1;
                case MEDIUM -> TicketPriority.P2;
                case LOW -> TicketPriority.P3;
            };
            case MEDIUM -> switch (urgency) {
                case HIGH -> TicketPriority.P2;
                case MEDIUM, LOW -> TicketPriority.P3;
            };
            case LOW -> switch (urgency) {
                case HIGH -> TicketPriority.P3;
                case MEDIUM, LOW -> TicketPriority.P4;
            };
        };
    }
}

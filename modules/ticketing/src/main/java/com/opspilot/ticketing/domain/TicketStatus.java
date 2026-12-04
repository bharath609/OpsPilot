package com.opspilot.ticketing.domain;

public enum TicketStatus {
    NEW,
    TRIAGED,
    ASSIGNED,
    IN_PROGRESS,
    PENDING_REQUESTER,
    PENDING_VENDOR,
    RESOLVED,
    CLOSED;

    public static TicketStatus parse(String value) {
        try {
            return valueOf(value.trim().toUpperCase());
        } catch (RuntimeException ex) {
            throw new IllegalArgumentException("Unknown ticket status: " + value);
        }
    }

    public boolean isOpen() {
        return this != CLOSED;
    }
}

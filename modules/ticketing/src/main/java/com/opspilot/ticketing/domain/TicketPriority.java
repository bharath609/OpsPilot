package com.opspilot.ticketing.domain;

public enum TicketPriority {
    P1,
    P2,
    P3,
    P4;

    public static TicketPriority parse(String value) {
        try {
            return valueOf(value.trim().toUpperCase());
        } catch (RuntimeException ex) {
            throw new IllegalArgumentException("Unknown priority: " + value);
        }
    }
}

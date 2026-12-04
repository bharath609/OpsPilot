package com.opspilot.ticketing.domain;

public enum TicketKind {
    INCIDENT,
    SERVICE_REQUEST;

    public static TicketKind parse(String value) {
        try {
            return valueOf(value.trim().toUpperCase());
        } catch (RuntimeException ex) {
            throw new IllegalArgumentException("Unknown ticket kind: " + value);
        }
    }
}

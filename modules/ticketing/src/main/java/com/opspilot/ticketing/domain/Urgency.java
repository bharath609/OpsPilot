package com.opspilot.ticketing.domain;

public enum Urgency {
    HIGH,
    MEDIUM,
    LOW;

    public static Urgency parse(String value) {
        try {
            return valueOf(value.trim().toUpperCase());
        } catch (RuntimeException ex) {
            throw new IllegalArgumentException("Unknown urgency: " + value);
        }
    }
}

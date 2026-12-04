package com.opspilot.ticketing.domain;

public enum Impact {
    HIGH,
    MEDIUM,
    LOW;

    public static Impact parse(String value) {
        try {
            return valueOf(value.trim().toUpperCase());
        } catch (RuntimeException ex) {
            throw new IllegalArgumentException("Unknown impact: " + value);
        }
    }
}

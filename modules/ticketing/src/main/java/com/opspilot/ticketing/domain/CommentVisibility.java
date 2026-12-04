package com.opspilot.ticketing.domain;

public enum CommentVisibility {
    INTERNAL,
    REQUESTER;

    public static CommentVisibility parse(String value) {
        try {
            return valueOf(value.trim().toUpperCase());
        } catch (RuntimeException ex) {
            throw new IllegalArgumentException("Unknown comment visibility: " + value);
        }
    }
}

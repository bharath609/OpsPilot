package com.opspilot.app.security;

import java.time.Duration;
import java.time.Instant;

/**
 * Counter store behind the authentication rate limiter. Implementations may be
 * per-instance (development, single node) or shared (Redis, multiple replicas).
 */
public interface RateLimitStore {

    Counter increment(String key, Duration window);

    record Counter(Instant start, long count) {
    }
}

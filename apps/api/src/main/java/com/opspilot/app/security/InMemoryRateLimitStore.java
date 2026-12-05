package com.opspilot.app.security;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Fixed-window counters held in this JVM. Suitable for local development and a
 * single replica; use {@link RedisRateLimitStore} when several nodes share
 * authentication traffic.
 */
public class InMemoryRateLimitStore implements RateLimitStore {

    private static final int MAX_TRACKED_KEYS = 10_000;

    private final Clock clock;
    private final ConcurrentHashMap<String, CounterWindow> windows = new ConcurrentHashMap<>();

    public InMemoryRateLimitStore(Clock clock) {
        this.clock = clock;
    }

    @Override
    public Counter increment(String key, Duration window) {
        Instant now = clock.instant();
        if (windows.size() >= MAX_TRACKED_KEYS) {
            windows.entrySet().removeIf(entry -> expired(entry.getValue(), now, window));
            if (windows.size() >= MAX_TRACKED_KEYS && !windows.containsKey(key)) {
                return new Counter(now, Long.MAX_VALUE);
            }
        }

        CounterWindow updated = windows.compute(key, (ignored, existing) -> {
            if (existing == null || expired(existing, now, window)) {
                return new CounterWindow(now, 1);
            }
            return new CounterWindow(existing.start(), existing.count() + 1);
        });
        return new Counter(updated.start(), updated.count());
    }

    private boolean expired(CounterWindow counter, Instant now, Duration window) {
        return !now.isBefore(counter.start().plus(window));
    }

    private record CounterWindow(Instant start, long count) {
    }
}

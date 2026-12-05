package com.opspilot.app.security;

import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;

import java.time.Clock;
import java.time.Duration;
import java.util.List;

/**
 * Shared fixed-window counters in Redis. If Redis is unavailable the store
 * falls back to local counters so authentication stays available; the
 * {@code opspilot.auth.rate_limit.redis_failures} metric makes the degraded
 * mode visible.
 */
public class RedisRateLimitStore implements RateLimitStore {

    private static final Logger log = LoggerFactory.getLogger(RedisRateLimitStore.class);
    private static final DefaultRedisScript<Long> INCREMENT = new DefaultRedisScript<>(
            "local current = redis.call('INCR', KEYS[1]) "
                    + "if current == 1 then redis.call('PEXPIRE', KEYS[1], ARGV[1]) end "
                    + "return current",
            Long.class);

    private final StringRedisTemplate redis;
    private final MeterRegistry meterRegistry;
    private final Clock clock;
    private final String prefix;
    private final InMemoryRateLimitStore fallback;

    public RedisRateLimitStore(StringRedisTemplate redis, MeterRegistry meterRegistry, Clock clock,
                               String prefix) {
        this.redis = redis;
        this.meterRegistry = meterRegistry;
        this.clock = clock;
        this.prefix = prefix;
        this.fallback = new InMemoryRateLimitStore(clock);
    }

    @Override
    public Counter increment(String key, Duration window) {
        try {
            Long count = redis.execute(INCREMENT, List.of(prefix + ":" + key),
                    Long.toString(window.toMillis()));
            if (count == null) {
                return degraded(key, window, new IllegalStateException("empty Redis response"));
            }
            return new Counter(clock.instant(), count);
        } catch (RuntimeException ex) {
            return degraded(key, window, ex);
        }
    }

    private Counter degraded(String key, Duration window, RuntimeException ex) {
        meterRegistry.counter("opspilot.auth.rate_limit.redis_failures").increment();
        log.warn("Redis rate limiter unavailable; using local fallback: {}", ex.getMessage());
        return fallback.increment(key, window);
    }
}

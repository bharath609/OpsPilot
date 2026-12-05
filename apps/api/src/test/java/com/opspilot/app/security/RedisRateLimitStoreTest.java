package com.opspilot.app.security;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Clock;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies that the shared limiter increments atomically in Redis, which is the
 * property that lets several replicas enforce one counter.
 */
@Testcontainers(disabledWithoutDocker = true)
class RedisRateLimitStoreTest {

    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7.4-alpine")
            .withExposedPorts(6379);

    @Test
    void sharesIncrementsAcrossStoreInstances() {
        LettuceConnectionFactory factory = new LettuceConnectionFactory(
                REDIS.getHost(), REDIS.getMappedPort(6379));
        factory.afterPropertiesSet();
        try {
            StringRedisTemplate redis = new StringRedisTemplate(factory);
            SimpleMeterRegistry meters = new SimpleMeterRegistry();
            RedisRateLimitStore first = new RedisRateLimitStore(redis, meters, Clock.systemUTC(),
                    "opspilot:test:rate");
            RedisRateLimitStore second = new RedisRateLimitStore(redis, meters, Clock.systemUTC(),
                    "opspilot:test:rate");

            RateLimitStore.Counter one = first.increment("login|192.0.2.1", Duration.ofMinutes(1));
            RateLimitStore.Counter two = second.increment("login|192.0.2.1", Duration.ofMinutes(1));

            assertEquals(1, one.count());
            assertEquals(2, two.count(),
                    "both instances must observe the same Redis counter");
            assertTrue(redis.getExpire("opspilot:test:rate:login|192.0.2.1") > 0,
                    "the counter must expire with the window");
            assertTrue(meters.find("opspilot.auth.rate_limit.redis_failures").counter() == null,
                    "healthy Redis must not report degraded mode");
        } finally {
            factory.destroy();
        }
    }
}

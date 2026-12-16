package com.opspilot.app;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.JsonNode;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Readiness decides whether a replica receives traffic, so it must cover the hard
 * dependencies (the database) and exclude the soft ones. Redis is an optional
 * shared rate-limit store: when it is unreachable the API falls back to
 * per-instance counters and keeps serving, so a Redis blip must not drain every
 * replica. The aggregate endpoint still reports the degradation, which is what
 * feeds the {@code OpsPilotRedisRateLimiterDegraded} alert.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "OPSPILOT_REDIS_HEALTH=true",
        "OPSPILOT_REDIS_HOST=127.0.0.1",
        "OPSPILOT_REDIS_PORT=6399",
        "management.endpoint.health.show-details=always"
})
@AutoConfigureTestRestTemplate
@ActiveProfiles("test")
class HealthGroupIntegrationTest {

    @Autowired
    private TestRestTemplate rest;

    @Test
    void readinessCoversTheDatabaseAndIgnoresOptionalRedis() {
        JsonNode readiness = rest.getForEntity("/actuator/health/readiness", JsonNode.class)
                .getBody();
        JsonNode components = readiness.path("components");
        assertTrue(components.has("db"),
                () -> "readiness must track the database: " + readiness);
        assertFalse(components.has("redis"),
                () -> "readiness must ignore optional Redis: " + readiness);
    }

    @Test
    void unreachableRedisDegradesTheAggregateButLeavesTheInstanceReady() {
        ResponseEntity<JsonNode> aggregate = rest.getForEntity("/actuator/health", JsonNode.class);
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, aggregate.getStatusCode(),
                () -> "a broken dependency must still be reported: " + aggregate.getBody());
        assertEquals("DOWN", aggregate.getBody().get("status").asText());

        ResponseEntity<JsonNode> readiness =
                rest.getForEntity("/actuator/health/readiness", JsonNode.class);
        assertEquals(HttpStatus.OK, readiness.getStatusCode(),
                () -> "readiness must ignore soft dependencies: " + readiness.getBody());
        assertEquals("UP", readiness.getBody().get("status").asText());

        ResponseEntity<JsonNode> liveness =
                rest.getForEntity("/actuator/health/liveness", JsonNode.class);
        assertEquals(HttpStatus.OK, liveness.getStatusCode());
        assertEquals("UP", liveness.getBody().get("status").asText());
    }
}

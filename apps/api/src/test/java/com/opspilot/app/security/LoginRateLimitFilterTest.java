package com.opspilot.app.security;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LoginRateLimitFilterTest {

    private final ObjectMapper json = new ObjectMapper();
    private final Clock clock = Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC);
    private final ClientIpResolver clientIpResolver = new ClientIpResolver(false);
    private final SimpleMeterRegistry meterRegistry = new SimpleMeterRegistry();

    @Test
    void rejectsRequestsOverTheLoginLimit() throws Exception {
        LoginRateLimitFilter filter = new LoginRateLimitFilter(
                json, meterRegistry, clientIpResolver, new InMemoryRateLimitStore(clock), clock,
                10, 30, 10, 20);

        MockHttpServletResponse last = null;
        for (int attempt = 1; attempt <= 11; attempt++) {
            last = invoke(filter, "/api/v1/auth/login");
        }

        assertNotNull(last);
        assertEquals(HttpStatus.TOO_MANY_REQUESTS.value(), last.getStatus());
        assertEquals("application/problem+json", last.getContentType());
        assertNotNull(last.getHeader(HttpHeaders.RETRY_AFTER));
        JsonNode body = json.readTree(last.getContentAsByteArray());
        assertTrue(body.toString().contains("\"code\":\"rate_limited\""),
                "RFC 9457 body must carry the stable error code: " + body);
        assertEquals(1.0, meterRegistry.get("opspilot.auth.rate_limited").counter().count());
    }

    @Test
    void doesNotLimitNormalApiTraffic() throws Exception {
        LoginRateLimitFilter filter = new LoginRateLimitFilter(
                json, meterRegistry, clientIpResolver, new InMemoryRateLimitStore(clock), clock,
                1, 1, 1, 1);

        MockHttpServletResponse response = invoke(filter, "/api/v1/tickets");

        assertEquals(HttpStatus.OK.value(), response.getStatus());
        assertFalse(response.containsHeader(HttpHeaders.RETRY_AFTER));
    }

    @Test
    void limitsOidcStartEvenThoughItIsAGet() throws Exception {
        LoginRateLimitFilter filter = new LoginRateLimitFilter(
                json, meterRegistry, clientIpResolver, new InMemoryRateLimitStore(clock), clock,
                100, 100, 100, 2);

        assertEquals(HttpStatus.OK.value(),
                invoke(filter, "GET", "/api/v1/auth/oidc/start").getStatus());
        assertEquals(HttpStatus.OK.value(),
                invoke(filter, "GET", "/api/v1/auth/oidc/start").getStatus());
        assertEquals(HttpStatus.TOO_MANY_REQUESTS.value(),
                invoke(filter, "GET", "/api/v1/auth/oidc/start").getStatus(),
                "OIDC start writes state rows and must be rate limited");
    }

    @Test
    void limitsStepUpConfirmationAttempts() throws Exception {
        LoginRateLimitFilter filter = new LoginRateLimitFilter(
                json, meterRegistry, clientIpResolver, new InMemoryRateLimitStore(clock), clock,
                100, 100, 2, 100);

        assertEquals(HttpStatus.OK.value(),
                invoke(filter, "/api/v1/auth/step-up").getStatus());
        assertEquals(HttpStatus.OK.value(),
                invoke(filter, "/api/v1/auth/step-up").getStatus());
        assertEquals(HttpStatus.TOO_MANY_REQUESTS.value(),
                invoke(filter, "/api/v1/auth/step-up").getStatus(),
                "step-up confirms a password and must be rate limited");
    }

    private MockHttpServletResponse invoke(LoginRateLimitFilter filter, String path) throws Exception {
        return invoke(filter, "POST", path);
    }

    private MockHttpServletResponse invoke(LoginRateLimitFilter filter, String method, String path)
            throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest(method, path);
        request.setRemoteAddr("192.0.2.10");
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, new MockFilterChain());
        return response;
    }
}

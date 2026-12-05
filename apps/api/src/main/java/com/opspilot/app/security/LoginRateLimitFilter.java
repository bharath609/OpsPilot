package com.opspilot.app.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Per-instance fixed-window rate limit for credential endpoints. Account
 * lockout in {@code AuthService} protects individual accounts; this filter
 * protects the endpoint from a single source. A gateway or Redis-backed
 * limiter is required once multiple replicas share traffic.
 */
public class LoginRateLimitFilter extends OncePerRequestFilter {

    private static final String LOGIN_PATH = "/api/v1/auth/login";
    private static final String REFRESH_PATH = "/api/v1/auth/refresh";
    private static final Duration WINDOW = Duration.ofMinutes(1);
    private static final int MAX_TRACKED_KEYS = 10_000;

    private final ObjectMapper objectMapper;
    private final MeterRegistry meterRegistry;
    private final ClientIpResolver clientIpResolver;
    private final Clock clock;
    private final int loginLimit;
    private final int refreshLimit;
    private final ConcurrentHashMap<String, CounterWindow> windows = new ConcurrentHashMap<>();

    public LoginRateLimitFilter(ObjectMapper objectMapper, MeterRegistry meterRegistry,
                                ClientIpResolver clientIpResolver, Clock clock,
                                @Value("${opspilot.auth.rate-limit.login-per-minute:10}") int loginLimit,
                                @Value("${opspilot.auth.rate-limit.refresh-per-minute:30}") int refreshLimit) {
        this.objectMapper = objectMapper;
        this.meterRegistry = meterRegistry;
        this.clientIpResolver = clientIpResolver;
        this.clock = clock;
        this.loginLimit = loginLimit;
        this.refreshLimit = refreshLimit;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        if (!"POST".equalsIgnoreCase(request.getMethod())) {
            return true;
        }
        String path = request.getRequestURI();
        return !LOGIN_PATH.equals(path) && !REFRESH_PATH.equals(path);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        String endpoint = request.getRequestURI();
        int limit = LOGIN_PATH.equals(endpoint) ? loginLimit : refreshLimit;
        Instant now = clock.instant();
        String key = endpoint + "|" + clientIpResolver.resolve(request);
        if (windows.size() >= MAX_TRACKED_KEYS) {
            windows.entrySet().removeIf(entry -> expired(entry.getValue(), now));
            if (windows.size() >= MAX_TRACKED_KEYS && !windows.containsKey(key)) {
                writeRateLimitProblem(response, WINDOW.toSeconds());
                meterRegistry.counter("opspilot.auth.rate_limited", "endpoint", endpoint,
                        "reason", "capacity").increment();
                return;
            }
        }

        CounterWindow window = windows.compute(key, (ignored, existing) -> {
            if (existing == null || expired(existing, now)) {
                return new CounterWindow(now, 1);
            }
            return new CounterWindow(existing.start(), existing.count() + 1);
        });

        if (window.count() > limit) {
            long retryAfter = Math.max(1, WINDOW.minus(Duration.between(window.start(), now)).toSeconds());
            writeRateLimitProblem(response, retryAfter);
            meterRegistry.counter("opspilot.auth.rate_limited", "endpoint", endpoint).increment();
            return;
        }

        filterChain.doFilter(request, response);
        if (response.getStatus() == HttpStatus.UNAUTHORIZED.value() && LOGIN_PATH.equals(endpoint)) {
            meterRegistry.counter("opspilot.auth.login.failures").increment();
        }
    }

    private boolean expired(CounterWindow window, Instant now) {
        return !now.isBefore(window.start().plus(WINDOW));
    }

    private void writeRateLimitProblem(HttpServletResponse response, long retryAfter) throws IOException {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.TOO_MANY_REQUESTS,
                "Too many authentication attempts. Try again later.");
        problem.setTitle(HttpStatus.TOO_MANY_REQUESTS.getReasonPhrase());
        problem.setType(URI.create("about:blank"));
        problem.setProperty("code", "rate_limited");
        problem.setProperty("correlationId", MDC.get("correlationId"));
        response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.setHeader(HttpHeaders.RETRY_AFTER, Long.toString(retryAfter));
        objectMapper.writeValue(response.getOutputStream(), problem);
    }

    private record CounterWindow(Instant start, int count) {
    }
}

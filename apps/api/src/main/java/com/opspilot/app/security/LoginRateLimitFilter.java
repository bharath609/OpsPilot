package com.opspilot.app.security;

import tools.jackson.databind.ObjectMapper;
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

/**
 * Fixed-window rate limit for credential endpoints. Account lockout in
 * {@code AuthService} protects individual accounts; this filter protects the
 * endpoint from a single source. The backing {@link RateLimitStore} is either
 * local or Redis-backed so several replicas can share counters.
 */
public class LoginRateLimitFilter extends OncePerRequestFilter {

    private static final String LOGIN_PATH = "/api/v1/auth/login";
    private static final String REFRESH_PATH = "/api/v1/auth/refresh";
    private static final String MFA_VERIFY_PATH = "/api/v1/auth/mfa/verify";
    private static final String MFA_ENROLL_START_PATH = "/api/v1/auth/mfa/enroll/start";
    private static final String MFA_ENROLL_COMPLETE_PATH = "/api/v1/auth/mfa/enroll/complete";
    private static final String OIDC_START_PATH = "/api/v1/auth/oidc/start";
    private static final String OIDC_LINK_START_PATH = "/api/v1/auth/oidc/link/start";
    private static final String OIDC_EXCHANGE_PATH = "/api/v1/auth/oidc/exchange";
    private static final String STEP_UP_PATH = "/api/v1/auth/step-up";
    private static final Duration WINDOW = Duration.ofMinutes(1);

    private final ObjectMapper objectMapper;
    private final MeterRegistry meterRegistry;
    private final ClientIpResolver clientIpResolver;
    private final RateLimitStore rateLimitStore;
    private final Clock clock;
    private final int loginLimit;
    private final int refreshLimit;
    private final int mfaLimit;
    private final int oidcLimit;

    public LoginRateLimitFilter(ObjectMapper objectMapper, MeterRegistry meterRegistry,
                                ClientIpResolver clientIpResolver, RateLimitStore rateLimitStore,
                                Clock clock,
                                @Value("${opspilot.auth.rate-limit.login-per-minute:10}") int loginLimit,
                                @Value("${opspilot.auth.rate-limit.refresh-per-minute:30}") int refreshLimit,
                                @Value("${opspilot.auth.rate-limit.mfa-per-minute:10}") int mfaLimit,
                                @Value("${opspilot.auth.rate-limit.oidc-per-minute:20}") int oidcLimit) {
        this.objectMapper = objectMapper;
        this.meterRegistry = meterRegistry;
        this.clientIpResolver = clientIpResolver;
        this.rateLimitStore = rateLimitStore;
        this.clock = clock;
        this.loginLimit = loginLimit;
        this.refreshLimit = refreshLimit;
        this.mfaLimit = mfaLimit;
        this.oidcLimit = oidcLimit;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI();
        // OIDC start is a GET that writes a state row; exchange is a POST that
        // mints a session. Both are credential-adjacent and rate limited.
        if (OIDC_START_PATH.equals(path) || OIDC_LINK_START_PATH.equals(path)
                || OIDC_EXCHANGE_PATH.equals(path)) {
            return false;
        }
        if (!"POST".equalsIgnoreCase(request.getMethod())) {
            return true;
        }
        return !LOGIN_PATH.equals(path) && !REFRESH_PATH.equals(path)
                && !MFA_VERIFY_PATH.equals(path)
                && !MFA_ENROLL_START_PATH.equals(path)
                && !MFA_ENROLL_COMPLETE_PATH.equals(path)
                && !STEP_UP_PATH.equals(path);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        String endpoint = request.getRequestURI();
        int limit = LOGIN_PATH.equals(endpoint) ? loginLimit
                : REFRESH_PATH.equals(endpoint) ? refreshLimit
                : OIDC_START_PATH.equals(endpoint) || OIDC_LINK_START_PATH.equals(endpoint)
                        || OIDC_EXCHANGE_PATH.equals(endpoint)
                        ? oidcLimit : mfaLimit;        Instant now = clock.instant();
        String key = endpoint + "|" + clientIpResolver.resolve(request);

        RateLimitStore.Counter counter = rateLimitStore.increment(key, WINDOW);
        if (counter.count() > limit) {
            long retryAfter = Math.max(1,
                    WINDOW.minus(Duration.between(counter.start(), now)).toSeconds());
            writeRateLimitProblem(response, retryAfter);
            meterRegistry.counter("opspilot.auth.rate_limited", "endpoint", endpoint).increment();
            return;
        }

        filterChain.doFilter(request, response);
        if (response.getStatus() == HttpStatus.UNAUTHORIZED.value() && LOGIN_PATH.equals(endpoint)) {
            meterRegistry.counter("opspilot.auth.login.failures").increment();
        }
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
}

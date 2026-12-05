package com.opspilot.app.security;

import tools.jackson.databind.ObjectMapper;
import com.opspilot.common.idempotency.IdempotencyRecord;
import com.opspilot.common.idempotency.IdempotencyRepository;
import com.opspilot.common.tenant.TenantContext;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.ContentCachingRequestWrapper;
import org.springframework.web.util.ContentCachingResponseWrapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Opt-in idempotency for state-changing API calls. When a caller sends an
 * Idempotency-Key, a completed response is replayed instead of re-executing
 * the command; concurrent reuse of an unfinished key is rejected with 409.
 */
public class IdempotencyFilter extends OncePerRequestFilter {

    private static final Set<String> MUTATING = Set.of("POST", "PUT", "PATCH", "DELETE");
    private static final String HEADER = "Idempotency-Key";

    private final IdempotencyRepository repository;
    private final ObjectMapper objectMapper;

    public IdempotencyFilter(IdempotencyRepository repository, ObjectMapper objectMapper) {
        this.repository = repository;
        this.objectMapper = objectMapper;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String uri = request.getRequestURI();
        return !MUTATING.contains(request.getMethod())
                || !uri.startsWith("/api/v1/")
                || uri.startsWith("/api/v1/auth/")
                || request.getHeader(HEADER) == null
                || request.getHeader(HEADER).isBlank();
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        UUID tenantId = TenantContext.get();
        if (tenantId == null) {
            filterChain.doFilter(request, response);
            return;
        }
        String key = request.getHeader(HEADER);
        String endpoint = request.getMethod() + " " + request.getRequestURI();
        Optional<IdempotencyRecord> existing =
                repository.findByTenantIdAndEndpointAndIdempotencyKey(tenantId, endpoint, key);
        if (existing.isPresent() && existing.get().getResponseStatus() != null) {
            IdempotencyRecord record = existing.get();
            response.setStatus(record.getResponseStatus());
            response.setContentType(record.getContentType() == null
                    ? MediaType.APPLICATION_JSON_VALUE : record.getContentType());
            response.setHeader("Idempotent-Replayed", "true");
            response.getOutputStream().write(record.getResponseBody().getBytes(StandardCharsets.UTF_8));
            return;
        }
        if (existing.isPresent()) {
            writeProblem(response, HttpStatus.CONFLICT, "idempotency_in_progress",
                    "A request with this Idempotency-Key is already in progress");
            return;
        }

        ContentCachingRequestWrapper wrappedRequest = new ContentCachingRequestWrapper(request, 1024 * 1024);
        ContentCachingResponseWrapper wrappedResponse = new ContentCachingResponseWrapper(response);
        filterChain.doFilter(wrappedRequest, wrappedResponse);

        int status = wrappedResponse.getStatus();
        String body = new String(wrappedResponse.getContentAsByteArray(), StandardCharsets.UTF_8);
        if (status < 500) {
            String requestHash = sha256(request.getMethod() + endpoint + bodyHash(wrappedRequest));
            IdempotencyRecord record = new IdempotencyRecord(tenantId, key, endpoint, requestHash,
                    Instant.now());
            record.complete(status, body, wrappedResponse.getContentType());
            try {
                repository.save(record);
            } catch (RuntimeException ignored) {
                // A concurrent request won the unique constraint; the response is already produced.
            }
        }
        wrappedResponse.copyBodyToResponse();
    }

    private String bodyHash(ContentCachingRequestWrapper request) {
        return sha256(new String(request.getContentAsByteArray(), StandardCharsets.UTF_8));
    }

    private String sha256(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return java.util.HexFormat.of().formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    private void writeProblem(HttpServletResponse response, HttpStatus status, String code,
                              String detail) throws IOException {
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        objectMapper.writeValue(response.getOutputStream(), Map.of(
                "type", "about:blank",
                "title", status.getReasonPhrase(),
                "status", status.value(),
                "code", code,
                "detail", detail));
    }
}

package com.opspilot.app.security;

import com.opspilot.common.error.ApiException;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Defence in depth for cookie-authenticated endpoints. Browsers send Origin on
 * cross-site POSTs, so refresh/logout reject unexpected origins in addition to
 * the SameSite=Strict cookie.
 */
@Component
public class OriginGuard {

    private final Set<String> allowedOrigins;

    public OriginGuard(@Value("${opspilot.web.allowed-origins:http://localhost:5173,http://localhost:8080}")
                       String allowedOrigins) {
        this.allowedOrigins = Arrays.stream(allowedOrigins.split(","))
                .map(String::trim)
                .filter(origin -> !origin.isEmpty())
                .collect(Collectors.toUnmodifiableSet());
    }

    public void check(HttpServletRequest request) {
        String origin = request.getHeader(HttpHeaders.ORIGIN);
        if (origin != null && !origin.isBlank() && !allowedOrigins.contains(origin)) {
            throw ApiException.forbidden("Origin is not allowed");
        }
    }
}

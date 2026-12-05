package com.opspilot.app.security;

import com.opspilot.common.error.ApiException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;

/**
 * Double-submit CSRF protection for the cookie-authenticated refresh and logout
 * endpoints. The token cookie is deliberately readable by the SPA (it is not a
 * bearer credential) while the refresh cookie remains HttpOnly, so a cross-site
 * request cannot both read the token and replay the refresh cookie.
 */
@Component
public class CsrfTokenService {

    public static final String COOKIE = "opspilot_csrf";
    public static final String HEADER = "X-CSRF-Token";
    private static final Duration MAX_AGE = Duration.ofDays(30);

    private final SecureRandom random = new SecureRandom();
    private final boolean cookieSecure;

    public CsrfTokenService(@Value("${opspilot.auth.cookie-secure:false}") boolean cookieSecure) {
        this.cookieSecure = cookieSecure;
    }

    /** Issues a fresh token, writes the readable cookie, and returns the value. */
    public String issue(HttpServletResponse response) {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        ResponseCookie cookie = ResponseCookie.from(COOKIE, token)
                .httpOnly(false)
                .secure(cookieSecure)
                .sameSite("Strict")
                .path("/")
                .maxAge(MAX_AGE)
                .build();
        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
        return token;
    }

    /** Clears the token cookie on logout. */
    public void clear(HttpServletResponse response) {
        ResponseCookie cookie = ResponseCookie.from(COOKIE, "")
                .httpOnly(false)
                .secure(cookieSecure)
                .sameSite("Strict")
                .path("/")
                .maxAge(Duration.ZERO)
                .build();
        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
    }

    /**
     * Rejects the request unless the header token matches the cookie token.
     * Constant-time comparison avoids leaking the token through timing.
     */
    public void check(HttpServletRequest request) {
        String cookieToken = cookieValue(request);
        String headerToken = request.getHeader(HEADER);
        if (cookieToken == null || headerToken == null || cookieToken.isBlank()
                || headerToken.isBlank()) {
            throw ApiException.forbidden("CSRF token is missing");
        }
        boolean matches = MessageDigest.isEqual(cookieToken.getBytes(StandardCharsets.UTF_8),
                headerToken.getBytes(StandardCharsets.UTF_8));
        if (!matches) {
            throw ApiException.forbidden("CSRF token is invalid");
        }
    }

    private String cookieValue(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return null;
        }
        for (Cookie cookie : cookies) {
            if (COOKIE.equals(cookie.getName())) {
                return cookie.getValue();
            }
        }
        return null;
    }
}

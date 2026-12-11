package com.opspilot.app.security;

import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

import java.time.Duration;

/** Writes and clears the browser session cookies in one place. */
@Component
public class SessionCookies {

    public static final String REFRESH_COOKIE = "opspilot_rt";
    private static final Duration REFRESH_TTL = Duration.ofDays(30);
    private static final String REFRESH_PATH = "/api/v1/auth";

    private final boolean secure;

    public SessionCookies(@Value("${opspilot.auth.cookie-secure:false}") boolean secure) {
        this.secure = secure;
    }

    public void setRefresh(HttpServletResponse response, String token) {
        ResponseCookie cookie = ResponseCookie.from(REFRESH_COOKIE, token)
                .httpOnly(true)
                .secure(secure)
                .sameSite("Strict")
                .path(REFRESH_PATH)
                .maxAge(REFRESH_TTL)
                .build();
        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
    }

    public void clearRefresh(HttpServletResponse response) {
        ResponseCookie cookie = ResponseCookie.from(REFRESH_COOKIE, "")
                .httpOnly(true).secure(secure).sameSite("Strict")
                .path(REFRESH_PATH).maxAge(Duration.ZERO).build();
        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
    }

    public boolean isSecure() {
        return secure;
    }
}

package com.opspilot.app.config;

import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Refuses to start with development defaults when the {@code prod} profile is
 * active. This turns a misconfigured deployment into a startup failure instead
 * of a silently insecure service.
 */
@Component
@Profile({"prod", "production"})
public class ProductionConfigGuard implements InitializingBean {

    private static final String[] DEVELOPMENT_MARKERS = {
            "change-me", "change_me", "local-development", "localhost"
    };

    private final String jwtSecret;
    private final boolean cookieSecure;
    private final boolean seedEnabled;
    private final String allowedOrigins;
    private final String databaseUrl;

    public ProductionConfigGuard(
            @Value("${opspilot.jwt.secret}") String jwtSecret,
            @Value("${opspilot.auth.cookie-secure:true}") boolean cookieSecure,
            @Value("${opspilot.seed.enabled:false}") boolean seedEnabled,
            @Value("${opspilot.web.allowed-origins:}") String allowedOrigins,
            @Value("${spring.datasource.url:}") String databaseUrl) {
        this.jwtSecret = jwtSecret;
        this.cookieSecure = cookieSecure;
        this.seedEnabled = seedEnabled;
        this.allowedOrigins = allowedOrigins;
        this.databaseUrl = databaseUrl;
    }

    @Override
    public void afterPropertiesSet() {
        List<String> problems = new ArrayList<>();
        if (jwtSecret == null || jwtSecret.getBytes(java.nio.charset.StandardCharsets.UTF_8).length < 32) {
            problems.add("OPSPILOT_JWT_SECRET must be at least 32 bytes");
        } else if (containsDevelopmentMarker(jwtSecret)) {
            problems.add("OPSPILOT_JWT_SECRET still contains a development default");
        }
        if (!cookieSecure) {
            problems.add("OPSPILOT_COOKIE_SECURE must be true behind HTTPS");
        }
        if (seedEnabled) {
            problems.add("OPSPILOT_SEED must be false outside demos");
        }
        if (allowedOrigins == null || allowedOrigins.isBlank()) {
            problems.add("OPSPILOT_ALLOWED_ORIGINS must name the public origin");
        } else if (containsDevelopmentMarker(allowedOrigins)) {
            problems.add("OPSPILOT_ALLOWED_ORIGINS must not contain a local development origin");
        }
        if (databaseUrl != null && databaseUrl.contains("jdbc:h2:")) {
            problems.add("the prod profile requires PostgreSQL, not H2");
        }
        if (!problems.isEmpty()) {
            throw new IllegalStateException("Unsafe production configuration:\n - "
                    + String.join("\n - ", problems));
        }
    }

    private boolean containsDevelopmentMarker(String value) {
        String lower = value.toLowerCase(java.util.Locale.ROOT);
        for (String marker : DEVELOPMENT_MARKERS) {
            if (lower.contains(marker)) {
                return true;
            }
        }
        return false;
    }
}

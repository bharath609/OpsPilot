package com.opspilot.app.config;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProductionConfigGuardTest {

    private static final String SAFE_SECRET =
            "9f4c1d7a2b8e5f60314c9d2a7e8b5f104c3d6a9e2b7f5081c4d9a6e3b2f7c0d5";

    @Test
    void acceptsASafeProductionConfiguration() {
        ProductionConfigGuard guard = new ProductionConfigGuard(SAFE_SECRET, true, false,
                "https://opspilot.example.com", "jdbc:postgresql://postgres:5432/opspilot");
        assertDoesNotThrow(guard::afterPropertiesSet);
    }

    @Test
    void rejectsDevelopmentDefaults() {
        ProductionConfigGuard guard = new ProductionConfigGuard(
                "opspilot-local-development-signing-key-change-me-please", false, true,
                "http://localhost:5173", "jdbc:h2:mem:guard-test");
        IllegalStateException failure = assertThrows(IllegalStateException.class,
                guard::afterPropertiesSet);
        String message = failure.getMessage();
        assertTrue(message.contains("OPSPILOT_JWT_SECRET"));
        assertTrue(message.contains("OPSPILOT_COOKIE_SECURE"));
        assertTrue(message.contains("OPSPILOT_SEED"));
        assertTrue(message.contains("OPSPILOT_ALLOWED_ORIGINS"));
        assertTrue(message.contains("PostgreSQL"));
    }
}

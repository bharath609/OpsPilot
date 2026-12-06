package com.opspilot.identity.mfa;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TotpServiceTest {

    private final TotpService totp = new TotpService();

    @Test
    void matchesTheRfc6238Sha1VectorWithSixDigits() {
        String secret = TotpService.base32Encode(
                "12345678901234567890".getBytes(StandardCharsets.US_ASCII));
        assertEquals("GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ", secret);
        assertEquals("287082", totp.generateCode(secret, Instant.ofEpochSecond(59)));
        assertTrue(totp.verify(secret, "287082", Instant.ofEpochSecond(59)));
        assertTrue(totp.verify(secret, "287082", Instant.ofEpochSecond(60)),
                "one step of clock skew is accepted");
        assertFalse(totp.verify(secret, "000000", Instant.ofEpochSecond(59)));
    }

    @Test
    void rejectsMalformedCodes() {
        String secret = totp.generateSecret();
        assertFalse(totp.verify(secret, "", Instant.now()));
        assertFalse(totp.verify(secret, "abcdef", Instant.now()));
        assertFalse(totp.verify(secret, "12345", Instant.now()));
        assertFalse(totp.verify(null, "123456", Instant.now()));
    }

    @Test
    void generatesDistinctSecretsAndUris() {
        String first = totp.generateSecret();
        String second = totp.generateSecret();
        assertNotEquals(first, second);
        String uri = totp.otpauthUri("OpsPilot", "admin@acme.test", first);
        assertTrue(uri.startsWith("otpauth://totp/OpsPilot%3Aadmin%40acme.test?"));
        assertTrue(uri.contains("secret=" + first));
        assertTrue(uri.contains("digits=6"));
    }
}

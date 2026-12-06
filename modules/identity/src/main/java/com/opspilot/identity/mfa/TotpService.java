package com.opspilot.identity.mfa;

import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.ByteArrayOutputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Locale;

/**
 * RFC 6238 TOTP with the customary six-digit, thirty-second defaults. The
 * implementation is intentionally dependency-free so the identity module does
 * not depend on a web or QR-code library.
 */
@Component
public class TotpService {

    private static final String ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";
    private static final String HMAC_ALGORITHM = "HmacSHA1";
    private static final int DIGITS = 6;
    private static final int PERIOD_SECONDS = 30;
    private static final int SECRET_BYTES = 20;
    private static final SecureRandom RANDOM = new SecureRandom();

    /** Generates a 160-bit Base32 secret suitable for authenticator apps. */
    public String generateSecret() {
        byte[] bytes = new byte[SECRET_BYTES];
        RANDOM.nextBytes(bytes);
        return base32Encode(bytes);
    }

    /** Builds the standard otpauth:// URI used by authenticator apps. */
    public String otpauthUri(String issuer, String accountName, String secret) {
        String label = encode(issuer + ":" + accountName);
        return "otpauth://totp/" + label
                + "?secret=" + encode(secret)
                + "&issuer=" + encode(issuer)
                + "&algorithm=SHA1&digits=" + DIGITS + "&period=" + PERIOD_SECONDS;
    }

    /** Returns the current six-digit code. Exposed for deterministic tests. */
    public String generateCode(String secret, Instant now) {
        return generateCode(secret, now.getEpochSecond() / PERIOD_SECONDS);
    }

    /**
     * Accepts the current step and one step either side, tolerating small
     * clock skew between the server and the authenticator.
     */
    public boolean verify(String secret, String code, Instant now) {
        if (secret == null || secret.isBlank() || code == null) {
            return false;
        }
        String normalized = code.replaceAll("\\s", "");
        if (!normalized.matches("\\d{" + DIGITS + "}")) {
            return false;
        }
        long counter = now.getEpochSecond() / PERIOD_SECONDS;
        byte[] presented = normalized.getBytes(StandardCharsets.US_ASCII);
        for (long offset = -1; offset <= 1; offset++) {
            String expected = generateCode(secret, counter + offset);
            if (MessageDigest.isEqual(expected.getBytes(StandardCharsets.US_ASCII), presented)) {
                return true;
            }
        }
        return false;
    }

    private String generateCode(String secret, long counter) {
        byte[] key = base32Decode(secret);
        byte[] data = new byte[8];
        long value = counter;
        for (int index = 7; index >= 0; index--) {
            data[index] = (byte) (value & 0xff);
            value >>>= 8;
        }
        try {
            Mac mac = Mac.getInstance(HMAC_ALGORITHM);
            mac.init(new SecretKeySpec(key, HMAC_ALGORITHM));
            byte[] hash = mac.doFinal(data);
            int offset = hash[hash.length - 1] & 0x0f;
            int binary = ((hash[offset] & 0x7f) << 24)
                    | ((hash[offset + 1] & 0xff) << 16)
                    | ((hash[offset + 2] & 0xff) << 8)
                    | (hash[offset + 3] & 0xff);
            int otp = binary % 1_000_000;
            return String.format(Locale.ROOT, "%06d", otp);
        } catch (Exception ex) {
            throw new IllegalStateException("Unable to compute a TOTP code", ex);
        }
    }

    static String base32Encode(byte[] data) {
        StringBuilder result = new StringBuilder((data.length * 8 + 4) / 5);
        int buffer = 0;
        int bitsLeft = 0;
        for (byte current : data) {
            buffer = (buffer << 8) | (current & 0xff);
            bitsLeft += 8;
            while (bitsLeft >= 5) {
                result.append(ALPHABET.charAt((buffer >> (bitsLeft - 5)) & 0x1f));
                bitsLeft -= 5;
            }
            buffer = bitsLeft == 0 ? 0 : buffer & ((1 << bitsLeft) - 1);
        }
        if (bitsLeft > 0) {
            result.append(ALPHABET.charAt((buffer << (5 - bitsLeft)) & 0x1f));
        }
        return result.toString();
    }

    static byte[] base32Decode(String input) {
        String normalized = input.replace("=", "").replace(" ", "").toUpperCase(Locale.ROOT);
        ByteArrayOutputStream output = new ByteArrayOutputStream(normalized.length() * 5 / 8);
        int buffer = 0;
        int bitsLeft = 0;
        for (int index = 0; index < normalized.length(); index++) {
            int value = ALPHABET.indexOf(normalized.charAt(index));
            if (value < 0) {
                throw new IllegalArgumentException("Invalid Base32 character");
            }
            buffer = (buffer << 5) | value;
            bitsLeft += 5;
            if (bitsLeft >= 8) {
                output.write((buffer >> (bitsLeft - 8)) & 0xff);
                bitsLeft -= 8;
                buffer = bitsLeft == 0 ? 0 : buffer & ((1 << bitsLeft) - 1);
            }
        }
        return output.toByteArray();
    }

    private String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }
}

package com.opspilot.common.pagination;

import com.opspilot.common.error.ApiException;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;

/**
 * Opaque keyset cursor: (updatedAt, id) encoded as URL-safe base64. Keyset
 * pagination avoids offset drift on busy queues.
 */
public final class CursorCodec {

    private CursorCodec() {
    }

    public static String encode(Instant timestamp, UUID id) {
        String raw = timestamp.toString() + "|" + id;
        return Base64.getUrlEncoder().withoutPadding()
                .encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }

    public static Cursor decode(String cursor) {
        try {
            String raw = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8);
            String[] parts = raw.split("\\|", 2);
            return new Cursor(Instant.parse(parts[0]), UUID.fromString(parts[1]));
        } catch (RuntimeException ex) {
            throw ApiException.badRequest("Invalid pagination cursor");
        }
    }

    public record Cursor(Instant timestamp, UUID id) {
    }
}

package com.opspilot.audit.api;

import com.opspilot.common.pagination.CursorPage;

import java.time.Instant;
import java.util.UUID;

public interface AuditQueryApi {

    CursorPage<AuditView> list(UUID tenantId, Instant before, int limit);

    record AuditView(UUID id, UUID actorId, String action, String entityType, UUID entityId,
                     String summary, String beforeHash, String afterHash, String prevHash, String hash,
                     String correlationId, Instant occurredAt) {
    }
}

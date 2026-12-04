package com.opspilot.audit.api;

import com.opspilot.audit.domain.AuditEvent;
import com.opspilot.audit.repo.AuditEventRepository;
import com.opspilot.common.pagination.CursorCodec;
import com.opspilot.common.pagination.CursorPage;
import com.opspilot.common.security.CurrentUser;
import com.opspilot.common.security.CurrentUserContext;
import com.opspilot.common.tenant.TenantContext;
import org.slf4j.MDC;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

/**
 * Records business/security audit entries in the caller's transaction and
 * chains them with SHA-256 so deletion or edits are detectable.
 */
@Service
public class AuditService implements AuditQueryApi {

    private static final String GENESIS = "0000000000000000000000000000000000000000000000000000000000000000";

    private final AuditEventRepository events;
    private final Clock clock;

    public AuditService(AuditEventRepository events, Clock clock) {
        this.events = events;
        this.clock = clock;
    }

    @Transactional
    public void record(String action, String entityType, UUID entityId, String summary) {
        UUID tenantId = TenantContext.require();
        CurrentUser actor = CurrentUserContext.get();
        record(tenantId, actor == null ? null : actor.id(), action, entityType, entityId, summary);
    }

    /** Explicit-tenant overload for schedulers running without a request context. */
    @Transactional
    public void record(UUID tenantId, String action, String entityType, UUID entityId, String summary) {
        record(tenantId, null, action, entityType, entityId, summary);
    }

    private void record(UUID tenantId, UUID actorId, String action, String entityType, UUID entityId,
                        String summary) {
        Instant now = clock.instant();
        String prevHash = events.findTopByTenantIdOrderByOccurredAtDesc(tenantId)
                .map(AuditEvent::getHash)
                .orElse(GENESIS);

        String material = prevHash + "|" + tenantId + "|" + (actorId == null ? "system" : actorId)
                + "|" + action + "|" + entityType + "|" + entityId + "|" + now + "|" + summary;
        String hash = sha256(material);

        events.save(new AuditEvent(tenantId, actorId, action, entityType,
                entityId, summary, null, hash, prevHash, hash, MDC.get("correlationId"), MDC.get("clientIp"), now));
    }

    @Override
    @Transactional(readOnly = true)
    public CursorPage<AuditView> list(UUID tenantId, Instant before, int limit) {
        int bounded = Math.max(1, Math.min(limit, 200));
        var pageable = PageRequest.of(0, bounded + 1);
        List<AuditEvent> rows = before == null
                ? events.findByTenantIdOrderByOccurredAtDesc(tenantId, pageable)
                : events.findByTenantIdAndOccurredAtLessThanOrderByOccurredAtDesc(tenantId, before, pageable);
        boolean hasMore = rows.size() > bounded;
        List<AuditEvent> body = hasMore ? rows.subList(0, bounded) : rows;
        String next = hasMore && !body.isEmpty()
                ? CursorCodec.encode(body.get(body.size() - 1).getOccurredAt(), body.get(body.size() - 1).getId())
                : null;
        return new CursorPage<>(body.stream().map(this::toView).toList(), next);
    }

    private AuditView toView(AuditEvent event) {
        return new AuditView(event.getId(), event.getActorId(), event.getAction(), event.getEntityType(),
                event.getEntityId(), event.getSummary(), event.getBeforeHash(), event.getAfterHash(),
                event.getPrevHash(), event.getHash(), event.getCorrelationId(), event.getOccurredAt());
    }

    private String sha256(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }
}

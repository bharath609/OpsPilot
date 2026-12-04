package com.opspilot.app.web;

import com.opspilot.audit.api.AuditQueryApi;
import com.opspilot.common.error.ApiException;
import com.opspilot.common.pagination.CursorCodec;
import com.opspilot.common.pagination.CursorPage;
import com.opspilot.common.security.CurrentUserContext;
import com.opspilot.common.tenant.TenantContext;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;

@RestController
@RequestMapping("/api/v1")
public class AuditController {

    private final AuditQueryApi audit;

    public AuditController(AuditQueryApi audit) {
        this.audit = audit;
    }

    @GetMapping("/audit-events")
    public CursorPage<AuditQueryApi.AuditView> list(
            @RequestParam(required = false) String cursor,
            @RequestParam(required = false) String before,
            @RequestParam(defaultValue = "50") int limit) {
        if (!CurrentUserContext.require().hasPermission("audit:read")) {
            throw ApiException.forbidden("You are not allowed to read the audit trail");
        }
        Instant beforeInstant = null;
        if (cursor != null && !cursor.isBlank()) {
            beforeInstant = CursorCodec.decode(cursor).timestamp();
        } else if (before != null && !before.isBlank()) {
            try {
                beforeInstant = Instant.parse(before);
            } catch (RuntimeException ex) {
                throw ApiException.badRequest("before must be an ISO-8601 instant");
            }
        }
        return audit.list(TenantContext.require(), beforeInstant, limit);
    }
}

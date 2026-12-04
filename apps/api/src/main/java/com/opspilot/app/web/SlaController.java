package com.opspilot.app.web;

import com.opspilot.common.error.ApiException;
import com.opspilot.common.security.CurrentUser;
import com.opspilot.common.security.CurrentUserContext;
import com.opspilot.common.tenant.TenantContext;
import com.opspilot.sla.api.SlaQueryApi;
import com.opspilot.sla.api.SlaService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
public class SlaController {

    private final SlaService slaService;
    private final SlaQueryApi slaQuery;

    public SlaController(SlaService slaService, SlaQueryApi slaQuery) {
        this.slaService = slaService;
        this.slaQuery = slaQuery;
    }

    @GetMapping("/sla-policies")
    public List<SlaQueryApi.PolicyView> policies() {
        requireRead();
        return slaService.policies(TenantContext.require());
    }

    @PostMapping("/sla-policies")
    public SlaQueryApi.PolicyView createPolicy(@RequestBody PolicyRequest request) {
        requireManage();
        return slaService.createPolicy(TenantContext.require(), request.name(), request.kind(),
                request.priority(), request.responseMinutes(), request.resolutionMinutes(),
                request.calendarId());
    }

    @PutMapping("/sla-policies/{id}")
    public SlaQueryApi.PolicyView updatePolicy(@PathVariable UUID id,
                                               @RequestBody PolicyUpdateRequest request) {
        requireManage();
        return slaService.updatePolicy(TenantContext.require(), id, request.name(),
                request.responseMinutes(), request.resolutionMinutes(), request.active());
    }

    @GetMapping("/sla-calendars")
    public List<SlaService.CalendarView> calendars() {
        requireRead();
        return slaService.calendars(TenantContext.require());
    }

    @GetMapping("/sla/clocks")
    public List<SlaQueryApi.ClockView> clocks(@RequestParam(defaultValue = "50") int limit) {
        requireRead();
        return slaService.clocks(TenantContext.require(), limit);
    }

    @GetMapping("/sla/stats")
    public SlaQueryApi.SlaStats stats() {
        requireRead();
        return slaQuery.stats(TenantContext.require());
    }

    private void requireRead() {
        CurrentUser user = CurrentUserContext.require();
        if (!user.hasPermission("report:read") && !user.hasPermission("sla:manage")) {
            throw ApiException.forbidden("You are not allowed to view SLA configuration");
        }
    }

    private void requireManage() {
        if (!CurrentUserContext.require().hasPermission("sla:manage")) {
            throw ApiException.forbidden("You are not allowed to manage SLA policies");
        }
    }

    public record PolicyRequest(String name, String kind, String priority, long responseMinutes,
                                long resolutionMinutes, UUID calendarId) {
    }

    public record PolicyUpdateRequest(String name, long responseMinutes, long resolutionMinutes,
                                      boolean active) {
    }
}

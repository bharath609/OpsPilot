package com.opspilot.app.web;

import com.opspilot.common.error.ApiException;
import com.opspilot.common.pagination.CursorPage;
import com.opspilot.common.security.CurrentUser;
import com.opspilot.common.security.CurrentUserContext;
import com.opspilot.common.tenant.TenantContext;
import com.opspilot.notification.api.NotificationService;
import com.opspilot.sla.api.SlaQueryApi;
import com.opspilot.ticketing.api.TicketingDtos.TicketFilter;
import com.opspilot.ticketing.api.TicketingDtos.TicketSummary;
import com.opspilot.ticketing.api.TicketQueryApi;
import com.opspilot.ticketing.api.TicketService;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/reports")
public class ReportController {

    private final TicketQueryApi tickets;
    private final TicketService ticketService;
    private final SlaQueryApi sla;
    private final NotificationService notifications;

    public ReportController(TicketQueryApi tickets, TicketService ticketService, SlaQueryApi sla,
                            NotificationService notifications) {
        this.tickets = tickets;
        this.ticketService = ticketService;
        this.sla = sla;
        this.notifications = notifications;
    }

    @GetMapping("/dashboard")
    public DashboardResponse dashboard() {
        CurrentUser user = CurrentUserContext.require();
        UUID tenantId = TenantContext.require();
        long unread = notifications.unreadCount(tenantId, user.id());
        if (user.hasPermission("report:read")) {
            return new DashboardResponse(tickets.stats(tenantId), sla.stats(tenantId),
                    tickets.recent(tenantId, 6), unread, List.of());
        }
        CursorPage<TicketSummary> mine = ticketService.list(
                new TicketFilter(null, null, null, null, null, null, true), null, 6);
        return new DashboardResponse(null, null, List.of(), unread, mine.items());
    }

    @GetMapping("/sla")
    public SlaReport slaReport() {
        requireReportRead();
        UUID tenantId = TenantContext.require();
        return new SlaReport(sla.stats(tenantId), sla.clocks(tenantId, 100));
    }

    @GetMapping(value = "/sla/export", produces = "text/csv")
    public ResponseEntity<byte[]> exportSla() {
        requireReportRead();
        UUID tenantId = TenantContext.require();
        SlaQueryApi.SlaStats stats = sla.stats(tenantId);
        StringBuilder csv = new StringBuilder();
        csv.append("metric,value\n");
        csv.append("generated_at,").append(Instant.now()).append('\n');
        csv.append("running,").append(stats.running()).append('\n');
        csv.append("at_risk,").append(stats.atRisk()).append('\n');
        csv.append("breached,").append(stats.breached()).append('\n');
        csv.append("met,").append(stats.met()).append('\n');
        csv.append("compliance_percent,").append(stats.compliancePercent()).append('\n');
        csv.append('\n');
        csv.append("ticket_id,policy,response_state,resolution_state,status,response_due,resolution_due\n");
        for (SlaQueryApi.ClockView clock : sla.clocks(tenantId, 500)) {
            csv.append(clock.ticketId()).append(',')
                    .append(escape(clock.policyName())).append(',')
                    .append(clock.responseState()).append(',')
                    .append(clock.resolutionState()).append(',')
                    .append(clock.status()).append(',')
                    .append(clock.responseDueAt()).append(',')
                    .append(clock.resolutionDueAt()).append('\n');
        }
        byte[] body = csv.toString().getBytes(StandardCharsets.UTF_8);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"opspilot-sla.csv\"")
                .contentType(MediaType.parseMediaType("text/csv"))
                .body(body);
    }

    private void requireReportRead() {
        if (!CurrentUserContext.require().hasPermission("report:read")) {
            throw ApiException.forbidden("You are not allowed to read reports");
        }
    }

    private String escape(String value) {
        if (value == null) {
            return "";
        }
        return value.contains(",") ? "\"" + value.replace("\"", "\"\"") + "\"" : value;
    }

    public record DashboardResponse(TicketQueryApi.TicketStats tickets, SlaQueryApi.SlaStats sla,
                                    List<TicketQueryApi.RecentTicket> recent, long unreadNotifications,
                                    List<TicketSummary> myTickets) {
    }

    public record SlaReport(SlaQueryApi.SlaStats stats, List<SlaQueryApi.ClockView> clocks) {
    }
}

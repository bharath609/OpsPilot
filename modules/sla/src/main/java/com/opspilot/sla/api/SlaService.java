package com.opspilot.sla.api;

import com.opspilot.audit.api.AuditService;
import com.opspilot.common.error.ApiException;
import com.opspilot.common.outbox.OutboxService;
import com.opspilot.common.tenant.TenantContext;
import com.opspilot.notification.api.NotificationService;
import com.opspilot.sla.domain.BusinessCalendar;
import com.opspilot.sla.domain.BusinessCalendarCalculator;
import com.opspilot.sla.domain.Holiday;
import com.opspilot.sla.domain.SlaClock;
import com.opspilot.sla.domain.SlaPolicy;
import com.opspilot.sla.repo.BusinessCalendarRepository;
import com.opspilot.sla.repo.HolidayRepository;
import com.opspilot.sla.repo.SlaClockRepository;
import com.opspilot.sla.repo.SlaPolicyRepository;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@Transactional
public class SlaService implements SlaOperations, SlaQueryApi {

    private static final double WARNING_THRESHOLD = 0.80;

    private final SlaPolicyRepository policies;
    private final SlaClockRepository clocks;
    private final BusinessCalendarRepository calendars;
    private final HolidayRepository holidays;
    private final OutboxService outbox;
    private final AuditService audit;
    private final NotificationService notifications;
    private final ObjectProvider<SlaParticipantDirectory> participants;
    private final Clock clock;

    public SlaService(SlaPolicyRepository policies, SlaClockRepository clocks,
                      BusinessCalendarRepository calendars, HolidayRepository holidays,
                      OutboxService outbox, AuditService audit, NotificationService notifications,
                      ObjectProvider<SlaParticipantDirectory> participants, Clock clock) {
        this.policies = policies;
        this.clocks = clocks;
        this.calendars = calendars;
        this.holidays = holidays;
        this.outbox = outbox;
        this.audit = audit;
        this.notifications = notifications;
        this.participants = participants;
        this.clock = clock;
    }

    // ------------------------------------------------------------------ //
    // Lifecycle (called by ticketing)
    // ------------------------------------------------------------------ //

    @Override
    public void startClock(TicketSnapshot snapshot) {
        if (clocks.findByTenantIdAndTicketId(snapshot.tenantId(), snapshot.ticketId()).isPresent()) {
            return;
        }
        SlaPolicy policy = selectPolicy(snapshot.tenantId(), snapshot.kind(), snapshot.priority());
        BusinessCalendarCalculator calculator = calculator(policy);
        Instant responseDue = calculator.plusMinutes(snapshot.openedAt(), policy.getResponseMinutes());
        Instant resolutionDue = calculator.plusMinutes(snapshot.openedAt(), policy.getResolutionMinutes());
        clocks.save(new SlaClock(snapshot.tenantId(), snapshot.ticketId(), policy.getId(),
                responseDue, resolutionDue, snapshot.openedAt()));
    }

    @Override
    public void markFirstResponse(UUID tenantId, UUID ticketId, Instant at) {
        clocks.findByTenantIdAndTicketId(tenantId, ticketId).ifPresent(clock ->
                clock.markFirstResponse(at, clock.getResponseDueAt()));
    }

    @Override
    public void resolve(UUID tenantId, UUID ticketId, Instant at) {
        clocks.findByTenantIdAndTicketId(tenantId, ticketId).ifPresent(clock -> {
            if (!SlaClock.CANCELLED.equals(clock.getStatus())) {
                clock.resolve(at);
            }
        });
    }

    @Override
    public void pause(UUID tenantId, UUID ticketId, Instant at) {
        clocks.findByTenantIdAndTicketId(tenantId, ticketId).ifPresent(clock -> clock.pause(at));
    }

    @Override
    public void resume(UUID tenantId, UUID ticketId, Instant at) {
        clocks.findByTenantIdAndTicketId(tenantId, ticketId).ifPresent(clock -> {
            if (SlaClock.PAUSED.equals(clock.getStatus()) && clock.getPausedAt() != null) {
                SlaPolicy policy = policies.findById(clock.getPolicyId()).orElse(null);
                if (policy == null) {
                    return;
                }
                BusinessCalendarCalculator calculator = calculator(policy);
                long pausedWorkingMinutes = calculator.elapsedMinutes(clock.getPausedAt(), at);
                Instant newResponse = calculator.plusMinutes(clock.getResponseDueAt(), pausedWorkingMinutes);
                Instant newResolution = calculator.plusMinutes(clock.getResolutionDueAt(), pausedWorkingMinutes);
                clock.resume(at, pausedWorkingMinutes, newResponse, newResolution);
            }
        });
    }

    @Override
    public void reopen(UUID tenantId, UUID ticketId, Instant at) {
        clocks.findByTenantIdAndTicketId(tenantId, ticketId).ifPresent(clock -> {
            SlaPolicy policy = policies.findById(clock.getPolicyId())
                    .orElseThrow(() -> ApiException.conflict("SLA policy missing for clock"));
            BusinessCalendarCalculator calculator = calculator(policy);
            clock.reopen(at, calculator.plusMinutes(at, policy.getResponseMinutes()),
                    calculator.plusMinutes(at, policy.getResolutionMinutes()));
        });
    }

    @Override
    public void cancel(UUID tenantId, UUID ticketId) {
        clocks.findByTenantIdAndTicketId(tenantId, ticketId)
                .ifPresent(existing -> existing.cancel(Instant.now(this.clock)));
    }

    // ------------------------------------------------------------------ //
    // Queries
    // ------------------------------------------------------------------ //

    @Override
    @Transactional(readOnly = true)
    public ClockView clockFor(UUID tenantId, UUID ticketId) {
        return clocks.findByTenantIdAndTicketId(tenantId, ticketId)
                .map(slaClock -> toView(slaClock, Instant.now(this.clock)))
                .orElse(null);
    }

    @Override
    @Transactional(readOnly = true)
    public List<ClockView> clocks(UUID tenantId, int limit) {
        Instant now = Instant.now(clock);
        return clocks.findByTenantIdOrderByCreatedAtDesc(tenantId,
                        PageRequest.of(0, Math.max(1, Math.min(limit, 200))))
                .stream().map(c -> toView(c, now)).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public SlaStats stats(UUID tenantId) {
        Instant now = Instant.now(clock);
        List<ClockView> views = clocks.findByTenantId(tenantId).stream().map(c -> toView(c, now)).toList();
        long running = views.stream().filter(v -> "RUNNING".equals(v.status())).count();
        long atRisk = views.stream().filter(v -> "AT_RISK".equals(v.responseState())
                || "AT_RISK".equals(v.resolutionState())).count();
        long breached = views.stream().filter(v -> "BREACHED".equals(v.status())).count();
        long met = views.stream().filter(v -> "MET".equals(v.status())).count();
        long finished = met + breached;
        double compliance = finished == 0 ? 100.0 : Math.round((met * 10000.0) / finished) / 100.0;
        return new SlaStats(running, atRisk, breached, met, compliance);
    }

    @Override
    @Transactional(readOnly = true)
    public List<PolicyView> policies(UUID tenantId) {
        return policies.findByTenantIdOrderByPriorityAscCreatedAtAsc(tenantId).stream()
                .map(p -> new PolicyView(p.getId(), p.getName(), p.getKind(), p.getPriority(),
                        p.getResponseMinutes(), p.getResolutionMinutes(), p.getCalendarId(), p.isActive()))
                .toList();
    }

    public List<CalendarView> calendars(UUID tenantId) {
        return calendars.findByTenantIdOrderByNameAsc(tenantId).stream()
                .map(c -> new CalendarView(c.getId(), c.getName(), c.getTimezone(),
                        c.getWorkdayStart().toString(), c.getWorkdayEnd().toString(), c.getWorkdays()))
                .toList();
    }

    public CalendarView createCalendar(UUID tenantId, String name, String timezone,
                                       String workdayStart, String workdayEnd, String workdays) {
        BusinessCalendar calendar = calendars.save(new BusinessCalendar(tenantId, name, timezone,
                java.time.LocalTime.parse(workdayStart), java.time.LocalTime.parse(workdayEnd), workdays));
        return new CalendarView(calendar.getId(), calendar.getName(), calendar.getTimezone(),
                calendar.getWorkdayStart().toString(), calendar.getWorkdayEnd().toString(),
                calendar.getWorkdays());
    }

    public PolicyView createPolicy(UUID tenantId, String name, String kind, String priority,
                                   long responseMinutes, long resolutionMinutes, UUID calendarId) {
        if (responseMinutes <= 0 || resolutionMinutes <= 0) {
            throw ApiException.badRequest("SLA targets must be positive");
        }
        UUID resolvedCalendar = calendarId != null ? calendarId
                : calendars.findFirstByTenantIdOrderByCreatedAtAsc(tenantId)
                .orElseThrow(() -> ApiException.badRequest("No business calendar configured"))
                .getId();
        SlaPolicy policy = new SlaPolicy(tenantId, name, kind, priority, responseMinutes, resolutionMinutes,
                resolvedCalendar);
        return toPolicyView(policies.save(policy));
    }

    public PolicyView updatePolicy(UUID tenantId, UUID policyId, String name, long responseMinutes,
                                   long resolutionMinutes, boolean active) {
        SlaPolicy policy = policies.findByTenantIdAndId(tenantId, policyId)
                .orElseThrow(() -> ApiException.notFound("SLA policy not found"));
        policy.update(name, responseMinutes, resolutionMinutes, active);
        return toPolicyView(policy);
    }

    // ------------------------------------------------------------------ //
    // Breach evaluation (scheduler)
    // ------------------------------------------------------------------ //

    @Transactional
    public int evaluate(Instant now) {
        List<SlaClock> active = clocks.findByStatusIn(List.of(SlaClock.RUNNING));
        Map<UUID, SlaPolicy> policyById = policies.findAll().stream()
                .collect(Collectors.toMap(SlaPolicy::getId, Function.identity()));
        int processed = 0;
        for (SlaClock slaClock : active) {
            SlaPolicy policy = policyById.get(slaClock.getPolicyId());
            if (policy == null) {
                continue;
            }
            BusinessCalendarCalculator calculator = calculator(policy);
            processed++;
            evaluateResponse(slaClock, policy, calculator, now);
            evaluateResolution(slaClock, policy, calculator, now);
        }
        return processed;
    }

    private void evaluateResponse(SlaClock slaClock, SlaPolicy policy,
                                  BusinessCalendarCalculator calculator, Instant now) {
        if (slaClock.getFirstResponseAt() != null || slaClock.getResponseBreachedAt() != null) {
            return;
        }
        if (!now.isBefore(slaClock.getResponseDueAt())) {
            slaClock.breachResponse(now);
            publish("sla.breached", slaClock, "RESPONSE", slaClock.getResponseDueAt());
            audit.record(slaClock.getTenantId(), "sla.response-breached", "TICKET",
                    slaClock.getTicketId(), "Response SLA breached for ticket " + slaClock.getTicketId());
            notifyParticipants(slaClock, "SLA response breached",
                    "The first-response SLA for ticket " + shortId(slaClock.getTicketId()) + " has breached.");
            return;
        }
        if (slaClock.getResponseWarningAt() == null) {
            long remaining = calculator.remainingMinutes(slaClock.getResponseDueAt(), now);
            if (usedFraction(policy.getResponseMinutes(), remaining) >= WARNING_THRESHOLD) {
                slaClock.warnResponse(now);
                publish("sla.warning", slaClock, "RESPONSE", slaClock.getResponseDueAt());
                notifyParticipants(slaClock, "SLA response warning",
                        "Ticket " + shortId(slaClock.getTicketId()) + " is approaching its first-response target.");
            }
        }
    }

    private void evaluateResolution(SlaClock slaClock, SlaPolicy policy,
                                    BusinessCalendarCalculator calculator, Instant now) {
        if (slaClock.getResolutionBreachedAt() != null) {
            return;
        }
        if (!now.isBefore(slaClock.getResolutionDueAt())) {
            slaClock.breachResolution(now);
            publish("sla.breached", slaClock, "RESOLUTION", slaClock.getResolutionDueAt());
            audit.record(slaClock.getTenantId(), "sla.resolution-breached", "TICKET",
                    slaClock.getTicketId(), "Resolution SLA breached for ticket " + slaClock.getTicketId());
            notifyParticipants(slaClock, "SLA resolution breached",
                    "The resolution SLA for ticket " + shortId(slaClock.getTicketId()) + " has breached.");
            return;
        }
        if (slaClock.getResolutionWarningAt() == null) {
            long remaining = calculator.remainingMinutes(slaClock.getResolutionDueAt(), now);
            if (usedFraction(policy.getResolutionMinutes(), remaining) >= WARNING_THRESHOLD) {
                slaClock.warnResolution(now);
                publish("sla.warning", slaClock, "RESOLUTION", slaClock.getResolutionDueAt());
                notifyParticipants(slaClock, "SLA resolution warning",
                        "Ticket " + shortId(slaClock.getTicketId()) + " is approaching its resolution target.");
            }
        }
    }

    private double usedFraction(long targetMinutes, long remainingMinutes) {
        if (targetMinutes <= 0) {
            return 1.0;
        }
        long used = targetMinutes - Math.min(remainingMinutes, targetMinutes);
        return (double) used / (double) targetMinutes;
    }

    private void publish(String eventType, SlaClock slaClock, String phase, Instant dueAt) {
        outbox.publish(slaClock.getTenantId(), eventType, "TICKET", slaClock.getTicketId(),
                Map.of("ticketId", slaClock.getTicketId().toString(),
                        "phase", phase,
                        "dueAt", dueAt.toString(),
                        "policyId", slaClock.getPolicyId().toString()));
    }

    private void notifyParticipants(SlaClock slaClock, String title, String body) {
        Set<UUID> recipients = new LinkedHashSet<>();
        SlaParticipantDirectory directory = participants.getIfAvailable();
        if (directory != null) {
            recipients.addAll(directory.responders(slaClock.getTenantId(), slaClock.getTicketId()));
            UUID requester = directory.requester(slaClock.getTenantId(), slaClock.getTicketId());
            if (requester != null) {
                recipients.add(requester);
            }
        }
        String link = "/tickets/" + slaClock.getTicketId();
        recipients.forEach(userId -> notifications.notify(slaClock.getTenantId(), userId,
                "SLA", title, body, link));
    }

    // ------------------------------------------------------------------ //
    // Helpers
    // ------------------------------------------------------------------ //

    private SlaPolicy selectPolicy(UUID tenantId, String kind, String priority) {
        List<SlaPolicy> candidates =
                policies.findByTenantIdAndActiveTrueAndPriorityOrderByCreatedAtAsc(tenantId, priority);
        return candidates.stream()
                .filter(policy -> policy.getKind().equalsIgnoreCase(kind))
                .findFirst()
                .or(() -> candidates.stream().filter(policy -> "ANY".equalsIgnoreCase(policy.getKind())).findFirst())
                .orElseThrow(() -> ApiException.conflict(
                        "No active SLA policy for priority " + priority + " in this tenant"));
    }

    private BusinessCalendarCalculator calculator(SlaPolicy policy) {
        BusinessCalendar calendar = calendars.findById(policy.getCalendarId())
                .orElseThrow(() -> ApiException.conflict("Business calendar missing for SLA policy"));
        Set<LocalDate> holidayDates = holidays.findByCalendarId(calendar.getId()).stream()
                .map(Holiday::getHolidayDate)
                .collect(Collectors.toSet());
        Set<DayOfWeek> workdays = new LinkedHashSet<>();
        for (String day : calendar.getWorkdays().split(",")) {
            if (!day.isBlank()) {
                workdays.add(DayOfWeek.valueOf(day.trim()));
            }
        }
        return new BusinessCalendarCalculator(workdays, calendar.getWorkdayStart(),
                calendar.getWorkdayEnd(), ZoneId.of(calendar.getTimezone()), holidayDates);
    }

    private ClockView toView(SlaClock slaClock, Instant now) {
        SlaPolicy policy = policies.findById(slaClock.getPolicyId()).orElse(null);
        if (policy == null) {
            return new ClockView(slaClock.getId(), slaClock.getTicketId(), slaClock.getPolicyId(), "Unknown",
                    slaClock.getResponseDueAt(), slaClock.getResolutionDueAt(), slaClock.getFirstResponseAt(),
                    slaClock.getResponseBreachedAt(), slaClock.getResolutionBreachedAt(),
                    0, 0, "UNKNOWN", "UNKNOWN", slaClock.getStatus(), slaClock.getPausedAt(),
                    slaClock.getCreatedAt());
        }
        BusinessCalendarCalculator calculator = calculator(policy);
        Instant effectiveNow = slaClock.getPausedAt() != null ? slaClock.getPausedAt() : now;
        long responseRemaining = calculator.remainingMinutes(slaClock.getResponseDueAt(), effectiveNow);
        long resolutionRemaining = calculator.remainingMinutes(slaClock.getResolutionDueAt(), effectiveNow);

        String responseState = stateOf(slaClock.getResponseBreachedAt(), slaClock.getFirstResponseAt(),
                slaClock.getPausedAt(), responseRemaining, policy.getResponseMinutes(),
                slaClock.getResponseDueAt(), now);
        String resolutionState = SlaClock.MET.equals(slaClock.getStatus())
                ? "MET"
                : stateOf(slaClock.getResolutionBreachedAt(), null,
                slaClock.getPausedAt(), resolutionRemaining, policy.getResolutionMinutes(),
                slaClock.getResolutionDueAt(), now);

        String status = slaClock.getStatus();
        if (SlaClock.RUNNING.equals(status)
                && (slaClock.getResponseBreachedAt() != null || slaClock.getResolutionBreachedAt() != null)) {
            status = SlaClock.BREACHED;
        } else if (SlaClock.RUNNING.equals(status) && ("AT_RISK".equals(responseState)
                || "AT_RISK".equals(resolutionState))) {
            status = "AT_RISK";
        }
        return new ClockView(slaClock.getId(), slaClock.getTicketId(), slaClock.getPolicyId(), policy.getName(),
                slaClock.getResponseDueAt(), slaClock.getResolutionDueAt(), slaClock.getFirstResponseAt(),
                slaClock.getResponseBreachedAt(), slaClock.getResolutionBreachedAt(),
                responseRemaining, resolutionRemaining, responseState, resolutionState, status,
                slaClock.getPausedAt(), slaClock.getCreatedAt());
    }

    private String stateOf(Instant breachedAt, Instant metAt, Instant pausedAt, long remaining,
                           long target, Instant dueAt, Instant now) {
        if (breachedAt != null) {
            return "BREACHED";
        }
        if (metAt != null) {
            return "MET";
        }
        if (pausedAt != null) {
            return "PAUSED";
        }
        if (!now.isBefore(dueAt)) {
            return "BREACHED";
        }
        if (usedFraction(target, remaining) >= WARNING_THRESHOLD) {
            return "AT_RISK";
        }
        return "RUNNING";
    }

    private PolicyView toPolicyView(SlaPolicy policy) {
        return new PolicyView(policy.getId(), policy.getName(), policy.getKind(), policy.getPriority(),
                policy.getResponseMinutes(), policy.getResolutionMinutes(), policy.getCalendarId(),
                policy.isActive());
    }

    private String shortId(UUID id) {
        return id.toString().substring(0, 8).toUpperCase();
    }

    @Transactional(readOnly = true)
    public Optional<SlaClock> findClockEntity(UUID tenantId, UUID ticketId) {
        return clocks.findByTenantIdAndTicketId(tenantId, ticketId);
    }

    public record CalendarView(UUID id, String name, String timezone, String workdayStart,
                               String workdayEnd, String workdays) {
    }
}

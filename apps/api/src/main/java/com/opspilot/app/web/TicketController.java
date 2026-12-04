package com.opspilot.app.web;

import com.opspilot.common.error.ApiException;
import com.opspilot.common.pagination.CursorPage;
import com.opspilot.sla.api.SlaQueryApi;
import com.opspilot.ticketing.api.TicketingDtos.AssignCommand;
import com.opspilot.ticketing.api.TicketingDtos.CatalogItemView;
import com.opspilot.ticketing.api.TicketingDtos.CommentCommand;
import com.opspilot.ticketing.api.TicketingDtos.CommentView;
import com.opspilot.ticketing.api.TicketingDtos.CreateTicketCommand;
import com.opspilot.ticketing.api.TicketingDtos.TicketDetail;
import com.opspilot.ticketing.api.TicketingDtos.TicketFilter;
import com.opspilot.ticketing.api.TicketingDtos.TicketSummary;
import com.opspilot.ticketing.api.TicketingDtos.TransitionCommand;
import com.opspilot.ticketing.api.TicketService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
public class TicketController {

    private final TicketService tickets;
    private final SlaQueryApi slaQuery;

    public TicketController(TicketService tickets, SlaQueryApi slaQuery) {
        this.tickets = tickets;
        this.slaQuery = slaQuery;
    }

    @PostMapping("/tickets")
    public ResponseEntity<TicketDetail> create(@RequestBody CreateTicketCommand command) {
        return withEtag(tickets.create(command));
    }

    @PostMapping("/incidents")
    public ResponseEntity<TicketDetail> createIncident(@RequestBody CreateTicketCommand command) {
        return withEtag(tickets.create(new CreateTicketCommand("INCIDENT", command.summary(),
                command.description(), command.impact(), command.urgency(), null,
                command.majorIncident())));
    }

    @PostMapping("/service-requests")
    public ResponseEntity<TicketDetail> createServiceRequest(@RequestBody CreateTicketCommand command) {
        return withEtag(tickets.create(new CreateTicketCommand("SERVICE_REQUEST", command.summary(),
                command.description(), command.impact(), command.urgency(), command.catalogItemId(),
                false)));
    }

    @GetMapping("/tickets")
    public CursorPage<TicketSummary> list(
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String kind,
            @RequestParam(required = false) String priority,
            @RequestParam(required = false) UUID assigneeId,
            @RequestParam(required = false) UUID teamId,
            @RequestParam(required = false) String search,
            @RequestParam(defaultValue = "false") boolean mine,
            @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "25") int limit) {
        return tickets.list(new TicketFilter(status, kind, priority, assigneeId, teamId, search, mine),
                cursor, limit);
    }

    @GetMapping("/tickets/{id}")
    public ResponseEntity<TicketDetail> get(@PathVariable UUID id) {
        return withEtag(tickets.get(id));
    }

    @PostMapping("/tickets/{id}/assignments")
    public ResponseEntity<TicketDetail> assign(@PathVariable UUID id,
                                               @RequestBody AssignCommand command,
                                               @RequestHeader(value = HttpHeaders.IF_MATCH, required = false)
                                               String ifMatch) {
        AssignCommand effective = new AssignCommand(command.assigneeId(), command.teamId(),
                expectedVersion(ifMatch, command.expectedVersion()));
        return withEtag(tickets.assign(id, effective));
    }

    @PostMapping("/tickets/{id}/comments")
    public CommentView comment(@PathVariable UUID id, @RequestBody CommentCommand command) {
        return tickets.comment(id, command);
    }

    @PostMapping("/tickets/{id}/transitions")
    public ResponseEntity<TicketDetail> transition(@PathVariable UUID id,
                                                   @RequestBody TransitionCommand command,
                                                   @RequestHeader(value = HttpHeaders.IF_MATCH, required = false)
                                                   String ifMatch) {
        TransitionCommand effective = new TransitionCommand(command.status(), command.note(),
                expectedVersion(ifMatch, command.expectedVersion()));
        return withEtag(tickets.transition(id, effective));
    }

    @PostMapping("/tickets/{id}/resolve")
    public ResponseEntity<TicketDetail> resolve(@PathVariable UUID id,
                                                @RequestBody(required = false) TransitionCommand command,
                                                @RequestHeader(value = HttpHeaders.IF_MATCH, required = false)
                                                String ifMatch) {
        TransitionCommand effective = new TransitionCommand("RESOLVED",
                command == null ? null : command.note(),
                expectedVersion(ifMatch, command == null ? null : command.expectedVersion()));
        return withEtag(tickets.transition(id, effective));
    }

    @PostMapping("/incidents/{id}/major-incident")
    public ResponseEntity<TicketDetail> majorIncident(@PathVariable UUID id) {
        return withEtag(tickets.raiseMajorIncident(id));
    }

    @GetMapping("/tickets/{id}/sla")
    public SlaQueryApi.ClockView ticketSla(@PathVariable UUID id) {
        // Loading the ticket enforces visibility before exposing SLA details.
        tickets.get(id);
        SlaQueryApi.ClockView clock = slaQuery.clockFor(
                com.opspilot.common.tenant.TenantContext.require(), id);
        if (clock == null) {
            throw ApiException.notFound("No SLA clock for this ticket");
        }
        return clock;
    }

    @GetMapping("/request-catalog")
    public java.util.List<CatalogItemView> catalog() {
        return tickets.catalog();
    }

    @PostMapping("/request-catalog")
    public CatalogItemView createCatalogItem(@Valid @RequestBody CatalogItemRequest request) {
        return tickets.createCatalogItem(request.code(), request.name(), request.description(),
                request.category());
    }

    private Long expectedVersion(String ifMatch, Long fallback) {
        if (ifMatch == null || ifMatch.isBlank() || "*".equals(ifMatch.trim())) {
            return fallback;
        }
        try {
            return Long.parseLong(ifMatch.replace("\"", "").trim());
        } catch (NumberFormatException ex) {
            throw ApiException.badRequest("If-Match must be a numeric version or *");
        }
    }

    private ResponseEntity<TicketDetail> withEtag(TicketDetail detail) {
        return ResponseEntity.ok().eTag("\"" + detail.version() + "\"").body(detail);
    }

    public record CatalogItemRequest(@NotBlank String code, @NotBlank String name,
                                     String description, @NotBlank String category) {
    }
}

package com.opspilot.ticketing.api;

import com.opspilot.audit.api.AuditService;
import com.opspilot.common.error.ApiException;
import com.opspilot.common.outbox.OutboxService;
import com.opspilot.common.pagination.CursorCodec;
import com.opspilot.common.pagination.CursorPage;
import com.opspilot.common.security.CurrentUser;
import com.opspilot.common.security.CurrentUserContext;
import com.opspilot.common.tenant.TenantContext;
import com.opspilot.identity.api.IdentityApi;
import com.opspilot.organization.api.OrganizationApi;
import com.opspilot.sla.api.SlaOperations;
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
import com.opspilot.ticketing.domain.CommentVisibility;
import com.opspilot.ticketing.domain.Impact;
import com.opspilot.ticketing.domain.PriorityMatrix;
import com.opspilot.ticketing.domain.ServiceCatalogItem;
import com.opspilot.ticketing.domain.Ticket;
import com.opspilot.ticketing.domain.TicketKind;
import com.opspilot.ticketing.domain.TicketPriority;
import com.opspilot.ticketing.domain.TicketSequence;
import com.opspilot.ticketing.domain.TicketStateMachine;
import com.opspilot.ticketing.domain.TicketStatus;
import com.opspilot.ticketing.domain.Urgency;
import com.opspilot.ticketing.repo.ServiceCatalogItemRepository;
import com.opspilot.ticketing.repo.TicketCommentRepository;
import com.opspilot.ticketing.repo.TicketRepository;
import com.opspilot.ticketing.repo.TicketSequenceRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

import static java.util.Map.entry;

@Service
@Transactional
public class TicketService implements TicketQueryApi {

    private static final UUID NO_TEAM = new UUID(0L, 0L);
    private static final Set<TicketStatus> OPEN_STATES = Set.of(
            TicketStatus.NEW, TicketStatus.TRIAGED, TicketStatus.ASSIGNED,
            TicketStatus.IN_PROGRESS, TicketStatus.PENDING_REQUESTER, TicketStatus.PENDING_VENDOR);

    private final TicketRepository tickets;
    private final TicketCommentRepository comments;
    private final ServiceCatalogItemRepository catalog;
    private final TicketSequenceRepository sequences;
    private final IdentityApi identity;
    private final OrganizationApi organization;
    private final SlaOperations sla;
    private final SlaQueryApi slaQuery;
    private final AuditService audit;
    private final OutboxService outbox;
    private final Clock clock;

    public TicketService(TicketRepository tickets, TicketCommentRepository comments,
                         ServiceCatalogItemRepository catalog, TicketSequenceRepository sequences,
                         IdentityApi identity, OrganizationApi organization, SlaOperations sla,
                         SlaQueryApi slaQuery, AuditService audit, OutboxService outbox, Clock clock) {
        this.tickets = tickets;
        this.comments = comments;
        this.catalog = catalog;
        this.sequences = sequences;
        this.identity = identity;
        this.organization = organization;
        this.sla = sla;
        this.slaQuery = slaQuery;
        this.audit = audit;
        this.outbox = outbox;
        this.clock = clock;
    }

    // ------------------------------------------------------------------ //
    // Create and read
    // ------------------------------------------------------------------ //

    public TicketDetail create(CreateTicketCommand command) {
        CurrentUser user = CurrentUserContext.require();
        UUID tenantId = TenantContext.require();
        if (!user.hasPermission("ticket:create") && !user.hasPermission("ticket:transition")) {
            throw ApiException.forbidden("You are not allowed to create tickets");
        }

        TicketKind kind = parseTicketKind(command.kind());
        String summary = requireText(command.summary(), "summary", 5, 240);
        String description = command.description() == null ? "" : command.description().trim();
        if (description.length() > 8000) {
            throw ApiException.badRequest("description must be at most 8000 characters");
        }
        Impact impact = parseEnum(command.impact(), Impact.MEDIUM, Impact::parse);
        Urgency urgency = parseEnum(command.urgency(), Urgency.MEDIUM, Urgency::parse);
        TicketPriority priority = PriorityMatrix.derive(impact, urgency);

        ServiceCatalogItem catalogItem = null;
        if (command.catalogItemId() != null) {
            catalogItem = catalog.findByTenantIdAndIdAndActiveTrue(tenantId, command.catalogItemId())
                    .orElseThrow(() -> ApiException.badRequest("Unknown or inactive catalog item"));
        }
        if (kind == TicketKind.SERVICE_REQUEST && catalogItem == null) {
            throw ApiException.badRequest("A service request requires a catalog item");
        }

        long number = nextNumber(tenantId);
        Ticket ticket = new Ticket(tenantId, number, kind, priority, impact, urgency, user.id(),
                summary, description, catalogItem == null ? null : catalogItem.getId());
        if (Boolean.TRUE.equals(command.majorIncident())) {
            if (!user.hasPermission("ticket:major-incident")) {
                throw ApiException.forbidden("Only leads or administrators may raise a major incident");
            }
            ticket.markMajorIncident();
        }
        tickets.save(ticket);

        Instant now = Instant.now(clock);
        sla.startClock(new SlaOperations.TicketSnapshot(tenantId, ticket.getId(), kind.name(),
                priority.name(), now));
        audit.record("ticket.created", "TICKET", ticket.getId(),
                kind.name() + " #" + number + " created: " + summary);
        outbox.publish("ticket.created", "TICKET", ticket.getId(), Map.of(
                "ticketId", ticket.getId().toString(),
                "number", number,
                "kind", kind.name(),
                "priority", priority.name(),
                "requesterId", user.id().toString(),
                "summary", summary));

        return detail(ticket, user);
    }

    @Transactional(readOnly = true)
    public CursorPage<TicketSummary> list(TicketFilter filter, String cursor, int limit) {
        CurrentUser user = CurrentUserContext.require();
        UUID tenantId = TenantContext.require();
        int bounded = Math.max(1, Math.min(limit, 100));
        Instant before = (cursor == null || cursor.isBlank())
                ? Instant.parse("9999-12-31T23:59:59Z")
                : CursorCodec.decode(cursor).timestamp();

        boolean scopeAll = user.isAdmin() || user.hasAnyRole("LEAD", "APPROVER");
        boolean scopeAgent = !scopeAll && user.hasAnyRole("AGENT");
        boolean scopeRequester = !scopeAll && !scopeAgent;

        List<UUID> teamIds = new ArrayList<>();
        if (scopeAgent) {
            organization.teamsForUser(tenantId, user.id()).forEach(team -> teamIds.add(team.id()));
        }
        if (teamIds.isEmpty()) {
            teamIds.add(NO_TEAM);
        }

        UUID requesterId = filter.mine() && scopeRequester ? user.id() : null;
        UUID assigneeId = filter.assigneeId();
        if (filter.mine() && scopeAgent) {
            assigneeId = user.id();
        }

        List<Ticket> rows = tickets.search(tenantId,
                parseNullable(filter.status(), TicketStatus::parse),
                parseNullable(filter.kind(), TicketKind::parse),
                parseNullable(filter.priority(), TicketPriority::parse),
                assigneeId,
                filter.teamId(),
                requesterId,
                before,
                filter.search() == null ? "" : filter.search().trim(),
                scopeAll, scopeRequester, scopeAgent, user.id(), teamIds,
                PageRequest.of(0, bounded + 1));

        boolean hasMore = rows.size() > bounded;
        List<Ticket> body = hasMore ? rows.subList(0, bounded) : rows;
        String nextCursor = hasMore && !body.isEmpty()
                ? CursorCodec.encode(body.get(body.size() - 1).getUpdatedAt(), body.get(body.size() - 1).getId())
                : null;

        Map<UUID, String> userNames = userNames(tenantId);
        Map<UUID, String> teamNames = teamNames(tenantId);
        List<TicketSummary> items = body.stream()
                .map(ticket -> toSummary(ticket, tenantId, userNames, teamNames))
                .toList();
        return new CursorPage<>(items, nextCursor);
    }

    @Transactional(readOnly = true)
    public TicketDetail get(UUID ticketId) {
        CurrentUser user = CurrentUserContext.require();
        UUID tenantId = TenantContext.require();
        Ticket ticket = requireVisible(tenantId, ticketId, user);
        return detail(ticket, user);
    }

    // ------------------------------------------------------------------ //
    // Mutations
    // ------------------------------------------------------------------ //

    public TicketDetail assign(UUID ticketId, AssignCommand command) {
        CurrentUser user = CurrentUserContext.require();
        UUID tenantId = TenantContext.require();
        if (!user.hasPermission("ticket:assign") && !user.hasPermission("ticket:reassign")) {
            throw ApiException.forbidden("You are not allowed to assign tickets");
        }
        Ticket ticket = requireVisible(tenantId, ticketId, user);
        checkVersion(ticket, command.expectedVersion());

        if (command.assigneeId() != null) {
            identity.requireUser(tenantId, command.assigneeId());
            if (!user.hasPermission("ticket:reassign") && !user.id().equals(command.assigneeId())) {
                throw ApiException.forbidden("Agents may only assign tickets to themselves");
            }
        }
        UUID teamId = command.teamId();
        if (teamId != null) {
            organization.requireTeam(tenantId, teamId);
        } else if (command.assigneeId() != null && ticket.getTeamId() == null) {
            teamId = organization.teamsForUser(tenantId, command.assigneeId()).stream()
                    .findFirst().map(OrganizationApi.TeamView::id).orElse(null);
        }

        TicketStatus previous = ticket.getStatus();
        ticket.assign(command.assigneeId(), teamId);
        audit.record("ticket.assigned", "TICKET", ticket.getId(),
                "Ticket #" + ticket.getNumber() + " assigned to " + command.assigneeId());
        if (previous != ticket.getStatus()) {
            publishStatusChange(ticket, previous, null);
        } else {
            outbox.publish("ticket.assigned", "TICKET", ticket.getId(), Map.of(
                    "ticketId", ticket.getId().toString(),
                    "assigneeId", String.valueOf(command.assigneeId())));
        }
        // Flush so the JPA @Version increment is visible in the ETag we return.
        tickets.flush();
        return detail(ticket, user);
    }

    public CommentView comment(UUID ticketId, CommentCommand command) {
        CurrentUser user = CurrentUserContext.require();
        UUID tenantId = TenantContext.require();
        if (!user.hasPermission("ticket:comment") && !user.hasPermission("ticket:comment-internal")) {
            throw ApiException.forbidden("You are not allowed to comment on tickets");
        }
        Ticket ticket = requireVisible(tenantId, ticketId, user);
        String body = requireText(command.body(), "body", 1, 8000);

        boolean agentView = isAgentView(user);
        CommentVisibility visibility;
        if (!agentView || user.id().equals(ticket.getRequesterId())) {
            visibility = CommentVisibility.REQUESTER;
        } else {
            visibility = parseEnum(command.visibility(), CommentVisibility.INTERNAL,
                    CommentVisibility::parse);
        }

        Instant now = Instant.now(clock);
        var comment = comments.save(new com.opspilot.ticketing.domain.TicketComment(
                tenantId, ticket.getId(), user.id(), body, visibility, now));

        if (!user.id().equals(ticket.getRequesterId()) && visibility == CommentVisibility.REQUESTER) {
            ticket.markFirstResponse(now);
            sla.markFirstResponse(tenantId, ticket.getId(), now);
        }
        audit.record("ticket.commented", "TICKET", ticket.getId(),
                "Comment (" + visibility.name() + ") on ticket #" + ticket.getNumber());
        outbox.publish("ticket.commented", "TICKET", ticket.getId(), Map.of(
                "ticketId", ticket.getId().toString(),
                "visibility", visibility.name(),
                "authorId", user.id().toString()));

        return new CommentView(comment.getId(), user.id(), user.displayName(), body,
                visibility.name(), comment.getCreatedAt());
    }

    public TicketDetail transition(UUID ticketId, TransitionCommand command) {
        CurrentUser user = CurrentUserContext.require();
        UUID tenantId = TenantContext.require();
        Ticket ticket = requireVisible(tenantId, ticketId, user);
        checkVersion(ticket, command.expectedVersion());

        TicketStatus target = parseEnum(command.status(), null, TicketStatus::parse);
        if (target == null) {
            throw ApiException.badRequest("A target status is required");
        }
        TicketStatus previous = ticket.getStatus();
        if (!TicketStateMachine.canTransition(previous, target)) {
            throw ApiException.conflict("Illegal ticket transition " + previous + " -> " + target);
        }

        boolean agent = user.hasPermission("ticket:transition");
        boolean requester = user.id().equals(ticket.getRequesterId());
        if (!agent) {
            if (!(requester && target == TicketStatus.CLOSED && previous == TicketStatus.RESOLVED)) {
                throw ApiException.forbidden("You may only close your own resolved ticket");
            }
        } else {
            if (target == TicketStatus.ASSIGNED && ticket.getAssigneeId() == null) {
                throw ApiException.conflict("Assign the ticket before moving it to ASSIGNED");
            }
            if (target == TicketStatus.IN_PROGRESS && ticket.getAssigneeId() == null) {
                throw ApiException.conflict("Assign the ticket before starting work");
            }
        }

        Instant now = Instant.now(clock);
        if (target == TicketStatus.PENDING_REQUESTER || target == TicketStatus.PENDING_VENDOR) {
            sla.pause(tenantId, ticket.getId(), now);
        } else if (target == TicketStatus.IN_PROGRESS
                && (previous == TicketStatus.PENDING_REQUESTER || previous == TicketStatus.PENDING_VENDOR)) {
            sla.resume(tenantId, ticket.getId(), now);
        } else if (target == TicketStatus.IN_PROGRESS && previous == TicketStatus.RESOLVED) {
            sla.reopen(tenantId, ticket.getId(), now);
        } else if (target == TicketStatus.RESOLVED) {
            sla.resolve(tenantId, ticket.getId(), now);
        }

        ticket.transitionTo(target, now);
        audit.record("ticket.status-changed", "TICKET", ticket.getId(),
                "Ticket #" + ticket.getNumber() + " " + previous + " -> " + target
                        + (command.note() == null || command.note().isBlank() ? "" : " (" + command.note() + ")"));
        publishStatusChange(ticket, previous, command.note());
        // Flush so the JPA @Version increment is visible in the ETag we return.
        tickets.flush();
        return detail(ticket, user);
    }

    public TicketDetail raiseMajorIncident(UUID ticketId) {
        CurrentUser user = CurrentUserContext.require();
        UUID tenantId = TenantContext.require();
        if (!user.hasPermission("ticket:major-incident")) {
            throw ApiException.forbidden("Only leads or administrators may raise a major incident");
        }
        Ticket ticket = requireVisible(tenantId, ticketId, user);
        ticket.markMajorIncident();
        audit.record("incident.major-raised", "TICKET", ticket.getId(),
                "Ticket #" + ticket.getNumber() + " declared a major incident");
        outbox.publish("incident.major-raised", "TICKET", ticket.getId(), Map.of(
                "ticketId", ticket.getId().toString(), "number", ticket.getNumber()));
        tickets.flush();
        return detail(ticket, user);
    }

    // ------------------------------------------------------------------ //
    // Catalog
    // ------------------------------------------------------------------ //

    @Transactional(readOnly = true)
    public List<CatalogItemView> catalog() {
        UUID tenantId = TenantContext.require();
        return catalog.findByTenantIdAndActiveTrueOrderByCategoryAscNameAsc(tenantId).stream()
                .map(item -> new CatalogItemView(item.getId(), item.getCode(), item.getName(),
                        item.getDescription(), item.getCategory(), item.isActive()))
                .toList();
    }

    public CatalogItemView createCatalogItem(String code, String name, String description, String category) {
        CurrentUser user = CurrentUserContext.require();
        UUID tenantId = TenantContext.require();
        if (!user.hasPermission("catalog:manage")) {
            throw ApiException.forbidden("You are not allowed to manage the service catalogue");
        }
        String cleanCode = requireText(code, "code", 2, 80).toUpperCase().replace(' ', '-');
        if (catalog.existsByTenantIdAndCode(tenantId, cleanCode)) {
            throw ApiException.conflict("Catalog code already exists");
        }
        ServiceCatalogItem item = catalog.save(new ServiceCatalogItem(tenantId, cleanCode,
                requireText(name, "name", 3, 200),
                description == null ? "" : description.trim(),
                requireText(category, "category", 2, 80)));
        audit.record("catalog.created", "CATALOG_ITEM", item.getId(), "Catalog item " + item.getCode());
        return new CatalogItemView(item.getId(), item.getCode(), item.getName(), item.getDescription(),
                item.getCategory(), item.isActive());
    }

    // ------------------------------------------------------------------ //
    // Reporting contract
    // ------------------------------------------------------------------ //

    @Override
    @Transactional(readOnly = true)
    public TicketStats stats(UUID tenantId) {
        Map<String, Long> byStatus = new LinkedHashMap<>();
        for (TicketStatus status : TicketStatus.values()) {
            byStatus.put(status.name(), 0L);
        }
        for (Object[] row : tickets.countGroupedByStatus(tenantId)) {
            byStatus.put(((TicketStatus) row[0]).name(), (Long) row[1]);
        }
        Map<String, Long> byPriority = new LinkedHashMap<>();
        for (TicketPriority priority : TicketPriority.values()) {
            byPriority.put(priority.name(), 0L);
        }
        for (Object[] row : tickets.countGroupedByPriority(tenantId)) {
            byPriority.put(((TicketPriority) row[0]).name(), (Long) row[1]);
        }

        long total = byStatus.values().stream().mapToLong(Long::longValue).sum();
        long closed = byStatus.getOrDefault(TicketStatus.CLOSED.name(), 0L);
        long open = total - closed;
        long unassigned = tickets.countByTenantIdAndAssigneeIdIsNullAndStatusIn(tenantId, OPEN_STATES);
        long major = tickets.countByTenantIdAndMajorIncidentTrue(tenantId);

        List<Ticket> resolved = tickets.findByTenantIdAndResolvedAtIsNotNull(tenantId);
        double averageHours = resolved.stream()
                .filter(t -> t.getResolvedAt() != null)
                .mapToLong(t -> Duration.between(t.getCreatedAt(), t.getResolvedAt()).toMinutes())
                .average().orElse(0);
        averageHours = Math.round((averageHours / 60.0) * 100.0) / 100.0;

        return new TicketStats(total, open, unassigned, major, byStatus, byPriority, averageHours);
    }

    @Override
    @Transactional(readOnly = true)
    public List<RecentTicket> recent(UUID tenantId, int limit) {
        return tickets.findTop10ByTenantIdOrderByUpdatedAtDesc(tenantId).stream()
                .limit(Math.max(1, Math.min(limit, 10)))
                .map(t -> new RecentTicket(t.getId(), t.getNumber(), t.getSummary(), t.getKind().name(),
                        t.getStatus().name(), t.getPriority().name(), t.getUpdatedAt()))
                .toList();
    }

    // ------------------------------------------------------------------ //
    // Helpers
    // ------------------------------------------------------------------ //

    private TicketDetail detail(Ticket ticket, CurrentUser user) {
        UUID tenantId = TenantContext.require();
        Map<UUID, String> userNames = userNames(tenantId);
        Map<UUID, String> teamNames = teamNames(tenantId);
        boolean agentView = isAgentView(user);
        List<CommentView> views = comments.findByTenantIdAndTicketIdOrderByCreatedAtAsc(tenantId, ticket.getId())
                .stream()
                .filter(comment -> agentView || comment.getVisibility() == CommentVisibility.REQUESTER)
                .map(comment -> new CommentView(comment.getId(), comment.getAuthorId(),
                        userNames.getOrDefault(comment.getAuthorId(), "Unknown"),
                        comment.getBody(), comment.getVisibility().name(), comment.getCreatedAt()))
                .toList();

        List<String> nextStates = new ArrayList<>();
        for (TicketStatus target : TicketStateMachine.nextStates(ticket.getStatus())) {
            if (isAllowedNextState(ticket, target, agentView)) {
                nextStates.add(target.name());
            }
        }

        SlaQueryApi.ClockView clockView = slaQuery.clockFor(tenantId, ticket.getId());
        return new TicketDetail(ticket.getId(), ticket.getNumber(), ticket.getKind().name(),
                ticket.getStatus().name(), ticket.getPriority().name(), ticket.getImpact().name(),
                ticket.getUrgency().name(), ticket.getRequesterId(),
                userNames.getOrDefault(ticket.getRequesterId(), "Unknown"),
                ticket.getAssigneeId(), ticket.getAssigneeId() == null ? null
                : userNames.getOrDefault(ticket.getAssigneeId(), "Unknown"),
                ticket.getTeamId(), ticket.getTeamId() == null ? null
                : teamNames.getOrDefault(ticket.getTeamId(), "Unassigned"),
                ticket.getSummary(), ticket.getDescription(), ticket.isMajorIncident(),
                ticket.getCatalogItemId(), ticket.getFirstResponseAt(), ticket.getResolvedAt(),
                ticket.getClosedAt(), ticket.getCreatedAt(), ticket.getUpdatedAt(), ticket.getVersion(),
                views, nextStates, clockView);
    }

    /**
     * Preconditions beyond the raw state machine: an agent cannot move a ticket
     * to ASSIGNED/IN_PROGRESS until it has an assignee, so those actions are not
     * advertised in nextStates.
     */
    private boolean isAllowedNextState(Ticket ticket, TicketStatus target, boolean agentView) {
        if (!agentView) {
            return target == TicketStatus.CLOSED && ticket.getStatus() == TicketStatus.RESOLVED;
        }
        if ((target == TicketStatus.ASSIGNED || target == TicketStatus.IN_PROGRESS)
                && ticket.getAssigneeId() == null) {
            return false;
        }
        return true;
    }

    private TicketSummary toSummary(Ticket ticket, UUID tenantId, Map<UUID, String> userNames,
                                    Map<UUID, String> teamNames) {
        SlaQueryApi.ClockView clockView = slaQuery.clockFor(tenantId, ticket.getId());
        return new TicketSummary(ticket.getId(), ticket.getNumber(), ticket.getKind().name(),
                ticket.getStatus().name(), ticket.getPriority().name(), ticket.getImpact().name(),
                ticket.getUrgency().name(), ticket.getRequesterId(),
                userNames.getOrDefault(ticket.getRequesterId(), "Unknown"),
                ticket.getAssigneeId(), ticket.getAssigneeId() == null ? null
                : userNames.getOrDefault(ticket.getAssigneeId(), "Unknown"),
                ticket.getTeamId(), ticket.getTeamId() == null ? null
                : teamNames.getOrDefault(ticket.getTeamId(), "Unassigned"),
                ticket.getSummary(), ticket.isMajorIncident(), ticket.getCreatedAt(),
                ticket.getUpdatedAt(), ticket.getVersion(),
                clockView == null ? null : clockView.status(),
                clockView == null ? null : clockView.responseDueAt(),
                clockView == null ? null : clockView.resolutionDueAt(),
                clockView == null ? null : clockView.responseRemainingMinutes(),
                clockView == null ? null : clockView.resolutionRemainingMinutes());
    }

    private Ticket requireVisible(UUID tenantId, UUID ticketId, CurrentUser user) {
        Ticket ticket = tickets.findByTenantIdAndId(tenantId, ticketId)
                .orElseThrow(() -> ApiException.notFound("Ticket not found"));
        if (!canView(ticket, user, tenantId)) {
            // Do not leak existence across teams or tenants.
            throw ApiException.notFound("Ticket not found");
        }
        return ticket;
    }

    private boolean canView(Ticket ticket, CurrentUser user, UUID tenantId) {
        if (user.isAdmin() || user.hasAnyRole("LEAD", "APPROVER")) {
            return true;
        }
        if (user.hasAnyRole("AGENT")) {
            if (user.id().equals(ticket.getAssigneeId())) {
                return true;
            }
            if (ticket.getAssigneeId() == null && ticket.getTeamId() == null) {
                return true;
            }
            return ticket.getTeamId() != null && organization.teamsForUser(tenantId, user.id()).stream()
                    .anyMatch(team -> team.id().equals(ticket.getTeamId()));
        }
        return user.id().equals(ticket.getRequesterId());
    }

    private boolean isAgentView(CurrentUser user) {
        return user.isAdmin() || user.hasAnyRole("AGENT", "LEAD", "APPROVER");
    }

    private long nextNumber(UUID tenantId) {
        TicketSequence sequence = sequences.lockByTenantId(tenantId)
                .orElseGet(() -> sequences.save(new TicketSequence(tenantId, 1001)));
        return sequence.next();
    }

    private void checkVersion(Ticket ticket, Long expectedVersion) {
        if (expectedVersion != null && expectedVersion != ticket.getVersion()) {
            throw ApiException.conflict("Ticket version conflict: expected " + expectedVersion
                    + " but current version is " + ticket.getVersion());
        }
    }

    private void publishStatusChange(Ticket ticket, TicketStatus previous, String note) {
        outbox.publish("ticket.status-changed", "TICKET", ticket.getId(), Map.of(
                "ticketId", ticket.getId().toString(),
                "number", ticket.getNumber(),
                "from", previous.name(),
                "to", ticket.getStatus().name(),
                "note", note == null ? "" : note));
    }

    private Map<UUID, String> userNames(UUID tenantId) {
        Map<UUID, String> names = new HashMap<>();
        identity.listUsers(tenantId).forEach(user -> names.put(user.id(), user.displayName()));
        return names;
    }

    private Map<UUID, String> teamNames(UUID tenantId) {
        Map<UUID, String> names = new HashMap<>();
        organization.listTeams(tenantId).forEach(team -> names.put(team.id(), team.name()));
        return names;
    }

    private TicketKind parseTicketKind(String value) {
        if (value == null || value.isBlank()) {
            return TicketKind.INCIDENT;
        }
        try {
            return TicketKind.parse(value);
        } catch (IllegalArgumentException ex) {
            throw ApiException.badRequest(ex.getMessage());
        }
    }

    private <T> T parseEnum(String value, T fallback, java.util.function.Function<String, T> parser) {
        if (value == null || value.isBlank()) {
            return fallback;
        }
        try {
            return parser.apply(value);
        } catch (IllegalArgumentException ex) {
            throw ApiException.badRequest(ex.getMessage());
        }
    }

    private <T> T parseNullable(String value, java.util.function.Function<String, T> parser) {
        return parseEnum(value, null, parser);
    }

    private String requireText(String value, String field, int min, int max) {
        if (value == null || value.trim().length() < min) {
            throw ApiException.badRequest(field + " must be at least " + min + " characters");
        }
        String clean = value.trim();
        if (clean.length() > max) {
            throw ApiException.badRequest(field + " must be at most " + max + " characters");
        }
        return clean;
    }
}

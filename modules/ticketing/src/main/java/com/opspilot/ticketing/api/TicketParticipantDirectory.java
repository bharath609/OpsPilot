package com.opspilot.ticketing.api;

import com.opspilot.organization.api.OrganizationApi;
import com.opspilot.sla.api.SlaParticipantDirectory;
import com.opspilot.ticketing.domain.Ticket;
import com.opspilot.ticketing.repo.TicketRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Supplies SLA notifications with the people responsible for a ticket. */
@Service
@Transactional(readOnly = true)
public class TicketParticipantDirectory implements SlaParticipantDirectory {

    private final TicketRepository tickets;
    private final OrganizationApi organization;

    public TicketParticipantDirectory(TicketRepository tickets, OrganizationApi organization) {
        this.tickets = tickets;
        this.organization = organization;
    }

    @Override
    public List<UUID> responders(UUID tenantId, UUID ticketId) {
        Optional<Ticket> ticket = tickets.findByTenantIdAndId(tenantId, ticketId);
        if (ticket.isEmpty()) {
            return List.of();
        }
        Ticket value = ticket.get();
        List<UUID> responders = new ArrayList<>();
        if (value.getAssigneeId() != null) {
            responders.add(value.getAssigneeId());
        }
        if (value.getTeamId() != null) {
            organization.listTeams(tenantId).stream()
                    .filter(team -> team.id().equals(value.getTeamId()))
                    .findFirst()
                    .map(OrganizationApi.TeamView::leadId)
                    .ifPresent(responders::add);
        }
        return responders;
    }

    @Override
    public UUID requester(UUID tenantId, UUID ticketId) {
        return tickets.findByTenantIdAndId(tenantId, ticketId)
                .map(Ticket::getRequesterId)
                .orElse(null);
    }
}

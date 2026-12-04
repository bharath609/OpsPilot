package com.opspilot.ticketing.domain;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * Incident lifecycle. Every transition is checked here before permissions,
 * audit, and events are applied.
 */
public final class TicketStateMachine {

    private static final Map<TicketStatus, Set<TicketStatus>> ALLOWED = new EnumMap<>(TicketStatus.class);

    static {
        ALLOWED.put(TicketStatus.NEW, EnumSet.of(
                TicketStatus.TRIAGED, TicketStatus.ASSIGNED, TicketStatus.IN_PROGRESS));
        ALLOWED.put(TicketStatus.TRIAGED, EnumSet.of(
                TicketStatus.ASSIGNED, TicketStatus.IN_PROGRESS));
        ALLOWED.put(TicketStatus.ASSIGNED, EnumSet.of(
                TicketStatus.IN_PROGRESS, TicketStatus.TRIAGED));
        ALLOWED.put(TicketStatus.IN_PROGRESS, EnumSet.of(
                TicketStatus.PENDING_REQUESTER, TicketStatus.PENDING_VENDOR, TicketStatus.RESOLVED));
        ALLOWED.put(TicketStatus.PENDING_REQUESTER, EnumSet.of(
                TicketStatus.IN_PROGRESS, TicketStatus.RESOLVED));
        ALLOWED.put(TicketStatus.PENDING_VENDOR, EnumSet.of(
                TicketStatus.IN_PROGRESS, TicketStatus.RESOLVED));
        ALLOWED.put(TicketStatus.RESOLVED, EnumSet.of(
                TicketStatus.CLOSED, TicketStatus.IN_PROGRESS));
        ALLOWED.put(TicketStatus.CLOSED, EnumSet.of(TicketStatus.IN_PROGRESS));
    }

    private TicketStateMachine() {
    }

    public static boolean canTransition(TicketStatus from, TicketStatus to) {
        return ALLOWED.getOrDefault(from, Set.of()).contains(to);
    }

    public static Set<TicketStatus> nextStates(TicketStatus from) {
        return Set.copyOf(ALLOWED.getOrDefault(from, Set.of()));
    }

    public static void require(TicketStatus from, TicketStatus to) {
        if (!canTransition(from, to)) {
            throw new IllegalArgumentException("Illegal ticket transition " + from + " -> " + to);
        }
    }
}

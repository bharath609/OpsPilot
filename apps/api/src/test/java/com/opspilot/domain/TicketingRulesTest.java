package com.opspilot.domain;

import com.opspilot.ticketing.domain.Impact;
import com.opspilot.ticketing.domain.PriorityMatrix;
import com.opspilot.ticketing.domain.TicketPriority;
import com.opspilot.ticketing.domain.TicketStateMachine;
import com.opspilot.ticketing.domain.TicketStatus;
import com.opspilot.ticketing.domain.Urgency;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TicketingRulesTest {

    @Test
    void derivesTheItilPriorityMatrix() {
        assertEquals(TicketPriority.P1, PriorityMatrix.derive(Impact.HIGH, Urgency.HIGH));
        assertEquals(TicketPriority.P2, PriorityMatrix.derive(Impact.HIGH, Urgency.MEDIUM));
        assertEquals(TicketPriority.P3, PriorityMatrix.derive(Impact.HIGH, Urgency.LOW));
        assertEquals(TicketPriority.P2, PriorityMatrix.derive(Impact.MEDIUM, Urgency.HIGH));
        assertEquals(TicketPriority.P3, PriorityMatrix.derive(Impact.MEDIUM, Urgency.MEDIUM));
        assertEquals(TicketPriority.P3, PriorityMatrix.derive(Impact.MEDIUM, Urgency.LOW));
        assertEquals(TicketPriority.P3, PriorityMatrix.derive(Impact.LOW, Urgency.HIGH));
        assertEquals(TicketPriority.P4, PriorityMatrix.derive(Impact.LOW, Urgency.MEDIUM));
        assertEquals(TicketPriority.P4, PriorityMatrix.derive(Impact.LOW, Urgency.LOW));
    }

    @Test
    void enforcesTheIncidentLifecycle() {
        assertTrue(TicketStateMachine.canTransition(TicketStatus.NEW, TicketStatus.IN_PROGRESS));
        assertTrue(TicketStateMachine.canTransition(TicketStatus.IN_PROGRESS, TicketStatus.RESOLVED));
        assertTrue(TicketStateMachine.canTransition(TicketStatus.RESOLVED, TicketStatus.CLOSED));
        assertTrue(TicketStateMachine.canTransition(TicketStatus.CLOSED, TicketStatus.IN_PROGRESS));
        assertFalse(TicketStateMachine.canTransition(TicketStatus.NEW, TicketStatus.CLOSED));
        assertFalse(TicketStateMachine.canTransition(TicketStatus.CLOSED, TicketStatus.RESOLVED));
        assertThrows(IllegalArgumentException.class,
                () -> TicketStateMachine.require(TicketStatus.NEW, TicketStatus.CLOSED));
    }

    @Test
    void exposesOnlyLegalNextStates() {
        assertEquals(3, TicketStateMachine.nextStates(TicketStatus.NEW).size());
        assertTrue(TicketStateMachine.nextStates(TicketStatus.PENDING_VENDOR)
                .contains(TicketStatus.IN_PROGRESS));
        assertTrue(TicketStateMachine.nextStates(TicketStatus.CLOSED).contains(TicketStatus.IN_PROGRESS));
    }
}

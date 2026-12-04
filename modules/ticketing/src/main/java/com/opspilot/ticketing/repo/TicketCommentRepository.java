package com.opspilot.ticketing.repo;

import com.opspilot.ticketing.domain.TicketComment;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface TicketCommentRepository extends JpaRepository<TicketComment, UUID> {

    List<TicketComment> findByTenantIdAndTicketIdOrderByCreatedAtAsc(UUID tenantId, UUID ticketId);

    long countByTenantIdAndTicketId(UUID tenantId, UUID ticketId);
}

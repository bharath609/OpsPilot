package com.opspilot.sla.repo;

import com.opspilot.sla.domain.SlaClock;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface SlaClockRepository extends JpaRepository<SlaClock, UUID> {

    Optional<SlaClock> findByTenantIdAndTicketId(UUID tenantId, UUID ticketId);

    List<SlaClock> findByStatusIn(List<String> statuses);

    List<SlaClock> findByTenantIdOrderByCreatedAtDesc(UUID tenantId, Pageable pageable);

    List<SlaClock> findByTenantId(UUID tenantId);

    long countByTenantIdAndStatus(UUID tenantId, String status);

    long countByStatus(String status);
}

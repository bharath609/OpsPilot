package com.opspilot.audit.repo;

import com.opspilot.audit.domain.AuditEvent;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface AuditEventRepository extends JpaRepository<AuditEvent, UUID> {

    Optional<AuditEvent> findTopByTenantIdOrderByOccurredAtDesc(UUID tenantId);

    List<AuditEvent> findByTenantIdAndOccurredAtLessThanOrderByOccurredAtDesc(UUID tenantId, Instant before, Pageable pageable);

    List<AuditEvent> findByTenantIdOrderByOccurredAtDesc(UUID tenantId, Pageable pageable);

    long countByTenantId(UUID tenantId);
}

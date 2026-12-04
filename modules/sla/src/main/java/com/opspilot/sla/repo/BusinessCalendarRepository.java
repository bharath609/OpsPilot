package com.opspilot.sla.repo;

import com.opspilot.sla.domain.BusinessCalendar;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface BusinessCalendarRepository extends JpaRepository<BusinessCalendar, UUID> {

    List<BusinessCalendar> findByTenantIdOrderByNameAsc(UUID tenantId);

    Optional<BusinessCalendar> findFirstByTenantIdOrderByCreatedAtAsc(UUID tenantId);
}

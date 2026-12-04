package com.opspilot.sla.repo;

import com.opspilot.sla.domain.Holiday;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public interface HolidayRepository extends JpaRepository<Holiday, UUID> {

    List<Holiday> findByCalendarId(UUID calendarId);

    List<Holiday> findByTenantId(UUID tenantId);

    boolean existsByCalendarIdAndHolidayDate(UUID calendarId, LocalDate date);
}

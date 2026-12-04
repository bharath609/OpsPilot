package com.opspilot.sla.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

import java.time.LocalDate;
import java.util.UUID;

@Entity
@Table(name = "holiday", uniqueConstraints = {
        @UniqueConstraint(name = "uk_holiday_calendar_date", columnNames = {"calendar_id", "holiday_date"})
})
public class Holiday {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "calendar_id", nullable = false)
    private UUID calendarId;

    @Column(name = "tenant_id", nullable = false)
    private UUID tenantId;

    @Column(name = "holiday_date", nullable = false)
    private LocalDate holidayDate;

    @Column(nullable = false, length = 160)
    private String name;

    protected Holiday() {
    }

    public Holiday(UUID calendarId, UUID tenantId, LocalDate holidayDate, String name) {
        this.calendarId = calendarId;
        this.tenantId = tenantId;
        this.holidayDate = holidayDate;
        this.name = name;
    }

    public UUID getId() {
        return id;
    }

    public UUID getCalendarId() {
        return calendarId;
    }

    public UUID getTenantId() {
        return tenantId;
    }

    public LocalDate getHolidayDate() {
        return holidayDate;
    }

    public String getName() {
        return name;
    }
}

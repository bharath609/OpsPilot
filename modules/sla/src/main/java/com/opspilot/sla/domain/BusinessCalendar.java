package com.opspilot.sla.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.time.LocalTime;
import java.util.UUID;

@Entity
@Table(name = "business_calendar")
public class BusinessCalendar {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "tenant_id", nullable = false)
    private UUID tenantId;

    @Column(nullable = false, length = 160)
    private String name;

    @Column(nullable = false, length = 60)
    private String timezone;

    @Column(name = "workday_start", nullable = false)
    private LocalTime workdayStart;

    @Column(name = "workday_end", nullable = false)
    private LocalTime workdayEnd;

    @Column(nullable = false, length = 120)
    private String workdays;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected BusinessCalendar() {
    }

    public BusinessCalendar(UUID tenantId, String name, String timezone, LocalTime workdayStart,
                            LocalTime workdayEnd, String workdays) {
        this.tenantId = tenantId;
        this.name = name;
        this.timezone = timezone;
        this.workdayStart = workdayStart;
        this.workdayEnd = workdayEnd;
        this.workdays = workdays;
        this.createdAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public UUID getTenantId() {
        return tenantId;
    }

    public String getName() {
        return name;
    }

    public String getTimezone() {
        return timezone;
    }

    public LocalTime getWorkdayStart() {
        return workdayStart;
    }

    public LocalTime getWorkdayEnd() {
        return workdayEnd;
    }

    public String getWorkdays() {
        return workdays;
    }
}

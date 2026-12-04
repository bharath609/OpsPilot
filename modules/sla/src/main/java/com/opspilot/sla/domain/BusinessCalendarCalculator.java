package com.opspilot.sla.domain;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.EnumSet;
import java.util.Set;

/**
 * Pure business-calendar arithmetic. Deadlines are expressed in working
 * minutes so weekends, closed hours, and holidays never consume SLA time.
 */
public final class BusinessCalendarCalculator {

    private final Set<DayOfWeek> workdays;
    private final LocalTime startTime;
    private final LocalTime endTime;
    private final ZoneId zone;
    private final Set<LocalDate> holidays;

    public BusinessCalendarCalculator(Set<DayOfWeek> workdays, LocalTime startTime, LocalTime endTime,
                                      ZoneId zone, Set<LocalDate> holidays) {
        this.workdays = EnumSet.copyOf(workdays);
        this.startTime = startTime;
        this.endTime = endTime;
        this.zone = zone;
        this.holidays = Set.copyOf(holidays);
        if (!startTime.isBefore(endTime)) {
            throw new IllegalArgumentException("Workday start must be before end");
        }
    }

    public Instant plusMinutes(Instant start, long minutes) {
        if (minutes <= 0) {
            return start;
        }
        ZonedDateTime cursor = alignForward(start.atZone(zone));
        long remaining = minutes;
        while (true) {
            ZonedDateTime dayEnd = cursor.toLocalDate().atTime(endTime).atZone(zone);
            long available = Duration.between(cursor, dayEnd).toMinutes();
            if (available <= 0) {
                cursor = nextWorkdayStart(cursor.toLocalDate().plusDays(1));
                continue;
            }
            if (remaining <= available) {
                return cursor.plusMinutes(remaining).toInstant();
            }
            remaining -= available;
            cursor = nextWorkdayStart(cursor.toLocalDate().plusDays(1));
        }
    }

    public long elapsedMinutes(Instant start, Instant end) {
        if (!end.isAfter(start)) {
            return 0;
        }
        ZonedDateTime cursor = start.atZone(zone);
        ZonedDateTime limit = end.atZone(zone);
        long total = 0;
        int guard = 0;
        LocalDate day = cursor.toLocalDate();
        LocalDate lastDay = limit.toLocalDate();
        while (!day.isAfter(lastDay) && guard++ < 4000) {
            if (isWorkingDay(day)) {
                ZonedDateTime windowStart = day.atTime(startTime).atZone(zone);
                ZonedDateTime windowEnd = day.atTime(endTime).atZone(zone);
                ZonedDateTime from = cursor.isAfter(windowStart) ? cursor : windowStart;
                ZonedDateTime to = limit.isBefore(windowEnd) ? limit : windowEnd;
                if (to.isAfter(from)) {
                    total += Duration.between(from, to).toMinutes();
                }
            }
            day = day.plusDays(1);
        }
        return total;
    }

    public long remainingMinutes(Instant dueAt, Instant now) {
        if (!dueAt.isAfter(now)) {
            return 0;
        }
        return elapsedMinutes(now, dueAt);
    }

    public boolean isWorkingDay(LocalDate date) {
        return workdays.contains(date.getDayOfWeek()) && !holidays.contains(date);
    }

    private ZonedDateTime alignForward(ZonedDateTime time) {
        LocalDate date = time.toLocalDate();
        if (isWorkingDay(date)) {
            if (time.toLocalTime().isBefore(startTime)) {
                return date.atTime(startTime).atZone(zone);
            }
            if (time.toLocalTime().isBefore(endTime)) {
                return time;
            }
        }
        return nextWorkdayStart(date.plusDays(1));
    }

    private ZonedDateTime nextWorkdayStart(LocalDate from) {
        LocalDate date = from;
        for (int i = 0; i < 4000; i++) {
            if (isWorkingDay(date)) {
                return date.atTime(startTime).atZone(zone);
            }
            date = date.plusDays(1);
        }
        throw new IllegalStateException("No working day found within the calendar horizon");
    }
}

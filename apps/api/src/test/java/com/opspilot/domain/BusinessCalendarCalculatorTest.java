package com.opspilot.domain;

import com.opspilot.sla.domain.BusinessCalendarCalculator;
import org.junit.jupiter.api.Test;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.EnumSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BusinessCalendarCalculatorTest {

    private static final ZoneId UTC = ZoneId.of("UTC");
    private static final Set<DayOfWeek> MON_FRI = EnumSet.range(DayOfWeek.MONDAY, DayOfWeek.FRIDAY);

    private final BusinessCalendarCalculator calendar = new BusinessCalendarCalculator(MON_FRI,
            LocalTime.of(9, 0), LocalTime.of(17, 0), UTC, Set.of());

    @Test
    void addsMinutesInsideTheWorkingWindow() {
        Instant start = at(2026, 3, 2, 10, 0); // Monday
        assertEquals(at(2026, 3, 2, 11, 30), calendar.plusMinutes(start, 90));
    }

    @Test
    void rollsOvernightIntoTheNextWorkingDay() {
        Instant start = at(2026, 3, 2, 16, 0); // Monday
        assertEquals(at(2026, 3, 3, 9, 30), calendar.plusMinutes(start, 90));
    }

    @Test
    void skipsWeekends() {
        Instant start = at(2026, 3, 6, 16, 0); // Friday
        assertEquals(at(2026, 3, 9, 10, 0), calendar.plusMinutes(start, 120));
    }

    @Test
    void skipsConfiguredHolidays() {
        BusinessCalendarCalculator withHoliday = new BusinessCalendarCalculator(MON_FRI,
                LocalTime.of(9, 0), LocalTime.of(17, 0), UTC,
                Set.of(LocalDate.of(2026, 3, 3))); // Tuesday holiday
        Instant start = at(2026, 3, 2, 16, 0);
        assertEquals(at(2026, 3, 4, 9, 30), withHoliday.plusMinutes(start, 90));
    }

    @Test
    void clampsStartsBeforeBusinessHours() {
        Instant start = at(2026, 3, 2, 6, 0);
        assertEquals(at(2026, 3, 2, 9, 30), calendar.plusMinutes(start, 30));
    }

    @Test
    void elapsedMinutesIgnoresClosedHoursAndWeekends() {
        Instant friday = at(2026, 3, 6, 16, 0);
        Instant monday = at(2026, 3, 9, 10, 0);
        assertEquals(120, calendar.elapsedMinutes(friday, monday));
        assertEquals(0, calendar.elapsedMinutes(monday, friday));
    }

    @Test
    void remainingMinutesStopsAtZero() {
        Instant due = at(2026, 3, 2, 11, 0);
        assertEquals(0, calendar.remainingMinutes(due, at(2026, 3, 2, 12, 0)));
        assertEquals(60, calendar.remainingMinutes(due, at(2026, 3, 2, 10, 0)));
    }

    @Test
    void rejectsInvalidWorkdayWindows() {
        assertThrows(IllegalArgumentException.class, () -> new BusinessCalendarCalculator(MON_FRI,
                LocalTime.of(17, 0), LocalTime.of(9, 0), UTC, Set.of()));
    }

    @Test
    void weekendStartsMoveToMonday() {
        Instant saturday = at(2026, 3, 7, 12, 0);
        assertTrue(calendar.plusMinutes(saturday, 0).equals(saturday));
        assertEquals(at(2026, 3, 9, 9, 15), calendar.plusMinutes(saturday, 15));
    }

    private static Instant at(int year, int month, int day, int hour, int minute) {
        return ZonedDateTime.of(year, month, day, hour, minute, 0, 0, UTC).toInstant();
    }
}

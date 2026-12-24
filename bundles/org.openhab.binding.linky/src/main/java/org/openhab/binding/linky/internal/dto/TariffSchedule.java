/*
 * Copyright (c) 2010-2026 Contributors to the openHAB project
 *
 * See the NOTICE file(s) distributed with this work for additional
 * information.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package org.openhab.binding.linky.internal.dto;

import java.time.Instant;
import java.time.LocalDate;
import java.time.MonthDay;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.time.temporal.ChronoField;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

import com.google.gson.annotations.SerializedName;

/**
 * Describes a seasonal tariff schedule and its daily off-peak time ranges.
 *
 * @author Gaël L'hopital - Initial contribution
 */
@NonNullByDefault
public class TariffSchedule {
    private static final DateTimeFormatter SEASON_DATE_FORMATTER = new DateTimeFormatterBuilder().appendPattern("dd/MM")
            .parseDefaulting(ChronoField.YEAR, 2000).toFormatter(Locale.ROOT).withResolverStyle(ResolverStyle.STRICT);

    /**
     * The season associated with a tariff schedule.
     */
    public enum Season {
        ANNUELLE,
        HIVER,
        ETE;
    }

    @SerializedName("saison")
    private final Season season;

    @SerializedName("periodeSaison")
    private final @Nullable String monthDayRange;

    @SerializedName(value = "programmationHoraireHC", //
            alternate = { "programmationHoraireHCSH", "programmationHoraireHCSB" })
    // HCSB stands for Heures Creuses Saison Basse , HCDH for Heures Creuses Saison Haute
    private final String hourlySchedule;

    public TariffSchedule(Season season, @Nullable String monthDayRange, String hourlySchedule) {
        this.season = season;
        this.monthDayRange = monthDayRange;
        this.hourlySchedule = hourlySchedule;
    }

    public Season getSeason() {
        return season;
    }

    /**
     * Gets the first or last day of this schedule's seasonal date range.
     *
     * @param num 0 for start, 1 for end
     * @return the expected day, or null if this schedule has no seasonal range
     * @throws DateTimeParseException if the seasonal range is malformed
     */
    private @Nullable MonthDay getBound(int num) {
        String localRange = monthDayRange;
        if (localRange == null) {
            return null;
        }

        String[] bounds = localRange.split("-", -1);
        if (bounds.length != 2) {
            throw new DateTimeParseException("Invalid seasonal period", localRange, 0);
        }

        return MonthDay.from(SEASON_DATE_FORMATTER.parse(bounds[num]));
    }

    /**
     * Gets the end of the seasonal period containing or following {@code now}.
     * For a schedule without an explicit seasonal range, the period ends at the end of the
     * current calendar year.
     *
     * @param now the reference instant
     * @param zoneId the time zone used to determine the current date
     * @return the last instant of the seasonal period
     */
    public ZonedDateTime getEnding(Instant now, ZoneId zoneId) {
        LocalDate current = now.atZone(zoneId).toLocalDate();
        LocalDate ending = null;
        MonthDay endBond = getBound(1);
        if (endBond != null) {
            MonthDay currentMonthDay = MonthDay.from(current);
            int yearInc = 0;
            if (currentMonthDay.isAfter(endBond)) {
                yearInc = 1;
            }
            ending = LocalDate.of(current.getYear() + yearInc, endBond.getMonth(), endBond.getDayOfMonth());
        } else {
            ending = LocalDate.of(current.getYear(), 12, 31);
        }
        return ending.plusDays(1).atStartOfDay(zoneId).minusSeconds(1);
    }

    /**
     * Parses the configured daily off-peak time ranges.
     *
     * @return the time ranges defined by this schedule
     * @throws DateTimeParseException if any range is malformed
     */
    public List<TimeRange> getSchedules() {
        List<TimeRange> plages = new ArrayList<>();
        String[] ranges = hourlySchedule.split(",");
        for (String range : ranges) {
            String[] bounds = range.trim().split("-");
            if (bounds.length != 2) {
                throw new DateTimeParseException("Invalid hourly schedule range", range, 0);
            }
            plages.add(new TimeRange(bounds[0].trim(), bounds[1].trim()));
        }
        return plages;
    }

    /**
     * Gets the active daily time range at the given instant.
     *
     * @param instant the instant to check
     * @param zoneId the time zone used to interpret the daily time ranges
     * @return the active time range, or {@code null} if none is active
     */
    public @Nullable TimeRange getActiveTimeRange(Instant instant, ZoneId zoneId) {
        return getSchedules().stream().filter(range -> range.contains(instant, zoneId)).findFirst().orElse(null);
    }

    /**
     * Gets the next time range whose start is after the given instant, wrapping to the first
     * range of the next daily cycle when necessary.
     *
     * @param instant the reference instant
     * @param zoneId the time zone used to compare daily start times
     * @return the next time range
     * @throws java.util.NoSuchElementException if this schedule defines no time ranges
     */
    public TimeRange getNextTimeRange(Instant instant, ZoneId zoneId) {
        List<TimeRange> ranges = getSchedules();
        return ranges.stream().filter(range -> range.startsAfter(instant, zoneId)).min(TimeRange::compareStart)
                .orElseGet(() -> ranges.stream().min(TimeRange::compareStart).orElseThrow());
    }

    /**
     * Checks whether a month and day fall within this schedule's seasonal date range.
     * A range that crosses the end of the calendar year is supported.
     *
     * @param current the month and day to check
     * @return true if the date falls within the configured seasonal range
     */
    public boolean contains(MonthDay current) {
        MonthDay start = getBound(0);
        MonthDay end = getBound(1);

        return start == null || end == null ? false : //
                start.isAfter(end) ? //
                        !(current.isBefore(start) && current.isAfter(end))
                        : !(current.isBefore(start) || current.isAfter(end));
    }

    public static @Nullable TariffSchedule getActive(@Nullable List<TariffSchedule> schedules, Instant instant,
            ZoneId zoneId) {
        if (schedules == null || schedules.isEmpty()) {
            return null;
        }
        MonthDay currentMonthDay = MonthDay.from(instant.atZone(zoneId).toLocalDate());
        TariffSchedule currentSchedule = null;
        for (TariffSchedule schedule : schedules) {
            if (Season.ANNUELLE.equals(schedule.getSeason()) && currentSchedule == null) {
                currentSchedule = schedule;
            } else if (schedule.contains(currentMonthDay)) {
                return schedule;
            }
        }
        return currentSchedule;
    }
}

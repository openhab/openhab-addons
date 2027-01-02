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
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.SignStyle;
import java.time.temporal.ChronoField;
import java.util.Comparator;
import java.util.Locale;
import java.util.Optional;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * An hourly time range, which may extend across midnight.
 *
 * @author Gaël L'hopital - Initial contribution
 */
@NonNullByDefault
public class TimeRange {
    private static final DateTimeFormatter TIME_FORMATTER = new DateTimeFormatterBuilder()
            .appendValue(ChronoField.HOUR_OF_DAY, 1, 2, SignStyle.NOT_NEGATIVE).appendLiteral('h')
            .appendValue(ChronoField.MINUTE_OF_HOUR, 2).toFormatter(Locale.ROOT);

    private final LocalTime start;
    private final LocalTime end;

    /**
     * Creates a time range by parsing local times in the HHhmm format.
     *
     * @param start the start time, such as '5h24'
     * @param end the end time, such as '16h54'
     */
    public TimeRange(String start, String end) {
        this.start = LocalTime.from(TIME_FORMATTER.parse(start));
        this.end = LocalTime.from(TIME_FORMATTER.parse(end));
    }

    public boolean startsAfter(Instant instant, ZoneId zoneId) {
        LocalDateTime startingDateTime = instant.atZone(zoneId).toLocalDate().atTime(start);
        var offsets = zoneId.getRules().getValidOffsets(startingDateTime);
        return offsets.isEmpty() ? startingDateTime.atZone(zoneId).toInstant().isAfter(instant)
                : offsets.stream().map(startingDateTime::toInstant).anyMatch(starting -> starting.isAfter(instant));
    }

    public int compareStart(TimeRange other) {
        return start.compareTo(other.start);
    }

    /**
     * Checks whether an instant falls within this range in the given time zone.
     * Both the start and end times are included.
     *
     * @param instant the instant to check
     * @param zoneId the time zone used to interpret the range
     * @return true if the local time falls within this range
     */
    public boolean contains(Instant instant, ZoneId zoneId) {
        LocalTime current = instant.atZone(zoneId).toLocalTime();
        return start.isAfter(end) ? !current.isBefore(start) || !current.isAfter(end)
                : !(current.isBefore(start) || current.isAfter(end));
    }

    /**
     * Gets the end instant for the occurrence of this range at or after instant.
     *
     * @param the reference instant
     * @param zoneId the time zone used to interpret the range
     * @return the instant at which this occurrence ends
     */
    public Instant getEnding(Instant instant, ZoneId zoneId) {
        LocalDate currentDate = instant.atZone(zoneId).toLocalDate();
        LocalTime currentTime = instant.atZone(zoneId).toLocalTime();
        LocalDate endingDate = end.isBefore(currentTime) ? currentDate.plusDays(1) : currentDate;
        Instant ending = resolve(endingDate, end, instant, zoneId, false);
        if (ending.isBefore(instant)) {
            ending = resolve(endingDate.plusDays(1), end, instant, zoneId, false);
        }
        return ending;
    }

    /**
     * Gets the start instant for the occurrence of this range at or after instant.
     * If now is within the range, this is the start of the current occurrence.
     *
     * @param the reference instant
     * @param zoneId the time zone used to interpret the range
     * @return the instant at which this occurrence starts
     */
    public Instant getStarting(Instant instant, ZoneId zoneId) {
        LocalDate currentDate = instant.atZone(zoneId).toLocalDate();
        LocalTime currentTime = instant.atZone(zoneId).toLocalTime();
        boolean active = contains(instant, zoneId);

        LocalDate startingDate;
        if (start.isAfter(end)) {
            startingDate = currentTime.isAfter(end) ? currentDate : currentDate.minusDays(1);
        } else {
            startingDate = end.isBefore(currentTime) ? currentDate.plusDays(1) : currentDate;
        }

        if (!active && resolve(currentDate, start, instant, zoneId, false).isAfter(instant)) {
            startingDate = currentDate;
        }

        return resolve(startingDate, start, instant, zoneId, active);
    }

    private static Instant resolve(LocalDate date, LocalTime time, Instant reference, ZoneId zoneId,
            boolean preferPast) {
        LocalDateTime localDateTime = date.atTime(time);
        var offsets = zoneId.getRules().getValidOffsets(localDateTime);
        if (offsets.isEmpty()) {
            return localDateTime.atZone(zoneId).toInstant();
        }

        var candidates = offsets.stream().map(localDateTime::toInstant).toList();
        if (preferPast) {
            Optional<Instant> past = candidates.stream().filter(candidate -> !candidate.isAfter(reference))
                    .max(Comparator.naturalOrder());
            if (past.isPresent()) {
                return past.get();
            }
        }
        return candidates.stream().filter(candidate -> !candidate.isBefore(reference)).min(Comparator.naturalOrder())
                .orElseGet(() -> candidates.stream().max(Comparator.naturalOrder()).orElseThrow());
    }

    @Override
    public String toString() {
        return "TimeRange [start=" + start + ", end=" + end + "]";
    }
}

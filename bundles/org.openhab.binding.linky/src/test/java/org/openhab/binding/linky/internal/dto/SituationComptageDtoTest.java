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

import static org.junit.jupiter.api.Assertions.*;

import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.openhab.binding.linky.internal.dto.PrmDetail.DicEntry;
import org.openhab.binding.linky.internal.dto.PrmDetail.Disjoncteur;
import org.openhab.binding.linky.internal.dto.PrmDetail.DispositifComptage;
import org.openhab.binding.linky.internal.dto.PrmDetail.SituationComptageDto;
import org.openhab.binding.linky.internal.dto.TariffSchedule.Season;

/**
 * Tests for selection of the active seasonal meter schedule.
 *
 * @author Gael L'hopital - Initial contribution
 */
class SituationComptageDtoTest {
    private static final ZoneId TIME_ZONE = ZoneId.of("Europe/Paris");

    private static final TariffSchedule ANNUAL = new TariffSchedule(Season.ANNUELLE, null, "23h54-5h24, 14h24-16h54");
    private static final TariffSchedule SUMMER = new TariffSchedule(Season.ETE, "01/04-31/10",
            "23h54-5h24, 14h24-16h54");
    private static final TariffSchedule WINTER = new TariffSchedule(Season.HIVER, "01/11-31/03",
            "23h54-5h24, 14h24-16h54");

    @Test
    void selectsSeasonalScheduleAndUsesAnnualAsFallback() {
        SituationComptageDto dto = createDto(ANNUAL, WINTER, SUMMER);

        assertEquals(SUMMER, TariffSchedule.getActive(dto.programmationHoraireCompteur(),
                Instant.parse("2026-07-15T12:00:00Z"), TIME_ZONE));
        assertEquals(WINTER, TariffSchedule.getActive(dto.programmationHoraireCompteur(),
                Instant.parse("2026-12-15T12:00:00Z"), TIME_ZONE));
        assertEquals(ANNUAL,
                TariffSchedule.getActive(createDto(ANNUAL).programmationHoraireCompteur(), Instant.EPOCH, TIME_ZONE));
    }

    @Test
    void includesSeasonBoundariesAndHandlesPeriodsAcrossYearEnd() {
        SituationComptageDto dto = createDto(WINTER, SUMMER);

        assertEquals(WINTER, TariffSchedule.getActive(dto.programmationHoraireCompteur(),
                Instant.parse("2026-03-31T12:00:00Z"), TIME_ZONE));
        assertEquals(SUMMER, TariffSchedule.getActive(dto.programmationHoraireCompteur(),
                Instant.parse("2026-04-01T12:00:00Z"), TIME_ZONE));
        assertEquals(WINTER, TariffSchedule.getActive(dto.programmationHoraireCompteur(),
                Instant.parse("2026-11-01T12:00:00Z"), TIME_ZONE));
        assertEquals(WINTER, TariffSchedule.getActive(dto.programmationHoraireCompteur(),
                Instant.parse("2027-01-15T12:00:00Z"), TIME_ZONE));
    }

    @Test
    void parsesMultipleHourlyRangesAndMatchesInstants() {

        TariffSchedule schedule = new TariffSchedule(Season.HIVER, null, "23h54-5h24, 14h24-16h54");
        List<TimeRange> plages = schedule.getSchedules();
        String s2 = List.of(new TimeRange("23h54", "5h24"), new TimeRange("14h24", "16h54")).toString();
        assertEquals(s2, plages.toString());
        assertEquals(plages.get(0).toString(),
                schedule.getActiveTimeRange(Instant.parse("2026-07-15T22:00:00Z"), TIME_ZONE).toString());
        assertEquals(plages.get(1).toString(),
                schedule.getActiveTimeRange(Instant.parse("2026-07-15T12:30:00Z"), TIME_ZONE).toString());
        assertNull(schedule.getActiveTimeRange(Instant.parse("2026-07-15T10:00:00Z"), TIME_ZONE));
        assertEquals(plages.get(1).toString(),
                schedule.getNextTimeRange(Instant.parse("2026-07-15T10:00:00Z"), TIME_ZONE).toString());
        assertEquals(plages.get(0).toString(),
                schedule.getNextTimeRange(Instant.parse("2026-07-15T20:00:00Z"), TIME_ZONE).toString());
        assertEquals(plages.get(1).toString(),
                schedule.getNextTimeRange(Instant.parse("2026-07-15T22:00:00Z"), TIME_ZONE).toString());
    }

    @Test
    void calculatesTimeRangeEndingFromCurrentInstant() {
        TimeRange daytime = new TimeRange("14h24", "16h54");
        TimeRange overnight = new TimeRange("23h54", "5h24");

        assertEquals(Instant.parse("2026-07-15T14:54:00Z"),
                daytime.getEnding(Instant.parse("2026-07-15T12:30:00Z"), TIME_ZONE));
        assertEquals(Instant.parse("2026-07-16T03:24:00Z"),
                overnight.getEnding(Instant.parse("2026-07-15T21:54:00Z"), TIME_ZONE));
        assertEquals(Instant.parse("2026-07-16T03:24:00Z"),
                overnight.getEnding(Instant.parse("2026-07-16T01:00:00Z"), TIME_ZONE));
    }

    @Test
    void calculatesTimeRangeStartingFromCurrentInstant() {
        TimeRange daytime = new TimeRange("14h24", "16h54");
        TimeRange overnight = new TimeRange("23h54", "5h24");

        assertEquals(Instant.parse("2026-07-15T12:24:00Z"),
                daytime.getStarting(Instant.parse("2026-07-15T10:00:00Z"), TIME_ZONE));
        assertEquals(Instant.parse("2026-07-15T12:24:00Z"),
                daytime.getStarting(Instant.parse("2026-07-15T12:30:00Z"), TIME_ZONE));
        assertEquals(Instant.parse("2026-07-15T21:54:00Z"),
                overnight.getStarting(Instant.parse("2026-07-15T10:00:00Z"), TIME_ZONE));
        assertEquals(Instant.parse("2026-07-15T21:54:00Z"),
                overnight.getStarting(Instant.parse("2026-07-15T21:54:00Z"), TIME_ZONE));
        assertEquals(Instant.parse("2026-07-15T21:54:00Z"),
                overnight.getStarting(Instant.parse("2026-07-16T01:00:00Z"), TIME_ZONE));
    }

    private static SituationComptageDto createDto(TariffSchedule... schedules) {
        List<TariffSchedule> program = List.of(schedules);
        return new SituationComptageDto(new ArrayList<>(), new Disjoncteur(new DicEntry("", "")),
                new DispositifComptage(new DicEntry("", "")), program);
    }
}

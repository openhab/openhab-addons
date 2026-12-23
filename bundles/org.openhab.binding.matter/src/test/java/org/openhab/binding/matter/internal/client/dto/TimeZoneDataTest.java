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
package org.openhab.binding.matter.internal.client.dto;

import static org.junit.jupiter.api.Assertions.*;

import java.time.Instant;
import java.time.ZoneId;
import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.matter.internal.client.dto.TimeZoneData.Period;

/**
 * Tests for {@link TimeZoneData}.
 *
 * @author Florian Hotze - Initial contribution
 */
@NonNullByDefault
public class TimeZoneDataTest {

    private static final Instant WINTER = Instant.parse("2026-01-15T12:00:00Z");
    private static final Instant DST_START_2026 = Instant.parse("2026-03-29T01:00:00Z");
    private static final Instant DST_END_2026 = Instant.parse("2026-10-25T01:00:00Z");

    @Test
    public void zoneWithDaylightSaving() {
        TimeZoneData data = TimeZoneData.of(ZoneId.of("Europe/Berlin"), WINTER);

        assertEquals("Europe/Berlin", data.name());
        assertEquals(period("2025-10-26T01:00:00Z", "2026-03-29T01:00:00Z", 3600, 0), data.periods().get(0));
        assertEquals(period("2026-03-29T01:00:00Z", "2026-10-25T01:00:00Z", 3600, 3600), data.periods().get(1));
        assertEquals(period("2026-10-25T01:00:00Z", "2027-03-28T01:00:00Z", 3600, 0), data.periods().get(2));
    }

    @Test
    public void periodsHaveNoGapsAndCoverTheHorizon() {
        List<Period> periods = TimeZoneData.of(ZoneId.of("America/New_York"), WINTER).periods();

        for (int i = 1; i < periods.size(); i++) {
            assertEquals(periods.get(i - 1).end(), periods.get(i).start());
        }
        Long end = periods.getLast().end();
        assertNotNull(end);
        assertTrue(Instant.ofEpochMilli(end).isAfter(Instant.parse("2036-01-01T00:00:00Z")));
    }

    @Test
    public void transitionStartsNewPeriod() {
        ZoneId zone = ZoneId.of("Europe/Berlin");

        assertEquals(DST_START_2026.toEpochMilli(), TimeZoneData.of(zone, DST_START_2026).periods().getFirst().start());
        assertEquals(DST_START_2026.toEpochMilli(),
                TimeZoneData.of(zone, DST_END_2026.minusMillis(1)).periods().getFirst().start());
    }

    @Test
    public void zoneWithoutDaylightSaving() {
        List<Period> periods = TimeZoneData.of(ZoneId.of("Asia/Tokyo"), WINTER).periods();

        assertEquals(1, periods.size());
        assertNull(periods.getFirst().end());
        assertEquals(9 * 3600, periods.getFirst().standardOffset());
        assertEquals(0, periods.getFirst().dstOffset());
    }

    @Test
    public void fixedOffset() {
        assertEquals(List.of(new Period(null, null, -5 * 3600, 0)),
                TimeZoneData.of(ZoneId.of("-05:00"), WINTER).periods());
    }

    @Test
    public void halfHourDaylightSaving() {
        // Lord Howe Island is at UTC+10:30, and at UTC+11 in summer
        Period summer = TimeZoneData.of(ZoneId.of("Australia/Lord_Howe"), WINTER).periods().getFirst();

        assertEquals(37800, summer.standardOffset());
        assertEquals(1800, summer.dstOffset());
    }

    private static Period period(String start, String end, int standardOffset, int dstOffset) {
        return new Period(Instant.parse(start).toEpochMilli(), Instant.parse(end).toEpochMilli(), standardOffset,
                dstOffset);
    }
}

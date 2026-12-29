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
package org.openhab.binding.matter.internal.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.math.BigInteger;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.matter.internal.client.dto.cluster.gen.TimeSynchronizationCluster.DSTOffsetStruct;
import org.openhab.binding.matter.internal.client.dto.cluster.gen.TimeSynchronizationCluster.TimeZoneStruct;

/**
 * Tests for {@link TimeZoneData}
 *
 * @author Florian Hotze - Initial contribution
 */
@NonNullByDefault
public class TimeZoneDataTest {

    private static final BigInteger MATTER_EPOCH = TimeZoneData.toEpochUs(Instant.parse("2000-01-01T00:00:00Z"));
    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");
    private static final Instant WINTER = Instant.parse("2026-01-15T12:00:00Z");
    private static final Instant SUMMER = Instant.parse("2026-07-15T12:00:00Z");

    @Test
    public void timeZoneHasStandardOffset() {
        List<TimeZoneStruct> timeZones = TimeZoneData.timeZones(BERLIN, SUMMER);

        assertEquals(1, timeZones.size());
        assertEquals("Europe/Berlin", timeZones.getFirst().name);
        assertEquals(3600, timeZones.getFirst().offset);
        assertEquals(MATTER_EPOCH, timeZones.getFirst().validAt);
    }

    @Test
    public void upcomingDaylightSaving() {
        List<DSTOffsetStruct> dstOffsets = TimeZoneData.dstOffsets(BERLIN, WINTER, 2);

        assertEquals(2, dstOffsets.size());
        assertDstOffset(3600, "2026-03-29T01:00:00Z", "2026-10-25T01:00:00Z", dstOffsets.get(0));
        assertDstOffset(3600, "2027-03-28T01:00:00Z", "2027-10-31T01:00:00Z", dstOffsets.get(1));
    }

    @Test
    public void currentDaylightSaving() {
        List<DSTOffsetStruct> dstOffsets = TimeZoneData.dstOffsets(BERLIN, SUMMER, 1);

        assertEquals(1, dstOffsets.size());
        assertDstOffset(3600, "2026-03-29T01:00:00Z", "2026-10-25T01:00:00Z", dstOffsets.getFirst());
    }

    @Test
    public void noDaylightSavingIsPermanentZeroOffset() {
        for (String zone : List.of("Asia/Tokyo", "-05:00")) {
            List<DSTOffsetStruct> dstOffsets = TimeZoneData.dstOffsets(ZoneId.of(zone), WINTER, 2);

            assertEquals(1, dstOffsets.size());
            assertEquals(0, dstOffsets.getFirst().offset);
            assertEquals(MATTER_EPOCH, dstOffsets.getFirst().validStarting);
            assertNull(dstOffsets.getFirst().validUntil);
        }
    }

    @Test
    public void daylightSavingEndsAtStandardOffsetChange() {
        // Moscow changed its standard offset from UTC+3 to UTC+4 in March 2011
        List<DSTOffsetStruct> dstOffsets = TimeZoneData.dstOffsets(ZoneId.of("Europe/Moscow"),
                Instant.parse("2010-07-15T12:00:00Z"), 5);

        assertEquals(1, dstOffsets.size());
        assertDstOffset(3600, "2010-03-27T23:00:00Z", "2010-10-30T23:00:00Z", dstOffsets.getFirst());
    }

    @Test
    public void epochMicroseconds() {
        assertEquals(new BigInteger("1768478400000000"), TimeZoneData.toEpochUs(WINTER));
        assertEquals(new BigInteger("946684800000000"), TimeZoneData.toEpochUs(Instant.EPOCH));
    }

    private static void assertDstOffset(int offset, String start, String end, DSTOffsetStruct actual) {
        assertEquals(offset, actual.offset);
        assertEquals(TimeZoneData.toEpochUs(Instant.parse(start)), actual.validStarting);
        assertEquals(TimeZoneData.toEpochUs(Instant.parse(end)), actual.validUntil);
    }
}

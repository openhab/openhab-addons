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

import java.math.BigInteger;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.time.zone.ZoneOffsetTransition;
import java.time.zone.ZoneRules;
import java.util.ArrayList;
import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.matter.internal.client.dto.cluster.gen.TimeSynchronizationCluster.DSTOffsetStruct;
import org.openhab.binding.matter.internal.client.dto.cluster.gen.TimeSynchronizationCluster.TimeZoneStruct;

/**
 * Converts times and time zones to the data of the
 * {@link org.openhab.binding.matter.internal.client.dto.cluster.gen.TimeSynchronizationCluster}.
 *
 * @author Florian Hotze - Initial contribution
 */
@NonNullByDefault
class TimeZoneData {

    // matter.js expects times relative to the Unix epoch, and converts them to the Matter epoch
    private static final BigInteger MATTER_EPOCH = BigInteger.valueOf(946_684_800_000_000L);

    private TimeZoneData() {
    }

    /**
     * Only contains the current standard offset, so it has to be sent again when that changes
     */
    static List<TimeZoneStruct> timeZones(ZoneId zone, Instant now) {
        int offset = zone.getRules().getStandardOffset(now).getTotalSeconds();
        return List.of(new TimeZoneStruct(offset, MATTER_EPOCH, zone.getId()));
    }

    /**
     * The current and next daylight saving periods, up to the next change of the standard offset
     */
    static List<DSTOffsetStruct> dstOffsets(ZoneId zone, Instant now, int maxSize) {
        ZoneRules rules = zone.getRules();
        ZoneOffset standardOffset = rules.getStandardOffset(now);
        List<DSTOffsetStruct> dstOffsets = new ArrayList<>();
        ZoneOffsetTransition previous = rules.previousTransition(now);
        Instant start = previous == null ? now : previous.getInstant();
        while (start != null && dstOffsets.size() < maxSize && rules.getStandardOffset(start).equals(standardOffset)) {
            ZoneOffsetTransition next = rules.nextTransition(start);
            Instant end = next == null ? null : next.getInstant();
            int offset = (int) rules.getDaylightSavings(start).toSeconds();
            if (offset != 0) {
                dstOffsets.add(new DSTOffsetStruct(offset, toEpochUs(start), end == null ? null : toEpochUs(end)));
            }
            start = end;
        }
        // With an empty list the device has no local time, so no daylight saving is a permanent offset of 0
        return dstOffsets.isEmpty() ? List.of(new DSTOffsetStruct(0, MATTER_EPOCH, null)) : dstOffsets;
    }

    /**
     * Matter cannot represent times before its own epoch, so these become the Matter epoch
     */
    static BigInteger toEpochUs(Instant time) {
        return BigInteger.valueOf(ChronoUnit.MICROS.between(Instant.EPOCH, time)).max(MATTER_EPOCH);
    }
}

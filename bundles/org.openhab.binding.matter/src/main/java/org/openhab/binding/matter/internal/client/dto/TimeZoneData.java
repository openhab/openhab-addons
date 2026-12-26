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

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.zone.ZoneOffsetTransition;
import java.time.zone.ZoneRules;
import java.util.ArrayList;
import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

/**
 * A time zone and its upcoming UTC offsets, used to set the local time of devices
 *
 * @param name the time zone ID
 * @param periods periods of constant UTC offset without gaps, in chronological order
 *
 * @author Florian Hotze - Initial contribution
 */
@NonNullByDefault
public record TimeZoneData(String name, List<Period> periods) {

    // Long enough that the data does not have to be renewed while the binding is connected to the Matter server
    private static final Duration HORIZON = Duration.ofDays(10 * 365);

    /**
     * A period of constant UTC offset, which is the sum of the standard offset and the daylight saving offset
     *
     * @param start start in milliseconds since the Unix epoch, null if the offset has always applied
     * @param end end in milliseconds since the Unix epoch, null if the offset applies permanently
     * @param standardOffset standard offset from UTC in seconds
     * @param dstOffset daylight saving offset in seconds
     */
    public record Period(@Nullable Long start, @Nullable Long end, int standardOffset, int dstOffset) {
    }

    /**
     * Creates the data of a time zone, starting with the period that contains the given time
     */
    public static TimeZoneData of(ZoneId zone, Instant from) {
        ZoneRules rules = zone.getRules();
        Instant horizon = from.plus(HORIZON);
        List<Period> periods = new ArrayList<>();

        // previousTransition is exclusive, but a transition right at the given time starts the current period
        ZoneOffsetTransition start = rules.previousTransition(from.plusNanos(1));
        Instant time = from;
        while (true) {
            ZoneOffsetTransition end = rules.nextTransition(time);
            ZoneOffset standardOffset = rules.getStandardOffset(time);
            int dstOffset = rules.getOffset(time).getTotalSeconds() - standardOffset.getTotalSeconds();
            periods.add(new Period(toMillis(start), toMillis(end), standardOffset.getTotalSeconds(), dstOffset));
            if (end == null || end.getInstant().isAfter(horizon)) {
                return new TimeZoneData(zone.getId(), List.copyOf(periods));
            }
            start = end;
            time = end.getInstant();
        }
    }

    private static @Nullable Long toMillis(@Nullable ZoneOffsetTransition transition) {
        return transition == null ? null : transition.getInstant().toEpochMilli();
    }
}

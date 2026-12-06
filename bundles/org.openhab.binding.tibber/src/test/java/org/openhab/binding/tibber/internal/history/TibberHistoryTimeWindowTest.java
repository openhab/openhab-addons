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
package org.openhab.binding.tibber.internal.history;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.ZoneId;
import java.time.ZonedDateTime;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.tibber.internal.history.TibberHistory.TimeWindow;

/**
 * The {@link TibberHistoryTimeWindowTest} checks that the period boundaries of the history windows are computed in
 * the local time zone of the binding, including the days of the daylight saving time changes.
 *
 * @author Bernd Weymann - Initial contribution
 */
@NonNullByDefault
public class TibberHistoryTimeWindowTest {

    private static final ZoneId ZONE = ZoneId.of("Europe/Berlin");

    /**
     * 2026-03-29 is the day the daylight saving time starts in Europe/Berlin (02:00 CET becomes 03:00 CEST).
     */
    @Test
    void whenDstStartsThenCompletedPeriodsStartAtLocalMidnight() {
        // Arrange
        ZonedDateTime now = ZonedDateTime.of(2026, 3, 29, 12, 0, 0, 0, ZONE);

        // Act + Assert
        assertEquals(ZonedDateTime.of(2026, 3, 28, 0, 0, 0, 0, ZONE).toInstant(),
                TimeWindow.DAILY.lastCompletedPeriodStart(now));
        assertEquals(ZonedDateTime.of(2026, 3, 16, 0, 0, 0, 0, ZONE).toInstant(),
                TimeWindow.WEEKLY.lastCompletedPeriodStart(now));
        assertEquals(ZonedDateTime.of(2026, 2, 1, 0, 0, 0, 0, ZONE).toInstant(),
                TimeWindow.MONTHLY.lastCompletedPeriodStart(now));
        assertEquals(ZonedDateTime.of(2025, 1, 1, 0, 0, 0, 0, ZONE).toInstant(),
                TimeWindow.ANNUAL.lastCompletedPeriodStart(now));
    }

    /**
     * 2026-10-25 is the day the daylight saving time ends in Europe/Berlin (03:00 CEST becomes 02:00 CET), so
     * 2026-10-26 is the first day in standard time.
     */
    @Test
    void whenDstEndsThenCompletedPeriodsStartAtLocalMidnight() {
        // Arrange
        ZonedDateTime now = ZonedDateTime.of(2026, 10, 26, 10, 0, 0, 0, ZONE);

        // Act + Assert
        assertEquals(ZonedDateTime.of(2026, 10, 25, 0, 0, 0, 0, ZONE).toInstant(),
                TimeWindow.DAILY.lastCompletedPeriodStart(now));
        assertEquals(ZonedDateTime.of(2026, 10, 19, 0, 0, 0, 0, ZONE).toInstant(),
                TimeWindow.WEEKLY.lastCompletedPeriodStart(now));
        assertEquals(ZonedDateTime.of(2026, 9, 1, 0, 0, 0, 0, ZONE).toInstant(),
                TimeWindow.MONTHLY.lastCompletedPeriodStart(now));
        assertEquals(ZonedDateTime.of(2025, 1, 1, 0, 0, 0, 0, ZONE).toInstant(),
                TimeWindow.ANNUAL.lastCompletedPeriodStart(now));
    }

    @Test
    void whenCurrentPeriodStartIsComputedThenDstDaysKeepLocalMidnight() {
        // Arrange
        ZonedDateTime afterDstStart = ZonedDateTime.of(2026, 3, 29, 12, 0, 0, 0, ZONE);
        ZonedDateTime afterDstEnd = ZonedDateTime.of(2026, 10, 26, 10, 0, 0, 0, ZONE);

        // Act + Assert
        assertEquals(ZonedDateTime.of(2026, 3, 23, 0, 0, 0, 0, ZONE).toInstant(),
                TibberHistoryAggregator.currentPeriodStart(TimeWindow.WEEKLY, afterDstStart));
        assertEquals(ZonedDateTime.of(2026, 3, 1, 0, 0, 0, 0, ZONE).toInstant(),
                TibberHistoryAggregator.currentPeriodStart(TimeWindow.MONTHLY, afterDstStart));
        assertEquals(ZonedDateTime.of(2026, 10, 26, 0, 0, 0, 0, ZONE).toInstant(),
                TibberHistoryAggregator.currentPeriodStart(TimeWindow.DAILY, afterDstEnd));
        assertEquals(ZonedDateTime.of(2026, 10, 26, 0, 0, 0, 0, ZONE).toInstant(),
                TibberHistoryAggregator.currentPeriodStart(TimeWindow.WEEKLY, afterDstEnd));
        assertEquals(ZonedDateTime.of(2026, 10, 1, 0, 0, 0, 0, ZONE).toInstant(),
                TibberHistoryAggregator.currentPeriodStart(TimeWindow.MONTHLY, afterDstEnd));
    }
}

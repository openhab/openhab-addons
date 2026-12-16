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
package org.openhab.binding.mercedesme.internal.handler;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

/**
 * {@link ManualClock} is a clock that only moves when a test advances it. Its monotonic time ({@link #nanoTime()})
 * follows {@link #advance(Duration)} only, its wall time can also be adjusted on its own.
 *
 * <p>
 * Not annotated with {@code @NonNullByDefault}: the JDK types it implements carry no null annotations.
 *
 * @author Simon Spielmann - Initial contribution
 */
class ManualClock extends Clock {
    private final Instant start;
    private long nanos;
    private Duration wallAdjustment = Duration.ZERO;

    ManualClock(Instant start) {
        this.start = start;
    }

    @Override
    public synchronized Instant instant() {
        return start.plusNanos(nanos).plus(wallAdjustment);
    }

    synchronized long nanoTime() {
        return nanos;
    }

    synchronized void advance(Duration duration) {
        nanos += duration.toNanos();
    }

    /** Moves only the wall time, like a change of the system time. */
    synchronized void adjustWallClock(Duration adjustment) {
        wallAdjustment = wallAdjustment.plus(adjustment);
    }

    @Override
    public ZoneId getZone() {
        return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
        return this;
    }
}

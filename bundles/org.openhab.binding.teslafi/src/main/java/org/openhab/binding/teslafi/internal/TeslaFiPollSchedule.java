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
package org.openhab.binding.teslafi.internal;

import java.time.Duration;
import java.time.Instant;
import java.util.Locale;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

/**
 * Chooses the delay until the next poll from what the last answer said about the car.
 *
 * The car is polled quickly while it is active (driving, charging or with a navigation target) and for a cooldown
 * after any change of its state, then more slowly while it idles, and slowest while it sleeps. TeslaFi pauses its own
 * polling while the car sleeps, so polling a sleeping car faster would not show a wake-up earlier. After failures the
 * delay doubles from 2 minutes up to 10 minutes. The class holds no clock; the caller passes the time.
 *
 * @author Hakan Tandogan - Initial contribution
 */
@NonNullByDefault
public class TeslaFiPollSchedule {

    /** The part of an answer that decides the polling rate. */
    public record Observation(String carState, String shiftState, boolean userPresent, String destination) {
    }

    private static final Duration MIN_INTERVAL = Duration.ofSeconds(60);
    private static final Duration BACKOFF_START = Duration.ofMinutes(2);
    private static final Duration BACKOFF_MAX = Duration.ofMinutes(10);

    private final Duration active;
    private final Duration idle;
    private final Duration sleep;
    private final Duration cooldown;

    private @Nullable Observation last;
    private Instant lastChange = Instant.EPOCH;
    private int failures;

    public TeslaFiPollSchedule(Duration active, Duration idle, Duration sleep, Duration cooldown) {
        this.active = atLeastMinimum(active);
        this.idle = atLeastMinimum(idle);
        this.sleep = atLeastMinimum(sleep);
        this.cooldown = cooldown.isNegative() ? Duration.ZERO : cooldown;
    }

    private static Duration atLeastMinimum(Duration value) {
        return value.compareTo(MIN_INTERVAL) < 0 ? MIN_INTERVAL : value;
    }

    /**
     * Delay after a usable answer.
     */
    public Duration afterAnswer(Instant now, Observation observation) {
        failures = 0;
        if (!observation.equals(last)) {
            lastChange = now;
            last = observation;
        }
        String state = observation.carState().toLowerCase(Locale.ROOT);
        if ("driving".equals(state) || "charging".equals(state) || !observation.destination().isBlank()) {
            return active;
        }
        if (Duration.between(lastChange, now).compareTo(cooldown) < 0) {
            return active;
        }
        return "sleeping".equals(state) ? sleep : idle;
    }

    /**
     * Delay after a failed poll or an answer that could not be used.
     */
    public Duration afterFailure() {
        Duration delay = BACKOFF_START.multipliedBy(1L << Math.min(failures, 4));
        failures++;
        return delay.compareTo(BACKOFF_MAX) > 0 ? BACKOFF_MAX : delay;
    }

    /**
     * Delay after TeslaFi reported the car as asleep without data: the car sleeps, so poll at the sleep rate.
     */
    public Duration afterAsleep() {
        failures = 0;
        return sleep;
    }
}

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

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.Duration;
import java.time.Instant;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.teslafi.internal.TeslaFiPollSchedule.Observation;

/**
 * @author Hakan Tandogan - Initial contribution
 */
@NonNullByDefault
class TeslaFiPollScheduleTest {

    private static final Duration ACTIVE = Duration.ofSeconds(60);
    private static final Duration IDLE = Duration.ofSeconds(120);
    private static final Duration SLEEP = Duration.ofSeconds(600);
    private static final Duration COOLDOWN = Duration.ofMinutes(15);
    private static final Instant T0 = Instant.parse("2026-01-01T12:00:00Z");

    private TeslaFiPollSchedule schedule() {
        return new TeslaFiPollSchedule(ACTIVE, IDLE, SLEEP, COOLDOWN);
    }

    private Observation obs(String state, String destination) {
        return new Observation(state, "", false, destination);
    }

    @Test
    void drivingChargingAndRouteAreActive() {
        TeslaFiPollSchedule s = schedule();
        assertEquals(ACTIVE, s.afterAnswer(T0, obs("Driving", "")));
        assertEquals(ACTIVE, s.afterAnswer(T0.plus(Duration.ofHours(1)), obs("Charging", "")));
        assertEquals(ACTIVE, s.afterAnswer(T0.plus(Duration.ofHours(2)), obs("Idling", "Somewhere")));
    }

    @Test
    void fastDuringCooldownThenIdle() {
        TeslaFiPollSchedule s = schedule();
        assertEquals(ACTIVE, s.afterAnswer(T0, obs("Idling", "")));
        assertEquals(ACTIVE, s.afterAnswer(T0.plus(Duration.ofMinutes(14)), obs("Idling", "")));
        assertEquals(IDLE, s.afterAnswer(T0.plus(Duration.ofMinutes(15)), obs("Idling", "")));
    }

    @Test
    void sleepingUsesSleepRateAfterCooldown() {
        TeslaFiPollSchedule s = schedule();
        assertEquals(ACTIVE, s.afterAnswer(T0, obs("Sleeping", "")));
        assertEquals(SLEEP, s.afterAnswer(T0.plus(Duration.ofMinutes(16)), obs("Sleeping", "")));
    }

    @Test
    void anyChangeReturnsToFast() {
        TeslaFiPollSchedule s = schedule();
        s.afterAnswer(T0, obs("Sleeping", ""));
        assertEquals(SLEEP, s.afterAnswer(T0.plus(Duration.ofMinutes(30)), obs("Sleeping", "")));
        // the car wakes up: state changes, so fast again although it is only idling
        assertEquals(ACTIVE, s.afterAnswer(T0.plus(Duration.ofMinutes(40)), obs("Idling", "")));
        assertEquals(ACTIVE, s.afterAnswer(T0.plus(Duration.ofMinutes(50)), obs("Idling", "")));
        assertEquals(IDLE, s.afterAnswer(T0.plus(Duration.ofMinutes(56)), obs("Idling", "")));
    }

    @Test
    void userPresenceAndGearCountAsChange() {
        TeslaFiPollSchedule s = schedule();
        s.afterAnswer(T0, obs("Idling", ""));
        assertEquals(IDLE, s.afterAnswer(T0.plus(Duration.ofMinutes(20)), obs("Idling", "")));
        assertEquals(ACTIVE, s.afterAnswer(T0.plus(Duration.ofMinutes(21)), new Observation("Idling", "", true, "")));
        assertEquals(ACTIVE, s.afterAnswer(T0.plus(Duration.ofMinutes(22)), new Observation("Idling", "P", true, "")));
    }

    @Test
    void unknownStateDoesNotSlowDownBeforeCooldown() {
        TeslaFiPollSchedule s = schedule();
        assertEquals(ACTIVE, s.afterAnswer(T0, obs("Driving", "")));
        assertEquals(ACTIVE, s.afterAnswer(T0.plus(Duration.ofMinutes(1)), obs("Unknown", "")));
    }

    @Test
    void failuresBackOffAndSuccessResets() {
        TeslaFiPollSchedule s = schedule();
        assertEquals(Duration.ofMinutes(2), s.afterFailure());
        assertEquals(Duration.ofMinutes(4), s.afterFailure());
        assertEquals(Duration.ofMinutes(8), s.afterFailure());
        assertEquals(Duration.ofMinutes(10), s.afterFailure());
        assertEquals(Duration.ofMinutes(10), s.afterFailure());
        s.afterAnswer(T0, obs("Idling", ""));
        assertEquals(Duration.ofMinutes(2), s.afterFailure());
    }

    @Test
    void intervalsBelowMinimumAreRaised() {
        TeslaFiPollSchedule s = new TeslaFiPollSchedule(Duration.ofSeconds(5), IDLE, SLEEP, COOLDOWN);
        assertEquals(Duration.ofSeconds(60), s.afterAnswer(T0, obs("Driving", "")));
    }

    @Test
    void asleepAnswerUsesSleepRate() {
        assertEquals(SLEEP, schedule().afterAsleep());
    }
}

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
package org.openhab.binding.mielecloud.internal.webservice.api.json;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.util.Objects;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;

import com.google.gson.Gson;

/**
 * @author Björn Lange - Initial contribution
 */
@NonNullByDefault
public class StateTest {
    @Test
    public void testNullRemainingTimeInJsonCausesRemainingTimeListToBeNull() throws IOException {
        // given:
        String json = "{ \"remainingTime\": null, \"startTime\": [0, 0], \"targetTemperature\": [{}], \"temperature\": [{}], \"elapsedTime\": [0, 0] }";

        // when:
        State state = new Gson().fromJson(json, State.class);

        // then:
        assertFalse(state.getRemainingTime().isPresent());
    }

    @Test
    public void testNullStartTimeInJsonCausesStartTimeListToBeNull() throws IOException {
        // given:
        String json = "{ \"remainingTime\": [0, 0], \"startTime\": null, \"targetTemperature\": [{}], \"temperature\": [{}], \"elapsedTime\": [0, 0] }";

        // when:
        State state = new Gson().fromJson(json, State.class);

        // then:
        assertFalse(state.getStartTime().isPresent());
    }

    @Test
    public void testNullElapsedTimeInJsonCausesElapsedTimeListToBeNull() throws IOException {
        // given:
        String json = "{ \"remainingTime\": [0, 0], \"startTime\": [0, 0], \"targetTemperature\": [{}], \"temperature\": [{}], \"elapsedTime\": null }";

        // when:
        State state = new Gson().fromJson(json, State.class);

        // then:
        assertFalse(state.getElapsedTime().isPresent());
    }

    @Test
    public void testNullTargetTemperatureInJsonIsConvertedToEmptyList() throws IOException {
        // given:
        String json = "{ \"remainingTime\": [0, 0], \"startTime\": [0, 0], \"targetTemperature\": null, \"temperature\": [{}], \"elapsedTime\": [0, 0] }";

        // when:
        State state = new Gson().fromJson(json, State.class);

        // then:
        assertNotNull(state.getTargetTemperature());
        assertTrue(state.getTargetTemperature().isEmpty());
    }

    @Test
    public void testNullTemperatureInJsonIsConvertedToEmptyList() throws IOException {
        // given:
        String json = "{ \"remainingTime\": [0, 0], \"startTime\": [0, 0], \"targetTemperature\": [{}], \"temperature\": null, \"elapsedTime\": [0, 0] }";

        // when:
        State state = new Gson().fromJson(json, State.class);

        // then:
        assertNotNull(state.getTemperature());
        assertTrue(state.getTemperature().isEmpty());
    }

    private static State state(String json) {
        return Objects.requireNonNull(new Gson().fromJson(json, State.class));
    }

    @Test
    public void statesThatDifferOnlyInTickingValuesHaveTheSameDiscreteState() {
        // given:
        State first = state("{ \"status\": {\"value_raw\": 5}, \"remainingTime\": [0, 20], \"elapsedTime\": [0, 3], "
                + "\"temperature\": [{\"value_raw\": 100}], \"batteryLevel\": 50 }");
        State second = state("{ \"status\": {\"value_raw\": 5}, \"remainingTime\": [0, 19], \"elapsedTime\": [0, 4], "
                + "\"temperature\": [{\"value_raw\": 101}], \"batteryLevel\": 49 }");

        // when/then:
        assertNotEquals(first, second);
        assertTrue(first.hasSameDiscreteStateAs(second));
    }

    @Test
    public void statesThatDifferInSomethingDiscreteDoNotHaveTheSameDiscreteState() {
        // given: the same base state, once with each of these values changed
        String base = "\"status\": {\"value_raw\": 5}, \"programPhase\": {\"value_raw\": 1}, \"light\": 1, "
                + "\"signalDoor\": false, \"startTime\": [0, 0], \"targetTemperature\": [{\"value_raw\": 180}]";
        String[][] changes = { { "\"status\": {\"value_raw\": 5}", "\"status\": {\"value_raw\": 7}" },
                { "\"programPhase\": {\"value_raw\": 1}", "\"programPhase\": {\"value_raw\": 2}" },
                { "\"light\": 1", "\"light\": 2" }, { "\"signalDoor\": false", "\"signalDoor\": true" },
                { "\"startTime\": [0, 0]", "\"startTime\": [1, 0]" },
                { "\"targetTemperature\": [{\"value_raw\": 180}]", "\"targetTemperature\": [{\"value_raw\": 190}]" } };

        for (String[] change : changes) {
            State original = state("{ " + base + " }");
            State changed = state("{ " + base.replace(change[0], change[1]) + " }");

            // when/then:
            assertFalse(original.hasSameDiscreteStateAs(changed), "Not noticed: " + change[1]);
        }
    }
}

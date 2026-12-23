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

import static org.junit.jupiter.api.Assertions.*;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;

import com.google.gson.JsonObject;

/**
 * @author Hakan Tandogan - Initial contribution
 */
@NonNullByDefault
class TeslaFiApiClientTest {

    @Test
    void parsesAnObjectWithCarState() throws Exception {
        JsonObject o = TeslaFiApiClient.parseAnswer("{\"carState\":\"Idling\",\"battery_level\":\"50.7\"}");
        assertEquals("Idling", o.get("carState").getAsString());
    }

    @Test
    void plainTextAboutSleepIsNotAnError() {
        assertThrows(TeslaFiVehicleAsleepException.class,
                () -> TeslaFiApiClient.parseAnswer("Vehicle is asleep or unavailable"));
    }

    @Test
    void otherPlainTextIsACommunicationProblem() {
        assertThrows(TeslaFiCommunicationException.class,
                () -> TeslaFiApiClient.parseAnswer("This command is not enabled"));
    }

    @Test
    void emptyAnswerIsACommunicationProblem() {
        assertThrows(TeslaFiCommunicationException.class, () -> TeslaFiApiClient.parseAnswer("  "));
    }

    @Test
    void jsonThatIsNotAnObjectIsRejected() {
        assertThrows(TeslaFiCommunicationException.class, () -> TeslaFiApiClient.parseAnswer("[1,2]"));
    }

    @Test
    void errorFieldIsACommunicationProblem() {
        assertThrows(TeslaFiCommunicationException.class,
                () -> TeslaFiApiClient.parseAnswer("{\"error\":\"invalid_request\"}"));
    }

    @Test
    void unauthorizedResultIsAnAuthenticationProblem() {
        assertThrows(TeslaFiAuthenticationException.class,
                () -> TeslaFiApiClient.parseAnswer("{\"response\":{\"result\":\"unauthorized\"}}"));
    }

    @Test
    void answerWithoutCarStateIsRejected() {
        assertThrows(TeslaFiCommunicationException.class,
                () -> TeslaFiApiClient.parseAnswer("{\"battery_level\":\"5\"}"));
    }
}

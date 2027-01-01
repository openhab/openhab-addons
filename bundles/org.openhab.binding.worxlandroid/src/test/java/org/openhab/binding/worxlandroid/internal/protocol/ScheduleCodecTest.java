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
package org.openhab.binding.worxlandroid.internal.protocol;

import static org.junit.jupiter.api.Assertions.*;

import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Optional;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.worxlandroid.internal.model.ScheduleModel;
import org.openhab.binding.worxlandroid.internal.model.ScheduleSlot;
import org.openhab.binding.worxlandroid.internal.protocol.ScheduleCodec.ScheduleWindow;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * Unit tests for {@link ScheduleCodec}.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
class ScheduleCodecTest {
    private static final String P0_SC_JSON = """
            {
              "m": 1,
              "distm": 0,
              "ots": {"bc": 1, "wtm": 45},
              "p": 10,
              "d": [
                ["00:00", 0, 0],
                ["14:00", 60, 1],
                ["00:00", 0, 0],
                ["00:00", 0, 0],
                ["00:00", 0, 0],
                ["00:00", 0, 0],
                ["00:00", 0, 0]
              ],
              "dd": [
                ["00:00", 0, 0],
                ["09:00", 30, 0],
                ["00:00", 0, 0],
                ["00:00", 0, 0],
                ["00:00", 0, 0],
                ["00:00", 0, 0],
                ["00:00", 0, 0]
              ]
            }
            """;

    @Test
    void decodesAndEncodesProtocol0ScheduleRoundTrip() {
        JsonObject sc = JsonParser.parseString(P0_SC_JSON).getAsJsonObject();
        ScheduleModel model = ScheduleCodec.decodeProtocol0(sc);

        assertTrue(model.enabled());
        assertFalse(model.partyMode());
        assertEquals(10, model.timeExtension());
        assertTrue(model.oneTimeEdgecut());
        assertEquals(45, model.oneTimeDuration());

        ScheduleSlot mondaySlot1 = model.getSlot(1, 0).orElseThrow();
        assertEquals(LocalTime.of(14, 0), mondaySlot1.startTime());
        assertEquals(60, mondaySlot1.durationMinutes());
        assertTrue(mondaySlot1.edgecut());

        ScheduleSlot mondaySlot2 = model.getSlot(1, 1).orElseThrow();
        assertEquals(LocalTime.of(9, 0), mondaySlot2.startTime());
        assertEquals(30, mondaySlot2.durationMinutes());
        assertFalse(mondaySlot2.edgecut());

        String encoded = ScheduleCodec.encodeProtocol0(model, true);
        JsonObject encodedRoot = JsonParser.parseString(encoded).getAsJsonObject();
        JsonObject encodedSc = encodedRoot.getAsJsonObject("sc");
        assertEquals(10, encodedSc.get("p").getAsInt());
        assertEquals("14:00", encodedSc.getAsJsonArray("d").get(1).getAsJsonArray().get(0).getAsString());
        assertEquals("09:00", encodedSc.getAsJsonArray("dd").get(1).getAsJsonArray().get(0).getAsString());
    }

    @Test
    void findsEarliestWindowAcrossPrimaryAndSecondarySlotsInMowerTimezone() {
        JsonObject sc = JsonParser.parseString(P0_SC_JSON).getAsJsonObject();
        ScheduleModel model = ScheduleCodec.decodeProtocol0(sc);
        ZoneId zone = ZoneId.of("Europe/Helsinki");

        // Monday 08:00 local -> secondary slot (09:00, 30m + 10% = 33m) must win over primary slot (14:00)
        ZonedDateTime mondayMorning = ZonedDateTime.of(2026, 6, 1, 8, 0, 0, 0, zone);
        Optional<ScheduleWindow> next = ScheduleCodec.findNextWindow(model, mondayMorning);

        assertTrue(next.isPresent());
        assertEquals(ZonedDateTime.of(2026, 6, 1, 9, 0, 0, 0, zone), next.get().start());
        assertEquals(ZonedDateTime.of(2026, 6, 1, 9, 33, 0, 0, zone), next.get().stop());
    }

    @Test
    void returnsEmptyNextWindowWhenPartyModeOrDisabled() {
        JsonObject sc = JsonParser.parseString(P0_SC_JSON).getAsJsonObject();
        sc.addProperty("m", 2);
        ScheduleModel partyModel = ScheduleCodec.decodeProtocol0(sc);

        assertTrue(partyModel.partyMode());
        assertTrue(ScheduleCodec.findNextWindow(partyModel, ZonedDateTime.now()).isEmpty());
    }
}

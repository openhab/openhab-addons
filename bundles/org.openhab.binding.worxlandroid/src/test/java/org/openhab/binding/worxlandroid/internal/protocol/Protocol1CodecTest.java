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

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.worxlandroid.internal.api.dto.LastStatus;
import org.openhab.binding.worxlandroid.internal.api.dto.ProductItemStatus;
import org.openhab.binding.worxlandroid.internal.cloud.CloudType;
import org.openhab.binding.worxlandroid.internal.codes.WorxLandroidErrorCodes;
import org.openhab.binding.worxlandroid.internal.codes.WorxLandroidStatusCodes;
import org.openhab.binding.worxlandroid.internal.model.DeviceCapability;
import org.openhab.binding.worxlandroid.internal.model.MowerSnapshot;
import org.openhab.binding.worxlandroid.internal.model.ScheduleModel;
import org.openhab.binding.worxlandroid.internal.model.ScheduleSlot;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * Unit tests for {@link Protocol1Codec} using a real Worx Vision MQTT fixture and Kress RTK structures.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
class Protocol1CodecTest {

    @Test
    void decodesRealVisionFixture() throws Exception {
        String json;
        try (InputStream is = getClass().getResourceAsStream("/fixtures/mqtt_response_vision.json")) {
            assertNotNull(is);
            json = new String(is.readAllBytes(), StandardCharsets.UTF_8);
        }

        Clock clock = Clock.fixed(Instant.parse("2023-06-01T14:02:00Z"), ZoneOffset.UTC);
        Protocol1Codec codec = new Protocol1Codec(clock);

        ProductItemStatus product = new ProductItemStatus();
        product.id = "99";
        product.serialNumber = "2023VISION0001";
        product.uuid = "988b3a46-1341-4002-92fa-548102a78918";
        product.macAddress = "B48C9D4884D1";
        product.name = "Vision M800";
        product.protocol = 1;
        product.online = true;
        product.timeZone = ZoneId.of("Europe/Berlin");
        product.capabilities = List.of("border_cut", "lock");
        product.lastStatus = new LastStatus();
        product.lastStatus.payload = JsonParser.parseString(json).getAsJsonObject();

        MowerSnapshot snapshot = codec.decodeFromRest(product, CloudType.WORX, ZoneOffset.UTC, null);

        assertEquals(1, snapshot.protocol());
        assertEquals("3.30.0+2", snapshot.firmwareVersion());
        assertEquals(Instant.parse("2023-06-01T14:01:41.646Z"), snapshot.lastUpdated());
        assertEquals(WorxLandroidStatusCodes.HOME, snapshot.statusCode());
        assertEquals(WorxLandroidErrorCodes.NO_ERR, snapshot.errorCode());
        assertEquals(100, snapshot.battery().level());
        assertEquals(30.8, snapshot.battery().temperature());
        assertEquals(2747, snapshot.metrics().totalBladeTime());
        assertEquals(37481, snapshot.metrics().totalDistance());
        assertEquals(-78, snapshot.rssi());
        assertEquals(1, snapshot.getWifiQuality());

        assertTrue(snapshot.hasCapability(DeviceCapability.OFF_LIMITS));
        assertTrue(snapshot.hasCapability(DeviceCapability.TORQUE));
        assertTrue(snapshot.hasCapability(DeviceCapability.BORDER_CUT_SETTINGS));
        assertTrue(snapshot.hasCapability(DeviceCapability.PARTY_MODE));
        assertTrue(snapshot.hasCapability(DeviceCapability.TWO_SLOT_SCHEDULE));
        assertEquals(0, snapshot.modules().torque());
        assertEquals(Boolean.TRUE, snapshot.modules().offLimitsEnabled());
        assertEquals(Boolean.FALSE, snapshot.modules().offLimitsShortcut());
        assertEquals(Boolean.FALSE, snapshot.modules().cutOverBorder());
        assertEquals(0, snapshot.modules().borderDistanceMm());

        assertTrue(snapshot.schedule().enabled());
        assertFalse(snapshot.schedule().partyMode());
        ScheduleSlot sundaySlot0 = snapshot.schedule().getSlot(0, 0).orElseThrow();
        assertEquals(LocalTime.of(7, 15), sundaySlot0.startTime());
        assertEquals(345, sundaySlot0.durationMinutes());
        assertTrue(sundaySlot0.edgecut());

        ScheduleSlot sundaySlot1 = snapshot.schedule().getSlot(0, 1).orElseThrow();
        assertEquals(LocalTime.of(18, 0), sundaySlot1.startTime());
        assertEquals(180, sundaySlot1.durationMinutes());
        assertFalse(sundaySlot1.edgecut());
    }

    @Test
    void encodesProtocol1SchedulePreservingExtraSlotsAndZoneIds() {
        ScheduleModel model = new ScheduleModel(1, true, false, 0,
                List.of(new ScheduleSlot(0, 0, LocalTime.of(8, 0), 60, true, List.of(1, 2), true),
                        new ScheduleSlot(0, 1, LocalTime.of(13, 0), 45, false, List.of(3), true),
                        new ScheduleSlot(0, 2, LocalTime.of(18, 30), 30, false, List.of(2), true)),
                false, 0, JsonParser.parseString("{\"enabled\":1,\"paused\":0}").getAsJsonObject());

        ScheduleModel updated = model
                .withUpdatedSlot(new ScheduleSlot(0, 0, LocalTime.of(9, 15), 90, false, List.of(1, 2), true));

        String encoded = ScheduleCodec.encodeProtocol1(updated);
        JsonObject sc = JsonParser.parseString(encoded).getAsJsonObject().getAsJsonObject("sc");
        assertEquals(1, sc.get("enabled").getAsInt());
        assertEquals(0, sc.get("paused").getAsInt());
        JsonArray slots = sc.getAsJsonArray("slots");
        assertEquals(3, slots.size());
        assertEquals(555, slots.get(0).getAsJsonObject().get("s").getAsInt());
        assertEquals(90, slots.get(0).getAsJsonObject().get("t").getAsInt());
        // Third slot preserved untouched
        assertEquals(1110, slots.get(2).getAsJsonObject().get("s").getAsInt());
        assertEquals(2, slots.get(2).getAsJsonObject().getAsJsonObject("cfg").getAsJsonObject("cut").getAsJsonArray("z")
                .get(0).getAsInt());
    }

    @Test
    void encodesProtocol1CommandsAndRtkFeatures() {
        Protocol1Codec codec = new Protocol1Codec();
        assertEquals("{\"cfg\":{\"rd\":120}}", codec.encodeRainDelay(120));
        assertEquals("{\"cfg\":{\"tq\":-20}}", codec.encodeTorque(-20));
        assertEquals("{\"cmd\":0,\"sc\":{\"enabled\":0}}", codec.encodePartyMode(true));
        assertEquals("{\"cmd\":0,\"sc\":{\"enabled\":1}}", codec.encodePartyMode(false));
        assertEquals("{\"cmd\":101}", codec.encodeEdgeCut());
        assertEquals("{\"cmd\":10,\"sc\":{\"once\":{\"cfg\":{\"cut\":{\"b\":1,\"z\":[]}},\"time\":45}}}",
                codec.encodeOneTimeSchedule(true, 45));
        assertEquals("{\"cmd\":0,\"modules\":{\"US\":{\"enabled\":1}}}", codec.encodeAcs(true));
        assertEquals("{\"modules\":{\"DF\":{\"cut\":1,\"fh\":0}}}", codec.encodeOffLimits(true, false));
        assertEquals("{\"cmd\":0,\"modules\":{\"PL\":{\"enabled\":1}}}", codec.encodePositionLight(true));
        assertEquals("{\"cmd\":0,\"modules\":{\"EA\":{\"h\":45}}}", codec.encodeCuttingHeight(45));

        assertEquals("{\"cut\":{\"ob\":1,\"bd\":150}}", codec.encodeBorderCutSettings(null, true, 150));
        assertThrows(IllegalArgumentException.class, () -> codec.encodeBorderCutSettings(null, true, 75));

        JsonObject rtkCfg = JsonParser
                .parseString("{\"rtk\":{\"zs\":[{\"id\":1,\"cfg\":{\"modules\":{\"EA\":{\"h\":40}}}},{\"id\":2}]}}")
                .getAsJsonObject();
        String zsPayload = codec.encodeZoneCuttingHeight(rtkCfg, 1, 55);
        JsonArray zs = JsonParser.parseString(zsPayload).getAsJsonObject().getAsJsonArray("zs");
        assertEquals(55, zs.get(0).getAsJsonObject().getAsJsonObject("cfg").getAsJsonObject("modules")
                .getAsJsonObject("EA").get("h").getAsInt());
    }

    @Test
    void resolvesVisionAndRtkStatusAndErrorCodes() {
        assertEquals(WorxLandroidStatusCodes.VISION_SEARCHING_ZONE, WorxLandroidStatusCodes.fromCode(103));
        assertEquals(WorxLandroidStatusCodes.EXPLORING_LAWN, WorxLandroidStatusCodes.fromCode(111));
        assertEquals(WorxLandroidErrorCodes.CAMERA_ERROR, WorxLandroidErrorCodes.fromCode(110));
        assertEquals(WorxLandroidErrorCodes.BLADE_HEIGHT_ADJUSTMENT_BLOCKED, WorxLandroidErrorCodes.fromCode(116));
        assertEquals(WorxLandroidErrorCodes.UNKNOWN, WorxLandroidErrorCodes.fromCode(9999));
    }

    @Test
    void decodesVisionPerZoneBorderCutSettingsWhenTopLevelCutMissing() {
        Protocol1Codec codec = new Protocol1Codec(Clock.fixed(Instant.parse("2026-06-01T12:00:00Z"), ZoneOffset.UTC));
        ProductItemStatus product = new ProductItemStatus();
        product.serialNumber = "VISION-MZ";
        product.protocol = 1;
        product.lastStatus = new LastStatus();
        product.lastStatus.payload = JsonParser.parseString("""
                {
                  "cfg": {
                    "id": 1,
                    "mz": { "s": [ { "id": 1, "cfg": { "cut": { "ob": 1, "bd": 150 } } } ] }
                  },
                  "dat": { "ls": 1, "le": 0, "tm": "2026-06-01T12:00:00.000Z" }
                }
                """).getAsJsonObject();

        MowerSnapshot snapshot = codec.decodeFromRest(product, CloudType.WORX, ZoneOffset.UTC, null);
        assertEquals(Boolean.TRUE, snapshot.modules().cutOverBorder());
        assertEquals(150, snapshot.modules().borderDistanceMm());
    }
}

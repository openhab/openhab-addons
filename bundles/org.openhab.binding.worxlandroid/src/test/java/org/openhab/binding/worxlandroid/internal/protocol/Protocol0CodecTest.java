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

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.worxlandroid.internal.api.dto.LastStatus;
import org.openhab.binding.worxlandroid.internal.api.dto.ProductItemStatus;
import org.openhab.binding.worxlandroid.internal.cloud.CloudType;
import org.openhab.binding.worxlandroid.internal.codes.WorxLandroidActionCodes;
import org.openhab.binding.worxlandroid.internal.codes.WorxLandroidErrorCodes;
import org.openhab.binding.worxlandroid.internal.codes.WorxLandroidStatusCodes;
import org.openhab.binding.worxlandroid.internal.model.DeviceCapability;
import org.openhab.binding.worxlandroid.internal.model.MowerSnapshot;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * Unit tests for {@link Protocol0Codec}.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
class Protocol0CodecTest {
    private static final String SAMPLE_P0_MQTT = """
            {
              "cfg": {
                "id": 1234,
                "lg": "en",
                "tm": "12:30:00",
                "dt": "01/06/2026",
                "sc": {
                  "m": 1,
                  "p": 0,
                  "d": [["09:00", 60, 1], ["09:00", 60, 0], ["00:00", 0, 0], ["00:00", 0, 0], ["00:00", 0, 0], ["00:00", 0, 0], ["00:00", 0, 0]],
                  "ots": {"bc": 0, "wtm": 0}
                },
                "cmd": 0,
                "mz": [10, 25, 0, 0],
                "mzv": [0, 1, 0, 1, 0, 1, 0, 1, 0, 1],
                "rd": 180,
                "sn": "20201234567890"
              },
              "dat": {
                "mac": "AABBCCDDEEFF",
                "fw": 3.30,
                "bt": {"t": 22.5, "v": 19.85, "p": 87, "nr": 142, "c": 1},
                "dmp": [1.5, -2.3, 180.0],
                "st": {"b": 5400, "d": 12000, "wt": 6000},
                "ls": 7,
                "le": 0,
                "lz": 1,
                "rsi": -58,
                "lk": 1,
                "rain": {"s": 1, "cnt": 3600}
              }
            }
            """;

    @Test
    void decodesRestAndMqttTelemetryIncludingKressRainConversion() {
        Clock clock = Clock.fixed(Instant.parse("2026-06-01T12:31:00Z"), ZoneOffset.UTC);
        Protocol0Codec codec = new Protocol0Codec(clock);

        ProductItemStatus product = new ProductItemStatus();
        product.id = "42";
        product.serialNumber = "20201234567890";
        product.uuid = "uuid-42";
        product.macAddress = "AABBCCDDEEFF";
        product.name = "My Mower";
        product.mqttEndpoint = "iot.example.com";
        product.protocol = 0;
        product.online = true;
        product.firmwareAutoUpgrade = true;
        product.timeZone = ZoneId.of("Europe/Helsinki");
        product.capabilities = List.of("lock", "rain_delay", "rain_delay_start", "multi_zone");
        product.batteryChargeCyclesReset = 42;
        product.bladeWorkTimeReset = 400;
        product.lastStatus = new LastStatus();
        product.lastStatus.payload = JsonParser.parseString(SAMPLE_P0_MQTT).getAsJsonObject();

        MowerSnapshot worx = codec.decodeFromRest(product, CloudType.WORX, ZoneOffset.UTC, null);
        assertEquals(WorxLandroidStatusCodes.MOWING, worx.statusCode());
        assertEquals(WorxLandroidErrorCodes.NO_ERR, worx.errorCode());
        assertTrue(worx.locked());
        assertTrue(worx.firmware().autoUpgrade());
        // 12:30:00 in Europe/Helsinki (UTC+3 in June) == 09:30:00Z
        assertEquals(Instant.parse("2026-06-01T09:30:00Z"), worx.lastUpdated());
        assertEquals(87, worx.battery().level());
        assertEquals(Boolean.TRUE, worx.battery().charging());
        assertEquals(100, worx.battery().getCurrentCycles());
        assertEquals(5000, worx.metrics().getCurrentBladeTime());
        assertEquals(3600, worx.rain().counterMinutes());
        assertEquals(180, worx.rain().delayMinutes());
        assertEquals(3, worx.getWifiQuality());
        assertEquals(1, worx.zones().getCurrentZone().orElseThrow());
        assertTrue(worx.hasCapability(DeviceCapability.MULTI_ZONE));

        // Kress reports rain.cnt in seconds -> must divide by 60
        MowerSnapshot kress = codec.decodeFromRest(product, CloudType.KRESS, ZoneOffset.UTC, null);
        assertEquals(60, kress.rain().counterMinutes());
    }

    @Test
    void appliesMonotonicTimestampAndFutureSkewGuard() {
        Clock clock = Clock.fixed(Instant.parse("2026-06-01T12:00:00Z"), ZoneOffset.UTC);
        Protocol0Codec codec = new Protocol0Codec(clock);

        ProductItemStatus product = new ProductItemStatus();
        product.serialNumber = "SN1";
        product.lastStatus = new LastStatus();
        product.lastStatus.payload = JsonParser.parseString(SAMPLE_P0_MQTT).getAsJsonObject();

        // Payload timestamp is 12:30:00Z (30 min in future) -> clamped to clock (12:00:00Z)
        MowerSnapshot first = codec.decodeFromRest(product, CloudType.WORX, ZoneOffset.UTC, null);
        assertEquals(Instant.parse("2026-06-01T12:00:00Z"), first.lastUpdated());

        // Older MQTT timestamp (11:00:00Z) must not move lastUpdated backwards
        JsonObject older = JsonParser.parseString(SAMPLE_P0_MQTT).getAsJsonObject();
        older.getAsJsonObject("cfg").addProperty("tm", "11:00:00");
        MowerSnapshot second = codec.decodeFromMqtt(older, first, CloudType.WORX);
        assertEquals(Instant.parse("2026-06-01T12:00:00Z"), second.lastUpdated());
    }

    @Test
    void encodesProtocol0CommandsAccurately() {
        Protocol0Codec codec = new Protocol0Codec();
        assertEquals("{\"cmd\":1}", codec.encodeAction(WorxLandroidActionCodes.START));
        assertEquals("{\"cmd\":5}", codec.encodeLock(true));
        assertEquals("{\"cmd\":6}", codec.encodeLock(false));
        assertEquals("{\"rd\":120}", codec.encodeRainDelay(120));
        assertEquals("{\"rd\":1440}", codec.encodeRainDelay(9999));
        assertEquals("{\"sc\":{\"m\":2,\"distm\":0}}", codec.encodePartyMode(true));
        assertEquals("{\"sc\":{\"ots\":{\"bc\":1,\"wtm\":30}}}", codec.encodeOneTimeSchedule(true, 30));
        assertEquals("{\"sc\":{\"ots\":{\"bc\":1,\"wtm\":0}}}", codec.encodeEdgeCut());
        assertEquals("{\"mz\":[10,20,0,0]}", codec.encodeZones(List.of(10, 20)));
        assertEquals("{\"mzv\":[0,1,0,1,0,0,0,0,0,0]}", codec.encodeZoneAllocations(List.of(0, 1, 0, 1)));
    }
}

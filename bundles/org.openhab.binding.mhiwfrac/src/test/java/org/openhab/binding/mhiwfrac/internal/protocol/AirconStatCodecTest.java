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
package org.openhab.binding.mhiwfrac.internal.protocol;

import static org.junit.jupiter.api.Assertions.*;

import java.util.stream.Stream;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * Tests of {@link AirconStatCodec} against the {@link TestVectors} and a few direct cases.
 *
 * @author Thomas May - Initial contribution
 */
@NonNullByDefault
class AirconStatCodecTest {

    static Stream<JsonObject> decodeVectors() {
        return TestVectors.section("decode");
    }

    static Stream<JsonObject> encodeVectors() {
        return TestVectors.section("encode");
    }

    static Stream<JsonObject> setpointVectors() {
        return TestVectors.section("setpoint");
    }

    static Stream<JsonObject> crcVectors() {
        return TestVectors.section("crc");
    }

    @ParameterizedTest(name = "decode vector {index}")
    @MethodSource("decodeVectors")
    void decodeMatchesReference(JsonObject vector) {
        String blob = vector.get("blob").getAsString();
        AirconState s = AirconStatCodec.decode(blob);
        JsonElement expected = vector.get("expected");
        if (expected.isJsonNull()) {
            assertNull(s, "no state expected for " + blob);
            return;
        }
        assertNotNull(s, "state expected for " + blob);
        JsonObject e = expected.getAsJsonObject();
        assertEquals(value(e, "power"), s.power, "power");
        assertEquals(value(e, "mode"), s.mode, "mode");
        assertEquals(value(e, "fan"), s.fan, "fan");
        assertEquals(value(e, "target_temperature"), s.targetTemperature, "target temperature");
        assertEquals(value(e, "vane_vertical"), s.vaneVertical, "vertical vane");
        assertEquals(value(e, "vane_horizontal"), s.vaneHorizontal, "horizontal vane");
        assertEquals(value(e, "auto_3d"), s.auto3d, "3D auto");
        assertEquals(value(e, "error_code"), s.errorCode, "error code");
        assertEquals(value(e, "model_nr"), (double) s.modelNr, "model number");
        assertEquals(value(e, "vacant"), s.vacant, "vacant");
        assertEquals(value(e, "current_temperature"), asDouble(s.indoorTemperature), "indoor temperature");
        assertEquals(value(e, "outdoor_temperature"), asDouble(s.outdoorTemperature), "outdoor temperature");
        assertEquals(value(e, "energy_run_kwh"), asDouble(s.energyRunKwh), "energy of the run");
        assertEquals(value(e, "_byte12"), asDouble(s.byte12), "byte 12");
    }

    @ParameterizedTest(name = "encode vector {index}")
    @MethodSource("encodeVectors")
    void encodeMatchesReference(JsonObject vector) {
        JsonObject st = vector.getAsJsonObject("state");
        AirconState s = new AirconState();
        s.power = st.get("power").getAsBoolean();
        s.mode = st.get("mode").getAsString();
        s.fan = st.get("fan").getAsString();
        s.vaneVertical = st.get("vane_vertical").getAsString();
        s.vaneHorizontal = st.get("vane_horizontal").getAsString();
        s.targetTemperature = st.get("target_temperature").getAsDouble();
        s.auto3d = st.get("auto_3d").getAsBoolean();
        assertEquals(vector.get("expected").getAsString(), AirconStatCodec.encode(s), "encoding of " + st);
    }

    @ParameterizedTest(name = "setpoint vector {index}")
    @MethodSource("setpointVectors")
    void setpointMatchesReference(JsonObject vector) {
        double value = vector.get("value").getAsDouble();
        assertEquals(vector.get("expected").getAsDouble(), AirconStatCodec.setpoint(value), "setpoint " + value);
    }

    @ParameterizedTest(name = "CRC vector {index}")
    @MethodSource("crcVectors")
    void crcMatchesReference(JsonObject vector) {
        JsonArray a = vector.getAsJsonArray("data");
        int[] data = new int[a.size()];
        for (int i = 0; i < data.length; i++) {
            data[i] = a.get(i).getAsInt();
        }
        assertEquals(vector.get("expected").getAsInt(), AirconStatCodec.crc16ccitt(data));
    }

    @Test
    void coldTemperaturesDecode() {
        // raw bytes below 128 index the low end of the tables (1.0.1 IndexError regression)
        AirconState s = AirconStatCodec.decode(FakeUnit.stateBlob(0x09, 0x07, 44, 0, 0, 1, null));
        assertNotNull(s);
        assertNotNull(s.indoorTemperature);
        assertNotNull(s.outdoorTemperature);
    }

    @Test
    void decodeRejectsShortOrInvalidBlobs() {
        assertNull(AirconStatCodec.decode(""));
        assertNull(AirconStatCodec.decode("AAAA"));
        assertNull(AirconStatCodec.decode("!!!"));
    }

    /** A reference value as Java object: JSON numbers as Double, null as null. */
    private static @Nullable Object value(JsonObject o, String key) {
        JsonElement e = o.get(key);
        if (e == null || e.isJsonNull()) {
            return null;
        }
        if (e.getAsJsonPrimitive().isBoolean()) {
            return e.getAsBoolean();
        }
        if (e.getAsJsonPrimitive().isNumber()) {
            return e.getAsDouble();
        }
        return e.getAsString();
    }

    private static @Nullable Double asDouble(@Nullable Number n) {
        return n == null ? null : n.doubleValue();
    }
}

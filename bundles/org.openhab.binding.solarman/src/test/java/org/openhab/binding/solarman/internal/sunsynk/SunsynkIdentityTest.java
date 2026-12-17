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
package org.openhab.binding.solarman.internal.sunsynk;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.stream.Stream;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.openhab.binding.solarman.internal.SolarmanBindingConstants;

import tools.jackson.databind.json.JsonMapper;

/**
 * Keeps channel and type identities from the published profile implementation.
 *
 * @author Ricardo Costa - Initial contribution
 */
@NonNullByDefault
class SunsynkIdentityTest {
    // Frozen from published commit 875aa42ce0, independently of the compact resolver.
    static Stream<Arguments> publishedIdentities() {
        return Stream.of(
                Arguments.of("micro_hybrid_ess", 86,
                        "57a4f2ca84ef3b57580dde79bf6b26469916d3c20609895115b7b9132c4339ac"),
                Arguments.of("single_phase", 150, "dffbb27c915290db4611def75342b70875b7fe00c5c2bf0e9278b3307b4af959"),
                Arguments.of("single_phase_16kw", 147,
                        "525fcb476e83ed930c015cba3bf4c95bc5b01d8ed6fd18354379a82af709e73b"),
                Arguments.of("three_phase_hv", 294, "846ee3ca34a4c17b79761d5206d309f079ef07b56df23bf90ebb1f5e7ef0e892"),
                Arguments.of("three_phase_lv", 251,
                        "f8299aef6bdbfa30e791c56ca0e13186d6751c4f423156abb0aca7a73ad13f97"));
    }

    @ParameterizedTest
    @MethodSource("publishedIdentities")
    void profilesRetainPublishedChannelAndTypeIds(String profile, int count, String expected) throws Exception {
        var sensors = new SunsynkProfile(profile).sensors();
        assertEquals(count, sensors.size());
        StringBuilder rows = new StringBuilder();
        sensors.stream().sorted(Comparator.comparing(SunsynkSensor::id))
                .forEach(sensor -> rows.append(sensor.id()).append('\t').append(sensor.channelId()).append('\t')
                        .append(SolarmanBindingConstants.sunsynkChannelType(profile, sensor.id())).append('\n'));
        assertEquals(expected,
                HexFormat.of().formatHex(
                        MessageDigest.getInstance("SHA-256").digest(rows.toString().getBytes(StandardCharsets.UTF_8))),
                profile);
    }

    @ParameterizedTest
    @CsvSource({ "sensor_a,sensor-a", "sensor&a,sensor_a" })
    void rejectsCollisionsAfterNormalization(String first, String second) {
        assertThrows(IOException.class,
                () -> SunsynkProfile.validateChannelIds(List.of(sensor(first), sensor(second))));
    }

    @Test
    void normalizationAndDistinctIdsKeepTheirMeaning() throws IOException {
        assertEquals("sensor-a", SolarmanBindingConstants.sunsynkChannelId("sensor_a"));
        assertEquals("sensor-a", SolarmanBindingConstants.sunsynkChannelId("sensor&a"));
        assertEquals("sensor---a", SolarmanBindingConstants.sunsynkChannelId("sensor___a"));
        SunsynkProfile.validateChannelIds(List.of(sensor("sensor_a"), sensor("sensor_b")));
    }

    private static SunsynkSensor sensor(String id) {
        return new SunsynkSensor(JsonMapper.builder().configureForJackson2().build().createObjectNode().put("id", id));
    }
}

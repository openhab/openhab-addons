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
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Preserves every resolved profile field and the original sensor order.
 *
 * @author Ricardo Costa - Initial contribution
 */
@NonNullByDefault
class SunsynkDefinitionTest {
    private static final JsonMapper MAPPER = JsonMapper.builder().configureForJackson2().build();

    // Independently frozen from the JSON resources at published commit 875aa42ce0.
    static Stream<Arguments> publishedDefinitions() {
        return Stream.of(
                Arguments.of("micro_hybrid_ess", 86,
                        "551464bfa6543373c6897dfe8f186a0f6ba0b49e581e9161c5ffb0ffde30c0df"),
                Arguments.of("single_phase", 150, "4df916c211aa900f42b7c22deb5ca43f64aeca60032eb51cbf0b9e6754c0836a"),
                Arguments.of("single_phase_16kw", 147,
                        "83ed050d7406a44e6cde8cf0dbed4c0595b7818276cebd228e2f563ad6aa5315"),
                Arguments.of("three_phase_hv", 294, "b27d6d45626276f39d756fcd95a3d457da04a2c798cb85929daf7cf4ad98b48d"),
                Arguments.of("three_phase_lv", 251,
                        "965acdfdeb365f499c267ba3b13bd5afde4368c4b88b559ff0cdb8eecaab2913"));
    }

    @ParameterizedTest
    @MethodSource("publishedDefinitions")
    void resolvedDefinitionsKeepPublishedValuesAndOrder(String profile, int count, String expected) throws Exception {
        var sensors = new SunsynkProfile(profile).sensors();
        assertEquals(count, sensors.size());
        String resolved = sensors.stream().map(sensor -> canonical(sensor.definition()))
                .collect(Collectors.joining(",", "[", "]"));
        assertEquals(expected,
                HexFormat.of().formatHex(
                        MessageDigest.getInstance("SHA-256").digest(resolved.getBytes(StandardCharsets.UTF_8))),
                profile);
    }

    @Test
    void sharedDefinitionsRejectDuplicatesAndUnknownReferences() throws Exception {
        byte[] duplicate = "[{\"id\":\"same\"},{\"id\":\"same\"}]".getBytes(StandardCharsets.UTF_8);
        assertThrows(IOException.class, () -> SunsynkProfile.readSharedSensors(new ByteArrayInputStream(duplicate)));
        var reference = MAPPER.createObjectNode().put("reference", "missing").path("reference");
        assertThrows(IOException.class, () -> SunsynkProfile.resolveSensor(reference, Map.of()));
        var inline = MAPPER.createObjectNode().put("id", "inline");
        assertSame(inline, SunsynkProfile.resolveSensor(inline, Map.of()));
        assertSame(inline, SunsynkProfile.resolveSensor(reference, Map.of("missing", inline)));
    }

    private static String canonical(JsonNode node) {
        if (node.isObject()) {
            return node.properties().stream().sorted(Map.Entry.comparingByKey())
                    .map(entry -> MAPPER.writeValueAsString(entry.getKey()) + ":" + canonical(entry.getValue()))
                    .collect(Collectors.joining(",", "{", "}"));
        }
        if (node.isArray()) {
            return StreamSupport.stream(node.spliterator(), false).map(SunsynkDefinitionTest::canonical)
                    .collect(Collectors.joining(",", "[", "]"));
        }
        if (node.isNumber()) {
            return node.decimalValue().stripTrailingZeros().toPlainString();
        }
        return MAPPER.writeValueAsString(node);
    }
}

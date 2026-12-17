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
package org.openhab.binding.fineoffsetweatherstation.internal.domain;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Properties;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.assertj.core.api.Assertions;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.Test;
import org.openhab.binding.fineoffsetweatherstation.internal.domain.response.MeasuredValue;
import org.openhab.core.thing.type.ChannelTypeUID;

/**
 * Tests for {@link MeasurandRegistry}.
 *
 * @author Andreas Berger - Initial contribution
 * @author Christopher Smith - Channel type and label consistency tests
 */
class MeasurandRegistryTest {
    private final MeasurandRegistry registry = MeasurandRegistry.standard();

    @Test
    void tcpSingleCodeResolves() {
        Assertions.assertThat(registry.tcpByCode((byte) 0x02)).isNotNull();
    }

    @Test
    void tcpMultiChannelAssignsChannelByIndex() {
        // 0x2C is soil moisture channel 1, 0x2E is channel 2
        Assertions.assertThat(registry.tcpByCode((byte) 0x2C).getDebugString()).contains("channel 1");
        Assertions.assertThat(registry.tcpByCode((byte) 0x2E).getDebugString()).contains("channel 2");
    }

    @Test
    void httpKeyedResolves() {
        Assertions.assertThat(registry.http(HttpGroup.CH_SOIL, "humidity")).isNotNull();
    }

    @Test
    void httpAlternateSharesCodeWithPrimary() {
        // 0x15 is illumination (lux) with solar-radiation (W/m²) as the dimension alternate
        HttpBinding binding = Objects.requireNonNull(registry.http(HttpGroup.COMMON_LIST, "0x15"));
        // a lux reading resolves to the primary illumination channel...
        MeasuredValue lux = Objects.requireNonNull(binding.parse("12.3 Klux", null, null, null));
        Assertions.assertThat(lux.getChannelId()).isEqualTo("illumination");
        // ...while a W/m² reading the primary can't represent falls through to the solar-radiation alternate
        MeasuredValue solar = Objects.requireNonNull(binding.parse("365.66 W/m2", null, null, null));
        Assertions.assertThat(solar.getChannelId()).isEqualTo("irradiation-solar");
    }

    @Test
    void normalizeIdKeepsHexAndDecimalDistinct() {
        Assertions.assertThat(MeasurandRegistry.normalizeId("0x03")).isNotEqualTo(MeasurandRegistry.normalizeId("3"));
    }

    @Test
    void unknownCodeReturnsNull() {
        Assertions.assertThat(registry.tcpByCode((byte) 0xEE)).isNull();
    }

    @Test
    void everyChannelTypeIsDefined() throws IOException {
        Set<String> definedTypes = new HashSet<>();
        for (String file : List.of("/OH-INF/thing/gateway.xml", "/OH-INF/thing/sensor.xml")) {
            Matcher matcher = Pattern.compile("<channel-type id=\"([^\"]+)\"").matcher(resource(file));
            while (matcher.find()) {
                definedTypes.add(matcher.group(1));
            }
        }
        List<@Nullable ParserCustomizationType> customizations = new ArrayList<>(
                List.of(ParserCustomizationType.values()));
        customizations.add(null);
        for (Measurand measurand : registry.measurands()) {
            for (ParserCustomizationType customization : customizations) {
                ChannelTypeUID type = measurand.getChannelTypeUID(customization);
                if (type != null && !"system".equals(type.getBindingId())) {
                    assertTrue(definedTypes.contains(type.getId()),
                            "channel type " + type.getId() + " of " + measurand.getChannelPrefix());
                }
            }
        }
    }

    @Test
    void everyChannelHasALabel() throws IOException {
        Properties properties = new Properties();
        properties.load(new StringReader(resource("/OH-INF/i18n/fineoffsetweatherstation.properties")));
        for (Measurand measurand : registry.measurands()) {
            Assertions.assertThat(properties)
                    .containsKey("gateway.dynamic-channel." + measurand.getChannelPrefix() + ".label");
        }
    }

    private static String resource(String name) throws IOException {
        try (InputStream in = MeasurandRegistryTest.class.getResourceAsStream(name)) {
            if (in == null) {
                throw new IOException("missing resource " + name);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}

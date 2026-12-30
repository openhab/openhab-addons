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
package org.openhab.binding.zendure.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Objects;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.zendure.internal.api.ZendureReportDTO;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.types.State;
import org.openhab.core.types.UnDefType;

import com.google.gson.Gson;

/**
 * Tests for {@link ZendureStateConverter}.
 *
 * @author Michael Haener - Initial contribution
 */
@NonNullByDefault
public class ZendureStateConverterTest {

    static ZendureReportDTO readReport() throws IOException {
        try (InputStream stream = Objects
                .requireNonNull(ZendureStateConverterTest.class.getResourceAsStream("/report.json"))) {
            return Objects.requireNonNull(
                    new Gson().fromJson(new InputStreamReader(stream, StandardCharsets.UTF_8), ZendureReportDTO.class));
        }
    }

    @Test
    public void convertsDeviceValues() throws IOException {
        Map<String, State> states = ZendureStateConverter.convert(readReport());

        assertEquals(new QuantityType<>("42 %"), states.get("battery#level"));
        assertEquals(new StringType("CHARGING"), states.get("battery#state"));
        assertEquals(new StringType("NORMAL"), states.get("battery#limit-state"));
        assertEquals(OnOffType.OFF, states.get("battery#calibrating"));
        assertEquals(new QuantityType<>("48.07 V"), states.get("battery#voltage"));
        assertEquals(new QuantityType<>("620 W"), states.get("power#grid-input"));
        assertEquals(new QuantityType<>("0 W"), states.get("power#home-output"));
        assertEquals(new QuantityType<>("590 W"), states.get("power#battery-charge"));
        assertEquals(new QuantityType<>("0 W"), states.get("power#battery-discharge"));
        assertEquals(new StringType("INPUT"), states.get("settings#ac-mode"));
        assertEquals(new QuantityType<>("-620 W"), states.get("settings#power-setpoint"));
        assertEquals(new QuantityType<>("2100 W"), states.get("settings#max-charge-power"));
        assertEquals(new QuantityType<>("20 %"), states.get("settings#min-level"));
        assertEquals(new QuantityType<>("100 %"), states.get("settings#max-level"));
        assertEquals(OnOffType.ON, states.get("settings#smart-mode"));
        assertEquals(new QuantityType<>("25 °C"), states.get("device#temperature"));
        assertEquals(new QuantityType<>("-47 dBm"), states.get("device#rssi"));
        assertEquals(OnOffType.OFF, states.get("device#error"));
        assertEquals(new DecimalType(1), states.get("device#fault-level"));
    }

    @Test
    public void convertsPackValues() throws IOException {
        Map<String, State> states = ZendureStateConverter.convert(readReport());

        assertEquals(new QuantityType<>("41 %"), states.get("pack1#level"));
        assertEquals(new QuantityType<>("48 V"), states.get("pack1#voltage"));
        assertEquals(new QuantityType<>("6.1 A"), states.get("pack1#current"));
        assertEquals(new QuantityType<>("27 °C"), states.get("pack1#max-temperature"));
        assertEquals(new QuantityType<>("3.2 V"), states.get("pack1#min-cell-voltage"));
        assertEquals(new QuantityType<>("43 %"), states.get("pack2#level"));
        assertEquals(new StringType("DISCHARGING"), states.get("pack2#state"));
        assertEquals(new QuantityType<>("-0.2 A"), states.get("pack2#current"));
        assertFalse(states.containsKey("pack3#level"));
    }

    @Test
    public void missingAndUnknownValuesAreUndefined() throws IOException {
        ZendureReportDTO report = readReport();
        report.properties.electricLevel = null;
        report.properties.packState = 9;
        report.properties.acMode = 255;
        report.packData = null;

        Map<String, State> states = ZendureStateConverter.convert(report);

        assertEquals(UnDefType.UNDEF, states.get("battery#level"));
        assertEquals(UnDefType.UNDEF, states.get("battery#state"));
        assertEquals(UnDefType.UNDEF, states.get("settings#ac-mode"));
        assertEquals(UnDefType.UNDEF, states.get("settings#power-setpoint"));
        assertEquals(new QuantityType<>("620 W"), states.get("power#grid-input"));
        assertFalse(states.containsKey("pack1#level"));
    }
}

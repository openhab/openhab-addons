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
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.Map;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.Test;
import org.openhab.binding.zendure.internal.api.ZendureReportDTO;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.types.Command;

/**
 * Tests for {@link ZendureCommandConverter}.
 *
 * @author Michael Haener - Initial contribution
 */
@NonNullByDefault
public class ZendureCommandConverterTest {

    private final ZendureReportDTO.Properties current = new ZendureReportDTO.Properties();

    private @Nullable Map<String, Integer> convert(String channel, Command command) {
        return ZendureCommandConverter.convert("settings#" + channel, command, current);
    }

    @Test
    public void positiveSetpointSuppliesTheHome() {
        Map<String, Integer> expected = Map.of("smartMode", 1, "acMode", 2, "inputLimit", 0, "outputLimit", 300);
        assertEquals(expected, convert("power-setpoint", new QuantityType<>("300 W")));
        assertEquals(expected, convert("power-setpoint", new QuantityType<>("0.3 kW")));
        assertEquals(expected, convert("power-setpoint", new DecimalType("299.6")));
    }

    @Test
    public void negativeSetpointCharges() {
        assertEquals(Map.of("smartMode", 1, "acMode", 1, "inputLimit", 1500, "outputLimit", 0),
                convert("power-setpoint", new QuantityType<>("-1500 W")));
    }

    @Test
    public void zeroSetpointKeepsTheMode() {
        assertEquals(Map.of("smartMode", 1, "inputLimit", 0, "outputLimit", 0),
                convert("power-setpoint", new DecimalType("-0.4")));
    }

    @Test
    public void setpointIsLimitedToTheReportedMaximum() {
        current.chargeMaxLimit = 1050;
        current.inverseMaxPower = 600;
        assertEquals(Map.of("smartMode", 1, "acMode", 1, "inputLimit", 1050, "outputLimit", 0),
                convert("power-setpoint", new DecimalType(-2100)));
        assertEquals(Map.of("smartMode", 1, "acMode", 2, "inputLimit", 0, "outputLimit", 600),
                convert("power-setpoint", new DecimalType(2400)));
    }

    @Test
    public void settingsAreConverted() {
        assertEquals(Map.of("chargeMaxLimit", 2100), convert("max-charge-power", new QuantityType<>("2100 W")));
        assertEquals(Map.of("minSoc", 200), convert("min-level", new QuantityType<>("20 %")));
        assertEquals(Map.of("minSoc", 0), convert("min-level", new DecimalType(0)));
        assertEquals(Map.of("socSet", 1000), convert("max-level", new DecimalType(100)));
        assertEquals(Map.of("smartMode", 1), convert("smart-mode", OnOffType.ON));
        assertEquals(Map.of("smartMode", 0), convert("smart-mode", OnOffType.OFF));
    }

    @Test
    public void invalidCommandsAreRejected() {
        assertNull(convert("min-level", new QuantityType<>("51 %")));
        assertNull(convert("min-level", new QuantityType<>("-1 %")));
        assertNull(convert("max-level", new QuantityType<>("69 %")));
        assertNull(convert("max-level", new QuantityType<>("101 %")));
        assertNull(convert("max-charge-power", new DecimalType(-1)));
        assertNull(convert("power-setpoint", new QuantityType<>("20 °C")));
        assertNull(convert("power-setpoint", new DecimalType("1e12")));
        assertNull(convert("power-setpoint", OnOffType.ON));
        assertNull(convert("smart-mode", new DecimalType(1)));
    }

    @Test
    public void otherChannelsAreReadOnly() {
        for (String channel : new String[] { "ac-mode", "input-limit", "output-limit", "max-output-power" }) {
            assertNull(convert(channel, new DecimalType(1)), channel);
        }
        assertNull(convert("ac-mode", new StringType("INPUT")));
        assertNull(ZendureCommandConverter.convert("battery#level", new DecimalType(50), current));
    }
}

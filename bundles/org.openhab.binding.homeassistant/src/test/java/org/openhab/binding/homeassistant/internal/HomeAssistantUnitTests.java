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
package org.openhab.binding.homeassistant.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.Set;
import java.util.TreeSet;

import javax.measure.IncommensurableException;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.graalvm.polyglot.Context;
import org.graalvm.polyglot.Value;
import org.graalvm.python.embedding.GraalPyResources;
import org.graalvm.python.embedding.VirtualFileSystem;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.openhab.core.library.unit.Units;
import org.openhab.core.types.util.UnitUtils;

/**
 * Checks the MQTT sensor validator's unit definitions against the openHAB unit parser.
 *
 * @author Cody Cutrer - Initial contribution
 */
@NonNullByDefault
class HomeAssistantUnitTests {
    // Beaufort numbers are wind speed bands with no fixed conversion factor.
    private static final Set<String> KNOWN_INCOMPATIBILITIES = Set.of("Beaufort");

    @Test
    void auditMqttSensorUnitSymbols() throws IOException, IncommensurableException {
        Set<String> incompatible = new TreeSet<>();
        try (var vfs = VirtualFileSystem.newBuilder().resourceLoadingClass(HomeAssistantPythonBridge.class).build();
                Context context = GraalPyResources.contextBuilder(vfs).option("engine.WarnInterpreterOnly", "false")
                        .build()) {
            Value symbols = context.eval("python",
                    """
                            from homeassistant.components.mqtt.sensor import DEVICE_CLASS_UNITS, STATE_CLASS_UNITS, SensorDeviceClass

                            duration_units = DEVICE_CLASS_UNITS[SensorDeviceClass.DURATION]
                            symbols = {
                                (str(unit), unit in duration_units)
                                for unit_map in (DEVICE_CLASS_UNITS, STATE_CLASS_UNITS)
                                for units in unit_map.values()
                                for unit in units
                                if unit is not None
                            }
                            sorted(symbols)
                            """);
            assertFalse(symbols.getArraySize() == 0, "No Home Assistant units found");
            for (long i = 0; i < symbols.getArraySize(); i++) {
                Value entry = symbols.getArrayElement(i);
                String symbol = entry.getArrayElement(0).asString();
                boolean time = entry.getArrayElement(1).asBoolean();
                var unit = HomeAssistantUnits.parseUnit(symbol);
                if (unit == null) {
                    incompatible.add(symbol);
                } else if (time && !unit.isCompatible(Units.SECOND)) {
                    incompatible.add(symbol + " (time)");
                } else {
                    var parsedHint = UnitUtils.parseUnit(unit.toString());
                    assertNotNull(parsedHint, symbol);
                    assertTrue(unit.getConverterToAny(parsedHint).isIdentity(), symbol);
                }
            }
        }

        assertEquals(new TreeSet<>(KNOWN_INCOMPATIBILITIES), incompatible);
    }

    @ParameterizedTest
    @CsvSource({ "mVA,VA,0.001", "kWh/100km,N,36", "BTU/(h⋅ft²),W/m²,3.154590743209264", "thm,MJ,105.4804",
            "fl. oz.,ml,29.5735295625", "inH₂O,Pa,249.0889083333348", "pCi/L,Bq/m³,37", "YB,PB,1e9", "EiB,PiB,1024",
            "YiB,PiB,1073741824" })
    void preservesUnitScale(String symbol, String referenceSymbol, double expected) throws IncommensurableException {
        var unit = HomeAssistantUnits.parseUnit(symbol);
        var referenceUnit = UnitUtils.parseUnit(referenceSymbol);
        assertNotNull(unit);
        assertNotNull(referenceUnit);
        assertEquals(expected, unit.getConverterToAny(referenceUnit).convert(1), Math.abs(expected) * 1e-12);
    }
}

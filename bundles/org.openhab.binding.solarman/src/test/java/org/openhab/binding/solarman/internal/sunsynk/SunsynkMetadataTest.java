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

import static org.junit.jupiter.api.Assertions.*;
import static org.openhab.binding.solarman.internal.SolarmanBindingConstants.sunsynkChannelType;

import java.io.InputStream;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;

import javax.xml.parsers.DocumentBuilderFactory;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.solarman.internal.SolarmanBindingConstants;
import org.openhab.binding.solarman.internal.defmodel.ParameterItem;
import org.openhab.binding.solarman.internal.typeprovider.ChannelUtils;
import org.openhab.core.library.types.QuantityType;
import org.w3c.dom.Element;

/**
 * Verifies that every profile entry has matching centralized identifiers and XML access metadata.
 *
 * @author Ricardo Costa - Initial contribution
 */
@NonNullByDefault
class SunsynkMetadataTest {
    @Test
    void everyProfileChannelMatchesTheSharedXmlTypes() throws Exception {
        var factory = DocumentBuilderFactory.newInstance();
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        Map<String, Element> types = new HashMap<>();
        try (InputStream stream = Objects.requireNonNull(
                SunsynkMetadataTest.class.getResourceAsStream("/OH-INF/thing/sunsynk-channel-types.xml"))) {
            var document = factory.newDocumentBuilder().parse(stream);
            assertEquals(0, document.getElementsByTagName("thing-type").getLength());
            var nodes = document.getElementsByTagName("channel-type");
            for (int i = 0; i < nodes.getLength(); i++) {
                Element type = (Element) nodes.item(i);
                assertTrue(type.getElementsByTagName("label").item(0).getTextContent().length() < 23);
                assertNull(types.put(type.getAttribute("id"), type));
            }
        }
        var usedTypes = new HashSet<String>();
        assertEquals(60, types.size());
        int checked = 0;
        for (String profileName : SolarmanBindingConstants.SUNSYNK_INVERTER_TYPES.values()) {
            for (SunsynkSensor sensor : new SunsynkProfile(profileName).sensors()) {
                String typeId = sunsynkChannelType(profileName, sensor.id());
                usedTypes.add(typeId);
                Element type = Objects.requireNonNull(types.get(typeId));
                assertTrue(sensor.definition().path("name").asString().length() < 23);
                Element state = (Element) type.getElementsByTagName("state").item(0);
                assertEquals(Boolean.toString(!sensor.writable()), state.getAttribute("readOnly"));
                String expectedItemType = switch (sensor.kind()) {
                    case "SwitchRWSensor", "BinarySensor" -> "Switch";
                    case "SystemTimeRWSensor" -> "DateTime";
                    case "SelectRWSensor", "EnumSensor", "TimeRWSensor", "FaultSensor", "HVFaultSensor",
                            "InverterStateSensor", "SDStatusSensor", "RegisterStringSensor", "RegisterTextSensor" ->
                        "String";
                    default -> {
                        ParameterItem numeric = new ParameterItem();
                        numeric.setUom(sensor.definition().path("unit").asString());
                        yield switch (sensor.definition().path("unit").asString()) {
                            case "Hours", "days" -> "Number:Time";
                            case "kVarh" -> "Number:Energy";
                            case "m\u03A9" -> "Number:ElectricResistance";
                            default -> ChannelUtils.getItemType(numeric);
                        };
                    }
                };
                assertEquals(expectedItemType, sensor.itemType());
                if (sensor.writable()) {
                    assertEquals("veto", type.getElementsByTagName("autoUpdatePolicy").item(0).getTextContent());
                }
                assertEquals(expectedItemType, type.getElementsByTagName("item-type").item(0).getTextContent(), typeId);
                String expectedHint = switch (sensor.definition().path("unit").asString()) {
                    case "%", "Ah", "°C", "kWh", "h", "mΩ" -> sensor.definition().path("unit").asString();
                    case "kVarh" -> "kvarh";
                    case "Hours" -> "h";
                    case "days" -> "d";
                    default -> "";
                };
                String hint = ((Element) type.getElementsByTagName("item-type").item(0)).getAttribute("unitHint");
                assertEquals(expectedItemType.startsWith("Number:") ? expectedHint : "", hint, typeId);
                if (!hint.isEmpty()) {
                    QuantityType<?> value = (QuantityType<?>) sensor.numeric(BigDecimal.ONE);
                    QuantityType<?> converted = value.toUnit(hint);
                    assertNotNull(converted, hint);
                    assertEquals(0, BigDecimal.ONE.compareTo(converted.toBigDecimal()), hint);
                }
                var expectedOptions = sensor.definition().path("options").properties().stream()
                        .map(option -> option.getValue().asString()).toList();
                var actualOptions = new ArrayList<String>();
                var optionNodes = state.getElementsByTagName("option");
                for (int i = 0; i < optionNodes.getLength(); i++) {
                    actualOptions.add(((Element) optionNodes.item(i)).getAttribute("value"));
                }
                assertEquals(expectedOptions, actualOptions, typeId);
                checked++;
            }
        }
        assertEquals(928, checked);
        assertEquals(usedTypes, types.keySet());
    }

    @Test
    void shortLabelsExplainBatteryValuesAndDistinguishGridControls() throws Exception {
        var micro = new SunsynkProfile("micro_hybrid_ess").sensors().stream()
                .collect(java.util.stream.Collectors.toMap(SunsynkSensor::id, SunsynkSensor::definition));
        var health = Objects.requireNonNull(micro.get("battery_soh"));
        var cellVoltage = Objects.requireNonNull(micro.get("battery_cell_voltage_max"));
        assertEquals("Battery SoH", health.path("name").asString());
        assertEquals("Battery state of health.", health.path("description").asString());
        assertEquals("Cell Voltage Max.", cellVoltage.path("name").asString());
        assertEquals("Battery cell maximum voltage.", cellVoltage.path("description").asString());
        var grid = new SunsynkProfile("three_phase_hv").sensors().stream()
                .collect(java.util.stream.Collectors.toMap(SunsynkSensor::id, SunsynkSensor::definition));
        assertEquals("Grid Relay Status",
                Objects.requireNonNull(grid.get("grid_relay_status")).path("name").asString());
        assertEquals("Grid Power Relay",
                Objects.requireNonNull(grid.get("grid_give_power_to_relay_status")).path("name").asString());
        assertEquals("Grid Shaving Power",
                Objects.requireNonNull(grid.get("grid_peak_shaving_power")).path("name").asString());
        assertEquals("Grid Peak-Shaving",
                Objects.requireNonNull(grid.get("grid_peak_shaving")).path("name").asString());
        assertEquals("Battery 1 management system flag for forced charging of battery 2.",
                Objects.requireNonNull(grid.get("battery_1_bms_other_flag___battery_2_force_charge"))
                        .path("description").asString());
    }

    @Test
    void commonReadingsShareTypesButDifferentControlsRemainSeparate() {
        assertEquals("percentage-reading", sunsynkChannelType("single_phase", "battery_soc"));
        assertEquals(sunsynkChannelType("single_phase", "battery_soc"),
                sunsynkChannelType("single_phase_16kw", "battery_soc"));
        assertEquals(sunsynkChannelType("single_phase", "battery_soc"),
                sunsynkChannelType("three_phase_lv", "battery_soc"));
        assertEquals(sunsynkChannelType("single_phase", "grid_frequency"),
                sunsynkChannelType("three_phase_hv", "grid_frequency"));
        assertEquals(sunsynkChannelType("three_phase_hv", "pv5_power"),
                sunsynkChannelType("three_phase_hv", "pv8_power"));
        assertEquals(sunsynkChannelType("three_phase_hv", "pv5_power"),
                sunsynkChannelType("single_phase", "pv1_power"));
        assertEquals(sunsynkChannelType("single_phase", "battery_temperature"),
                sunsynkChannelType("micro_hybrid_ess", "battery_temperature"));
        assertNotEquals(sunsynkChannelType("single_phase", "prog1_charge"),
                sunsynkChannelType("micro_hybrid_ess", "prog1_charge"));
        assertEquals(sunsynkChannelType("single_phase", "battery_max_charge_current"),
                sunsynkChannelType("single_phase_16kw", "battery_max_charge_current"));
        assertEquals("percentage-setting", sunsynkChannelType("single_phase", "battery_restart_capacity"));
        assertEquals("percentage-setting", sunsynkChannelType("single_phase", "battery_low_capacity"));
        assertEquals("electricpotential-setting", sunsynkChannelType("single_phase", "battery_shutdown_voltage"));
        assertEquals("electricpotential-setting", sunsynkChannelType("single_phase", "battery_restart_voltage"));
        for (String profile : SolarmanBindingConstants.SUNSYNK_INVERTER_TYPES.values()) {
            for (int program = 1; program <= 6; program++) {
                assertEquals("program-time", sunsynkChannelType(profile, "prog" + program + "_time"));
            }
        }
    }

    @Test
    void onlyTheLoggerThingTypeIsPublished() throws Exception {
        assertNull(SunsynkMetadataTest.class.getResource("/OH-INF/thing/sunsynk.xml"));
        assertNull(SunsynkMetadataTest.class.getResource("/OH-INF/update/sunsynk.xml"));
        assertNull(SunsynkMetadataTest.class.getResource("/OH-INF/config/sunsynk-config.xml"));
        var factory = DocumentBuilderFactory.newInstance();
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        try (var stream = Objects
                .requireNonNull(SunsynkMetadataTest.class.getResourceAsStream("/OH-INF/thing/thing-types.xml"))) {
            var document = factory.newDocumentBuilder().parse(stream);
            assertEquals(0, document.getElementsByTagName("channel-type").getLength());
            var things = document.getElementsByTagName("thing-type");
            assertEquals(1, things.getLength());
            assertEquals("logger", ((Element) things.item(0)).getAttribute("id"));
        }
    }
}

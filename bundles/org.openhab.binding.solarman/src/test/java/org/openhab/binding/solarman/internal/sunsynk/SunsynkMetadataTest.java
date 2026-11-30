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

import java.io.InputStream;
import java.math.BigDecimal;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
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

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.NullNode;

/**
 * Verifies that every profile entry has matching centralized identifiers and XML access metadata.
 *
 * @author Ricardo Costa - Initial contribution
 */
@NonNullByDefault
class SunsynkMetadataTest {
    @Test
    void everyProfileChannelAndTypeMatchesThePublishedXml() throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        try (InputStream stream = Objects
                .requireNonNull(SunsynkMetadataTest.class.getResourceAsStream("/OH-INF/thing/sunsynk.xml"))) {
            var document = factory.newDocumentBuilder().parse(stream);
            Map<String, Element> types = new HashMap<>();
            assertEquals(0, document.getElementsByTagName("channel-type").getLength());
            try (InputStream typeStream = Objects.requireNonNull(
                    SunsynkMetadataTest.class.getResourceAsStream("/OH-INF/thing/sunsynk-channel-types.xml"))) {
                var typeDocument = factory.newDocumentBuilder().parse(typeStream);
                assertEquals(0, typeDocument.getElementsByTagName("thing-type").getLength());
                var nodes = typeDocument.getElementsByTagName("channel-type");
                assertTrue(nodes.getLength() > 0);
                for (int i = 0; i < nodes.getLength(); i++) {
                    Element type = (Element) nodes.item(i);
                    assertTrue(type.getElementsByTagName("label").item(0).getTextContent().length() < 23);
                    assertNull(types.put(type.getAttribute("id"), type));
                }
            }
            assertEquals(new HashSet<>(SolarmanBindingConstants.SUNSYNK_CHANNEL_TYPE_IDS.values()), types.keySet());
            assertEquals(104, types.size());
            Map<String, JsonNode> sharedDefinitions = new HashMap<>();
            var things = document.getElementsByTagName("thing-type");
            assertEquals(5, things.getLength());
            for (var profileEntry : SolarmanBindingConstants.SUNSYNK_PROFILES.entrySet()) {
                SunsynkProfile profile = new SunsynkProfile(profileEntry.getValue());
                String thingId = profileEntry.getKey().getAsString().split(":")[1];
                Element thing = null;
                for (int i = 0; i < things.getLength(); i++) {
                    Element candidate = (Element) things.item(i);
                    if (thingId.equals(candidate.getAttribute("id"))) {
                        thing = candidate;
                    }
                }
                Element currentThing = Objects.requireNonNull(thing);
                assertEquals("false", currentThing.getAttribute("listed"));
                var channelNodes = currentThing.getElementsByTagName("channel");
                Map<String, String> channels = new HashMap<>();
                Map<String, String> labels = new HashMap<>();
                Map<String, String> descriptions = new HashMap<>();
                for (int i = 0; i < channelNodes.getLength(); i++) {
                    Element channel = (Element) channelNodes.item(i);
                    assertNull(channels.put(channel.getAttribute("id"), channel.getAttribute("typeId")));
                    if (channel.getElementsByTagName("label").getLength() > 0) {
                        labels.put(channel.getAttribute("id"),
                                channel.getElementsByTagName("label").item(0).getTextContent());
                    }
                    if (channel.getElementsByTagName("description").getLength() > 0) {
                        descriptions.put(channel.getAttribute("id"),
                                channel.getElementsByTagName("description").item(0).getTextContent());
                    }
                }
                assertEquals(profile.sensors().size(), channels.size());
                for (SunsynkSensor sensor : profile.sensors()) {
                    String typeId = Objects.requireNonNull(SolarmanBindingConstants.SUNSYNK_CHANNEL_TYPE_IDS
                            .get(profileEntry.getValue() + ":" + sensor.id()));
                    assertEquals(typeId, channels.get(sensor.channelId()));
                    Element type = Objects.requireNonNull(types.get(typeId));
                    JsonNode previous = sharedDefinitions.putIfAbsent(typeId, sensor.definition());
                    if (previous != null) {
                        for (String field : List.of("unit", "writable", "options", "min", "max", "source")) {
                            assertEquals(Objects.requireNonNullElse(previous.get(field), NullNode.getInstance()),
                                    Objects.requireNonNullElse(sensor.definition().get(field), NullNode.getInstance()),
                                    typeId + ": " + field);
                        }
                        assertEquals(previous.path("options").properties().stream().map(Map.Entry::getKey).toList(),
                                sensor.definition().path("options").properties().stream().map(Map.Entry::getKey)
                                        .toList(),
                                typeId + ": option order");
                    }
                    assertEquals(sensor.definition().path("name").asText(), labels.getOrDefault(sensor.channelId(),
                            type.getElementsByTagName("label").item(0).getTextContent()), typeId);
                    assertTrue(sensor.definition().path("name").asText().length() < 23);
                    assertEquals(
                            sensor.definition().has("description") ? sensor.definition().path("description").asText()
                                    : null,
                            descriptions.get(sensor.channelId()));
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
                            numeric.setUom(sensor.definition().path("unit").asText());
                            yield ChannelUtils.getItemType(numeric);
                        }
                    };
                    assertEquals(expectedItemType, sensor.itemType());
                    if (sensor.writable()) {
                        assertEquals("veto", type.getElementsByTagName("autoUpdatePolicy").item(0).getTextContent());
                    }
                    assertEquals(expectedItemType, type.getElementsByTagName("item-type").item(0).getTextContent(),
                            typeId);
                    String expectedHint = switch (sensor.definition().path("unit").asText()) {
                        case "%", "Ah", "°C", "kWh", "h", "mΩ" -> sensor.definition().path("unit").asText();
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
                    var expectedOptions = new HashSet<String>();
                    sensor.definition().path("options").properties()
                            .forEach(option -> expectedOptions.add(option.getValue().asText()));
                    var actualOptions = new HashSet<String>();
                    var optionNodes = state.getElementsByTagName("option");
                    for (int i = 0; i < optionNodes.getLength(); i++) {
                        actualOptions.add(((Element) optionNodes.item(i)).getAttribute("value"));
                    }
                    assertEquals(expectedOptions, actualOptions, typeId);
                }
            }
        }
    }

    @Test
    void shortLabelsExplainBatteryValuesAndDistinguishGridControls() throws Exception {
        var micro = new SunsynkProfile("micro_hybrid_ess").sensors().stream()
                .collect(java.util.stream.Collectors.toMap(SunsynkSensor::id, SunsynkSensor::definition));
        var health = Objects.requireNonNull(micro.get("battery_soh"));
        var cellVoltage = Objects.requireNonNull(micro.get("battery_cell_voltage_max"));
        assertEquals("Battery SoH", health.path("name").asText());
        assertEquals("Battery state of health.", health.path("description").asText());
        assertEquals("Cell Voltage Max.", cellVoltage.path("name").asText());
        assertEquals("Battery cell maximum voltage.", cellVoltage.path("description").asText());
        var grid = new SunsynkProfile("three_phase_hv").sensors().stream()
                .collect(java.util.stream.Collectors.toMap(SunsynkSensor::id, SunsynkSensor::definition));
        assertEquals("Grid Relay Status", Objects.requireNonNull(grid.get("grid_relay_status")).path("name").asText());
        assertEquals("Grid Power Relay",
                Objects.requireNonNull(grid.get("grid_give_power_to_relay_status")).path("name").asText());
        assertEquals("Grid Shaving Power",
                Objects.requireNonNull(grid.get("grid_peak_shaving_power")).path("name").asText());
        assertEquals("Grid Peak-Shaving", Objects.requireNonNull(grid.get("grid_peak_shaving")).path("name").asText());
        assertEquals("Battery 1 management system flag for forced charging of battery 2.",
                Objects.requireNonNull(grid.get("battery_1_bms_other_flag___battery_2_force_charge"))
                        .path("description").asText());
    }

    @Test
    void commonReadingsShareTypesButDifferentControlsRemainSeparate() {
        var types = SolarmanBindingConstants.SUNSYNK_CHANNEL_TYPE_IDS;
        assertEquals("percentage-reading", types.get("single_phase:battery_soc"));
        assertEquals(types.get("single_phase:battery_soc"), types.get("single_phase_16kw:battery_soc"));
        assertEquals(types.get("single_phase:battery_soc"), types.get("three_phase_lv:battery_soc"));
        assertEquals(types.get("single_phase:grid_frequency"), types.get("three_phase_hv:grid_frequency"));
        assertEquals(types.get("three_phase_hv:pv5_power"), types.get("three_phase_hv:pv8_power"));
        assertEquals(types.get("three_phase_hv:pv5_power"), types.get("single_phase:pv1_power"));
        assertEquals(types.get("single_phase:battery_temperature"), types.get("micro_hybrid_ess:battery_temperature"));
        assertNotEquals(types.get("single_phase:prog1_charge"), types.get("micro_hybrid_ess:prog1_charge"));
        assertNotEquals(types.get("single_phase:battery_max_charge_current"),
                types.get("single_phase_16kw:battery_max_charge_current"));
    }

    @Test
    void hiddenThingUpdatesCoverEveryChangedTypeWithoutReplacingChannels() throws Exception {
        var factory = DocumentBuilderFactory.newInstance();
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        try (var updateStream = Objects
                .requireNonNull(SunsynkMetadataTest.class.getResourceAsStream("/OH-INF/update/sunsynk.xml"));
                var thingStream = Objects
                        .requireNonNull(SunsynkMetadataTest.class.getResourceAsStream("/OH-INF/thing/sunsynk.xml"))) {
            var updates = factory.newDocumentBuilder().parse(updateStream);
            var things = factory.newDocumentBuilder().parse(thingStream);
            assertEquals(0, updates.getElementsByTagName("add-channel").getLength());
            assertEquals(0, updates.getElementsByTagName("remove-channel").getLength());
            Map<String, Element> migrations = new HashMap<>();
            var updateThings = updates.getElementsByTagName("thing-type");
            for (int index = 0; index < updateThings.getLength(); index++) {
                var thing = (Element) updateThings.item(index);
                assertNull(migrations.put(thing.getAttribute("uid"), thing));
            }
            assertEquals(5, migrations.size());
            for (var entry : SolarmanBindingConstants.SUNSYNK_PROFILES.entrySet()) {
                Map<String, String> expected = new HashMap<>();
                Map<String, String> expectedLabels = new HashMap<>();
                Map<String, String> expectedDescriptions = new HashMap<>();
                for (var sensor : new SunsynkProfile(entry.getValue()).sensors()) {
                    String current = Objects.requireNonNull(SolarmanBindingConstants.SUNSYNK_CHANNEL_TYPE_IDS
                            .get(entry.getValue() + ":" + sensor.id()));
                    String previous = "sunsynk-" + entry.getValue().replace('_', '-') + "-" + sensor.channelId();
                    if (!previous.equals(current)) {
                        expected.put(sensor.channelId(), "solarman:" + current);
                        expectedLabels.put(sensor.channelId(), sensor.definition().path("name").asText());
                        if (sensor.definition().has("description")) {
                            expectedDescriptions.put(sensor.channelId(),
                                    sensor.definition().path("description").asText());
                        }
                    }
                }
                var migration = migrations.remove(entry.getKey().getAsString());
                if (expected.isEmpty()) {
                    assertNull(migration);
                    continue;
                }
                assertNotNull(migration);
                var instructionSets = migration.getElementsByTagName("instruction-set");
                assertEquals(1, instructionSets.getLength());
                assertEquals("2", ((Element) instructionSets.item(0)).getAttribute("targetVersion"));
                Map<String, String> actual = new HashMap<>();
                var channels = migration.getElementsByTagName("update-channel");
                for (int index = 0; index < channels.getLength(); index++) {
                    var channel = (Element) channels.item(index);
                    assertNotEquals("false", channel.getAttribute("preserveConfiguration"));
                    String id = channel.getAttribute("id");
                    assertEquals(expectedDescriptions.containsKey(id) ? 3 : 2,
                            channel.getElementsByTagName("*").getLength());
                    assertEquals(1, channel.getElementsByTagName("type").getLength());
                    assertEquals(1, channel.getElementsByTagName("label").getLength());
                    assertEquals(expectedLabels.get(channel.getAttribute("id")),
                            channel.getElementsByTagName("label").item(0).getTextContent());
                    if (expectedDescriptions.containsKey(id)) {
                        assertEquals(expectedDescriptions.get(id),
                                channel.getElementsByTagName("description").item(0).getTextContent());
                    }
                    assertNull(actual.put(channel.getAttribute("id"),
                            channel.getElementsByTagName("type").item(0).getTextContent()));
                }
                assertEquals(expected, actual, entry.getValue());
                boolean versioned = false;
                var published = things.getElementsByTagName("thing-type");
                for (int index = 0; index < published.getLength(); index++) {
                    var thing = (Element) published.item(index);
                    if (entry.getKey().getAsString().split(":")[1].equals(thing.getAttribute("id"))) {
                        var property = (Element) thing.getElementsByTagName("property").item(0);
                        assertEquals("thingTypeVersion", property.getAttribute("name"));
                        assertEquals("2", property.getTextContent());
                        versioned = true;
                    }
                }
                assertTrue(versioned, entry.getValue());
            }
            assertTrue(migrations.isEmpty());
        }
    }
}

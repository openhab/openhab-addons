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
            for (String profile : SolarmanBindingConstants.SUNSYNK_PROFILES.values()) {
                String path = "/OH-INF/thing/sunsynk-" + profile.replace('_', '-') + "-channel-types.xml";
                try (InputStream typeStream = Objects
                        .requireNonNull(SunsynkMetadataTest.class.getResourceAsStream(path))) {
                    var typeDocument = factory.newDocumentBuilder().parse(typeStream);
                    assertEquals(0, typeDocument.getElementsByTagName("thing-type").getLength());
                    var nodes = typeDocument.getElementsByTagName("channel-type");
                    assertTrue(nodes.getLength() > 0, profile);
                    for (int i = 0; i < nodes.getLength(); i++) {
                        Element type = (Element) nodes.item(i);
                        assertNull(types.put(type.getAttribute("id"), type));
                    }
                }
            }
            assertEquals(new HashSet<>(SolarmanBindingConstants.SUNSYNK_CHANNEL_TYPE_IDS.values()), types.keySet());
            assertEquals(428, types.size());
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
                for (int i = 0; i < channelNodes.getLength(); i++) {
                    Element channel = (Element) channelNodes.item(i);
                    assertNull(channels.put(channel.getAttribute("id"), channel.getAttribute("typeId")));
                }
                assertEquals(profile.sensors().size(), channels.size());
                for (SunsynkSensor sensor : profile.sensors()) {
                    String typeId = Objects.requireNonNull(SolarmanBindingConstants.SUNSYNK_CHANNEL_TYPE_IDS
                            .get(profileEntry.getValue() + ":" + sensor.id()));
                    assertEquals(typeId, channels.get(sensor.channelId()));
                    Element type = Objects.requireNonNull(types.get(typeId));
                    JsonNode previous = sharedDefinitions.putIfAbsent(typeId, sensor.definition());
                    if (previous != null) {
                        for (String field : List.of("id", "name", "kind", "unit", "writable", "options", "min", "max",
                                "mask", "on", "off", "source")) {
                            assertEquals(Objects.requireNonNullElse(previous.get(field), NullNode.getInstance()),
                                    Objects.requireNonNullElse(sensor.definition().get(field), NullNode.getInstance()),
                                    typeId + ": " + field);
                        }
                        assertEquals(previous.path("options").properties().stream().map(Map.Entry::getKey).toList(),
                                sensor.definition().path("options").properties().stream().map(Map.Entry::getKey)
                                        .toList(),
                                typeId + ": option order");
                    }
                    assertEquals(sensor.definition().path("name").asText(),
                            type.getElementsByTagName("label").item(0).getTextContent(), typeId);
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
    void commonReadingsShareTypesButDifferentControlsRemainSeparate() {
        var types = SolarmanBindingConstants.SUNSYNK_CHANNEL_TYPE_IDS;
        assertEquals("sunsynk-single-phase-battery-soc", types.get("single_phase:battery_soc"));
        assertEquals(types.get("single_phase:battery_soc"), types.get("single_phase_16kw:battery_soc"));
        assertEquals(types.get("single_phase:battery_soc"), types.get("three_phase_lv:battery_soc"));
        assertEquals(types.get("single_phase:grid_frequency"), types.get("three_phase_hv:grid_frequency"));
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
            assertEquals(4, migrations.size());
            for (var entry : SolarmanBindingConstants.SUNSYNK_PROFILES.entrySet()) {
                Map<String, String> expected = new HashMap<>();
                for (var sensor : new SunsynkProfile(entry.getValue()).sensors()) {
                    String current = Objects.requireNonNull(SolarmanBindingConstants.SUNSYNK_CHANNEL_TYPE_IDS
                            .get(entry.getValue() + ":" + sensor.id()));
                    String previous = "sunsynk-" + entry.getValue().replace('_', '-') + "-" + sensor.channelId();
                    if (!previous.equals(current)) {
                        expected.put(sensor.channelId(), "solarman:" + current);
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
                assertEquals("1", ((Element) instructionSets.item(0)).getAttribute("targetVersion"));
                Map<String, String> actual = new HashMap<>();
                var channels = migration.getElementsByTagName("update-channel");
                for (int index = 0; index < channels.getLength(); index++) {
                    var channel = (Element) channels.item(index);
                    assertNotEquals("false", channel.getAttribute("preserveConfiguration"));
                    assertEquals(1, channel.getElementsByTagName("*").getLength());
                    assertEquals(1, channel.getElementsByTagName("type").getLength());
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
                        assertEquals("1", property.getTextContent());
                        versioned = true;
                    }
                }
                assertTrue(versioned, entry.getValue());
            }
            assertTrue(migrations.isEmpty());
        }
    }
}

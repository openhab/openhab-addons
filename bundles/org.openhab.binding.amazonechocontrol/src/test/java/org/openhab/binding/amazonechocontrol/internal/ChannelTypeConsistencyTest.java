/*
 * Copyright (c) 2010-2027 Contributors to the openHAB project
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
package org.openhab.binding.amazonechocontrol.internal;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.openhab.binding.amazonechocontrol.internal.AmazonEchoControlBindingConstants.DEVICE_PROPERTY_UNIQUE_ID;

import java.io.InputStream;
import java.lang.reflect.Field;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import javax.xml.parsers.DocumentBuilderFactory;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.amazonechocontrol.internal.smarthome.Constants;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.thing.type.ChannelTypeUID;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

/**
 * Checks thing-types.xml against the code: channel types, humidity pattern and representation property.
 *
 * @author Martin Littkovsky - Initial contribution
 */
@NonNullByDefault
class ChannelTypeConsistencyTest {
    private final Document thingTypes;

    ChannelTypeConsistencyTest() throws Exception {
        try (InputStream xml = ChannelTypeConsistencyTest.class.getResourceAsStream("/OH-INF/thing/thing-types.xml")) {
            thingTypes = Objects.requireNonNull(
                    DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(Objects.requireNonNull(xml)));
        }
    }

    @Test
    void channelTypesAndConstantsMatch() throws IllegalAccessException {
        Set<String> used = new TreeSet<>(channelTypesInCode());
        elements("channel").map(channel -> channel.getAttribute("typeId")).filter(id -> !id.startsWith("system."))
                .forEach(used::add);

        Set<String> defined = new TreeSet<>();
        elements("channel-type").map(type -> type.getAttribute("id")).forEach(defined::add);

        assertEquals(used, defined);
    }

    @Test
    void humidityIsShownInPercent() {
        String pattern = elements("channel-type").filter(type -> "relativeHumidity".equals(type.getAttribute("id")))
                .map(type -> ((Element) type.getElementsByTagName("state").item(0)).getAttribute("pattern")).findAny()
                .orElseThrow();

        String shown = assertDoesNotThrow(() -> new QuantityType<>("45.52 %").format(pattern));

        assertTrue(shown.matches("45[.,]5 %"), shown);
    }

    @Test
    void smartHomeThingsAreRepresentedByTheirUniqueId() {
        List<String> properties = elements("thing-type")
                .filter(type -> type.getAttribute("id").startsWith("smartHomeDevice"))
                .map(type -> type.getElementsByTagName("representation-property").item(0).getTextContent()).toList();

        assertEquals(List.of(DEVICE_PROPERTY_UNIQUE_ID, DEVICE_PROPERTY_UNIQUE_ID), properties);
    }

    // reflection, because a list of the constants kept by hand could miss a new one
    private static Set<String> channelTypesInCode() throws IllegalAccessException {
        Set<String> ids = new TreeSet<>();
        for (Field field : Constants.class.getFields()) {
            if (field.get(null) instanceof ChannelTypeUID channelType) {
                ids.add(channelType.getId());
            }
        }
        return ids;
    }

    private Stream<Element> elements(String name) {
        NodeList nodes = thingTypes.getElementsByTagName(name);
        return IntStream.range(0, nodes.getLength()).mapToObj(i -> (Element) nodes.item(i));
    }
}

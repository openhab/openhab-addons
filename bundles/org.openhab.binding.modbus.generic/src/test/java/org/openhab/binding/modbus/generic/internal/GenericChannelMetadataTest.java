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
package org.openhab.binding.modbus.generic.internal;

import static java.util.Objects.requireNonNull;
import static org.junit.jupiter.api.Assertions.*;

import java.util.Map;
import java.util.Set;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.xpath.XPathFactory;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;

/**
 * Checks the Thing and channel metadata consumed by Main UI.
 *
 * @author Sami Salonen - Initial contribution
 */
@NonNullByDefault
class GenericChannelMetadataTest {
    private Document read(String resource) throws Exception {
        var factory = DocumentBuilderFactory.newInstance();
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
        try (var stream = requireNonNull(getClass().getResourceAsStream(resource))) {
            return factory.newDocumentBuilder().parse(stream);
        }
    }

    @Test
    void allExtensibleChannelsHaveAnItemTypeAndResolvableConfiguration() throws Exception {
        var types = read("/OH-INF/thing/thing-types.xml");
        var config = read("/OH-INF/config/config.xml");
        var xpath = XPathFactory.newInstance().newXPath();
        var expected = Map.of("number", "Number", "switch", "Switch", "contact", "Contact", "dimmer", "Dimmer",
                "rollershutter", "Rollershutter", "string", "String");
        String extensible = xpath.evaluate("/*/thing-type[@id='generic']/@extensible", types);
        assertEquals(expected.keySet(), Set.of(extensible.split(",")));
        for (var entry : expected.entrySet()) {
            String type = "/*/channel-type[@id='" + entry.getKey() + "']";
            assertEquals(entry.getValue(), xpath.evaluate(type + "/item-type", types));
            String uri = xpath.evaluate(type + "/config-description-ref/@uri", types);
            boolean timestamp = "timestamp".equals(entry.getKey());
            assertEquals("channel-type:modbus:generic-" + (timestamp ? "timestamp" : "register"), uri);
            String schema = "/*/config-description[@uri='" + uri + "']";
            for (String field : timestamp ? Set.of("channel", "event") : Set.of("address")) {
                assertEquals("true", xpath.evaluate(schema + "/parameter[@name='" + field + "']/@required", config));
            }
        }
    }
}

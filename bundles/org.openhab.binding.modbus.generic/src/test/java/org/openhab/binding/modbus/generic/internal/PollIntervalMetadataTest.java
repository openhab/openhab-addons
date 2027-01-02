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

import java.util.Set;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.xpath.XPathFactory;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;

/**
 * Checks the poll interval metadata consumed by Main UI.
 *
 * @author Sami Salonen - Initial contribution
 */
@NonNullByDefault
class PollIntervalMetadataTest {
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
    void deviceAndChannelExposeDecimalSeconds() throws Exception {
        var config = read("/OH-INF/config/config.xml");
        var xpath = XPathFactory.newInstance().newXPath();
        for (String uri : Set.of("thing-type:modbus:generic", "channel-type:modbus:generic-register")) {
            String interval = "/*/config-description[@uri='" + uri + "']/parameter[@name='scanInterval']";
            assertEquals("decimal", xpath.evaluate(interval + "/@type", config));
            assertEquals("s", xpath.evaluate(interval + "/@unit", config));
            assertEquals("0", xpath.evaluate(interval + "/@min", config));
            assertEquals("0.001", xpath.evaluate(interval + "/@step", config));
        }
    }
}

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
package org.openhab.binding.evcc.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.io.InputStream;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import javax.xml.parsers.DocumentBuilderFactory;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

/**
 * Tests that the battery mode channel types of the site offer the battery modes of old and new evcc versions.
 *
 * @author Michael Weger - Initial contribution
 */
@NonNullByDefault
public class SiteBatteryModeOptionsTest {

    /**
     * Battery modes as reported by evcc ({@code api.BatteryMode}): {@code hold} up to 0.319.x, renamed to
     * {@code holddischarge} in 0.320.0.
     */
    private static final Set<String> EXPECTED_MODES = new LinkedHashSet<>(
            List.of("unknown", "normal", "hold", "holddischarge", "charge", "holdcharge", "discharge"));

    @ParameterizedTest
    @ValueSource(strings = { "site-battery-mode", "site-battery-mode-external" })
    public void offersBatteryModesOfOldAndNewEvccVersions(String channelTypeId) throws Exception {
        assertEquals(EXPECTED_MODES, optionValues(channelTypeId));
    }

    private static Set<String> optionValues(String channelTypeId) throws Exception {
        Document document;
        try (InputStream in = SiteBatteryModeOptionsTest.class.getResourceAsStream("/OH-INF/thing/site.xml")) {
            assertNotNull(in);
            document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(in);
        }
        NodeList channelTypes = document.getElementsByTagName("channel-type");
        for (int i = 0; i < channelTypes.getLength(); i++) {
            Element channelType = (Element) channelTypes.item(i);
            if (channelTypeId.equals(channelType.getAttribute("id"))) {
                Set<String> values = new LinkedHashSet<>();
                NodeList options = channelType.getElementsByTagName("option");
                for (int j = 0; j < options.getLength(); j++) {
                    values.add(((Element) options.item(j)).getAttribute("value"));
                }
                return values;
            }
        }
        throw new AssertionError("Channel type " + channelTypeId + " not found");
    }
}

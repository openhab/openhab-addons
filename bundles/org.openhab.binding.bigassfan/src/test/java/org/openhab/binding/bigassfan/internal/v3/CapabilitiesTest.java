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
package org.openhab.binding.bigassfan.internal.v3;

import static org.junit.jupiter.api.Assertions.*;

import java.util.HexFormat;
import java.util.Set;
import java.util.stream.Collectors;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.bigassfan.internal.v3.BafProtocol.MalformedMessageException;
import org.openhab.binding.bigassfan.internal.v3.BigAssFanV3Channels.Capabilities;
import org.openhab.binding.bigassfan.internal.v3.BigAssFanV3Channels.ChannelDefinition;

/**
 * Tests for {@link Capabilities} and the channel selection based on it.
 *
 * @author Uli Joergens - Initial contribution
 */
@NonNullByDefault
class CapabilitiesTest {

    private static Capabilities parse(String hex) throws MalformedMessageException {
        return Capabilities.parse(BafProtocol.parseMessage(HexFormat.of().parseHex(hex)));
    }

    private static Set<String> supportedChannels(Capabilities capabilities) {
        return BigAssFanV3Channels.CHANNELS.stream().filter(d -> d.supportedBy().test(capabilities))
                .map(ChannelDefinition::id).collect(Collectors.toSet());
    }

    @Test
    void haikuWithDownlight() throws MalformedMessageException {
        // Capabilities message reported by a Haiku H/I series fan, firmware 3.3.7.
        Capabilities capabilities = parse("0801180120013801480150017001");
        assertEquals(new Capabilities(true, true, false, false, true, false, true, true, false), capabilities);

        Set<String> channels = supportedChannels(capabilities);
        assertTrue(channels
                .containsAll(Set.of("fan-power", "fan-speed", "fan-eco", "light-level", "motion", "temperature")));
        assertFalse(channels.contains("light-color-temperature"));
        assertFalse(channels.contains("light-target"));
        assertFalse(channels.contains("light-uvc"));
        assertFalse(channels.contains("humidity"));
    }

    @Test
    void colorTemperatureImpliesDownlight() throws MalformedMessageException {
        // Fan and color temperature control only.
        Capabilities capabilities = parse("30013801");
        assertTrue(capabilities.downlight());
        assertTrue(supportedChannels(capabilities).contains("light-power"));
    }

    @Test
    void fanWithoutLight() throws MalformedMessageException {
        Capabilities capabilities = parse("3801");
        assertFalse(capabilities.light());
        assertTrue(supportedChannels(capabilities).stream().noneMatch(id -> id.startsWith("light-")));
    }

    @Test
    void bothLightsEnableTarget() throws MalformedMessageException {
        Capabilities capabilities = parse("380120015801");
        assertTrue(supportedChannels(capabilities).contains("light-target"));
    }
}

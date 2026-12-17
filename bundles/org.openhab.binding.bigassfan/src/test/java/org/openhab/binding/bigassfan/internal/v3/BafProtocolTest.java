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
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.bigassfan.internal.v3.BafProtocol.FrameDecoder;
import org.openhab.binding.bigassfan.internal.v3.BafProtocol.MalformedMessageException;
import org.openhab.binding.bigassfan.internal.v3.BafProtocol.Property;

/**
 * Tests for {@link BafProtocol}. The frames were captured from a Haiku H/I series fan running firmware 3.3.7.
 *
 * @author Uli Joergens - Initial contribution
 */
@NonNullByDefault
class BafProtocolTest {

    private static final HexFormat HEX = HexFormat.of();

    /** Device type, capabilities (property 17) and two numeric properties. */
    private static final String CAPABILITIES_FRAME = "c0122722251203c805001204b00586111205b805a08d0612118a010e0801180120013801480150017001c0";

    /** Name "Salon" plus properties whose encoding contains a stuffed 0xC0 byte. */
    private static final String STUFFED_FRAME = "c01225222312070a0553616c6f6e120418dbdcbe011203b008011203b808011203dbdc08011203b00900c0";

    /** Detailed versions, model, firmware version and MAC address. */
    private static final String IDENTITY_FRAME = "c0126d226b121b8201181a05322e342e3122063030353737372a07422f432f442f45120c82010908011205352e382e31121212104861696b7520482f492053657269657312073a05332e332e371213421132303a46383a35453a46373a31443a374612036a0138120278071203c80900c0";

    private static byte[] hex(String value) {
        return HEX.parseHex(value);
    }

    private static List<byte[]> decode(String... chunks) {
        FrameDecoder decoder = new FrameDecoder();
        List<byte[]> frames = new java.util.ArrayList<>();
        for (String chunk : chunks) {
            byte[] data = hex(chunk);
            frames.addAll(decoder.feed(data, data.length));
        }
        return frames;
    }

    private static Map<Integer, Property> byField(List<Property> properties) {
        return properties.stream().collect(Collectors.toMap(Property::field, Function.identity(), (a, b) -> b));
    }

    @Test
    void capabilitiesFrameContainsCapabilityMessage() throws MalformedMessageException {
        List<byte[]> frames = decode(CAPABILITIES_FRAME);
        assertEquals(1, frames.size());

        Map<Integer, Property> properties = byField(BafProtocol.parseStateReport(frames.get(0)));
        Property capabilities = properties.get(17);
        assertNotNull(capabilities);
        assertFalse(capabilities.isNumeric());

        Map<Integer, Property> flags = byField(BafProtocol.parseMessage(capabilities.bytes()));
        assertEquals(1, flags.get(1).value()); // temperature sensor
        assertEquals(1, flags.get(3).value()); // occupancy sensor
        assertEquals(1, flags.get(4).value()); // downlight
        assertEquals(1, flags.get(7).value()); // fan
        assertEquals(1, flags.get(14).value()); // eco mode
        assertNull(flags.get(2)); // no humidity sensor
        assertNull(flags.get(11)); // no uplight
    }

    @Test
    void byteStuffingIsReversed() throws MalformedMessageException {
        Map<Integer, Property> properties = byField(BafProtocol.parseStateReport(decode(STUFFED_FRAME).get(0)));
        assertEquals("Salon", properties.get(1).asString());
        assertEquals(24384, properties.get(3).value());
        assertEquals(1, properties.get(136).value());
    }

    @Test
    void identityFrameContainsModelFirmwareAndMac() throws MalformedMessageException {
        Map<Integer, Property> properties = byField(BafProtocol.parseStateReport(decode(IDENTITY_FRAME).get(0)));
        assertEquals("Haiku H/I Series", properties.get(2).asString());
        assertEquals("3.3.7", properties.get(7).asString());
        assertEquals("20:F8:5E:F7:1D:7F", properties.get(8).asString());
    }

    @Test
    void framesSplitAcrossReadsAreReassembled() {
        String all = CAPABILITIES_FRAME + STUFFED_FRAME;
        // Split inside the escape sequence of the second frame.
        int split = CAPABILITIES_FRAME.length() + STUFFED_FRAME.indexOf("dbdc") + 2;
        List<byte[]> frames = decode(all.substring(0, split), all.substring(split));
        assertEquals(2, frames.size());
        assertArrayEquals(decode(STUFFED_FRAME).get(0), frames.get(1));
    }

    @Test
    void bytesBeforeFirstDelimiterAreIgnored() {
        List<byte[]> frames = decode("0102" + CAPABILITIES_FRAME);
        assertEquals(1, frames.size());
        assertEquals(0x12, frames.get(0)[0]);
    }

    @Test
    void truncatedMessageIsRejected() {
        // Declares 0x27 bytes but carries only three.
        assertThrows(MalformedMessageException.class, () -> BafProtocol.parseStateReport(hex("1227221203")));
        assertThrows(MalformedMessageException.class, () -> BafProtocol.parseMessage(hex("08ff")));
    }

    @Test
    void writePropertyMatchesVendorEncoding() {
        // Fan speed 3: the same bytes the homebridge plugin sends (ONEBYTEHEADER + f0 02 03).
        assertEquals("120712051a03f00203", HEX.formatHex(BafProtocol.writeProperty(46, 3)));
        // Color temperature 2700 K needs a two-byte value, so the lengths grow.
        assertEquals("12081206" + "1a04b8048c15", HEX.formatHex(BafProtocol.writeProperty(71, 2700)));
    }

    @Test
    void frameStuffsDelimiterAndEscape() {
        assertEquals("c001dbdc02dbdd03c0", HEX.formatHex(BafProtocol.frame(hex("01c002db03"))));
        byte[] message = BafProtocol.writeProperty(46, 0xC0);
        List<byte[]> frames = decode(HEX.formatHex(BafProtocol.frame(message)));
        assertArrayEquals(message, frames.get(0));
    }
}

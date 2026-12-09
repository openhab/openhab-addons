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

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.HexFormat;
import java.util.Objects;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Tests the Java MQTT payload codecs and the Python fallback.
 *
 * @author Cody Cutrer - Initial contribution
 */
@NonNullByDefault
class HomeAssistantPayloadCodecTests {
    private final HomeAssistantPythonBridge python = Objects.requireNonNull(mock(HomeAssistantPythonBridge.class));

    @ParameterizedTest
    @CsvSource({ "UTF_8, €, e282ac", "US-ASCII, OK, 4f4b", "latin_1, é, e9", "iso-8859-1, ÿ, ff", "cp1252, €, 80",
            "windows-1252, €, 80", "utf-16-le, '\uFEFF€', fffeac20", "utf-16-be, '\uFEFF€', feff20ac" })
    void roundTripsWithoutPython(String encoding, String text, String hex) {
        var codec = new HomeAssistantPayloadCodec(python, encoding);
        byte[] bytes = HexFormat.of().parseHex(hex);

        assertEquals(text, codec.decode(bytes));
        assertArrayEquals(bytes, codec.encode(text));
        verifyNoInteractions(python);
    }

    @Test
    void rawDecodingPreservesBytesAndRawEncodingRejectsText() {
        var codec = new HomeAssistantPayloadCodec(python, "");

        assertEquals("ÿ", codec.decode(new byte[] { (byte) 0xff }));
        assertNull(codec.encode("ON"));
        verifyNoInteractions(python);
    }

    @Test
    void rejectsInvalidBytesAndUnmappableTextWithoutPython() {
        var codec = new HomeAssistantPayloadCodec(python, "cp1252");

        assertNull(codec.decode(new byte[] { (byte) 0x81 }));
        assertNull(codec.encode("あ"));
        verifyNoInteractions(python);
    }

    @Test
    void retainsPythonByteOrderHandlingForUtf16() {
        var codec = new HomeAssistantPayloadCodec(python, "utf-16");
        when(python.decodePayload("ÿþA\0", "utf-16")).thenReturn("A");
        when(python.encodePayload("A", "utf-16")).thenReturn("ÿþA\0");
        byte[] bytes = HexFormat.of().parseHex("fffe4100");

        assertEquals("A", codec.decode(bytes));
        assertArrayEquals(bytes, codec.encode("A"));
    }
}

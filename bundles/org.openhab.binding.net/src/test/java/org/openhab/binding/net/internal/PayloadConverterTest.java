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
package org.openhab.binding.net.internal;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.charset.StandardCharsets;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for {@link PayloadConverter}.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
class PayloadConverterTest {

    @Test
    void convertsRawBinaryBytesToUppercaseHex() {
        byte[] raw = new byte[] { 0x03, (byte) 0xFA, (byte) 0xFF };
        assertThat(new PayloadConverter("BINARY").convert(raw), is("03FAFF"));
        assertThat(new PayloadConverter("BIN").convert(raw), is("03FAFF"));

        ReceivedFrame frame = new PayloadConverter("BINARY").toFrame(raw, "127.0.0.1", null, "UDP");
        assertArrayEquals(raw, frame.rawBytes());
        assertThat(frame.payload(), is("03FAFF"));
    }

    @Test
    void decodesAsciiHexStringToBinaryBytesAndNormalizedHex() {
        byte[] wireAscii = "03 fa ff\r\n".getBytes(StandardCharsets.US_ASCII);
        ReceivedFrame frame = new PayloadConverter("HEX").toFrame(wireAscii, "127.0.0.1", null, "UDP");
        assertArrayEquals(new byte[] { 0x03, (byte) 0xFA, (byte) 0xFF }, frame.rawBytes());
        assertThat(frame.payload(), is("03FAFF"));

        assertThat(new PayloadConverter("HEXASTRING").convert("0a1b".getBytes(StandardCharsets.US_ASCII)), is("0A1B"));
    }

    @Test
    void rejectsInvalidHexPayloadInHexMode() {
        PayloadConverter hex = new PayloadConverter("HEX");
        assertThrows(IllegalArgumentException.class,
                () -> hex.toFrame("ZZZZ".getBytes(StandardCharsets.US_ASCII), null, null, "UDP"));
    }

    @Test
    void convertsBytesToUtf8AndAscii() {
        assertThat(new PayloadConverter("UTF-8").convert("t=21.5°C".getBytes(StandardCharsets.UTF_8)), is("t=21.5°C"));
        assertThat(new PayloadConverter("UTF8").convert("ok".getBytes(StandardCharsets.UTF_8)), is("ok"));
        assertThat(new PayloadConverter("ASCII").convert("ABC".getBytes(StandardCharsets.US_ASCII)), is("ABC"));
    }

    @Test
    void convertsBytesToBase64() {
        PayloadConverter converter = new PayloadConverter("BASE64");
        assertThat(converter.convert("hello".getBytes(StandardCharsets.US_ASCII)), is("aGVsbG8="));
    }

    @Test
    void rejectsBlankOrInvalidEncoding() {
        assertThrows(IllegalArgumentException.class, () -> new PayloadConverter("   "));
        assertThrows(IllegalArgumentException.class, () -> new PayloadConverter("NO-SUCH-CHARSET"));
    }
}

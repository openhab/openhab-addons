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
package org.openhab.binding.icloud.internal.auth.bridge;

import static org.junit.jupiter.api.Assertions.*;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;

/**
 * Tests {@link PushPayloadDecoder}.
 *
 * @author Simon Spielmann - Initial contribution
 */
@NonNullByDefault
@SuppressWarnings("null")
class PushPayloadDecoderTest {

    /** Builds a binary property list with one dictionary of strings and 8 byte integers. */
    private static byte[] bplist(Map<String, Object> dictionary) {
        List<byte[]> objects = new ArrayList<>();
        objects.add(new byte[0]); // the dictionary, filled below
        List<Integer> keyRefs = new ArrayList<>();
        List<Integer> valueRefs = new ArrayList<>();
        for (Map.Entry<String, Object> entry : dictionary.entrySet()) {
            keyRefs.add(objects.size());
            objects.add(string(entry.getKey()));
            valueRefs.add(objects.size());
            Object value = entry.getValue();
            objects.add(value instanceof String s ? string(s) : integer((Long) value));
        }
        ByteArrayOutputStream dict = new ByteArrayOutputStream();
        dict.write(0xD0 | dictionary.size());
        keyRefs.forEach(dict::write);
        valueRefs.forEach(dict::write);
        objects.set(0, dict.toByteArray());

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes("bplist00".getBytes(StandardCharsets.US_ASCII));
        List<Integer> offsets = new ArrayList<>();
        for (byte[] object : objects) {
            offsets.add(out.size());
            out.writeBytes(object);
        }
        int tableOffset = out.size();
        offsets.forEach(out::write);
        out.writeBytes(new byte[6]);
        out.write(1); // offset size
        out.write(1); // object ref size
        out.writeBytes(new byte[] { 0, 0, 0, 0, 0, 0, 0, (byte) objects.size() });
        out.writeBytes(new byte[8]); // top object 0
        out.writeBytes(new byte[] { 0, 0, 0, 0, 0, 0, 0, (byte) tableOffset });
        return out.toByteArray();
    }

    private static byte[] string(String value) {
        byte[] ascii = value.getBytes(StandardCharsets.US_ASCII);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(0x50 | ascii.length);
        out.writeBytes(ascii);
        return out.toByteArray();
    }

    private static byte[] integer(long value) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(0x13);
        for (int i = 7; i >= 0; i--) {
            out.write((int) (value >>> (8 * i)) & 0xFF);
        }
        return out.toByteArray();
    }

    @Test
    void whenJsonThenMapIsReturned() {
        Map<String, Object> map = PushPayloadDecoder
                .decode("{\"sessionUUID\":\"u\",\"ec\":-28800,\"nextStep\":2}".getBytes(StandardCharsets.UTF_8))
                .orElseThrow();

        assertEquals("u", map.get("sessionUUID"));
        assertEquals(-28800, ((Number) map.get("ec")).intValue());
    }

    @Test
    void whenBinaryPropertyListThenMapIsReturnedIncludingNegativeIntegers() {
        Map<String, Object> map = PushPayloadDecoder.decode(bplist(Map.of("sessionUUID", "abc", "ec", -28800L)))
                .orElseThrow();

        assertEquals("abc", map.get("sessionUUID"));
        assertEquals(-28800L, ((Number) map.get("ec")).longValue());
        assertEquals("bplist", PushPayloadDecoder.kind(bplist(Map.of("a", "b"))));
    }

    @Test
    void whenGarbageThenIgnored() {
        assertTrue(PushPayloadDecoder.decode(new byte[] { (byte) 0xFF, (byte) 0xFE, 1, 2 }).isEmpty());
        assertTrue(PushPayloadDecoder.decode("prefix {\"a\":1}".getBytes(StandardCharsets.UTF_8)).isEmpty(),
                "no balanced brace search");
        assertTrue(PushPayloadDecoder.decode("[1,2]".getBytes(StandardCharsets.UTF_8)).isEmpty());
        assertTrue(PushPayloadDecoder.decode("bplist00".getBytes(StandardCharsets.US_ASCII)).isEmpty());
        assertTrue(PushPayloadDecoder.decode(new byte[0]).isEmpty());
    }
}

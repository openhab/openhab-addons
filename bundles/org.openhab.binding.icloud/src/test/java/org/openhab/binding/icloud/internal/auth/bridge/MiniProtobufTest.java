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

import java.io.IOException;
import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;

/**
 * Tests {@link MiniProtobuf}.
 *
 * @author Simon Spielmann - Initial contribution
 */
@NonNullByDefault
@SuppressWarnings("null")
class MiniProtobufTest {

    @Test
    void whenWrittenThenReadBackIncludingNestedMessagesAndLargeVarints() throws IOException {
        byte[] message = new MiniProtobuf.Writer().varint(1, 300).varint(2, 4_000_000_000L).string(3, "höhe")
                .message(4, new MiniProtobuf.Writer().bytes(1, new byte[] { 1, 2, 3 })).toByteArray();

        List<MiniProtobuf.Field> fields = MiniProtobuf.read(message);

        assertEquals(4, fields.size());
        assertEquals(300, fields.get(0).varint());
        assertEquals(4_000_000_000L, fields.get(1).varint());
        assertEquals("höhe", fields.get(2).string());
        assertArrayEquals(new byte[] { 1, 2, 3 }, MiniProtobuf.read(fields.get(3).bytes()).get(0).bytes());
    }

    @Test
    void whenKnownEncodingThenBytesMatch() {
        // field 1 varint 150 is 08 96 01, the example of the protobuf documentation
        assertArrayEquals(new byte[] { 0x08, (byte) 0x96, 0x01 },
                new MiniProtobuf.Writer().varint(1, 150).toByteArray());
    }

    @Test
    void whenFixedWidthFieldsThenTheyAreSkipped() throws IOException {
        byte[] data = { 0x0D, 1, 2, 3, 4, // field 1, fixed32
                0x11, 1, 2, 3, 4, 5, 6, 7, 8, // field 2, fixed64
                0x18, 0x07 }; // field 3, varint 7

        List<MiniProtobuf.Field> fields = MiniProtobuf.read(data);

        assertEquals(1, fields.size());
        assertEquals(3, fields.get(0).number());
    }

    @Test
    void whenTruncatedThenIoException() {
        assertThrows(IOException.class, () -> MiniProtobuf.read(new byte[] { 0x0A, 0x05, 1, 2 }));
        assertThrows(IOException.class, () -> MiniProtobuf.read(new byte[] { 0x08, (byte) 0x80 }));
        assertThrows(IOException.class, () -> MiniProtobuf.read(new byte[] { 0x0D, 1 }));
    }

    @Test
    void whenUnsupportedWireTypeThenIoException() {
        assertThrows(IOException.class, () -> MiniProtobuf.read(new byte[] { 0x0B, 0 }));
    }
}

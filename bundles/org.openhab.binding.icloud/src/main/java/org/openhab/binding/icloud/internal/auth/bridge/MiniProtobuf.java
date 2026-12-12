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

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * Minimal protobuf reader and writer for the few messages of the push connection: varints and length-delimited
 * fields. Other wire types are skipped when reading.
 *
 * @author Simon Spielmann - Initial contribution
 */
@NonNullByDefault
public final class MiniProtobuf {

    private static final int WIRE_VARINT = 0;
    private static final int WIRE_FIXED64 = 1;
    private static final int WIRE_LENGTH_DELIMITED = 2;
    private static final int WIRE_FIXED32 = 5;

    private MiniProtobuf() {
    }

    /**
     * A field that was read.
     *
     * @param number field number
     * @param varint value of a varint field, {@code 0} for a length-delimited field
     * @param bytes value of a length-delimited field, empty for a varint field
     * @param delimited {@code true} for a length-delimited field
     */
    public record Field(int number, long varint, byte[] bytes, boolean delimited) {
        /** @return the bytes as UTF-8 string */
        public String string() {
            return new String(bytes, StandardCharsets.UTF_8);
        }
    }

    /**
     * Reads all varint and length-delimited fields of a message, other wire types are skipped.
     *
     * @param data the encoded message
     * @return the fields in order of appearance
     * @throws IOException if the message is truncated or malformed
     */
    public static List<Field> read(byte[] data) throws IOException {
        List<Field> fields = new ArrayList<>();
        int[] position = { 0 };
        while (position[0] < data.length) {
            long tag = readVarint(data, position);
            int number = (int) (tag >>> 3);
            int wireType = (int) (tag & 7);
            switch (wireType) {
                case WIRE_VARINT -> fields.add(new Field(number, readVarint(data, position), new byte[0], false));
                case WIRE_LENGTH_DELIMITED -> {
                    long length = readVarint(data, position);
                    if (length < 0 || length > data.length - position[0]) {
                        throw new IOException("Truncated protobuf field");
                    }
                    int start = position[0];
                    position[0] += (int) length;
                    fields.add(new Field(number, 0, Arrays.copyOfRange(data, start, position[0]), true));
                }
                case WIRE_FIXED64 -> skip(data, position, 8);
                case WIRE_FIXED32 -> skip(data, position, 4);
                default -> throw new IOException("Unsupported protobuf wire type " + wireType);
            }
        }
        return fields;
    }

    private static void skip(byte[] data, int[] position, int length) throws IOException {
        if (length > data.length - position[0]) {
            throw new IOException("Truncated protobuf field");
        }
        position[0] += length;
    }

    private static long readVarint(byte[] data, int[] position) throws IOException {
        long result = 0;
        for (int shift = 0; shift < 64; shift += 7) {
            if (position[0] >= data.length) {
                throw new IOException("Truncated protobuf varint");
            }
            byte b = data[position[0]++];
            result |= (long) (b & 0x7F) << shift;
            if ((b & 0x80) == 0) {
                return result;
            }
        }
        throw new IOException("Protobuf varint too long");
    }

    /**
     * Builds a message.
     */
    public static final class Writer {
        private final ByteArrayOutputStream out = new ByteArrayOutputStream();

        /**
         * @param field field number
         * @param value value of the varint field
         * @return this writer
         */
        public Writer varint(int field, long value) {
            writeVarint(((long) field << 3) | WIRE_VARINT);
            writeVarint(value);
            return this;
        }

        /**
         * @param field field number
         * @param value value of the length-delimited field
         * @return this writer
         */
        public Writer bytes(int field, byte[] value) {
            writeVarint(((long) field << 3) | WIRE_LENGTH_DELIMITED);
            writeVarint(value.length);
            out.writeBytes(value);
            return this;
        }

        /**
         * @param field field number
         * @param value string, written as UTF-8
         * @return this writer
         */
        public Writer string(int field, String value) {
            return bytes(field, value.getBytes(StandardCharsets.UTF_8));
        }

        /**
         * @param field field number
         * @param message nested message
         * @return this writer
         */
        public Writer message(int field, Writer message) {
            return bytes(field, message.toByteArray());
        }

        /** @return the encoded message */
        public byte[] toByteArray() {
            return out.toByteArray();
        }

        private void writeVarint(long value) {
            long remaining = value;
            while ((remaining & ~0x7FL) != 0) {
                out.write((int) ((remaining & 0x7F) | 0x80));
                remaining >>>= 7;
            }
            out.write((int) remaining);
        }
    }
}

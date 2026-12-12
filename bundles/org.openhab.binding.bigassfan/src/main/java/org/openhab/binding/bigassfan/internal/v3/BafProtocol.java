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

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * Codec for the protocol spoken by Big Ass Fans devices running firmware 3.x (Haiku, i6, es6) on TCP port 31415.
 * <p>
 * Messages are protocol buffers framed with SLIP-style delimiters (0xC0) and byte stuffing. No schema is published;
 * the field numbers used here follow the reverse-engineered descriptions in homebridge-bigassfans-2 and aiobafi6.
 * <p>
 * A state report has the shape {@code Root{2: Root2{4: QueryResult{2: Property{<field>: value}}*}}}; a write has
 * the shape {@code Root{2: Root2{2: Commit{3: Properties{<field>: value}}}}}.
 *
 * @author Uli Joergens - Initial contribution
 */
@NonNullByDefault
public final class BafProtocol {

    public static final int PORT = 31415;

    private static final int FRAME_DELIMITER = 0xC0;
    private static final int ESCAPE = 0xDB;
    private static final int ESCAPED_DELIMITER = 0xDC;
    private static final int ESCAPED_ESCAPE = 0xDD;

    private static final int WIRE_VARINT = 0;
    private static final int WIRE_I64 = 1;
    private static final int WIRE_LEN = 2;
    private static final int WIRE_I32 = 5;

    /** Upper bound for a buffered, still incomplete frame; real frames are a few hundred bytes. */
    private static final int MAX_FRAME_SIZE = 64 * 1024;

    /** Query for the capabilities message (property 17), sent once after connecting. */
    public static final byte[] QUERY_CAPABILITIES = { 0x12, 0x04, 0x1a, 0x02, 0x08, 0x06 };
    /** Query for all properties; the device answers with a full state snapshot. */
    public static final byte[] QUERY_ALL = { 0x12, 0x02, 0x1a, 0x00 };
    /** Keep-alive query the vendor app sends periodically. */
    public static final byte[] QUERY_PROBE = { 0x12, 0x04, 0x1a, 0x02, 0x08, 0x03 };

    private BafProtocol() {
    }

    /**
     * Thrown when a frame does not contain well-formed protocol buffer data.
     */
    public static class MalformedMessageException extends Exception {
        private static final long serialVersionUID = 1L;

        public MalformedMessageException(String message) {
            super(message);
        }
    }

    /**
     * One decoded property: either a numeric value or a length-delimited payload.
     *
     * @param field protocol buffer field number of the property
     * @param value numeric value for varint/fixed fields, payload length for length-delimited fields
     * @param bytes payload of a length-delimited field, empty for numeric fields
     */
    public record Property(int field, long value, byte[] bytes) {
        public boolean isNumeric() {
            return bytes.length == 0;
        }

        public String asString() {
            return new String(bytes, StandardCharsets.UTF_8).trim();
        }
    }

    /**
     * Splits a TCP byte stream into unstuffed frames. Not thread-safe; use one instance per connection.
     */
    public static final class FrameDecoder {
        private final ByteArrayOutputStream current = new ByteArrayOutputStream();
        private boolean inFrame;
        private boolean escaping;

        public List<byte[]> feed(byte[] data, int length) {
            List<byte[]> frames = new ArrayList<>();
            for (int i = 0; i < length; i++) {
                int b = data[i] & 0xFF;
                if (b == FRAME_DELIMITER) {
                    // A delimiter both ends the current frame and starts the next one.
                    if (inFrame && current.size() > 0) {
                        frames.add(current.toByteArray());
                    }
                    current.reset();
                    inFrame = true;
                    escaping = false;
                } else if (!inFrame) {
                    continue;
                } else if (escaping) {
                    escaping = false;
                    if (b == ESCAPED_DELIMITER) {
                        current.write(FRAME_DELIMITER);
                    } else if (b == ESCAPED_ESCAPE) {
                        current.write(ESCAPE);
                    } else {
                        current.write(ESCAPE);
                        current.write(b);
                    }
                } else if (b == ESCAPE) {
                    escaping = true;
                } else {
                    current.write(b);
                }
                if (current.size() > MAX_FRAME_SIZE) {
                    current.reset();
                    inFrame = false;
                    escaping = false;
                }
            }
            return frames;
        }
    }

    /**
     * Wraps a protocol buffer message in frame delimiters and applies byte stuffing.
     */
    public static byte[] frame(byte[] message) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(message.length + 8);
        out.write(FRAME_DELIMITER);
        for (byte value : message) {
            int b = value & 0xFF;
            if (b == FRAME_DELIMITER) {
                out.write(ESCAPE);
                out.write(ESCAPED_DELIMITER);
            } else if (b == ESCAPE) {
                out.write(ESCAPE);
                out.write(ESCAPED_ESCAPE);
            } else {
                out.write(b);
            }
        }
        out.write(FRAME_DELIMITER);
        return out.toByteArray();
    }

    /**
     * Builds an unframed write message setting a single numeric property.
     */
    public static byte[] writeProperty(int field, long value) {
        ByteArrayOutputStream property = new ByteArrayOutputStream();
        writeVarint(property, ((long) field << 3) | WIRE_VARINT);
        writeVarint(property, value);
        return wrapCommit(property.toByteArray());
    }

    /**
     * Builds an unframed write message setting a property that is itself a message.
     */
    public static byte[] writeMessageProperty(int field, byte[] message) {
        ByteArrayOutputStream property = new ByteArrayOutputStream();
        writeVarint(property, ((long) field << 3) | WIRE_LEN);
        writeVarint(property, message.length);
        property.writeBytes(message);
        return wrapCommit(property.toByteArray());
    }

    private static byte[] wrapCommit(byte[] property) {
        byte[] properties = lengthDelimited(3, property);
        byte[] commit = lengthDelimited(2, properties);
        return lengthDelimited(2, commit);
    }

    private static byte[] lengthDelimited(int field, byte[] body) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(body.length + 4);
        writeVarint(out, ((long) field << 3) | WIRE_LEN);
        writeVarint(out, body.length);
        out.writeBytes(body);
        return out.toByteArray();
    }

    static void writeVarint(ByteArrayOutputStream out, long value) {
        long v = value;
        while ((v & ~0x7FL) != 0) {
            out.write((int) ((v & 0x7F) | 0x80));
            v >>>= 7;
        }
        out.write((int) v);
    }

    /**
     * Extracts the properties of a state report frame. Frames of other shapes yield an empty list.
     */
    public static List<Property> parseStateReport(byte[] frame) throws MalformedMessageException {
        List<Property> result = new ArrayList<>();
        for (Property root2 : parseMessage(frame)) {
            if (root2.field() != 2 || root2.isNumeric()) {
                continue;
            }
            for (Property queryResult : parseMessage(root2.bytes())) {
                if (queryResult.field() != 4 || queryResult.isNumeric()) {
                    continue;
                }
                for (Property wrapper : parseMessage(queryResult.bytes())) {
                    if (wrapper.field() == 2 && !wrapper.isNumeric()) {
                        result.addAll(parseMessage(wrapper.bytes()));
                    }
                }
            }
        }
        return result;
    }

    /**
     * Decodes the top level fields of a protocol buffer message.
     */
    public static List<Property> parseMessage(byte[] message) throws MalformedMessageException {
        List<Property> result = new ArrayList<>();
        Reader reader = new Reader(message);
        while (reader.hasMore()) {
            long key = reader.readVarint();
            int field = (int) (key >>> 3);
            int wireType = (int) (key & 0x07);
            switch (wireType) {
                case WIRE_VARINT -> result.add(new Property(field, reader.readVarint(), new byte[0]));
                case WIRE_I64 -> result.add(new Property(field, reader.readFixed(8), new byte[0]));
                case WIRE_I32 -> result.add(new Property(field, reader.readFixed(4), new byte[0]));
                case WIRE_LEN -> {
                    byte[] bytes = reader.readBytes();
                    result.add(new Property(field, bytes.length, bytes));
                }
                default ->
                    throw new MalformedMessageException("Unsupported wire type " + wireType + " for field " + field);
            }
        }
        return result;
    }

    private static final class Reader {
        private final byte[] data;
        private int position;

        Reader(byte[] data) {
            this.data = data;
        }

        boolean hasMore() {
            return position < data.length;
        }

        long readVarint() throws MalformedMessageException {
            long result = 0;
            for (int shift = 0; shift < 64; shift += 7) {
                if (position >= data.length) {
                    throw new MalformedMessageException("Truncated varint");
                }
                int b = data[position++] & 0xFF;
                result |= (long) (b & 0x7F) << shift;
                if ((b & 0x80) == 0) {
                    return result;
                }
            }
            throw new MalformedMessageException("Varint too long");
        }

        long readFixed(int size) throws MalformedMessageException {
            if (data.length - position < size) {
                throw new MalformedMessageException("Truncated fixed-size field");
            }
            long result = 0;
            for (int i = 0; i < size; i++) {
                result |= (long) (data[position++] & 0xFF) << (8 * i);
            }
            return result;
        }

        byte[] readBytes() throws MalformedMessageException {
            long length = readVarint();
            if (length < 0 || length > data.length - position) {
                throw new MalformedMessageException(
                        "Declared length " + length + " exceeds remaining " + (data.length - position));
            }
            byte[] bytes = new byte[(int) length];
            System.arraycopy(data, position, bytes, 0, bytes.length);
            position += bytes.length;
            return bytes;
        }
    }
}

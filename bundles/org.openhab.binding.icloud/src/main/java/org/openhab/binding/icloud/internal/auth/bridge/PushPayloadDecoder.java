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

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.icloud.internal.utilities.JsonUtils;

import com.google.gson.JsonParseException;

/**
 * Decodes the payload of a push: strict JSON or a binary property list ({@code bplist00}). Everything else is
 * ignored.
 *
 * @author Simon Spielmann - Initial contribution
 */
@NonNullByDefault
public final class PushPayloadDecoder {

    private static final byte[] BPLIST_MAGIC = "bplist00".getBytes(StandardCharsets.US_ASCII);
    private static final int TRAILER_LENGTH = 32;
    private static final int MAX_DEPTH = 16;

    private PushPayloadDecoder() {
    }

    /**
     * @param payload payload bytes of a push
     * @return the top-level dictionary, empty if the payload is neither JSON nor a property list with a dictionary
     */
    public static Optional<Map<String, Object>> decode(byte[] payload) {
        try {
            if (startsWithMagic(payload)) {
                Object root = new Bplist(payload).readRoot();
                return root instanceof Map<?, ?> map ? Optional.of(toStringMap(map)) : Optional.empty();
            }
            String text = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(payload)).toString();
            return Optional.ofNullable(JsonUtils.toMap(text));
        } catch (JsonParseException | IOException | IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    /**
     * @param payload payload bytes of a push
     * @return {@code bplist} or {@code json}, for diagnostics
     */
    public static String kind(byte[] payload) {
        return startsWithMagic(payload) ? "bplist" : "json";
    }

    private static boolean startsWithMagic(byte[] payload) {
        if (payload.length < BPLIST_MAGIC.length) {
            return false;
        }
        for (int i = 0; i < BPLIST_MAGIC.length; i++) {
            if (payload[i] != BPLIST_MAGIC[i]) {
                return false;
            }
        }
        return true;
    }

    private static Map<String, Object> toStringMap(Map<?, ?> map) {
        Map<String, Object> result = new LinkedHashMap<>();
        map.forEach((k, v) -> result.put(String.valueOf(k), v));
        return result;
    }

    /** Reader for the binary property list format, limited to the types a push can carry. */
    private static final class Bplist {
        private final byte[] data;
        private final int offsetSize;
        private final int refSize;
        private final long objectCount;
        private final long topObject;
        private final long offsetTable;

        Bplist(byte[] data) throws IOException {
            this.data = data;
            if (data.length < BPLIST_MAGIC.length + TRAILER_LENGTH) {
                throw new IOException("Property list too short");
            }
            int trailer = data.length - TRAILER_LENGTH;
            offsetSize = data[trailer + 6] & 0xFF;
            refSize = data[trailer + 7] & 0xFF;
            objectCount = unsigned(trailer + 8, 8);
            topObject = unsigned(trailer + 16, 8);
            offsetTable = unsigned(trailer + 24, 8);
            if (offsetSize < 1 || offsetSize > 8 || refSize < 1 || refSize > 8 || topObject >= objectCount
                    || offsetTable + objectCount * offsetSize > trailer) {
                throw new IOException("Invalid property list trailer");
            }
        }

        Object readRoot() throws IOException {
            return readObject(topObject, 0);
        }

        private long unsigned(long position, int length) throws IOException {
            if (position < 0 || length < 0 || position + length > data.length) {
                throw new IOException("Property list offset out of range");
            }
            long value = 0;
            for (int i = 0; i < length; i++) {
                value = (value << 8) | (data[(int) position + i] & 0xFF);
            }
            return value;
        }

        private Object readObject(long index, int depth) throws IOException {
            if (depth > MAX_DEPTH || index < 0 || index >= objectCount) {
                throw new IOException("Invalid property list object");
            }
            long position = unsigned(offsetTable + index * offsetSize, offsetSize);
            int marker = (int) unsigned(position, 1);
            int type = marker >> 4;
            int info = marker & 0x0F;
            long start = position + 1;
            switch (type) {
                case 0x0:
                    return switch (info) {
                        case 0x08 -> Boolean.FALSE;
                        case 0x09 -> Boolean.TRUE;
                        default -> "";
                    };
                case 0x1:
                    return integer(start, 1 << info);
                case 0x2:
                    return info == 2 ? (Object) (double) Float.intBitsToFloat((int) unsigned(start, 4))
                            : (Object) Double.longBitsToDouble(unsigned(start, 8));
                case 0x4: {
                    long[] length = length(info, start);
                    return slice(length[1], length[0]);
                }
                case 0x5: {
                    long[] length = length(info, start);
                    return new String(slice(length[1], length[0]), StandardCharsets.US_ASCII);
                }
                case 0x6: {
                    long[] length = length(info, start);
                    return new String(slice(length[1], length[0] * 2), StandardCharsets.UTF_16BE);
                }
                case 0xA: {
                    long[] length = length(info, start);
                    List<Object> list = new ArrayList<>();
                    for (long i = 0; i < length[0]; i++) {
                        list.add(readObject(unsigned(length[1] + i * refSize, refSize), depth + 1));
                    }
                    return list;
                }
                case 0xD: {
                    long[] length = length(info, start);
                    Map<String, Object> map = new LinkedHashMap<>();
                    for (long i = 0; i < length[0]; i++) {
                        Object key = readObject(unsigned(length[1] + i * refSize, refSize), depth + 1);
                        Object value = readObject(unsigned(length[1] + (length[0] + i) * refSize, refSize), depth + 1);
                        map.put(String.valueOf(key), value);
                    }
                    return map;
                }
                default:
                    throw new IOException("Unsupported property list type " + type);
            }
        }

        private Object integer(long start, int bytes) throws IOException {
            if (bytes > 8) {
                throw new IOException("Integer too large");
            }
            return unsigned(start, bytes);
        }

        /** @return the element count and the position of the first element */
        private long[] length(int info, long start) throws IOException {
            if (info != 0x0F) {
                return new long[] { info, start };
            }
            int marker = (int) unsigned(start, 1);
            if ((marker >> 4) != 0x1) {
                throw new IOException("Invalid property list length");
            }
            int bytes = 1 << (marker & 0x0F);
            return new long[] { unsigned(start + 1, bytes), start + 1 + bytes };
        }

        private byte[] slice(long start, long length) throws IOException {
            if (length < 0 || start < 0 || start + length > data.length) {
                throw new IOException("Property list data out of range");
            }
            byte[] result = new byte[(int) length];
            System.arraycopy(data, (int) start, result, 0, result.length);
            return result;
        }
    }
}

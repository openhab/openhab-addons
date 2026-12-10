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
package org.openhab.io.openhabcloud.internal.socketio;

import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;

/**
 * A packet of the Socket.IO protocol revision 4, which is the one spoken by Socket.IO 2.x clients and accepted by
 * Socket.IO 3.x/4.x servers with {@code allowEIO3}.
 * <p>
 * The text encoding is {@code <type>[<attachments>-][<namespace>,][<id>][<JSON data>]}. Binary values are replaced
 * by placeholder objects in the JSON data and follow as separate binary attachments.
 *
 * @param type the packet type
 * @param attachments the number of binary attachments that follow the packet
 * @param id the acknowledgement id, or {@code null} if there is none
 * @param data the JSON payload, or {@code null} if there is none
 *
 * @author Holger Friedrich - Initial contribution
 */
@NonNullByDefault
public record SocketIoPacket(Type type, int attachments, @Nullable Integer id, @Nullable Object data) {

    /**
     * The packet types, in the order of their numeric protocol value.
     */
    public enum Type {
        CONNECT,
        DISCONNECT,
        EVENT,
        ACK,
        ERROR,
        BINARY_EVENT,
        BINARY_ACK;

        boolean isBinary() {
            return this == BINARY_EVENT || this == BINARY_ACK;
        }
    }

    private static final String PLACEHOLDER = "_placeholder";
    private static final String PLACEHOLDER_NUM = "num";

    /**
     * Creates an event packet from the event arguments. {@code byte[]} values, also nested in JSON objects or arrays,
     * are moved to the given attachment list.
     *
     * @param event the event name
     * @param args the event arguments
     * @param id the acknowledgement id, or {@code null} if no acknowledgement is requested
     * @param attachments receives the binary attachments in the order they have to be sent
     * @return the packet
     */
    public static SocketIoPacket event(String event, Object[] args, @Nullable Integer id, List<byte[]> attachments) {
        JSONArray data = new JSONArray().put(event);
        for (Object arg : args) {
            data.put(deconstruct(arg, attachments));
        }
        return new SocketIoPacket(attachments.isEmpty() ? Type.EVENT : Type.BINARY_EVENT, attachments.size(), id, data);
    }

    /**
     * Decodes the text representation of a packet.
     *
     * @param text the encoded packet
     * @return the packet
     * @throws IllegalArgumentException if the text is not a valid packet
     */
    public static SocketIoPacket decode(String text) {
        if (text.isEmpty()) {
            throw new IllegalArgumentException("Empty packet");
        }
        int typeValue = text.charAt(0) - '0';
        if (typeValue < 0 || typeValue >= Type.values().length) {
            throw new IllegalArgumentException("Unknown packet type '" + text.charAt(0) + "'");
        }
        Type type = Type.values()[typeValue];
        int pos = 1;

        int attachments = 0;
        if (type.isBinary()) {
            int dash = text.indexOf('-', pos);
            if (dash < 0) {
                throw new IllegalArgumentException("Binary packet without attachment count");
            }
            attachments = parseNumber(text, pos, dash);
            pos = dash + 1;
        }

        if (pos < text.length() && text.charAt(pos) == '/') {
            // only the default namespace is used, so the namespace is skipped
            int comma = text.indexOf(',', pos);
            pos = comma < 0 ? text.length() : comma + 1;
        }

        int idStart = pos;
        while (pos < text.length() && Character.isDigit(text.charAt(pos))) {
            pos++;
        }
        Integer id = pos > idStart ? parseNumber(text, idStart, pos) : null;

        Object data = null;
        if (pos < text.length()) {
            try {
                data = new JSONTokener(text.substring(pos)).nextValue();
            } catch (JSONException e) {
                throw new IllegalArgumentException("Invalid packet payload", e);
            }
        }
        return new SocketIoPacket(type, attachments, id, data);
    }

    /**
     * Encodes the packet for the default namespace.
     *
     * @return the text representation of the packet
     */
    public String encode() {
        StringBuilder text = new StringBuilder().append(type.ordinal());
        if (type.isBinary()) {
            text.append(attachments).append('-');
        }
        Integer id = this.id;
        if (id != null) {
            text.append(id);
        }
        Object data = this.data;
        if (data != null) {
            text.append(JSONObject.valueToString(data));
        }
        return text.toString();
    }

    /**
     * Returns the payload. In binary packets the placeholders are replaced by the given binary attachments. Other
     * packets cannot refer to attachments, so objects in them that look like placeholders are kept as they are.
     *
     * @param binaries the attachments received for this packet
     * @return the payload, or {@code null} if the packet has none
     * @throws IllegalArgumentException if a placeholder refers to a missing attachment
     */
    public @Nullable Object reconstruct(List<byte[]> binaries) {
        Object data = this.data;
        return data == null || !type.isBinary() ? data : reconstruct(data, binaries);
    }

    private static int parseNumber(String text, int start, int end) {
        try {
            return Integer.parseInt(text.substring(start, end));
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Invalid number in packet header", e);
        }
    }

    private static Object deconstruct(@Nullable Object value, List<byte[]> attachments) {
        if (value == null) {
            return JSONObject.NULL;
        } else if (value instanceof byte[] bytes) {
            attachments.add(bytes);
            return new JSONObject().put(PLACEHOLDER, true).put(PLACEHOLDER_NUM, attachments.size() - 1);
        } else if (value instanceof JSONArray array) {
            JSONArray copy = new JSONArray();
            for (int i = 0; i < array.length(); i++) {
                copy.put(deconstruct(array.opt(i), attachments));
            }
            return copy;
        } else if (value instanceof JSONObject object) {
            JSONObject copy = new JSONObject();
            for (String key : object.keySet()) {
                copy.put(key, deconstruct(object.opt(key), attachments));
            }
            return copy;
        }
        return value;
    }

    private static Object reconstruct(Object value, List<byte[]> binaries) {
        if (value instanceof JSONObject object) {
            if (Boolean.TRUE.equals(object.opt(PLACEHOLDER)) && object.opt(PLACEHOLDER_NUM) instanceof Integer num) {
                if (num < 0 || num >= binaries.size()) {
                    throw new IllegalArgumentException("Placeholder refers to missing attachment " + num);
                }
                return binaries.get(num);
            }
            for (String key : List.copyOf(object.keySet())) {
                object.put(key, reconstruct(object.get(key), binaries));
            }
        } else if (value instanceof JSONArray array) {
            for (int i = 0; i < array.length(); i++) {
                if (!array.isNull(i)) {
                    array.put(i, reconstruct(array.get(i), binaries));
                }
            }
        }
        return value;
    }
}

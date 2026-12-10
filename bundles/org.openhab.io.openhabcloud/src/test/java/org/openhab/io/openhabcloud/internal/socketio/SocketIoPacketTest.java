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

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.openhab.io.openhabcloud.internal.socketio.SocketIoPacket.Type;

/**
 * Tests the encoding of {@link SocketIoPacket}s against packets as they are found on the wire.
 *
 * @author Holger Friedrich - Initial contribution
 */
@NonNullByDefault
class SocketIoPacketTest {

    private static final byte[] BINARY = { 1, 2, 3 };
    private static final byte[] OTHER_BINARY = { 4, 5 };

    @Test
    void encodesEvent() {
        List<byte[]> attachments = new ArrayList<>();

        SocketIoPacket packet = SocketIoPacket.event("itemupdate",
                new Object[] { new JSONObject().put("itemName", "Lamp") }, null, attachments);

        assertEquals("2[\"itemupdate\",{\"itemName\":\"Lamp\"}]", packet.encode());
        assertEquals(List.of(), attachments);
    }

    @Test
    void encodesEventWithAcknowledgementId() {
        SocketIoPacket packet = SocketIoPacket.event("webhook:register", new Object[] { "/hook" }, 12,
                new ArrayList<>());

        assertEquals("212[\"webhook:register\",\"/hook\"]", packet.encode());
    }

    @Test
    void encodesBinaryArgumentsAsAttachments() {
        List<byte[]> attachments = new ArrayList<>();

        SocketIoPacket packet = SocketIoPacket.event("websocket", new Object[] { 7, BINARY }, null, attachments);

        String encoded = packet.encode();
        assertTrue(encoded.startsWith("51-["), encoded);
        assertTrue(new JSONArray("[\"websocket\",7,{\"_placeholder\":true,\"num\":0}]")
                .similar(new JSONArray(encoded.substring(3))), encoded);
        assertEquals(1, attachments.size());
        assertSame(BINARY, attachments.getFirst());
    }

    @Test
    void encodesNestedBinaryValuesAsAttachmentsWithoutChangingTheArguments() {
        List<byte[]> attachments = new ArrayList<>();
        JSONObject content = new JSONObject().put("id", 1).put("body", BINARY).put("parts",
                new JSONArray().put(OTHER_BINARY));

        SocketIoPacket packet = SocketIoPacket.event("responseContentBinary", new Object[] { content }, null,
                attachments);

        assertEquals(Type.BINARY_EVENT, packet.type());
        assertEquals(2, packet.attachments());
        assertEquals(2, attachments.size());
        JSONObject encoded = new JSONArray(packet.encode().substring("52-".length())).getJSONObject(1);
        assertEquals(1, encoded.getInt("id"));
        assertSame(BINARY, attachments.get(placeholderNum(encoded.getJSONObject("body"))));
        assertSame(OTHER_BINARY, attachments.get(placeholderNum(encoded.getJSONArray("parts").getJSONObject(0))));
        assertSame(BINARY, content.get("body"));
    }

    @Test
    void encodesNullArgument() {
        SocketIoPacket packet = SocketIoPacket.event("event", new Object[] { JSONObject.NULL }, null,
                new ArrayList<>());

        assertEquals("2[\"event\",null]", packet.encode());
    }

    @Test
    void decodesConnectAndDisconnect() {
        assertEquals(new SocketIoPacket(Type.CONNECT, 0, null, null), SocketIoPacket.decode("0"));
        assertEquals(new SocketIoPacket(Type.DISCONNECT, 0, null, null), SocketIoPacket.decode("1"));
    }

    @Test
    void decodesConnectError() {
        SocketIoPacket packet = SocketIoPacket.decode("4\"not authorized\"");

        assertEquals(Type.ERROR, packet.type());
        assertEquals("not authorized", packet.data());
    }

    @Test
    void decodesEvent() {
        SocketIoPacket packet = SocketIoPacket.decode("2[\"command\",{\"item\":\"Lamp\",\"command\":\"ON\"}]");

        assertEquals(Type.EVENT, packet.type());
        assertNull(packet.id());
        JSONArray data = assertInstanceOf(JSONArray.class, packet.reconstruct(List.of()));
        assertEquals("command", data.getString(0));
        assertEquals("ON", data.getJSONObject(1).getString("command"));
    }

    @Test
    void decodesAcknowledgement() {
        SocketIoPacket packet = SocketIoPacket.decode("312[{\"success\":true}]");

        assertEquals(Type.ACK, packet.type());
        assertEquals(12, packet.id());
        JSONArray data = assertInstanceOf(JSONArray.class, packet.data());
        assertTrue(data.getJSONObject(0).getBoolean("success"));
    }

    @Test
    void decodesBinaryEventAndReplacesPlaceholders() {
        SocketIoPacket packet = SocketIoPacket.decode(
                "52-[\"event\",7,{\"_placeholder\":true,\"num\":1},{\"body\":{\"_placeholder\":true,\"num\":0}},null]");

        assertEquals(Type.BINARY_EVENT, packet.type());
        assertEquals(2, packet.attachments());
        JSONArray data = assertInstanceOf(JSONArray.class, packet.reconstruct(List.of(BINARY, OTHER_BINARY)));
        assertEquals(7, data.getInt(1));
        assertSame(OTHER_BINARY, data.get(2));
        assertSame(BINARY, data.getJSONObject(3).get("body"));
        assertTrue(data.isNull(4));
    }

    @Test
    void keepsObjectsThatLookLikePlaceholdersInPacketsWithoutAttachments() {
        SocketIoPacket packet = SocketIoPacket
                .decode("2[\"request\",{\"query\":{\"a\":{\"_placeholder\":true,\"num\":0}}}]");

        JSONArray data = assertInstanceOf(JSONArray.class, packet.reconstruct(List.of()));
        JSONObject value = data.getJSONObject(1).getJSONObject("query").getJSONObject("a");
        assertEquals(0, placeholderNum(value));
    }

    @Test
    void replacesOnlyPlaceholdersOfTheExactForm() {
        SocketIoPacket packet = SocketIoPacket
                .decode("51-[\"event\",{\"_placeholder\":\"true\",\"num\":\"0\"},{\"_placeholder\":true,\"num\":0}]");

        JSONArray data = assertInstanceOf(JSONArray.class, packet.reconstruct(List.of(BINARY)));
        assertEquals("true", data.getJSONObject(1).getString("_placeholder"));
        assertSame(BINARY, data.get(2));
    }

    @Test
    void skipsNamespace() {
        SocketIoPacket packet = SocketIoPacket.decode("2/admin,3[\"event\"]");

        assertEquals(Type.EVENT, packet.type());
        assertEquals(3, packet.id());
        assertEquals("event", assertInstanceOf(JSONArray.class, packet.data()).getString(0));
    }

    @ParameterizedTest
    @ValueSource(strings = { "", "7", "x", "5[\"event\"]", "5x-[\"event\"]", "2[\"event\"", "299999999999[\"event\"]" })
    void rejectsInvalidPackets(String text) {
        assertThrows(IllegalArgumentException.class, () -> SocketIoPacket.decode(text));
    }

    @Test
    void rejectsPlaceholderWithoutAttachment() {
        SocketIoPacket packet = SocketIoPacket.decode("51-[\"event\",{\"_placeholder\":true,\"num\":1}]");

        assertThrows(IllegalArgumentException.class, () -> packet.reconstruct(List.of(BINARY)));
    }

    private static int placeholderNum(JSONObject placeholder) {
        assertTrue(placeholder.getBoolean("_placeholder"));
        return placeholder.getInt("num");
    }
}

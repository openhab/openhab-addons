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
package org.openhab.binding.threedprinter.internal.api;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.openhab.binding.threedprinter.internal.api.MoonrakerWebSocketClient.Event;
import org.openhab.binding.threedprinter.internal.api.MoonrakerWebSocketClient.Lifecycle;
import org.openhab.binding.threedprinter.internal.api.MoonrakerWebSocketClient.Status;

import com.google.gson.JsonObject;

/**
 * @author Martin Grześlowski - Initial contribution
 */
class MoonrakerWebSocketClientTest {
    @Test
    void sendsSubscriptionAndParsesSnapshotAndNotifications() {
        var objects = new JsonObject();
        objects.add("toolhead", com.google.gson.JsonNull.INSTANCE);
        var request = MoonrakerWebSocketClient.subscription(objects);
        assertEquals("printer.objects.subscribe", request.get("method").getAsString());
        assertEquals(objects, request.getAsJsonObject("params").getAsJsonObject("objects"));
        List<Event> events = new ArrayList<>();
        var client = new MoonrakerWebSocketClient(events::add);
        client.onWebSocketText("{\"jsonrpc\":\"2.0\",\"id\":88,\"result\":{}}");
        client.onWebSocketText("invalid JSON");
        client.onWebSocketText("""
                {"jsonrpc":"2.0","id":1,"result":{"eventtime":10,"status":{"toolhead":{"homed_axes":"xyz"}}}}
                """);
        client.onWebSocketText("""
                {"jsonrpc":"2.0","method":"notify_status_update","params":[{"extruder":{"temperature":203}},11]}
                """);
        client.onWebSocketText("""
                {"jsonrpc":"2.0","method":"notify_klippy_ready"}
                """);
        client.subscriptionResult().join();
        assertEquals(3, events.size());
        Status snapshot = assertInstanceOf(Status.class, events.get(0));
        assertEquals(10, snapshot.eventTime());
        assertTrue(snapshot.snapshot());
        var delta = assertInstanceOf(Status.class, events.get(1));
        assertEquals(11, delta.eventTime());
        assertFalse(delta.snapshot());
        assertEquals(203, delta.status().getAsJsonObject("extruder").get("temperature").getAsInt());
        assertEquals(Lifecycle.KLIPPY_READY, events.get(2));
        client.close();
        client.close();
        assertEquals(Lifecycle.SOCKET_CLOSED, events.get(3));
        assertEquals(4, events.size());
    }

    @Test
    void failsSubscriptionOnJsonRpcError() {
        try (var client = new MoonrakerWebSocketClient(event -> {
        })) {
            client.onWebSocketText("{\"jsonrpc\":\"2.0\",\"id\":1,\"error\":{\"code\":503}}");
            assertTrue(client.subscriptionResult().isCompletedExceptionally());
        }
    }
}

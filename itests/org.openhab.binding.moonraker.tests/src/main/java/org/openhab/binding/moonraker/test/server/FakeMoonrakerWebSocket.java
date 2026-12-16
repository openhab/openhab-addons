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
package org.openhab.binding.moonraker.test.server;

import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.websocket.api.Callback;
import org.eclipse.jetty.websocket.api.Session;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

/**
 * Test JSON-RPC endpoint serving snapshots and incremental status notifications over Jetty.
 *
 * @author Martin Grześlowski - Initial contribution
 */
@NonNullByDefault
public final class FakeMoonrakerWebSocket implements Session.Listener.AutoDemanding {
    private final FakeMoonrakerServer server;
    private volatile @Nullable Session session;
    private volatile JsonObject subscription = new JsonObject();

    FakeMoonrakerWebSocket(FakeMoonrakerServer server) {
        this.server = server;
    }

    @Override
    public void onWebSocketOpen(@NonNullByDefault({}) Session connection) {
        session = connection;
        server.opened(this);
    }

    @Override
    public void onWebSocketClose(int statusCode, @Nullable String reason) {
        server.closed(this);
    }

    @Override
    public void onWebSocketText(@NonNullByDefault({}) String text) {
        JsonObject rpc = FakePrinter.json(text);
        if (!"printer.objects.subscribe".equals(rpc.get("method").getAsString())) {
            return;
        }
        subscription = rpc.getAsJsonObject("params").getAsJsonObject("objects");
        JsonObject snapshot = server.printer().snapshot();
        snapshot.add("status", filter(snapshot.getAsJsonObject("status")));
        JsonObject reply = new JsonObject();
        reply.addProperty("jsonrpc", "2.0");
        reply.add("id", rpc.get("id"));
        reply.add("result", snapshot);
        send(reply);
        server.subscribed();
    }

    private JsonObject filter(JsonObject status) {
        JsonObject selected = new JsonObject();
        JsonObject subscribedObjects = subscription;
        status.entrySet().stream().filter(entry -> subscribedObjects.has(entry.getKey())).forEach(entry -> {
            var fields = subscribedObjects.get(entry.getKey());
            if (fields.isJsonArray()) {
                JsonObject values = new JsonObject();
                JsonObject supplied = entry.getValue().getAsJsonObject();
                for (var field : fields.getAsJsonArray()) {
                    String name = field.getAsString();
                    if (supplied.has(name)) {
                        values.add(name, supplied.get(name));
                    }
                }
                selected.add(entry.getKey(), values);
            } else {
                selected.add(entry.getKey(), entry.getValue());
            }
        });
        return selected;
    }

    void notification(String method, @Nullable JsonArray params) {
        JsonObject message = new JsonObject();
        message.addProperty("jsonrpc", "2.0");
        message.addProperty("method", method);
        if (params != null) {
            JsonArray selected = new JsonArray();
            selected.add(filter(params.get(0).getAsJsonObject()));
            selected.add(params.get(1));
            message.add("params", selected);
        }
        send(message);
    }

    private synchronized void send(JsonObject message) {
        Session connection = session;
        if (connection != null && connection.isOpen()) {
            Callback.Completable.with(callback -> connection.sendText(message.toString(), callback))
                    .orTimeout(5, TimeUnit.SECONDS).join();
        }
    }

    void disconnect() {
        Session connection = session;
        if (connection != null) {
            connection.close();
        }
    }
}

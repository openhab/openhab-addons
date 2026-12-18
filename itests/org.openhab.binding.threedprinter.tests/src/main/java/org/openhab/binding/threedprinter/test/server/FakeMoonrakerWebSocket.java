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
package org.openhab.binding.threedprinter.test.server;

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
    private final Object sendLock = new Object();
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
    public void onWebSocketClose(int statusCode, @Nullable String reason, @Nullable Callback callback) {
        try {
            server.closed(this);
        } finally {
            if (callback != null) {
                callback.succeed();
            }
        }
    }

    @Override
    public void onWebSocketText(@NonNullByDefault({}) String text) {
        JsonObject rpc = FakePrinter.json(text);
        String method = rpc.get("method").getAsString();
        JsonObject params = rpc.getAsJsonObject("params");
        JsonObject reply = new JsonObject();
        reply.addProperty("jsonrpc", "2.0");
        reply.add("id", rpc.get("id"));
        switch (method) {
            case "printer.objects.subscribe" -> {
                subscription = params.getAsJsonObject("objects");
                reply.add("result", server.printer().snapshot(subscription));
                send(reply);
                server.subscribed();
            }
            case "camera.start_monitor" -> {
                if ("lan".equals(params.get("domain").getAsString()) && params.get("interval").getAsInt() == 0) {
                    server.wakeCamera();
                    reply.add("result", new JsonObject());
                    send(reply);
                }
            }
        }
    }

    void notification(String method, @Nullable JsonArray params) {
        JsonObject message = new JsonObject();
        message.addProperty("jsonrpc", "2.0");
        message.addProperty("method", method);
        if (params != null) {
            JsonArray selected = new JsonArray();
            selected.add(FakePrinter.select(params.get(0).getAsJsonObject(), subscription));
            selected.add(params.get(1));
            message.add("params", selected);
        }
        send(message);
    }

    private void send(JsonObject message) {
        synchronized (sendLock) {
            Session connection = session;
            if (connection != null && connection.isOpen()) {
                Callback.Completable.with(callback -> connection.sendText(message.toString(), callback))
                        .orTimeout(5, TimeUnit.SECONDS).join();
            }
        }
    }

    void disconnect() {
        Session connection = session;
        if (connection != null) {
            connection.close();
        }
    }
}

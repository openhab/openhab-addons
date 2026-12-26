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

import static org.openhab.binding.threedprinter.internal.api.dto.MoonrakerJson.*;

import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.Request;
import org.eclipse.jetty.websocket.api.Callback;
import org.eclipse.jetty.websocket.api.Session;
import org.eclipse.jetty.websocket.client.ClientUpgradeRequest;
import org.eclipse.jetty.websocket.client.JettyUpgradeListener;
import org.eclipse.jetty.websocket.client.WebSocketClient;
import org.openhab.binding.threedprinter.internal.api.MoonrakerRestClient.Failure;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;

/**
 * Owns one Moonraker JSON-RPC connection and decodes subscription messages and notifications.
 *
 * @author Martin Grześlowski - Initial contribution
 */
@NonNullByDefault
public final class MoonrakerWebSocketClient implements Session.Listener.AutoDemanding, AutoCloseable {
    private static final int SUBSCRIPTION_ID = 1;
    private static final int SNAPMAKER_CAMERA_ID = 2;

    private final Logger logger = LoggerFactory.getLogger(MoonrakerWebSocketClient.class);

    private final Object communicationLock = new Object();
    private final Consumer<Event> listener;
    private final CompletableFuture<@Nullable Void> subscribed = new CompletableFuture<>();
    private volatile @Nullable Session session;
    private volatile @Nullable CompletableFuture<Session> upgrade;
    private volatile boolean closed;

    public sealed interface Event permits Status, Lifecycle {
    }

    public record Status(JsonObject status, double eventTime, boolean snapshot) implements Event {
    }

    public enum Lifecycle implements Event {
        KLIPPY_READY,
        KLIPPY_DISCONNECTED,
        KLIPPY_SHUTDOWN,
        SOCKET_CLOSED
    }

    public MoonrakerWebSocketClient(Consumer<Event> listener) {
        this.listener = listener;
    }

    public void connect(WebSocketClient client, URI uri, Map<String, String> headers, Duration timeout,
            JsonObject objects) {
        ClientUpgradeRequest request = new ClientUpgradeRequest(uri);
        headers.forEach(request::setHeader);
        try {
            CompletableFuture<Session> pending = client.connect(this, request, new JettyUpgradeListener() {
                @Override
                public void onHandshakeRequest(@NonNullByDefault({}) Request upgradeRequest) {
                    upgradeRequest.followRedirects(false);
                }
            });
            upgrade = pending;
            if (closed) {
                pending.cancel(true);
            }
            pending.thenAccept(connection -> {
                if (closed) {
                    connection.close();
                } else {
                    connection.sendText(subscription(objects).toString(), Callback.from(() -> {
                    }, subscribed::completeExceptionally));
                }
            }).exceptionally(error -> {
                subscribed.completeExceptionally(error);
                return null;
            });
            subscribed.orTimeout(timeout.toMillis(), TimeUnit.MILLISECONDS).whenComplete((result, error) -> {
                if (error != null) {
                    close();
                }
            });
        } catch (IOException e) {
            close();
            throw new Failure(0, "Moonraker WebSocket connection failed");
        }
    }

    static JsonObject subscription(JsonObject objects) {
        JsonObject params = new JsonObject();
        params.add("objects", objects);
        return request(SUBSCRIPTION_ID, "printer.objects.subscribe", params);
    }

    public boolean wakeSnapmakerCamera() {
        Session connection = session;
        if (closed || connection == null || !connection.isOpen()) {
            return false;
        }
        JsonObject params = new JsonObject();
        params.addProperty("domain", "lan");
        params.addProperty("interval", 0);
        connection.sendText(request(SNAPMAKER_CAMERA_ID, "camera.start_monitor", params).toString(),
                Callback.from(() -> {
                }, error -> logger.debug("Snapmaker camera wake request could not be sent", error)));
        return true;
    }

    private static JsonObject request(int id, String method, JsonObject params) {
        JsonObject message = new JsonObject();
        message.addProperty("jsonrpc", "2.0");
        message.addProperty("id", id);
        message.addProperty("method", method);
        message.add("params", params);
        return message;
    }

    public CompletableFuture<@Nullable Void> subscriptionResult() {
        return subscribed;
    }

    @Override
    public void onWebSocketOpen(@NonNullByDefault({}) Session connection) {
        session = connection;
        if (closed) {
            connection.close();
        }
    }

    @Override
    public void onWebSocketText(@NonNullByDefault({}) String message) {
        if (closed) {
            return;
        }
        try {
            JsonObject json = object(JsonParser.parseString(message));
            if (!"2.0".equals(string(json, "jsonrpc"))) {
                return;
            }
            Double id = number(json, "id");
            if (id != null && id == SUBSCRIPTION_ID) {
                JsonObject result = object(json.get("result"));
                var status = result.get("status");
                Double eventTime = number(result, "eventtime");
                if (status instanceof JsonObject snapshot && eventTime != null && eventTime >= 0) {
                    listener.accept(new Status(snapshot, eventTime, true));
                    subscribed.complete(null);
                } else {
                    subscribed.completeExceptionally(new Failure(0, "Moonraker subscription failed"));
                }
                return;
            }

            String method = string(json, "method");
            if (method == null) {
                return;
            }
            switch (method) {
                case "notify_status_update" -> {
                    JsonArray params = array(json.get("params"));
                    if (params.size() >= 2 && params.get(0) instanceof JsonObject partial) {
                        Double eventTime = number(params.get(1));
                        if (eventTime != null && eventTime >= 0) {
                            listener.accept(new Status(partial, eventTime, false));
                        }
                    }
                }
                case "notify_klippy_ready" -> listener.accept(Lifecycle.KLIPPY_READY);
                case "notify_klippy_disconnected" -> listener.accept(Lifecycle.KLIPPY_DISCONNECTED);
                case "notify_klippy_shutdown" -> listener.accept(Lifecycle.KLIPPY_SHUTDOWN);
                default -> {
                }
            }
        } catch (JsonParseException ignored) {
            // An unrecognized message cannot change the printer snapshot.
        }
    }

    @Override
    public void onWebSocketError(@NonNullByDefault({}) Throwable cause) {
        subscribed.completeExceptionally(new Failure(0, "Moonraker WebSocket failed"));
        close();
    }

    @Override
    public void onWebSocketClose(int statusCode, @Nullable String reason, @Nullable Callback callback) {
        try {
            close();
        } finally {
            if (callback != null) {
                callback.succeed();
            }
        }
    }

    @Override
    public void close() {
        synchronized (communicationLock) {
            if (closed) {
                return;
            }
            closed = true;
        }
        subscribed.completeExceptionally(new Failure(0, "Moonraker WebSocket closed"));
        var pending = upgrade;
        if (pending != null) {
            pending.cancel(true);
        }
        Session connection = session;
        if (connection != null && connection.isOpen()) {
            connection.close();
        }
        listener.accept(Lifecycle.SOCKET_CLOSED);
    }
}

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
package org.openhab.binding.emby.internal.protocol;

import static java.util.Objects.requireNonNull;

import java.net.URI;
import java.nio.channels.ClosedChannelException;
import java.util.List;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.websocket.api.Callback;
import org.eclipse.jetty.websocket.api.Session;
import org.eclipse.jetty.websocket.api.annotations.OnWebSocketClose;
import org.eclipse.jetty.websocket.api.annotations.OnWebSocketError;
import org.eclipse.jetty.websocket.api.annotations.OnWebSocketMessage;
import org.eclipse.jetty.websocket.api.annotations.OnWebSocketOpen;
import org.eclipse.jetty.websocket.api.annotations.WebSocket;
import org.eclipse.jetty.websocket.client.ClientUpgradeRequest;
import org.eclipse.jetty.websocket.client.WebSocketClient;
import org.openhab.binding.emby.internal.model.EmbyPlayStateModel;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.Gson;
import com.google.gson.JsonObject;

/**
 * EmbyClientSocket implements the low level communication to Emby through
 * websocket (typically port 8096).
 *
 * @author Zachary Christiansen - Initial contribution
 *
 */
@NonNullByDefault
public class EmbyClientSocket {

    private static final int REQUEST_TIMEOUT_MS = 10000;
    private final Logger logger = LoggerFactory.getLogger(EmbyClientSocket.class);
    private final ScheduledExecutorService scheduler;
    private final Gson mapper = new Gson();
    private final EmbyClientSocketEventListener eventHandler;
    private final WebSocketClient client;
    private final ClientUpgradeRequest request = new ClientUpgradeRequest();
    private final EmbyWebSocketListener socket = new EmbyWebSocketListener();

    private @Nullable URI uri;
    private @Nullable Session session;
    private @Nullable ScheduledFuture<?> reconnectJob;

    private volatile boolean shouldReconnect = true;
    private volatile boolean closing;
    private int reconnectAttempts = 0;

    public EmbyClientSocket(EmbyClientSocketEventListener handler, @Nullable URI setUri,
            ScheduledExecutorService setScheduler, WebSocketClient sharedWebSocketClient) {
        this.eventHandler = handler;
        this.uri = setUri;
        this.scheduler = setScheduler;
        this.client = sharedWebSocketClient;
    }

    public synchronized void open() throws Exception {
        if (isConnected()) {
            logger.debug("already open");
            return;
        }

        Future<Session> future = requireNonNull(client.connect(socket, uri, request),
                "WebSocketClient.connect returned null Future<Session>");
        Session wsSession = requireNonNull(future.get(REQUEST_TIMEOUT_MS, TimeUnit.MILLISECONDS),
                "Future<Session>.get returned null Session");
        this.session = wsSession;
        logger.debug("Connected to Emby");
        reconnectAttempts = 0;
        scheduler.submit(() -> eventHandler.onConnectionOpened());
    }

    public synchronized void close() {
        shouldReconnect = false;
        closing = true;
        cancelReconnect();
        reconnectAttempts = 0;
        Session s = session;
        if (s != null) {
            try {
                s.close();
            } catch (Exception e) {
                logger.debug("Exception during closing the websocket: {}", e.getMessage(), e);
            }
            session = null;
        }
    }

    public boolean isConnected() {
        Session s = session;
        return s != null && s.isOpen();
    }

    public synchronized void attemptReconnect() {
        if (!shouldReconnect || closing || isConnected()) {
            return;
        }
        ScheduledFuture<?> existing = reconnectJob;
        if (existing != null && !existing.isDone()) {
            logger.trace("Reconnect already scheduled, skipping");
            return;
        }
        reconnectAttempts++;
        long delay = reconnectAttempts <= 1 ? 0L : Math.min(60_000, (1L << Math.min(reconnectAttempts - 1, 6)) * 1000L);
        logger.debug("Scheduling reconnect #{} in {}ms", reconnectAttempts, delay);
        reconnectJob = scheduler.schedule(() -> {
            try {
                open();
            } catch (Exception e) {
                logger.debug("Reconnect attempt #{} failed: {}", reconnectAttempts, e.getMessage());
                attemptReconnect();
            }
        }, delay, TimeUnit.MILLISECONDS);
    }

    private synchronized void cancelReconnect() {
        ScheduledFuture<?> job = reconnectJob;
        if (job != null) {
            job.cancel(false);
            reconnectJob = null;
        }
    }

    public void sendCommand(String methodName, String dataParams) {
        JsonObject payload = new JsonObject();
        payload.addProperty("MessageType", methodName);
        payload.addProperty("Data", dataParams);
        scheduler.submit(() -> {
            try {
                Session s = this.session;
                if (s == null || !s.isOpen()) {
                    logger.debug("Cannot send {}, session not open", methodName);
                    return;
                }
                s.sendText(mapper.toJson(payload), Callback.from(() -> {
                }, e -> logger.debug("Failed sending {}: {}", methodName, e.getMessage())));
                logger.debug("Sent command: {}", payload);
            } catch (Exception e) {
                logger.debug("Failed sending {}: {}", methodName, e.getMessage());
            }
        });
    }

    @WebSocket
    public class EmbyWebSocketListener {
        @OnWebSocketOpen
        public void onConnect(Session wssession) {
        }

        @OnWebSocketMessage
        public void onMessage(String message) {
            logger.trace("Message received from server: {}", message);
            try {
                JsonObject json = EmbyWebSocketPayload.parseObject(message);
                String type = EmbyWebSocketPayload.messageType(json);
                List<EmbyPlayStateModel> states = EmbyWebSocketPayload.parseSessions(json, mapper);
                if (states != null) {
                    states.forEach(eventHandler::handleEvent);
                    return;
                }
                logger.debug("Ignoring Emby websocket message type {}", type.isEmpty() ? "(none)" : type);
            } catch (RuntimeException e) {
                logger.debug("Ignoring unparseable Emby websocket message: {}", e.getMessage());
            }
        }

        @OnWebSocketClose
        public void onClose(int statusCode, @Nullable String reason) {
            logger.debug("WebSocket closed ({}): {}", statusCode, reason);
            session = null;
            if (closing) {
                return;
            }
            eventHandler.onConnectionClosed();
            attemptReconnect();
        }

        @OnWebSocketError
        public void onError(@Nullable Throwable error) {
            if (closing || error instanceof ClosedChannelException) {
                logger.debug("WebSocket closed: {}", error != null ? error.toString() : "unknown");
                return;
            }
            logger.debug("WebSocket error", error);
            Session current = session;
            if (current != null) {
                try {
                    current.disconnect();
                } catch (Exception e) {
                    logger.debug("Failed to cleanly disconnect WebSocket session: {}", e.getMessage());
                }
            }
            // onClose performs reconnect; do not schedule a second timer here
        }
    }
}

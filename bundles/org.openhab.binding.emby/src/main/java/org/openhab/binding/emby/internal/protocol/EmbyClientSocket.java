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
import java.util.Objects;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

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
    private final ClientUpgradeRequest request = new ClientUpgradeRequest();

    private @Nullable URI uri;
    private volatile @Nullable Session session;
    private @Nullable ScheduledFuture<?> reconnectJob;
    private @Nullable Future<Session> connectFuture;
    private @Nullable EmbyWebSocketListener connectingEndpoint;
    private final long requestTimeoutMs;

    private volatile boolean shouldReconnect = true;
    private volatile boolean closing;
    private boolean reconnectNeeded;
    private int reconnectAttempts = 0;

    @FunctionalInterface
    interface SessionUpgrade {
        Future<Session> connect(Object websocket, URI uri, ClientUpgradeRequest request) throws Exception;
    }

    private final SessionUpgrade upgrade;

    public EmbyClientSocket(EmbyClientSocketEventListener handler, @Nullable URI setUri,
            ScheduledExecutorService setScheduler, WebSocketClient sharedWebSocketClient) {
        this(handler, setUri, setScheduler,
                (websocket, dest, req) -> requireNonNull(sharedWebSocketClient.connect(websocket, dest, req),
                        "WebSocketClient.connect returned null Future<Session>"));
    }

    EmbyClientSocket(EmbyClientSocketEventListener handler, @Nullable URI setUri, ScheduledExecutorService setScheduler,
            SessionUpgrade upgrade) {
        this(handler, setUri, setScheduler, upgrade, REQUEST_TIMEOUT_MS);
    }

    EmbyClientSocket(EmbyClientSocketEventListener handler, @Nullable URI setUri, ScheduledExecutorService setScheduler,
            SessionUpgrade upgrade, long requestTimeoutMs) {
        this.eventHandler = handler;
        this.uri = setUri;
        this.scheduler = setScheduler;
        this.upgrade = upgrade;
        this.requestTimeoutMs = requestTimeoutMs;
    }

    public void open() throws Exception {
        Future<Session> future;
        EmbyWebSocketListener endpoint = new EmbyWebSocketListener();
        synchronized (this) {
            if (closing || !shouldReconnect) {
                logger.debug("open() skipped, socket is closing");
                return;
            }
            if (isConnected()) {
                logger.debug("already open");
                return;
            }
            URI dest = requireNonNull(uri, "websocket URI");
            future = requireNonNull(upgrade.connect(endpoint, dest, request),
                    "WebSocketClient.connect returned null Future<Session>");
            connectFuture = future;
            connectingEndpoint = endpoint;
        }

        Session wsSession;
        try {
            wsSession = requireNonNull(future.get(requestTimeoutMs, TimeUnit.MILLISECONDS),
                    "Future<Session>.get returned null Session");
        } catch (CancellationException e) {
            logger.debug("WebSocket upgrade cancelled");
            endpoint.abandon();
            return;
        } catch (TimeoutException e) {
            logger.debug("WebSocket upgrade timed out after {}ms", requestTimeoutMs);
            abandonUpgrade(future, endpoint);
            throw e;
        } catch (InterruptedException e) {
            abandonUpgrade(future, endpoint);
            Thread.currentThread().interrupt();
            throw e;
        } finally {
            synchronized (this) {
                if (Objects.equals(connectFuture, future)) {
                    connectFuture = null;
                }
                if (Objects.equals(connectingEndpoint, endpoint)) {
                    connectingEndpoint = null;
                }
            }
        }

        synchronized (this) {
            if (closing || !shouldReconnect || !wsSession.isOpen()) {
                closeQuietly(wsSession);
                return;
            }
            this.session = wsSession;
            logger.debug("Connected to Emby");
            reconnectAttempts = 0;
        }
        final Session opened = wsSession;
        scheduler.submit(() -> {
            synchronized (this) {
                if (closing || !shouldReconnect || !Objects.equals(session, opened) || !opened.isOpen()) {
                    return;
                }
            }
            eventHandler.onConnectionOpened();
        });
    }

    public void close() {
        Future<Session> inFlight;
        EmbyWebSocketListener endpoint;
        Session s;
        synchronized (this) {
            shouldReconnect = false;
            closing = true;
            reconnectNeeded = false;
            cancelReconnect();
            reconnectAttempts = 0;
            inFlight = connectFuture;
            connectFuture = null;
            endpoint = connectingEndpoint;
            connectingEndpoint = null;
            s = session;
            session = null;
        }
        if (inFlight != null) {
            inFlight.cancel(true);
        }
        if (endpoint != null) {
            endpoint.abandon();
        }
        closeQuietly(s);
    }

    public boolean isConnected() {
        Session s = session;
        return s != null && s.isOpen();
    }

    boolean isCurrentSession(Session candidate) {
        return Objects.equals(session, candidate);
    }

    public synchronized void attemptReconnect() {
        if (!shouldReconnect || closing || isConnected()) {
            return;
        }
        ScheduledFuture<?> existing = reconnectJob;
        if (existing != null && !existing.isDone()) {
            reconnectNeeded = true;
            logger.trace("Reconnect already running, will retry if the session is not open");
            return;
        }
        reconnectNeeded = false;
        reconnectAttempts++;
        long delay = reconnectAttempts <= 1 ? 0L : Math.min(60_000, (1L << Math.min(reconnectAttempts - 1, 6)) * 1000L);
        logger.debug("Scheduling reconnect #{} in {}ms", reconnectAttempts, delay);
        reconnectJob = scheduler.schedule(this::runReconnect, delay, TimeUnit.MILLISECONDS);
    }

    private void runReconnect() {
        try {
            open();
        } catch (Exception e) {
            logger.debug("Reconnect attempt #{} failed: {}", reconnectAttempts, e.getMessage());
        }
        finishReconnectAttempt();
    }

    private synchronized void finishReconnectAttempt() {
        reconnectJob = null;
        if (!shouldReconnect || closing) {
            reconnectNeeded = false;
            return;
        }
        boolean retry = reconnectNeeded || !isConnected();
        reconnectNeeded = false;
        if (retry) {
            attemptReconnect();
        }
    }

    /**
     * Cancels a timed-out or interrupted upgrade and closes any session Jetty
     * already opened. {@code Future.get()} is not enough: Jetty can complete its
     * core upgrade before the public future, so cancel between those two points
     * throws {@link CancellationException} while the socket stays live. The
     * per-upgrade listener closes from {@code @OnWebSocketOpen} in that case.
     */
    private void abandonUpgrade(Future<Session> future, EmbyWebSocketListener endpoint) {
        endpoint.abandon();
        future.cancel(true);
        scheduler.execute(() -> {
            try {
                closeQuietly(future.get());
            } catch (CancellationException e) {
                logger.debug("Abandoned websocket upgrade cancelled");
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (ExecutionException e) {
                logger.debug("Abandoned websocket upgrade failed: {}", e.getMessage());
            }
            closeQuietly(endpoint.openedSession());
        });
    }

    private synchronized void cancelReconnect() {
        ScheduledFuture<?> job = reconnectJob;
        if (job != null) {
            job.cancel(true);
            reconnectJob = null;
        }
    }

    private void closeQuietly(@Nullable Session toClose) {
        if (toClose == null) {
            return;
        }
        try {
            toClose.close();
        } catch (Exception e) {
            logger.debug("Exception during closing the websocket: {}", e.getMessage(), e);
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
        private volatile boolean abandoned;
        private volatile @Nullable Session opened;

        void abandon() {
            synchronized (this) {
                abandoned = true;
                closeQuietly(opened);
            }
        }

        @Nullable
        Session openedSession() {
            return opened;
        }

        @OnWebSocketOpen
        public void onConnect(Session wssession) {
            synchronized (this) {
                opened = wssession;
                if (abandoned) {
                    logger.debug("Closing websocket session from an abandoned upgrade");
                    closeQuietly(wssession);
                }
            }
        }

        @OnWebSocketMessage
        public void onMessage(Session source, String message) {
            logger.trace("Message received from server: {}", message);
            try {
                JsonObject json = EmbyWebSocketPayload.parseObject(message);
                String type = EmbyWebSocketPayload.messageType(json);
                List<EmbyPlayStateModel> states = EmbyWebSocketPayload.parseSessions(json, mapper);
                if (states != null) {
                    for (EmbyPlayStateModel state : states) {
                        if (!isCurrentSession(source)) {
                            logger.debug("Ignoring playback event from superseded websocket session");
                            return;
                        }
                        eventHandler.handleEvent(state, source);
                    }
                    return;
                }
                logger.debug("Ignoring Emby websocket message type {}", type.isEmpty() ? "(none)" : type);
            } catch (RuntimeException e) {
                logger.debug("Ignoring unparseable Emby websocket message: {}", e.getMessage());
            }
        }

        @OnWebSocketClose
        public void onClose(Session closed, int statusCode, @Nullable String reason) {
            logger.debug("WebSocket closed ({}): {}", statusCode, reason);
            synchronized (EmbyClientSocket.this) {
                if (!Objects.equals(session, closed)) {
                    logger.debug("Ignoring close from superseded websocket session");
                    return;
                }
                session = null;
                if (closing) {
                    return;
                }
            }
            eventHandler.onConnectionClosed();
            attemptReconnect();
        }

        @OnWebSocketError
        public void onError(Session errored, @Nullable Throwable error) {
            if (closing || error instanceof ClosedChannelException) {
                logger.debug("WebSocket closed: {}", error != null ? error.toString() : "unknown");
                return;
            }
            logger.debug("WebSocket error", error);
            synchronized (EmbyClientSocket.this) {
                if (!Objects.equals(session, errored)) {
                    logger.debug("Ignoring error from superseded websocket session");
                    return;
                }
            }
            try {
                errored.disconnect();
            } catch (Exception e) {
                logger.debug("Failed to cleanly disconnect WebSocket session: {}", e.getMessage());
            }
            // onClose performs reconnect; do not schedule a second timer here
        }
    }
}

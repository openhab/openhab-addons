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
package org.openhab.binding.gardena.internal;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.Request;
import org.eclipse.jetty.client.Response;
import org.eclipse.jetty.websocket.api.Callback;
import org.eclipse.jetty.websocket.api.Session;
import org.eclipse.jetty.websocket.api.StatusCode;
import org.eclipse.jetty.websocket.api.annotations.OnWebSocketClose;
import org.eclipse.jetty.websocket.api.annotations.OnWebSocketError;
import org.eclipse.jetty.websocket.api.annotations.OnWebSocketMessage;
import org.eclipse.jetty.websocket.api.annotations.OnWebSocketOpen;
import org.eclipse.jetty.websocket.api.annotations.OnWebSocketPong;
import org.eclipse.jetty.websocket.api.annotations.WebSocket;
import org.eclipse.jetty.websocket.api.exceptions.UpgradeException;
import org.eclipse.jetty.websocket.client.JettyUpgradeListener;
import org.eclipse.jetty.websocket.client.WebSocketClient;
import org.openhab.binding.gardena.internal.exception.GardenaException;
import org.openhab.binding.gardena.internal.model.dto.api.PostOAuth2Response;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The {@link GardenaSmartWebSocket} implements the websocket for receiving constant updates from the Gardena smart
 * system.
 *
 * @author Gerhard Riegler - Initial contribution
 * @author Leo Siepel - WebSocket handshake diagnostics
 */
@NonNullByDefault
@WebSocket
public class GardenaSmartWebSocket {
    private final Logger logger = LoggerFactory.getLogger(GardenaSmartWebSocket.class);
    private final GardenaSmartWebSocketListener socketEventListener;
    private static final int MAX_UNANSWERED_PINGS = 5;

    private volatile @Nullable Session session;
    private final WebSocketClient webSocketClient;
    private boolean closing;
    private int unansweredPings = 0;
    private ScheduledExecutorService scheduler;
    private @Nullable ScheduledFuture<?> connectionTracker;
    private final ByteBuffer pingPayload = ByteBuffer.wrap("ping".getBytes(StandardCharsets.UTF_8));
    private @Nullable PostOAuth2Response token;
    private final String socketId;
    private final String locationID;

    /**
     * Starts the websocket session.
     */
    public GardenaSmartWebSocket(GardenaSmartWebSocketListener socketEventListener, WebSocketClient webSocketClient,
            ScheduledExecutorService scheduler, String url, @Nullable PostOAuth2Response token, String socketId,
            String locationID) throws Exception {
        this.socketEventListener = socketEventListener;
        this.webSocketClient = webSocketClient;
        this.scheduler = scheduler;
        this.token = token;
        this.socketId = socketId;
        this.locationID = locationID;

        logger.debug("Connecting to Gardena Webservice ({})", socketId);
        session = connect(url);
    }

    /**
     * Stops the websocket session.
     */
    public synchronized void stop() {
        closing = true;
        final ScheduledFuture<?> connectionTracker = this.connectionTracker;
        if (connectionTracker != null) {
            connectionTracker.cancel(true);
        }

        logger.debug("Closing Gardena Webservice ({})", socketId);
        if (session instanceof Session currentSession) {
            currentSession.close();
        }
    }

    public boolean isClosing() {
        return this.closing;
    }

    public String getSocketID() {
        return this.socketId;
    }

    public String getLocationID() {
        return this.locationID;
    }

    public synchronized void updateToken(@Nullable PostOAuth2Response token) {
        this.token = token;
    }

    public void restart(String newUrl) throws Exception {
        logger.debug("Reconnecting to Gardena Webservice ({})", socketId);
        session = connect(newUrl);
    }

    private Session connect(String url) throws GardenaException {
        try {
            URI uri = new URI(url);
            if (!logger.isTraceEnabled()) {
                return webSocketClient.connect(this, uri).get();
            }
            GardenaHttpTrace trace = new GardenaHttpTrace(url);
            return webSocketClient.connect(this, uri, new JettyUpgradeListener() {
                @Override
                public void onHandshakeRequest(@NonNullByDefault({}) Request request) {
                    logger.trace("Gardena WebSocket '{}', HTTP upgrade request headers: {}", socketId,
                            trace.headers(request.getHeaders()));
                }

                @Override
                public void onHandshakeResponse(@NonNullByDefault({}) Request request,
                        @NonNullByDefault({}) Response response) {
                    logger.trace("Gardena WebSocket '{}', HTTP upgrade response {} headers: {}", socketId,
                            response.getStatus(), trace.headers(response.getHeaders()));
                }
            }).get();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new GardenaException("Gardena WebSocket connection interrupted", ex);
        } catch (ExecutionException | IOException | URISyntaxException | IllegalArgumentException ex) {
            Throwable cause = ex.getCause();
            throw new GardenaException(
                    "Gardena WebSocket connection failed: " + describeFailure(cause == null ? ex : cause), ex);
        }
    }

    private static String describeFailure(Throwable cause) {
        // Jetty's exception message can contain the signed WebSocket URI.
        if (cause instanceof UpgradeException upgrade && upgrade.getResponseStatusCode() > 0) {
            return "HTTP " + upgrade.getResponseStatusCode();
        }
        return cause.getClass().getSimpleName();
    }

    @OnWebSocketOpen
    public synchronized void onConnect(Session session) {
        this.session = session;
        closing = false;
        unansweredPings = 0;
        logger.debug("Connected to Gardena Webservice ({})", socketId);

        ScheduledFuture<?> connectionTracker = this.connectionTracker;
        if (connectionTracker != null && !connectionTracker.isCancelled()) {
            connectionTracker.cancel(true);
        }

        // start sending PING every two minutes
        this.connectionTracker = scheduler.scheduleWithFixedDelay(this::sendKeepAlivePing, 1, 2, TimeUnit.MINUTES);
    }

    @OnWebSocketClose
    public void onClose(int statusCode, String reason) {
        session = null;
        logger.debug("Connection to Gardena Webservice was closed ({}): code: {}, reason: {}", socketId, statusCode,
                reason);

        if (!closing) {
            // let listener handle restart of socket
            socketEventListener.onWebSocketClose(locationID);
        }
    }

    @OnWebSocketError
    public void onError(Throwable cause) {
        logger.debug("Gardena Webservice error ({}): {}", socketId, describeFailure(cause));

        if (!closing) {
            // let listener handle restart of socket
            socketEventListener.onWebSocketError(locationID);
        }
    }

    @OnWebSocketPong
    public synchronized void onPong(ByteBuffer payload) {
        unansweredPings = 0;
        logger.trace("Pong received ({})", socketId);
    }

    @OnWebSocketMessage
    public void onMessage(String msg) {
        if (!closing) {
            unansweredPings = 0;
            logger.trace("<<< event ({}): {}", socketId, msg);
            socketEventListener.onWebSocketMessage(msg);
        }
    }

    /**
     * Sends a ping to tell the Gardena smart system that the client is alive.
     */
    private synchronized void sendKeepAlivePing() {
        final PostOAuth2Response accessToken = token;
        Session localSession = session;
        if (localSession == null) {
            return;
        }
        if (unansweredPings > MAX_UNANSWERED_PINGS || accessToken == null || accessToken.isAccessTokenExpired()) {
            localSession.close(StatusCode.NORMAL, "Timeout manually closing dead connection (" + socketId + ")",
                    Callback.NOOP);
        } else {
            if (localSession.isOpen()) {
                logger.trace("Sending ping ({})", socketId);
                localSession.sendPing(pingPayload.asReadOnlyBuffer(), Callback.NOOP);
                ++unansweredPings;
            }
        }
    }
}

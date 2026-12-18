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
package org.openhab.binding.homeconnectdirect.internal.service.websocket;

import static org.openhab.binding.homeconnectdirect.internal.HomeConnectDirectBindingConstants.*;

import java.net.URI;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.websocket.api.Callback;
import org.eclipse.jetty.websocket.api.Session;
import org.eclipse.jetty.websocket.api.annotations.OnWebSocketClose;
import org.eclipse.jetty.websocket.api.annotations.OnWebSocketError;
import org.eclipse.jetty.websocket.api.annotations.OnWebSocketOpen;
import org.eclipse.jetty.websocket.api.annotations.OnWebSocketPing;
import org.eclipse.jetty.websocket.api.annotations.OnWebSocketPong;
import org.eclipse.jetty.websocket.api.annotations.WebSocket;
import org.eclipse.jetty.websocket.client.WebSocketClient;
import org.openhab.binding.homeconnectdirect.internal.service.websocket.exception.WebSocketClientServiceException;
import org.openhab.core.io.net.http.WebSocketFactory;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Abstract base class for WebSocket client services.
 *
 * @author Jonas Brüstel - Initial contribution
 */
@WebSocket
@NonNullByDefault
public abstract class AbstractWebSocketClientService implements WebSocketClientService {

    private final Logger logger;
    private final WebSocketHandler webSocketHandler;
    private final ScheduledExecutorService scheduler;
    private final URI applianceUri;
    private final Thing thing;

    private @Nullable Instant lastMessageReceived;
    private @Nullable Session session;
    private @Nullable ScheduledFuture<?> pingFuture;
    private @Nullable ScheduledFuture<?> staleConnectionFuture;
    private @Nullable WebSocketClient webSocketClient;

    public AbstractWebSocketClientService(Thing thing, URI applianceUri, WebSocketHandler webSocketHandler,
            ScheduledExecutorService scheduler) {
        logger = LoggerFactory.getLogger(AbstractWebSocketClientService.class);
        this.webSocketHandler = webSocketHandler;
        this.scheduler = scheduler;
        this.applianceUri = applianceUri;
        this.thing = thing;
    }

    @Override
    public void connect() throws WebSocketClientServiceException {
        logger.debug("Connecting to {} ({}).", applianceUri, getThingUID());
        try {
            var webSocketClient = getWebSocketClient();
            if (webSocketClient != null) {
                webSocketClient.setIdleTimeout(WebSocketFactory.DEFAULT_IDLE_TIMEOUT);
                webSocketClient.start();
                webSocketClient.connect(this, applianceUri).get();
            }
        } catch (Exception e) {
            logger.debug("Could not connect to {} ({}). error={}", applianceUri, getThingUID(), e.getMessage());
            // the started client owns a thread pool, which would otherwise leak with every failed connection attempt
            stopWebSocketClient();
            throw new WebSocketClientServiceException("Could not connect to " + applianceUri, e);
        }
    }

    @Override
    public void dispose() {
        stopConnectionChecks();
        stopWebSocketClient();
    }

    private void stopWebSocketClient() {
        var webSocketClient = getWebSocketClient();
        if (webSocketClient != null) {
            try {
                logger.debug("Stop web socket client ({}).", applianceUri);
                webSocketClient.stop();
            } catch (Exception ignored) {
                // best-effort stop during cleanup
            }

            logger.debug("Destroy web socket client ({}).", applianceUri);
            webSocketClient.destroy();
        }
    }

    @OnWebSocketOpen
    public void onConnect(Session session) {
        setSession(session);
        getWebSocketHandler().onWebSocketConnect();
        updateLastMessageReceived();
        startConnectionChecks(session);
    }

    @OnWebSocketPing
    public void onPing(Session session, ByteBuffer payload) {
        logger.trace("<< PING ({})", thing.getUID());
        sendPong(session, payload);
        updateLastMessageReceived();
    }

    @OnWebSocketPong
    public void onPong(ByteBuffer payload) {
        logger.trace("<< PONG ({})", thing.getUID());
        updateLastMessageReceived();
    }

    @OnWebSocketClose
    public void onClose(Session session, int statusCode, String reason) {
        logger.debug("Closed websocket connection. status={}, reason={} thingUID={}", statusCode, reason,
                thing.getUID());
        stopConnectionChecks();
        getWebSocketHandler().onWebSocketClose();
    }

    @OnWebSocketError
    public void onError(@Nullable Session session, Throwable error) throws Exception {
        stopConnectionChecks();
        getWebSocketHandler().onWebSocketError(error);

        if (session == null || !session.isOpen()) {
            getWebSocketHandler().onWebSocketClose();
        }
    }

    protected WebSocketHandler getWebSocketHandler() {
        return webSocketHandler;
    }

    protected @Nullable Instant getLastMessageReceived() {
        return lastMessageReceived;
    }

    protected void updateLastMessageReceived() {
        lastMessageReceived = Instant.now();
    }

    protected @Nullable Session getSession() {
        return session;
    }

    protected void setSession(Session session) {
        this.session = session;
    }

    protected ThingUID getThingUID() {
        return thing.getUID();
    }

    protected @Nullable WebSocketClient getWebSocketClient() {
        return webSocketClient;
    }

    protected void setWebSocketClient(WebSocketClient webSocketClient) {
        this.webSocketClient = webSocketClient;
    }

    protected void sendPong(@Nullable Session session, ByteBuffer pingPayload) {
        if (session != null && session.isOpen()) {
            // RFC 6455 5.5.3: the PONG must echo the PING payload (Jetty already hands us a copy)
            session.sendPong(pingPayload,
                    Callback.from(() -> logger.trace(">> PONG ({})", thing.getUID()), failure -> logger
                            .warn("Could not send PONG! error={} thingUID={}", failure.getMessage(), thing.getUID())));
        }
    }

    protected void sendPing(@Nullable Session session) {
        if (session != null && session.isOpen()) {
            session.sendPing(ByteBuffer.allocate(0),
                    Callback.from(() -> logger.trace(">> PING ({})", thing.getUID()), failure -> logger
                            .warn("Could not send PING! error={} thingUID={}", failure.getMessage(), thing.getUID())));
        }
    }

    protected synchronized void startConnectionChecks(Session session) {
        pingFuture = scheduler.scheduleWithFixedDelay(() -> sendPing(session), WS_PING_INITIAL_DELAY.toSeconds(),
                WS_PING_INTERVAL.toSeconds(), TimeUnit.SECONDS);

        staleConnectionFuture = scheduler.scheduleWithFixedDelay(() -> {
            if (session.isOpen()) {
                var lastMessage = getLastMessageReceived();
                var now = Instant.now();
                if (lastMessage != null && now.isAfter(lastMessage.plus(WS_INACTIVITY_TIMEOUT))) {
                    logger.debug("Last message received {} seconds ago. -> reconnect. (thingUID={})",
                            Duration.between(lastMessage, now).toSeconds(), thing.getUID());
                    session.disconnect();
                }
            }
        }, WS_INACTIVITY_CHECK_INITIAL_DELAY.toSeconds(), WS_INACTIVITY_CHECK_INTERVAL.toSeconds(), TimeUnit.SECONDS);
    }

    protected synchronized void stopConnectionChecks() {
        ScheduledFuture<?> pingFuture = this.pingFuture;
        if (pingFuture != null) {
            pingFuture.cancel(true);
        }

        ScheduledFuture<?> staleConnectionFuture = this.staleConnectionFuture;
        if (staleConnectionFuture != null) {
            staleConnectionFuture.cancel(true);
        }
    }
}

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
package org.openhab.binding.tibber.internal.websocket;

import static org.openhab.binding.tibber.internal.TibberBindingConstants.*;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.ContentResponse;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.Request;
import org.eclipse.jetty.client.StringRequestContent;
import org.eclipse.jetty.http.HttpHeader;
import org.eclipse.jetty.http.HttpStatus;
import org.eclipse.jetty.websocket.api.Callback;
import org.eclipse.jetty.websocket.api.Session;
import org.eclipse.jetty.websocket.api.annotations.OnWebSocketClose;
import org.eclipse.jetty.websocket.api.annotations.OnWebSocketError;
import org.eclipse.jetty.websocket.api.annotations.OnWebSocketMessage;
import org.eclipse.jetty.websocket.api.annotations.OnWebSocketOpen;
import org.eclipse.jetty.websocket.api.annotations.OnWebSocketPong;
import org.eclipse.jetty.websocket.api.annotations.WebSocket;
import org.eclipse.jetty.websocket.client.ClientUpgradeRequest;
import org.eclipse.jetty.websocket.client.WebSocketClient;
import org.openhab.binding.tibber.internal.Utils;
import org.openhab.binding.tibber.internal.config.TibberConfiguration;
import org.openhab.binding.tibber.internal.handler.TibberHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;

/**
 * The {@link TibberWebsocket} connects to Tibber and retreives live data for Tibber Pulse.
 *
 * @author Bernd Weymann - Initial contribution
 */
@NonNullByDefault
@WebSocket
public class TibberWebsocket {
    private final Logger logger = LoggerFactory.getLogger(TibberWebsocket.class);
    private final Map<String, Instant> pingPongMap = new HashMap<>();
    private final TibberConfiguration config;
    private final HttpClient httpClient;
    private final TibberHandler handler;
    private final AtomicReference<@Nullable Session> session = new AtomicReference<>();
    private volatile @Nullable WebSocketClient wsClient;
    private volatile @Nullable CompletableFuture<Session> connectAttempt;
    private volatile boolean stopped;
    private volatile boolean connectionLost;
    private @Nullable URI wsUrl;

    public TibberWebsocket(TibberHandler handler, TibberConfiguration config, HttpClient httpClient) {
        this.handler = handler;
        this.config = config;
        this.httpClient = httpClient;
    }

    public void start() {
        CompletableFuture<Session> attempt = connectAttempt;
        if (isConnected() || (attempt != null && !attempt.isDone())) {
            logger.trace("Tibber Websocket already running");
            return;
        }
        stopped = false;
        pingPongMap.clear();
        ClientUpgradeRequest newRequest = new ClientUpgradeRequest();
        newRequest.setHeader(HttpHeader.USER_AGENT.asString(), Utils.getUserAgent(this));
        newRequest.setHeader(HttpHeader.AUTHORIZATION.asString(), "Bearer " + config.token);
        newRequest.setSubProtocols("graphql-transport-ws");

        logger.debug("Starting Websocket connection");
        try {
            URI subscriptionUrl = getSubscriptionUrl();
            if (subscriptionUrl == null || stopped) {
                return;
            }
            WebSocketClient client = wsClient;
            if (client == null) {
                client = new WebSocketClient(httpClient);
                client.setIdleTimeout(Duration.ofSeconds(30));
                client.start();
                wsClient = client;
            }
            connectAttempt = client.connect(this, subscriptionUrl, newRequest);
        } catch (Exception e) {
            logger.debug("Could not connect Tibber WebSocket ({})", e.getClass().getSimpleName());
        }
    }

    private @Nullable URI getSubscriptionUrl() throws IOException {
        if (wsUrl != null) {
            return wsUrl;
        } else {
            Request websocketUrlRequest = handler.getRequest();
            websocketUrlRequest.body(new StringRequestContent(WEBSOCKET_URL_QUERY));
            try {
                ContentResponse response = websocketUrlRequest.send();
                int responseStatus = response.getStatus();
                String jsonResponse = response.getContentAsString();
                logger.trace("Tibber WebSocket URL request returned HTTP {}", responseStatus);
                if (response.getStatus() == HttpStatus.OK_200) {
                    JsonObject wsobject = (JsonObject) JsonParser.parseString(jsonResponse);
                    JsonObject dataObject = wsobject.getAsJsonObject("data");
                    if (dataObject != null) {
                        JsonObject viewerObject = dataObject.getAsJsonObject("viewer");
                        if (viewerObject != null) {
                            JsonElement subscriptionElement = viewerObject.get("websocketSubscriptionUrl");
                            if (subscriptionElement != null) {
                                URI wsURI = new URI(subscriptionElement.toString().replaceAll("^\"|\"$", ""));
                                wsUrl = wsURI;
                                return wsURI;
                            }
                        }
                    }
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (TimeoutException | ExecutionException | URISyntaxException e) {
                logger.debug("Could not get Tibber WebSocket URL ({})", e.getClass().getSimpleName());
            }
        }
        return null;
    }

    public void stop() {
        stopped = true;
        CompletableFuture<Session> attempt = connectAttempt;
        connectAttempt = null;
        if (attempt != null && !attempt.isDone()) {
            attempt.cancel(true);
        }
        Session current = session.getAndSet(null);
        WebSocketClient client = wsClient;
        wsClient = null;
        setConnectionLost(false);
        if (client != null) {
            try {
                if (current != null) {
                    sendMessage(current, DISCONNECT_MESSAGE);
                    current.close();
                }
                client.stop();
                client.destroy();
            } catch (Exception e) {
                logger.debug("Could not stop Tibber WebSocket ({})", e.getClass().getSimpleName());
            }
        }
    }

    @OnWebSocketOpen
    public void onConnect(Session connected) {
        if (stopped || !session.compareAndSet(null, connected)) {
            connected.close();
            return;
        }
        if (stopped) {
            if (session.compareAndSet(connected, null)) {
                connected.close();
            }
            return;
        }
        sendMessage(connected, String.format(CONNECT_MESSAGE, config.token));
    }

    @OnWebSocketClose
    public void onClose(Session closed, int statusCode, String reason) {
        if (session.compareAndSet(closed, null)) {
            logger.info("Tibber live WebSocket closed unexpectedly (status {})", statusCode);
            setConnectionLost(true);
        }
    }

    @OnWebSocketError
    public void onWebSocketError(@Nullable Session failed, Throwable error) {
        if (failed != null && session.compareAndSet(failed, null)) {
            logger.info("Tibber live WebSocket failed ({})", error.getClass().getSimpleName());
            setConnectionLost(true);
            failed.close();
        }
    }

    @OnWebSocketMessage
    @SuppressWarnings("PMD.CompareObjectsWithEquals")
    public void onMessage(Session source, String message) {
        // Only the active session can change the connection status.
        if (session.get() != source) {
            return;
        }
        if (isConnectionAcknowledgement(message)) {
            logger.debug("WebSocket connected to server");
            sendMessage(source, String.format(SUBSCRIPTION_MESSAGE, config.homeid));
            setConnectionLost(false);
        } else {
            handler.newMessage(message);
        }
    }

    private static boolean isConnectionAcknowledgement(String message) {
        try {
            return JsonParser.parseString(message) instanceof JsonObject frame
                    && frame.get("type") instanceof JsonPrimitive type && "connection_ack".equals(type.getAsString());
        } catch (JsonParseException e) {
            return false;
        }
    }

    public boolean hasConnectionLoss() {
        return connectionLost;
    }

    private void setConnectionLost(boolean lost) {
        if (connectionLost != lost) {
            connectionLost = lost;
            handler.liveConnectionStatusChanged(this);
        }
    }

    @OnWebSocketPong
    public void onPong(ByteBuffer payload) {
        String payloadString = StandardCharsets.UTF_8.decode(payload).toString();
        Instant sent = pingPongMap.remove(payloadString);
        if (sent == null) {
            logger.debug("Websocket receiced pong without ping {}", payloadString);
        }
    }

    public boolean isConnected() {
        Session session = this.session.get();
        return session != null && session.isOpen();
    }

    public void ping() {
        Session session = this.session.get();
        if (session != null) {
            String pingId = UUID.randomUUID().toString();
            pingPongMap.put(pingId, Instant.now());
            session.sendPing(ByteBuffer.wrap(pingId.getBytes()), Callback.NOOP);
        }
    }

    private void sendMessage(Session target, String message) {
        target.sendText(message, Callback.from(() -> {
        }, e -> logger.debug("Could not send Tibber WebSocket message ({})", e.getClass().getSimpleName())));
    }
}

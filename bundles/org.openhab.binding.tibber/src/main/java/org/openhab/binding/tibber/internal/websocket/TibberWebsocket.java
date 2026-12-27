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
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;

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
import org.eclipse.jetty.websocket.client.ClientUpgradeRequest;
import org.eclipse.jetty.websocket.client.WebSocketClient;
import org.openhab.binding.tibber.internal.Utils;
import org.openhab.binding.tibber.internal.config.TibberConfiguration;
import org.openhab.binding.tibber.internal.handler.TibberHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;

/**
 * Connects to Tibber and receives live data for Tibber Pulse.
 *
 * @author Bernd Weymann - Initial contribution
 * @author Leo Siepel - Report live connection failures and recovery
 */
@NonNullByDefault
public class TibberWebsocket implements AutoCloseable {
    // The handler sends a ping every minute. Allow time for scheduling delays between pings.
    private static final Duration IDLE_TIMEOUT = Duration.ofMinutes(2);

    private final Logger logger = LoggerFactory.getLogger(TibberWebsocket.class);
    private final TibberConfiguration config;
    private final TibberHandler handler;
    private final Supplier<WebSocketClient> clientFactory;

    private @Nullable WebSocketClient wsClient;
    private @Nullable Attempt activeAttempt;
    private boolean closed;
    private volatile @Nullable URI wsUrl;
    private volatile boolean connectionLost;

    public TibberWebsocket(TibberHandler handler, TibberConfiguration config, HttpClient httpClient) {
        this(handler, config, () -> new WebSocketClient(httpClient));
    }

    TibberWebsocket(TibberHandler handler, TibberConfiguration config, Supplier<WebSocketClient> clientFactory) {
        this.handler = handler;
        this.config = config;
        this.clientFactory = clientFactory;
    }

    public void start() {
        Attempt attempt;
        synchronized (this) {
            if (closed || activeAttempt != null) {
                return;
            }
            attempt = new Attempt();
            activeAttempt = attempt;
        }

        try {
            URI subscriptionUrl = getSubscriptionUrl();
            WebSocketClient client = getClient(attempt);
            if (client == null) {
                return;
            }

            ClientUpgradeRequest request = new ClientUpgradeRequest(subscriptionUrl);
            request.setHeader(HttpHeader.USER_AGENT.asString(), Utils.getUserAgent(this));
            request.setHeader(HttpHeader.AUTHORIZATION.asString(), "Bearer " + config.token);
            request.setSubProtocols("graphql-transport-ws");
            CompletableFuture<Session> upgrade = client.connect(attempt, request);
            boolean accepted;
            synchronized (this) {
                accepted = isActive(attempt);
                if (accepted) {
                    attempt.upgrade = upgrade;
                }
            }
            if (!accepted) {
                upgrade.cancel(true);
            }
            upgrade.whenComplete((session, error) -> {
                if (error != null) {
                    attempt.fail(error);
                }
            });
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            attempt.fail(e);
        } catch (Exception e) {
            attempt.fail(e);
        }
    }

    private @Nullable WebSocketClient getClient(Attempt attempt) throws Exception {
        synchronized (this) {
            if (!isActive(attempt)) {
                return null;
            }
            WebSocketClient client = wsClient;
            if (client != null) {
                return client;
            }
        }

        WebSocketClient client = Objects.requireNonNull(clientFactory.get());
        client.setIdleTimeout(IDLE_TIMEOUT);
        try {
            client.start();
        } catch (Exception e) {
            stopClient(client);
            throw e;
        }

        synchronized (this) {
            if (isActive(attempt)) {
                wsClient = client;
                return client;
            }
        }
        stopClient(client);
        return null;
    }

    private URI getSubscriptionUrl() throws IOException, InterruptedException, ExecutionException, TimeoutException {
        URI cachedUrl = wsUrl;
        if (cachedUrl != null) {
            return cachedUrl;
        }

        Request request = handler.getRequest();
        request.body(new StringRequestContent(WEBSOCKET_URL_QUERY));
        ContentResponse response = request.send();
        logger.trace("Tibber WebSocket URL request returned HTTP {}", response.getStatus());
        if (response.getStatus() == HttpStatus.OK_200) {
            JsonObject root = JsonParser.parseString(response.getContentAsString()).getAsJsonObject();
            if (root.get("data") instanceof JsonObject data && data.get("viewer") instanceof JsonObject viewer
                    && viewer.get("websocketSubscriptionUrl") instanceof JsonPrimitive url && url.isString()) {
                URI subscriptionUrl = URI.create(url.getAsString());
                wsUrl = subscriptionUrl;
                return subscriptionUrl;
            }
        }
        throw new IOException("Missing Tibber WebSocket subscription URL");
    }

    public void stop() {
        stop(false);
    }

    @Override
    public void close() {
        stop(true);
    }

    private void stop(boolean terminal) {
        CompletableFuture<Session> upgrade;
        Session session;
        WebSocketClient client;
        boolean statusChanged;
        synchronized (this) {
            closed |= terminal;
            Attempt attempt = activeAttempt;
            activeAttempt = null;
            upgrade = attempt == null ? null : attempt.upgrade;
            session = attempt == null ? null : attempt.session;
            client = wsClient;
            wsClient = null;
            statusChanged = connectionLost;
            connectionLost = false;
        }
        if (statusChanged) {
            handler.liveConnectionStatusChanged(this);
        }
        if (upgrade != null) {
            upgrade.cancel(true);
        }
        try {
            if (session != null) {
                session.sendText(DISCONNECT_MESSAGE, Callback.NOOP);
                session.close();
            }
        } catch (RuntimeException e) {
            logger.debug("Could not close Tibber WebSocket session ({})", e.getClass().getSimpleName());
        } finally {
            if (client != null) {
                stopClient(client);
            }
        }
    }

    private void stopClient(WebSocketClient client) {
        try {
            client.stop();
        } catch (Exception e) {
            logger.debug("Could not stop Tibber WebSocket ({})", e.getClass().getSimpleName());
        } finally {
            client.destroy();
        }
    }

    public boolean hasConnectionLoss() {
        return connectionLost;
    }

    public synchronized boolean isConnected() {
        Attempt attempt = activeAttempt;
        Session session = attempt == null ? null : attempt.session;
        return session != null && session.isOpen();
    }

    public void ping() {
        Session session;
        String pingId = UUID.randomUUID().toString();
        synchronized (this) {
            Attempt attempt = activeAttempt;
            Session connected = attempt == null ? null : attempt.session;
            if (attempt == null || connected == null) {
                return;
            }
            session = connected;
            attempt.pendingPing = pingId;
        }
        session.sendPing(ByteBuffer.wrap(pingId.getBytes(StandardCharsets.UTF_8)), Callback.NOOP);
    }

    private synchronized boolean isActive(Attempt attempt) {
        return attempt.equals(activeAttempt);
    }

    private void connectionFailed(Attempt attempt, String detail, boolean closeSession) {
        boolean statusChanged;
        Session session;
        synchronized (this) {
            if (!isActive(attempt)) {
                return;
            }
            activeAttempt = null;
            statusChanged = !connectionLost;
            connectionLost = true;
            session = attempt.session;
        }
        logger.info("Tibber live WebSocket {}", detail);
        if (statusChanged) {
            handler.liveConnectionStatusChanged(this);
        }
        if (closeSession && session != null) {
            session.close();
        }
    }

    private void subscriptionSent(Attempt attempt) {
        synchronized (this) {
            if (!isActive(attempt) || !connectionLost) {
                return;
            }
            connectionLost = false;
        }
        handler.liveConnectionStatusChanged(this);
    }

    private static boolean isConnectionAcknowledgement(String message) {
        try {
            return JsonParser.parseString(message) instanceof JsonObject frame
                    && frame.get("type") instanceof JsonPrimitive type && "connection_ack".equals(type.getAsString());
        } catch (JsonParseException e) {
            return false;
        }
    }

    // Has to be public, Jetty looks up the listener methods with a public lookup
    public final class Attempt implements Session.Listener.AutoDemanding {
        private @Nullable CompletableFuture<Session> upgrade;
        private @Nullable Session session;
        private @Nullable String pendingPing;

        @Override
        public void onWebSocketOpen(@Nullable Session opened) {
            if (opened == null) {
                fail(null);
                return;
            }
            boolean accepted;
            synchronized (TibberWebsocket.this) {
                accepted = isActive(this);
                if (accepted) {
                    session = opened;
                }
            }
            if (accepted) {
                opened.sendText(String.format(CONNECT_MESSAGE, config.token), Callback.from(() -> {
                }, this::fail));
            } else {
                opened.close();
            }
        }

        @Override
        public void onWebSocketClose(int statusCode, @Nullable String reason, @Nullable Callback callback) {
            try {
                connectionFailed(this, "closed (status " + statusCode + ")", false);
            } finally {
                if (callback != null) {
                    callback.succeed();
                }
            }
        }

        @Override
        public void onWebSocketError(@Nullable Throwable error) {
            fail(error);
        }

        void fail(@Nullable Throwable error) {
            connectionFailed(this, error == null ? "failed" : "failed (" + error.getClass().getSimpleName() + ")",
                    true);
        }

        @Override
        public void onWebSocketText(@Nullable String message) {
            if (message == null) {
                return;
            }
            Session connected;
            synchronized (TibberWebsocket.this) {
                if (!isActive(this)) {
                    return;
                }
                connected = session;
            }
            if (isConnectionAcknowledgement(message)) {
                if (connected != null) {
                    connected.sendText(String.format(SUBSCRIPTION_MESSAGE, config.homeid),
                            Callback.from(() -> subscriptionSent(this), this::fail));
                }
            } else {
                handler.newMessage(message);
            }
        }

        @Override
        public void onWebSocketPong(@Nullable ByteBuffer payload) {
            if (payload == null) {
                return;
            }
            String id = StandardCharsets.UTF_8.decode(payload).toString();
            synchronized (TibberWebsocket.this) {
                if (!isActive(this)) {
                    return;
                }
                if (id.equals(pendingPing)) {
                    pendingPing = null;
                } else {
                    logger.debug("Received a Tibber WebSocket pong with no matching ping");
                }
            }
        }
    }
}

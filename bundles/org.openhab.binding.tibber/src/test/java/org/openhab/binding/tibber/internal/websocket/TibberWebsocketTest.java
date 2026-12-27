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

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.openhab.binding.tibber.internal.TibberBindingConstants.SUBSCRIPTION_MESSAGE;

import java.io.IOException;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.ContentResponse;
import org.eclipse.jetty.client.Request;
import org.eclipse.jetty.http.HttpStatus;
import org.eclipse.jetty.websocket.api.Callback;
import org.eclipse.jetty.websocket.api.Session;
import org.eclipse.jetty.websocket.api.Session.Listener;
import org.eclipse.jetty.websocket.client.ClientUpgradeRequest;
import org.eclipse.jetty.websocket.client.WebSocketClient;
import org.eclipse.jetty.websocket.common.JettyWebSocketFrameHandlerFactory;
import org.eclipse.jetty.websocket.core.WebSocketComponents;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openhab.binding.tibber.internal.config.TibberConfiguration;
import org.openhab.binding.tibber.internal.handler.TibberHandler;

/**
 * Tests the cloud WebSocket status notifications and message routing.
 *
 * @author Leo Siepel - Initial contribution
 */
@NonNullByDefault
class TibberWebsocketTest {
    private final TibberHandler handler = mock(TibberHandler.class);
    private final WebSocketClient client = mock(WebSocketClient.class);
    private final ContentResponse urlResponse = mock(ContentResponse.class);
    private final TibberConfiguration config = new TibberConfiguration();
    private final TibberWebsocket socket = new TibberWebsocket(handler, config, () -> client);
    private @Nullable Listener endpoint;
    private @Nullable CompletableFuture<Session> upgrade;

    @BeforeEach
    void configureConnection() throws Exception {
        Request request = mock(Request.class);
        when(handler.getRequest()).thenReturn(request);
        when(request.send()).thenReturn(urlResponse);
        when(urlResponse.getStatus()).thenReturn(HttpStatus.OK_200);
        when(urlResponse.getContentAsString()).thenReturn("""
                {"data":{"viewer":{"websocketSubscriptionUrl":"wss://example.test/tibber"}}}
                """);
        when(client.connect(any(), any(ClientUpgradeRequest.class))).thenAnswer(invocation -> {
            endpoint = invocation.getArgument(0);
            CompletableFuture<Session> attempt = new CompletableFuture<>();
            upgrade = attempt;
            return attempt;
        });
    }

    @Test
    void reportsUnexpectedCloseAndAuthenticatedReconnect() {
        socket.start();
        Listener original = openConnection();
        original.onWebSocketClose(1000, "Closed by server", Callback.NOOP);
        assertTrue(socket.hasConnectionLoss());

        socket.start();
        Listener replacement = openConnection();
        replacement.onWebSocketText("{\"type\":\"connection_ack\"}");
        original.onWebSocketClose(1011, "Late close", Callback.NOOP);

        assertFalse(socket.hasConnectionLoss());
        verify(handler, times(2)).liveConnectionStatusChanged(socket);
    }

    @Test
    void reportsFailedUpgradeBeforeSocketOpens() {
        socket.start();
        Objects.requireNonNull(upgrade).completeExceptionally(new IOException("Upgrade failed"));
        assertTrue(socket.hasConnectionLoss());
        verify(handler).liveConnectionStatusChanged(socket);
    }

    @Test
    void reportsUnavailableSubscriptionUrl() throws Exception {
        when(urlResponse.getStatus()).thenReturn(HttpStatus.INTERNAL_SERVER_ERROR_500);

        socket.start();

        assertTrue(socket.hasConnectionLoss());
        verify(handler).liveConnectionStatusChanged(socket);
        verify(client, never()).connect(any(), any(ClientUpgradeRequest.class));
    }

    @Test
    void ignoresCallbacksFromAttemptStoppedBeforeUpgrade() {
        socket.start();
        Listener retired = Objects.requireNonNull(endpoint);
        CompletableFuture<Session> cancelledUpgrade = Objects.requireNonNull(upgrade);

        socket.stop();
        assertTrue(cancelledUpgrade.isCancelled());

        socket.start();
        openConnection();
        Session lateSession = mock(Session.class);
        retired.onWebSocketOpen(lateSession);
        retired.onWebSocketError(new IOException("Late error"));
        retired.onWebSocketClose(1000, "Closed locally", Callback.NOOP);

        verify(lateSession).close();
        assertFalse(socket.hasConnectionLoss());
        verify(handler, never()).liveConnectionStatusChanged(socket);
    }

    @Test
    void forwardsOtherMessagesAndSubscribesOnTopLevelAcknowledgement() {
        socket.start();
        Listener connected = openConnection();
        Session session = Objects.requireNonNull(upgrade).join();
        String nonAcknowledgement = "{\"type\":\"next\",\"payload\":{\"type\":\"connection_ack\"}}";
        String malformed = "{";

        connected.onWebSocketText(nonAcknowledgement);
        connected.onWebSocketText(malformed);
        verify(handler).newMessage(nonAcknowledgement);
        verify(handler).newMessage(malformed);
        verify(session, times(1)).sendText(anyString(), any(Callback.class));

        connected.onWebSocketText("{\"type\":\"connection_ack\"}");
        verify(session).sendText(eq(String.format(SUBSCRIPTION_MESSAGE, config.homeid)), any(Callback.class));
        verify(handler, never()).newMessage("{\"type\":\"connection_ack\"}");
    }

    @Test
    void jettyCanAccessTheListenerMethods() {
        socket.start();
        Listener listener = Objects.requireNonNull(endpoint);
        JettyWebSocketFrameHandlerFactory factory = new JettyWebSocketFrameHandlerFactory(new WebSocketClient(),
                new WebSocketComponents());

        // The mocked client skips this step, which a real client runs on every connect
        assertDoesNotThrow(() -> factory.newJettyFrameHandler(listener));
    }

    private Listener openConnection() {
        Listener connected = Objects.requireNonNull(endpoint);
        Session session = mock(Session.class);
        doAnswer(invocation -> {
            invocation.<Callback> getArgument(1).succeed();
            return null;
        }).when(session).sendText(anyString(), any(Callback.class));
        connected.onWebSocketOpen(session);
        Objects.requireNonNull(upgrade).complete(session);
        return connected;
    }
}

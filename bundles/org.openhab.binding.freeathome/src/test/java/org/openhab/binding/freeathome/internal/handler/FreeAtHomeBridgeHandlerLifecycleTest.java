/*
 * Copyright (c) 2010-2027 Contributors to the openHAB project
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
package org.openhab.binding.freeathome.internal.handler;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.lang.annotation.Annotation;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jetty.client.AuthenticationStore;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.Request;
import org.eclipse.jetty.websocket.api.Session;
import org.eclipse.jetty.websocket.api.StatusCode;
import org.eclipse.jetty.websocket.api.annotations.OnWebSocketClose;
import org.eclipse.jetty.websocket.api.annotations.OnWebSocketError;
import org.eclipse.jetty.websocket.api.annotations.OnWebSocketMessage;
import org.eclipse.jetty.websocket.api.annotations.OnWebSocketOpen;
import org.eclipse.jetty.websocket.client.ClientUpgradeRequest;
import org.eclipse.jetty.websocket.client.WebSocketClient;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedConstruction;
import org.openhab.binding.freeathome.internal.handler.FreeAtHomeBridgeHandler.FreeAtHomeWebsocketMonitorThread;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.binding.ThingHandlerCallback;

/**
 * Tests the websocket lifecycle of the {@link FreeAtHomeBridgeHandler}.
 *
 * @author Abd Alrahman Qaroot - Initial contribution
 */
@NonNullByDefault
public class FreeAtHomeBridgeHandlerLifecycleTest {

    private final HttpClient httpClient = mock(HttpClient.class);
    private final Configuration configuration = new Configuration();
    private final FreeAtHomeBridgeHandler handler = createHandler();
    private final ThingHandlerCallback callback = mock(ThingHandlerCallback.class);

    private FreeAtHomeBridgeHandler createHandler() {
        Bridge bridge = mock(Bridge.class);
        when(bridge.getConfiguration()).thenReturn(configuration);

        return new FreeAtHomeBridgeHandler(bridge, httpClient);
    }

    @AfterEach
    public void tearDown() {
        assertTimeoutPreemptively(Duration.ofSeconds(10), handler::dispose);
    }

    @Test
    public void websocketConnectionOpensAgainAfterReinitialization() {
        handler.initialize();
        assertTrue(handler.openWebSocketConnection());

        handler.dispose();
        handler.initialize();

        assertTrue(handler.openWebSocketConnection());
    }

    @Test
    public void websocketConnectionStaysClosedAfterDispose() {
        handler.initialize();
        handler.dispose();

        assertFalse(handler.openWebSocketConnection());
    }

    @Test
    public void closingTheConnectionClosesTheSession() throws Exception {
        try (MockedConstruction<WebSocketClient> clients = mockConstruction(WebSocketClient.class)) {
            Session session = openSession();
            fire(connect(clients), OnWebSocketOpen.class, session);

            handler.dispose();

            verify(session).close(eq(StatusCode.NORMAL), any(), any());
        }
    }

    @Test
    public void sessionConnectingAfterDisposeIsClosed() throws Exception {
        try (MockedConstruction<WebSocketClient> clients = mockConstruction(WebSocketClient.class)) {
            Object endpoint = connect(clients);
            handler.dispose();
            handler.setCallback(callback);
            Session session = openSession();

            fire(endpoint, OnWebSocketOpen.class, session);

            verify(session).close(eq(StatusCode.NORMAL), any(), any());
            verifyNoInteractions(callback);
        }
    }

    @Test
    public void errorOfReplacedSessionLeavesCurrentSessionAndStatusAlone() throws Exception {
        try (MockedConstruction<WebSocketClient> clients = mockConstruction(WebSocketClient.class)) {
            Object replaced = connect(clients);
            fire(replaced, OnWebSocketOpen.class, openSession());
            Session current = reconnect(clients);

            fire(replaced, OnWebSocketError.class, new IllegalStateException("Connection Idle Timeout"));

            assertCurrentSessionUntouched(current);
        }
    }

    @Test
    public void closeOfReplacedSessionLeavesCurrentSessionAndStatusAlone() throws Exception {
        try (MockedConstruction<WebSocketClient> clients = mockConstruction(WebSocketClient.class)) {
            Object replaced = connect(clients);
            fire(replaced, OnWebSocketOpen.class, openSession());
            Session current = reconnect(clients);

            fire(replaced, OnWebSocketClose.class, StatusCode.SHUTDOWN, "Connection Idle Timeout");

            assertCurrentSessionUntouched(current);
        }
    }

    @Test
    public void messageOfReplacedSessionLeavesCurrentSessionAlone() throws Exception {
        try (MockedConstruction<WebSocketClient> clients = mockConstruction(WebSocketClient.class)) {
            Object replaced = connect(clients);
            fire(replaced, OnWebSocketOpen.class, openSession());
            Session current = reconnect(clients);

            fire(replaced, OnWebSocketMessage.class, "bye");

            assertCurrentSessionUntouched(current);
        }
    }

    @Test
    public void replacedMonitorDoesNotReplaceCurrentConnection() throws Exception {
        try (MockedConstruction<WebSocketClient> clients = mockConstruction(WebSocketClient.class)) {
            connect(clients);
            FreeAtHomeWebsocketMonitorThread replaced = currentMonitor();
            Session current = reconnect(clients);

            assertTrue(handler.connectWebsocketSession(replaced).isCompletedExceptionally());

            for (WebSocketClient client : clients.constructed()) {
                verify(client).connect(any(), any(ClientUpgradeRequest.class));
            }
            verify(clients.constructed().get(1), never()).stop();
            assertCurrentSessionUntouched(current);
        }
    }

    @Test
    public void connectionReplacedDuringMessageLeavesCurrentSessionAlone() throws Exception {
        try (MockedConstruction<WebSocketClient> clients = mockConstruction(WebSocketClient.class)) {
            Object replaced = connect(clients);
            fire(replaced, OnWebSocketOpen.class, openSession());

            Thread message = new Thread(
                    () -> assertDoesNotThrow(() -> fire(replaced, OnWebSocketMessage.class, "bye")));
            message.setDaemon(true);
            Session current;
            synchronized (handler) {
                message.start();
                assertTimeoutPreemptively(Duration.ofSeconds(10), () -> {
                    while (message.getState() != Thread.State.BLOCKED) {
                        Thread.onSpinWait();
                    }
                });
                current = reconnect(clients);
            }
            message.join(10_000);

            assertFalse(message.isAlive());
            assertCurrentSessionUntouched(current);
        }
    }

    @Test
    public void byeClosesTheSessionThatReceivedIt() throws Exception {
        try (MockedConstruction<WebSocketClient> clients = mockConstruction(WebSocketClient.class)) {
            Object endpoint = connect(clients);
            Session session = openSession();
            fire(endpoint, OnWebSocketOpen.class, session);

            fire(endpoint, OnWebSocketMessage.class, "bye");

            verify(session).close(eq(StatusCode.NORMAL), eq("Thanks"), any());
        }
    }

    @Test
    public void nameWithByeDoesNotCloseTheSession() throws Exception {
        try (MockedConstruction<WebSocketClient> clients = mockConstruction(WebSocketClient.class)) {
            Object endpoint = connect(clients);
            Session session = openSession();
            fire(endpoint, OnWebSocketOpen.class, session);

            fire(endpoint, OnWebSocketMessage.class, """
                    { "00000000-0000-0000-0000-000000000000": { "datapoints": {}, "devicesRemoved": [],
                        "devices": { "ABB700000001": { "displayName": "Goodbye lamp" } } } }
                    """);

            verify(session, never()).close(anyInt(), any(), any());
        }
    }

    @Test
    public void disposeDuringSessionErrorDoesNotDeadlock() throws Exception {
        try (MockedConstruction<WebSocketClient> clients = mockConstruction(WebSocketClient.class)) {
            Object endpoint = connect(clients);
            Session session = openSession();
            fire(endpoint, OnWebSocketOpen.class, session);
            handler.setCallback(callback);

            Thread disposer = new Thread(handler::dispose);
            disposer.setDaemon(true);
            doAnswer(invocation -> {
                disposer.start();
                while (disposer.getState() != Thread.State.BLOCKED) {
                    Thread.onSpinWait();
                }
                return null;
            }).when(session).close(eq(StatusCode.ABNORMAL), any(), any());

            assertTimeoutPreemptively(Duration.ofSeconds(10), () -> {
                fire(endpoint, OnWebSocketError.class, new IllegalStateException("Connection Idle Timeout"));
                disposer.join();
            });
        }
    }

    @Test
    public void pendingInitializationDoesNotChangeStatusAfterDispose() throws Exception {
        configuration.put("ipAddress", "192.0.2.1");
        configuration.put("username", "user");
        configuration.put("password", "secret");
        CountDownLatch requestSent = new CountDownLatch(1);
        CountDownLatch requestFails = new CountDownLatch(1);
        Request request = mock(Request.class);
        when(httpClient.getAuthenticationStore()).thenReturn(mock(AuthenticationStore.class));
        when(httpClient.newRequest(anyString())).thenReturn(request);
        when(request.timeout(anyLong(), any())).thenReturn(request);
        when(request.send()).thenAnswer(invocation -> {
            requestSent.countDown();
            requestFails.await();
            throw new TimeoutException();
        });
        handler.initialize();
        assertTrue(requestSent.await(10, TimeUnit.SECONDS));

        handler.dispose();
        handler.setCallback(callback);
        requestFails.countDown();

        verify(callback, after(500).never()).statusUpdated(any(), any());
    }

    @SuppressWarnings("null")
    private Object connect(MockedConstruction<WebSocketClient> clients) throws Exception {
        handler.initialize();
        assertTrue(handler.openWebSocketConnection());
        handler.connectWebsocketSession(currentMonitor());

        ArgumentCaptor<Object> endpoint = ArgumentCaptor.forClass(Object.class);
        verify(clients.constructed().get(clients.constructed().size() - 1)).connect(endpoint.capture(),
                any(ClientUpgradeRequest.class));
        return endpoint.getValue();
    }

    private FreeAtHomeWebsocketMonitorThread currentMonitor() {
        return Objects.requireNonNull(handler.socketMonitor);
    }

    private Session reconnect(MockedConstruction<WebSocketClient> clients) throws Exception {
        handler.dispose();
        Object endpoint = connect(clients);
        Session session = openSession();
        fire(endpoint, OnWebSocketOpen.class, session);
        handler.setCallback(callback);
        return session;
    }

    private void assertCurrentSessionUntouched(Session current) throws Exception {
        handler.sendWebsocketPing();

        verify(current).sendPing(any(ByteBuffer.class), any());
        verify(current, never()).close(anyInt(), any(), any());
        verifyNoInteractions(callback);
    }

    private static Session openSession() {
        Session session = mock(Session.class);
        when(session.isOpen()).thenReturn(true);
        return session;
    }

    private static void fire(Object endpoint, Class<? extends Annotation> event, Object... arguments) throws Exception {
        for (Method method : endpoint.getClass().getMethods()) {
            if (method.isAnnotationPresent(event) && method.getParameterCount() == arguments.length) {
                method.invoke(endpoint, arguments);
                return;
            }
        }
        fail("No handler for " + event.getSimpleName());
    }
}

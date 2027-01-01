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
package org.openhab.binding.hassbridge.internal.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.lang.reflect.Field;
import java.util.AbstractMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.eclipse.jetty.websocket.api.Callback;
import org.eclipse.jetty.websocket.api.Session;
import org.eclipse.jetty.websocket.api.StatusCode;
import org.eclipse.jetty.websocket.client.WebSocketClient;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.openhab.binding.hassbridge.internal.handler.HassBridgeBridgeHandler;
import org.openhab.binding.hassbridge.internal.handler.HassBridgeDeviceHandler;
import org.openhab.core.io.net.http.WebSocketFactory;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.binding.ThingHandlerCallback;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * Tests outgoing command sequencing for the Home Assistant WebSocket client.
 *
 * @author Jimmy Tanagra - Initial contribution
 */
class HomeAssistantWebSocketClientTest {

    private static final long TEST_TIMEOUT_SECONDS = 5;

    private record ClientFixture(HomeAssistantWebSocketClient client, HomeAssistantConnectionListener listener,
            ScheduledExecutorService scheduler, Session session, List<String> sentMessages) {
    }

    @Test
    void unsupportedEntitySubscriptionDoesNotFetchFullState() {
        ClientFixture fixture = createConnectedClient();
        fixture.client().onWebSocketText("""
                {"type":"auth_ok","ha_version":"2026.1"}
                """);

        assertFalse(hasCommand(fixture.sentMessages(), "get_states"));

        fixture.client().updateEntitySubscriptions(Set.of("sensor.test"), 1);
        int subscriptionId = findLastCommand(fixture.sentMessages(), "subscribe_entities").get("id").getAsInt();
        sendFailedResult(fixture.client(), subscriptionId, "unknown_command", "Unknown command");

        assertFalse(hasCommand(fixture.sentMessages(), "get_states"));
        assertFalse(hasEventSubscription(fixture.sentMessages(), "state_changed"));
        verify(fixture.listener()).onUnsupportedVersion(
                org.mockito.ArgumentMatchers.contains("Home Assistant 2022.4 or newer is required"));
        verify(fixture.session(), never()).close(anyInt(), anyString(), any());
        verify(fixture.scheduler(), never()).schedule(any(Runnable.class), anyLong(), eq(TimeUnit.SECONDS));
    }

    @Test
    void otherEntitySubscriptionFailuresReconnectWithBackoff() {
        ClientFixture fixture = createConnectedClient();
        fixture.client().onWebSocketText("""
                {"type":"auth_ok","ha_version":"2026.1"}
                """);

        fixture.client().updateEntitySubscriptions(Set.of("sensor.test"), 1);
        int subscriptionId = findLastCommand(fixture.sentMessages(), "subscribe_entities").get("id").getAsInt();
        sendFailedResult(fixture.client(), subscriptionId, "unknown_error", "Temporary server error");

        verify(fixture.listener(), never()).onUnsupportedVersion(anyString());
        assertEquals(1, countCommands(fixture.sentMessages(), "subscribe_entities"));
        verify(fixture.session()).close(eq(StatusCode.SERVER_ERROR), eq("Entity subscription failed"), any());
        fixture.client().onWebSocketClose(StatusCode.SERVER_ERROR, "Entity subscription failed");
        verify(fixture.listener()).onConnectionClosed("Entity subscription failed");
        verify(fixture.scheduler()).schedule(any(Runnable.class), eq(5L), eq(TimeUnit.SECONDS));
    }

    @Test
    void unsupportedEntitySubscriptionSetsBridgeOffline() {
        Bridge bridge = mock(Bridge.class);
        HassBridgeBridgeHandler handler = new HassBridgeBridgeHandler(bridge, mock(WebSocketFactory.class));
        ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        handler.setCallback(callback);
        String message = "Home Assistant 2022.4 or newer is required to use subscribe_entities";

        handler.onUnsupportedVersion(message);

        ArgumentCaptor<ThingStatusInfo> statusCaptor = ArgumentCaptor.forClass(ThingStatusInfo.class);
        verify(callback).statusUpdated(eq(bridge), statusCaptor.capture());
        ThingStatusInfo status = statusCaptor.getValue();
        assertEquals(ThingStatus.OFFLINE, status.getStatus());
        assertEquals(ThingStatusDetail.CONFIGURATION_ERROR, status.getStatusDetail());
        assertEquals(message, status.getDescription());
    }

    @Test
    void sendFailureRemovesPendingCommand() throws Exception {
        WebSocketClient wsClient = mock(WebSocketClient.class);
        HomeAssistantConnectionListener listener = mock(HomeAssistantConnectionListener.class);
        ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);
        HomeAssistantWebSocketClient client = new HomeAssistantWebSocketClient(wsClient, "token", listener, scheduler);
        Session session = mock(Session.class);
        when(session.isOpen()).thenReturn(true);
        client.onWebSocketOpen(session);

        AtomicReference<Callback> sendCallback = new AtomicReference<>();
        doAnswer(invocation -> {
            sendCallback.set(invocation.getArgument(1));
            return null;
        }).when(session).sendText(anyString(), any(Callback.class));

        client.callService("test", "turn_on", null, Map.of());
        Callback callback = sendCallback.get();
        assertNotNull(callback);
        callback.fail(new RuntimeException("send failed"));

        Field commandsByIdField = HomeAssistantWebSocketClient.class.getDeclaredField("commandsById");
        commandsByIdField.setAccessible(true);
        Map<?, ?> commandsById = (Map<?, ?>) commandsByIdField.get(client);
        assertTrue(commandsById.isEmpty());
    }

    @Test
    void concurrentCommandsAreSentInIncreasingIdOrder() throws Exception {
        // 1. SETUP: Mock WebSocket session and client
        WebSocketClient wsClient = mock(WebSocketClient.class);
        HomeAssistantConnectionListener listener = mock(HomeAssistantConnectionListener.class);
        ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);
        HomeAssistantWebSocketClient client = new HomeAssistantWebSocketClient(wsClient, "token", listener, scheduler);
        Session session = mock(Session.class);
        when(session.isOpen()).thenReturn(true);
        client.onWebSocketOpen(session);

        CountDownLatch firstSerializationStarted = new CountDownLatch(1);
        CountDownLatch releaseFirstSerialization = new CountDownLatch(1);
        CountDownLatch secondCallStarted = new CountDownLatch(1);
        List<String> sentMessages = new CopyOnWriteArrayList<>();
        AtomicReference<Thread> firstCallingThread = new AtomicReference<>();
        AtomicReference<Throwable> failure = new AtomicReference<>();

        // Create a custom map that acts as a synchronization trap.
        // When Gson serializes this map during the first command, it triggers entrySet(),
        // allowing us to freeze Thread 1 mid-execution to force an overlap with Thread 2.
        Map<String, Object> blockingData = new AbstractMap<>() {
            @Override
            public Set<Entry<String, Object>> entrySet() {
                if (Objects.equals(Thread.currentThread(), firstCallingThread.get())) {
                    firstSerializationStarted.countDown();
                    try {
                        if (!releaseFirstSerialization.await(TEST_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                            throw new AssertionError("Timed out waiting to release first command serialization");
                        }
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new AssertionError("Interrupted while waiting to release serialization", e);
                    }
                }
                return Map.<String, Object> of("value", 1).entrySet();
            }
        };
        doAnswer(invocation -> {
            sentMessages.add(invocation.getArgument(0));
            return null;
        }).when(session).sendText(anyString(), any());

        // 2. TRAP THREAD 1: Fire the first command which will freeze inside
        // Gson serialization due to our custom blockingData map.
        Thread first = new Thread(() -> {
            firstCallingThread.set(Thread.currentThread());
            try {
                client.callService("test", "first", null, blockingData).get(TEST_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            } catch (Throwable e) {
                failure.compareAndSet(null, e);
            }
        });
        Thread second = new Thread(() -> {
            secondCallStarted.countDown();
            try {
                client.callService("test", "second", null, Map.of()).get(TEST_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            } catch (Throwable e) {
                failure.compareAndSet(null, e);
            }
        });

        // 3. VERIFY THREAD 2 BLOCKS: Wait for Thread 1 to get stuck, start Thread 2,
        // and assert that Thread 2's state is genuinely BLOCKED by the client's lock.
        first.start();
        try {
            assertTrue(firstSerializationStarted.await(TEST_TIMEOUT_SECONDS, TimeUnit.SECONDS));
            second.start();
            assertTrue(secondCallStarted.await(TEST_TIMEOUT_SECONDS, TimeUnit.SECONDS));
            assertEquals(Thread.State.BLOCKED, awaitThreadState(second, Thread.State.BLOCKED, Thread.State.TERMINATED),
                    "The second command should wait while the first command is being serialized and sent");
        } finally {
            releaseFirstSerialization.countDown();
            first.join(TimeUnit.SECONDS.toMillis(TEST_TIMEOUT_SECONDS));
            if (second.getState() != Thread.State.NEW) {
                second.join(TimeUnit.SECONDS.toMillis(TEST_TIMEOUT_SECONDS));
            }
        }

        assertFalse(first.isAlive(), "First command thread did not finish");
        assertFalse(second.isAlive(), "Second command thread did not finish");
        assertNull(failure.get());
        assertEquals(List.of(1, 2), sentMessages.stream()
                .map(message -> JsonParser.parseString(message).getAsJsonObject().get("id").getAsInt()).toList());
    }

    @Test
    void compressedEventRemovesAttributeFromCacheUsingWireFrame() {
        HassBridgeBridgeHandler bridgeHandler = new HassBridgeBridgeHandler(mock(Bridge.class),
                mock(WebSocketFactory.class));
        HomeAssistantWebSocketClient client = new HomeAssistantWebSocketClient(mock(WebSocketClient.class), "token",
                bridgeHandler, mock(ScheduledExecutorService.class));
        HassBridgeDeviceHandler deviceHandler = mock(HassBridgeDeviceHandler.class);
        when(deviceHandler.getRequiredEntityIds()).thenReturn(Set.of("sensor.test"));
        bridgeHandler.registerDeviceHandler(deviceHandler, true);
        List<String> sentMessages = connect(client);
        client.updateEntitySubscriptions(Set.of("sensor.test"), 1);
        int subscriptionId = JsonParser.parseString(sentMessages.getLast()).getAsJsonObject().get("id").getAsInt();

        client.onWebSocketText(
                """
                        {"type":"event","id":%d,"event":{"a":{"sensor.test":{"s":"on","a":{"source":"mqtt","friendly_name":"Test"}}}}}
                        """
                        .formatted(subscriptionId));
        client.onWebSocketText("""
                {"type":"event","id":%d,"event":{"c":{"sensor.test":{"-":{"a":["source"]}}}}}
                """.formatted(subscriptionId));
        client.onWebSocketText("""
                {"type":"event","id":%d,"event":{"c":{"sensor.test":{"+":{"s":"off"}}}}}
                """.formatted(subscriptionId));

        var cachedState = bridgeHandler.getCachedEntityState("sensor.test");
        assertNotNull(cachedState);
        assertEquals("off", cachedState.state());
        assertEquals(Set.of("friendly_name"), cachedState.attributes().keySet());
    }

    @Test
    void subscribesToAndRoutesWeatherForecastEventsBySubscriptionId() throws Exception {
        WebSocketClient wsClient = mock(WebSocketClient.class);
        HomeAssistantConnectionListener listener = mock(HomeAssistantConnectionListener.class);
        HomeAssistantWebSocketClient client = new HomeAssistantWebSocketClient(wsClient, "token", listener,
                mock(ScheduledExecutorService.class));
        Session session = mock(Session.class);
        when(session.isOpen()).thenReturn(true);
        client.onWebSocketOpen(session);
        List<String> sentMessages = new CopyOnWriteArrayList<>();
        doAnswer(invocation -> {
            sentMessages.add(invocation.getArgument(0));
            return null;
        }).when(session).sendText(anyString(), any());

        client.updateWeatherForecastSubscriptions(Map.of("weather.demo", Set.of("daily")));

        var command = JsonParser.parseString(sentMessages.getFirst()).getAsJsonObject();
        int subscriptionId = command.get("id").getAsInt();
        assertEquals("weather/subscribe_forecast", command.get("type").getAsString());
        assertEquals("weather.demo", command.get("entity_id").getAsString());
        assertEquals("daily", command.get("forecast_type").getAsString());

        client.onWebSocketText("""
                {"type":"result","id":%d,"success":true,"result":null}
                """.formatted(subscriptionId));
        client.onWebSocketText(
                """
                        {"type":"event","id":%d,"event":{"type":"daily","forecast":[{"datetime":"2026-10-18T12:00:00+00:00","temperature":18.5}]}}
                        """
                        .formatted(subscriptionId));

        verify(listener).onWeatherForecast(eq("weather.demo"), eq("daily"), anyList());
    }

    private Thread.State awaitThreadState(Thread thread, Thread.State expected, Thread.State alternative) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(TEST_TIMEOUT_SECONDS);
        Thread.State state;
        do {
            state = thread.getState();
            if (state == expected || state == alternative) {
                return state;
            }
            Thread.yield();
        } while (System.nanoTime() < deadline);
        return state;
    }

    private boolean hasCommand(List<String> messages, String type) {
        return messages.stream().map(message -> JsonParser.parseString(message).getAsJsonObject())
                .anyMatch(command -> type.equals(command.get("type").getAsString()));
    }

    private boolean hasEventSubscription(List<String> messages, String eventType) {
        return messages.stream().map(message -> JsonParser.parseString(message).getAsJsonObject())
                .anyMatch(command -> "subscribe_events".equals(command.get("type").getAsString())
                        && eventType.equals(command.get("event_type").getAsString()));
    }

    private long countCommands(List<String> messages, String type) {
        return messages.stream().map(message -> JsonParser.parseString(message).getAsJsonObject())
                .filter(command -> type.equals(command.get("type").getAsString())).count();
    }

    private JsonObject findLastCommand(List<String> messages, String type) {
        return messages.stream().map(message -> JsonParser.parseString(message).getAsJsonObject())
                .filter(command -> type.equals(command.get("type").getAsString())).reduce((first, second) -> second)
                .orElseThrow();
    }

    private ClientFixture createConnectedClient() {
        WebSocketClient wsClient = mock(WebSocketClient.class);
        HomeAssistantConnectionListener listener = mock(HomeAssistantConnectionListener.class);
        ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);
        HomeAssistantWebSocketClient client = new HomeAssistantWebSocketClient(wsClient, "token", listener, scheduler);
        Session session = mock(Session.class);
        when(session.isOpen()).thenReturn(true);
        client.onWebSocketOpen(session);
        List<String> sentMessages = new CopyOnWriteArrayList<>();
        doAnswer(invocation -> {
            sentMessages.add(invocation.getArgument(0));
            return null;
        }).when(session).sendText(anyString(), any());
        return new ClientFixture(client, listener, scheduler, session, sentMessages);
    }

    private void sendFailedResult(HomeAssistantWebSocketClient client, int id, String errorCode, String message) {
        client.onWebSocketText("""
                {"type":"result","id":%d,"success":false,"error":{"code":"%s","message":"%s"}}
                """.formatted(id, errorCode, message));
    }

    @Test
    void routesOnlyEventsOfTheActiveEntitySubscription() {
        HomeAssistantConnectionListener listener = mock(HomeAssistantConnectionListener.class);
        HomeAssistantWebSocketClient client = new HomeAssistantWebSocketClient(mock(WebSocketClient.class), "token",
                listener, mock(ScheduledExecutorService.class));
        List<String> sentMessages = connect(client);
        client.updateEntitySubscriptions(Set.of("sensor.old"), 1);
        int oldId = JsonParser.parseString(sentMessages.getLast()).getAsJsonObject().get("id").getAsInt();
        client.updateEntitySubscriptions(Set.of("sensor.old", "sensor.new"), 2);
        int newId = JsonParser.parseString(sentMessages.getLast()).getAsJsonObject().get("id").getAsInt();

        // a snapshot of the replaced subscription that was already in flight
        client.onWebSocketText("""
                {"type":"event","id":%d,"event":{"a":{"sensor.old":{"s":"on"}}}}
                """.formatted(oldId));
        verify(listener, never()).onInitialEntityStates(anyLong(), any());
        verify(listener, never()).onCompressedEvent(any());

        client.onWebSocketText("""
                {"type":"event","id":%d,"event":{"a":{"sensor.old":{"s":"on"}}}}
                """.formatted(newId));
        client.onWebSocketText("""
                {"type":"event","id":%d,"event":{"a":{"sensor.new":{"s":"off"}}}}
                """.formatted(newId));
        verify(listener).onInitialEntityStates(eq(2L), any());
        verify(listener).onCompressedEvent(any());
    }

    @Test
    void appliesOnlyNewerEntitySubscriptionRequests() {
        HomeAssistantConnectionListener listener = mock(HomeAssistantConnectionListener.class);
        HomeAssistantWebSocketClient client = new HomeAssistantWebSocketClient(mock(WebSocketClient.class), "token",
                listener, mock(ScheduledExecutorService.class));
        List<String> sentMessages = connect(client);
        client.updateEntitySubscriptions(Set.of("sensor.first"), 3);
        int sentCount = sentMessages.size();

        // an older request arriving late, and a repeated one, change nothing
        client.updateEntitySubscriptions(Set.of("sensor.second"), 2);
        client.updateEntitySubscriptions(Set.of("sensor.first"), 3);
        assertEquals(sentCount, sentMessages.size());

        // a newer request for the same entities resubscribes, to get its own initial snapshot
        client.updateEntitySubscriptions(Set.of("sensor.first"), 4);
        int newId = JsonParser.parseString(sentMessages.getLast()).getAsJsonObject().get("id").getAsInt();
        assertEquals(sentCount + 2, sentMessages.size());
        client.onWebSocketText("""
                {"type":"event","id":%d,"event":{"a":{"sensor.first":{"s":"on"}}}}
                """.formatted(newId));
        verify(listener).onInitialEntityStates(eq(4L), any());
    }

    private static List<String> connect(HomeAssistantWebSocketClient client) {
        Session session = mock(Session.class);
        when(session.isOpen()).thenReturn(true);
        List<String> sentMessages = new CopyOnWriteArrayList<>();
        doAnswer(invocation -> {
            sentMessages.add(invocation.getArgument(0));
            return null;
        }).when(session).sendText(anyString(), any());
        client.onWebSocketOpen(session);
        return sentMessages;
    }
}

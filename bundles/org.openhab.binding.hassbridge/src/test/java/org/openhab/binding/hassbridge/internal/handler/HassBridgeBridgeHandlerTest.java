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
package org.openhab.binding.hassbridge.internal.handler;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.Test;
import org.openhab.binding.hassbridge.internal.api.dto.CompressedEntityState;
import org.openhab.binding.hassbridge.internal.api.dto.EntityState;
import org.openhab.binding.hassbridge.internal.api.dto.EntityStateCompressedEvent;
import org.openhab.core.io.net.http.WebSocketFactory;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.binding.ThingHandlerCallback;

/**
 * Tests for {@link HassBridgeBridgeHandler}.
 *
 * @author Jimmy Tanagra - Initial contribution
 */
class HassBridgeBridgeHandlerTest {

    @Test
    void authenticationClearsCachedEntityStates() {
        Bridge bridge = mock(Bridge.class);
        when(bridge.getProperties()).thenReturn(Map.of());
        HassBridgeBridgeHandler handler = new HassBridgeBridgeHandler(bridge, mock(WebSocketFactory.class));
        handler.setCallback(mock(ThingHandlerCallback.class));

        CompressedEntityState entityState = new CompressedEntityState();
        entityState.state = "on";
        EntityStateCompressedEvent event = new EntityStateCompressedEvent();
        event.a = Map.of("switch.test", entityState);
        handler.onCompressedEvent(event);

        assertNotNull(handler.getCachedEntityState("switch.test"));

        handler.onAuthenticated("2026.1");

        assertNull(handler.getCachedEntityState("switch.test"));
    }

    @Test
    void reconcilesOnlyForNewHandlersOrChangedEntities() {
        Bridge bridge = mock(Bridge.class);
        HassBridgeBridgeHandler handler = spy(new HassBridgeBridgeHandler(bridge, mock(WebSocketFactory.class)));
        HassBridgeDeviceHandler deviceHandler = mock(HassBridgeDeviceHandler.class);

        handler.registerDeviceHandler(deviceHandler, false);
        handler.registerDeviceHandler(deviceHandler, false);
        handler.registerDeviceHandler(deviceHandler, true);

        verify(handler, times(2)).notifyEntityMappingsChanged();

        handler.dispose();
        handler.registerDeviceHandler(deviceHandler, true);

        verify(handler, times(2)).notifyEntityMappingsChanged();
    }

    @Test
    void cachesWholeSnapshotBeforeDispatchingIt() {
        Bridge bridge = mock(Bridge.class);
        when(bridge.getProperties()).thenReturn(Map.of());
        HassBridgeBridgeHandler handler = new HassBridgeBridgeHandler(bridge, mock(WebSocketFactory.class));
        handler.setCallback(mock(ThingHandlerCallback.class));

        HassBridgeDeviceHandler deviceHandler = mock(HassBridgeDeviceHandler.class);
        when(deviceHandler.getRequiredEntityIds()).thenReturn(Set.of("sensor.first", "sensor.second"));
        List<Boolean> allCachedAtDispatch = new ArrayList<>();
        doAnswer(invocation -> {
            allCachedAtDispatch.add(handler.getCachedEntityState("sensor.first") != null
                    && handler.getCachedEntityState("sensor.second") != null);
            return null;
        }).when(deviceHandler).onEntityStateSnapshot(any());
        handler.registerDeviceHandler(deviceHandler, true);

        Map<String, CompressedEntityState> snapshot = new LinkedHashMap<>();
        snapshot.put("sensor.first", unavailable());
        snapshot.put("sensor.second", unavailable());
        EntityStateCompressedEvent event = new EntityStateCompressedEvent();
        event.a = snapshot;
        handler.onCompressedEvent(event);

        assertEquals(List.of(true, true), allCachedAtDispatch);
    }

    @Test
    void replayDoesNotOverwriteNewerState() throws ReflectiveOperationException {
        HassBridgeBridgeHandler handler = createHandler();
        EntityStateCompressedEvent snapshot = new EntityStateCompressedEvent();
        snapshot.a = Map.of("sensor.first", state("21.5"));
        handler.onCompressedEvent(snapshot);

        // Deliver an update from Home Assistant right after the replay has read the cached state
        Field lastKnownStatesField = HassBridgeBridgeHandler.class.getDeclaredField("lastKnownStates");
        lastKnownStatesField.setAccessible(true);
        @SuppressWarnings("unchecked")
        Map<String, EntityState> lastKnownStates = (Map<String, EntityState>) Objects
                .requireNonNull(lastKnownStatesField.get(handler));
        AtomicBoolean updateDelivered = new AtomicBoolean();
        lastKnownStatesField.set(handler, new ConcurrentHashMap<>(lastKnownStates) {
            private static final long serialVersionUID = 1L;

            @Override
            public @Nullable EntityState get(@Nullable Object key) {
                EntityState current = key == null ? null : super.get(key);
                if ("sensor.first".equals(key) && !updateDelivered.getAndSet(true)) {
                    put("sensor.first", new EntityState("sensor.first", "unavailable", Map.of()));
                }
                return current;
            }
        });

        handler.replayCachedEntityState("sensor.first");

        assertEquals("unavailable", Objects.requireNonNull(handler.getCachedEntityState("sensor.first")).state());
    }

    @Test
    void notifiesDeviceHandlersAboutRemovedEntities() {
        HassBridgeBridgeHandler handler = createHandler();
        HassBridgeDeviceHandler deviceHandler = mock(HassBridgeDeviceHandler.class);
        when(deviceHandler.getRequiredEntityIds()).thenReturn(Set.of("sensor.first", "sensor.second"));
        handler.registerDeviceHandler(deviceHandler, true);
        EntityStateCompressedEvent snapshot = new EntityStateCompressedEvent();
        snapshot.a = Map.of("sensor.first", state("21.5"), "sensor.second", unavailable());
        handler.onCompressedEvent(snapshot);

        EntityStateCompressedEvent removal = new EntityStateCompressedEvent();
        removal.r = List.of("sensor.first", "sensor.second");
        handler.onCompressedEvent(removal);

        assertNull(handler.getCachedEntityState("sensor.first"));
        verify(deviceHandler, times(1)).onEntityStatesRemoved();
    }

    private static HassBridgeBridgeHandler createHandler() {
        Bridge bridge = mock(Bridge.class);
        when(bridge.getProperties()).thenReturn(Map.of());
        HassBridgeBridgeHandler handler = new HassBridgeBridgeHandler(bridge, mock(WebSocketFactory.class));
        handler.setCallback(mock(ThingHandlerCallback.class));
        return handler;
    }

    private static CompressedEntityState unavailable() {
        return state("unavailable");
    }

    private static CompressedEntityState state(String value) {
        CompressedEntityState state = new CompressedEntityState();
        state.state = value;
        return state;
    }
}

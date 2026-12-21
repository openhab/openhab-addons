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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.openhab.binding.hassbridge.internal.api.dto.CompressedEntityState;
import org.openhab.binding.hassbridge.internal.api.dto.EntityStateCompressedEvent;
import org.openhab.core.io.net.http.WebSocketFactory;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.binding.ThingHandlerCallback;

/**
 * Tests for {@link HassBridgeBridgeHandler}.
 *
 * @author Jimmy Tanagra - Initial contribution
 * @author Arne Seime - Tests for Thing availability status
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
        handler.onInitialEntityStates(Set.of("sensor.first", "sensor.second"), event);

        assertEquals(List.of(true, true), allCachedAtDispatch);
    }

    @Test
    void notifiesDeviceHandlersAboutRemovedEntities() {
        HassBridgeBridgeHandler handler = createHandler();
        HassBridgeDeviceHandler deviceHandler = mock(HassBridgeDeviceHandler.class);
        when(deviceHandler.getRequiredEntityIds()).thenReturn(Set.of("sensor.first", "sensor.second"));
        handler.registerDeviceHandler(deviceHandler, true);
        EntityStateCompressedEvent snapshot = new EntityStateCompressedEvent();
        snapshot.a = Map.of("sensor.first", state("21.5"), "sensor.second", unavailable());
        handler.onInitialEntityStates(Set.of("sensor.first", "sensor.second"), snapshot);

        EntityStateCompressedEvent removal = new EntityStateCompressedEvent();
        removal.r = List.of("sensor.first", "sensor.second");
        handler.onCompressedEvent(removal);

        assertNull(handler.getCachedEntityState("sensor.first"));
        verify(deviceHandler, times(1)).onEntityStatesRemoved();
    }

    @Test
    void marksSnapshotIncompleteWhenConnectionIsLost() {
        HassBridgeBridgeHandler handler = createHandler();
        registerDeviceHandler(handler, Set.of("sensor.first"));
        EntityStateCompressedEvent snapshot = new EntityStateCompressedEvent();
        snapshot.a = Map.of("sensor.first", state("on"));

        handler.onInitialEntityStates(Set.of("sensor.first"), snapshot);
        assertTrue(handler.isEntityStateSnapshotComplete());
        handler.onConnectionClosed("closed");
        assertFalse(handler.isEntityStateSnapshotComplete());
        assertNotNull(handler.getCachedEntityState("sensor.first"));

        handler.onInitialEntityStates(Set.of("sensor.first"), snapshot);
        handler.onConnectionError("error");
        assertFalse(handler.isEntityStateSnapshotComplete());
    }

    @Test
    void ignoresSnapshotOfReplacedSubscription() {
        HassBridgeBridgeHandler handler = createHandler();
        registerDeviceHandler(handler, Set.of("sensor.first", "sensor.second"));
        EntityStateCompressedEvent oldSnapshot = new EntityStateCompressedEvent();
        oldSnapshot.a = Map.of("sensor.first", state("on"));

        // the subscription for sensor.first alone has been replaced by one for both entities
        handler.onInitialEntityStates(Set.of("sensor.first"), oldSnapshot);

        assertFalse(handler.isEntityStateSnapshotComplete());
        assertNull(handler.getCachedEntityState("sensor.first"));
    }

    @Test
    void initialSnapshotEvictsRequestedEntitiesItOmits() {
        HassBridgeBridgeHandler handler = createHandler();
        HassBridgeDeviceHandler deviceHandler = registerDeviceHandler(handler, Set.of("sensor.first", "sensor.second"));
        EntityStateCompressedEvent snapshot = new EntityStateCompressedEvent();
        snapshot.a = Map.of("sensor.first", unavailable(), "sensor.second", state("on"));
        handler.onInitialEntityStates(Set.of("sensor.first", "sensor.second"), snapshot);
        assertNotNull(handler.getCachedEntityState("sensor.second"));

        // sensor.second is unsubscribed, removed in Home Assistant meanwhile, and subscribed again
        when(deviceHandler.getRequiredEntityIds()).thenReturn(Set.of("sensor.first"));
        handler.registerDeviceHandler(deviceHandler, true);
        when(deviceHandler.getRequiredEntityIds()).thenReturn(Set.of("sensor.first", "sensor.second"));
        handler.registerDeviceHandler(deviceHandler, true);
        EntityStateCompressedEvent newSnapshot = new EntityStateCompressedEvent();
        newSnapshot.a = Map.of("sensor.first", unavailable());
        handler.onInitialEntityStates(Set.of("sensor.first", "sensor.second"), newSnapshot);

        assertTrue(handler.isEntityStateSnapshotComplete());
        assertNull(handler.getCachedEntityState("sensor.second"));
        assertNotNull(handler.getCachedEntityState("sensor.first"));
    }

    private static HassBridgeDeviceHandler registerDeviceHandler(HassBridgeBridgeHandler handler,
            Set<String> entityIds) {
        HassBridgeDeviceHandler deviceHandler = mock(HassBridgeDeviceHandler.class);
        when(deviceHandler.getRequiredEntityIds()).thenReturn(entityIds);
        handler.registerDeviceHandler(deviceHandler, true);
        return deviceHandler;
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

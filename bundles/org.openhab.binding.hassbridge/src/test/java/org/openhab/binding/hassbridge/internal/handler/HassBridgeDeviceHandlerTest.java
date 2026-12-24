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
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.openhab.binding.hassbridge.internal.HassBridgeBindingConstants;
import org.openhab.binding.hassbridge.internal.HassBridgeDynamicCommandDescriptionProvider;
import org.openhab.binding.hassbridge.internal.HassBridgeDynamicStateDescriptionProvider;
import org.openhab.binding.hassbridge.internal.api.dto.CompressedEntityState;
import org.openhab.binding.hassbridge.internal.api.dto.EntityState;
import org.openhab.binding.hassbridge.internal.api.dto.EntityStateCompressedEvent;
import org.openhab.binding.hassbridge.internal.entity.impl.EventEntity;
import org.openhab.binding.hassbridge.internal.entity.impl.ImageEntity;
import org.openhab.binding.hassbridge.internal.registry.HomeAssistantRegistry;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.io.net.http.WebSocketFactory;
import org.openhab.core.library.types.RawType;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.Channel;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.thing.binding.builder.ChannelBuilder;
import org.openhab.core.thing.binding.builder.ThingBuilder;
import org.openhab.core.thing.binding.builder.ThingStatusInfoBuilder;
import org.openhab.core.thing.internal.ThingImpl;
import org.openhab.core.thing.type.ChannelKind;
import org.openhab.core.types.RefreshType;
import org.openhab.core.types.State;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;

/**
 * Unit tests for {@link HassBridgeDeviceHandler}.
 *
 * @author Jimmy Tanagra - Initial contribution
 * @author Arne Seime - Tests for Thing availability status
 */
class HassBridgeDeviceHandlerTest {

    private static final String ENTITY_ID = "event.test_button";

    @Test
    void dispatchesTriggerChannelWithoutItemLink() throws ReflectiveOperationException {
        HandlerFixture fixture = new HandlerFixture(ChannelKind.TRIGGER);

        fixture.handler.onEntityStateUpdate(fixture.entityState);

        verify(fixture.callback, times(1)).channelTriggered(fixture.thing, fixture.channelUID, "button_pressed");
        verify(fixture.callback, never()).isChannelLinked(fixture.channelUID);
    }

    @Test
    void doesNotDispatchTriggerChannelForSnapshotReplay() throws ReflectiveOperationException {
        HandlerFixture fixture = new HandlerFixture(ChannelKind.TRIGGER);

        fixture.handler.onEntityStateSnapshot(fixture.entityState);

        verify(fixture.callback, never()).channelTriggered(fixture.thing, fixture.channelUID, "button_pressed");
    }

    @Test
    void replaysCachedStateWhenChannelIsLinked() throws ReflectiveOperationException {
        HandlerFixture fixture = new HandlerFixture(ChannelKind.STATE);

        fixture.handler.channelLinked(fixture.channelUID);

        verify(fixture.bridgeHandler).getCachedEntityState(ENTITY_ID);
        verify(fixture.bridgeHandler, never()).requestEntityRefresh(ENTITY_ID);
    }

    @Test
    void replaysCachedStateUnderChannelStateLock() throws ReflectiveOperationException {
        HandlerFixture fixture = new HandlerFixture(ChannelKind.STATE);
        List<Boolean> readUnderLock = new ArrayList<>();
        when(fixture.bridgeHandler.getCachedEntityState(ENTITY_ID)).thenAnswer(invocation -> {
            readUnderLock.add(Thread.holdsLock(fixture.channelStateLock));
            return fixture.entityState;
        });

        fixture.handler.channelLinked(fixture.channelUID);

        // the first read is the replay itself, later ones derive the Thing status
        assertTrue(readUnderLock.get(0));
    }

    @Test
    void publishesLiveUpdatesUnderChannelStateLock() throws ReflectiveOperationException {
        HandlerFixture fixture = new HandlerFixture(ChannelKind.TRIGGER);
        fixture.cache(fixture.entityState);
        List<Boolean> publishedUnderLock = new ArrayList<>();
        doAnswer(invocation -> publishedUnderLock.add(Thread.holdsLock(fixture.channelStateLock)))
                .when(fixture.callback).channelTriggered(any(Thing.class), any(ChannelUID.class), any(String.class));

        fixture.handler.onEntityStateUpdate(fixture.entityState);

        assertEquals(List.of(true), publishedUnderLock);
    }

    @Test
    void refreshCommandRequestsEntityUpdateFromHomeAssistant() throws ReflectiveOperationException {
        HandlerFixture fixture = new HandlerFixture(ChannelKind.STATE);

        fixture.handler.handleCommand(fixture.channelUID, RefreshType.REFRESH);

        verify(fixture.bridgeHandler).requestEntityRefresh(ENTITY_ID);
    }

    @Test
    void dispatchesConsecutiveLiveEventsWithTheSameType() throws ReflectiveOperationException {
        HandlerFixture fixture = new HandlerFixture(ChannelKind.TRIGGER);

        fixture.handler.onEntityStateUpdate(fixture.entityState);
        fixture.handler.onEntityStateUpdate(fixture.entityState);

        verify(fixture.callback, times(2)).channelTriggered(fixture.thing, fixture.channelUID, "button_pressed");
    }

    @Test
    void doesNotDispatchUnlinkedStateChannel() throws ReflectiveOperationException {
        HandlerFixture fixture = new HandlerFixture(ChannelKind.STATE);

        fixture.handler.onEntityStateUpdate(fixture.entityState);

        verify(fixture.callback, never()).stateUpdated(any(ChannelUID.class), any(State.class));
        verify(fixture.callback, never()).channelTriggered(fixture.thing, fixture.channelUID, "button_pressed");
    }

    @Test
    void recoversPendingStateAfterBridgeReinitialize() {
        ThingUID thingUID = new ThingUID(HassBridgeBindingConstants.THING_TYPE_DEVICE, "test_device");
        ThingUID bridgeUID = new ThingUID(HassBridgeBindingConstants.THING_TYPE_BRIDGE, "test_server");
        Configuration thingConfiguration = new Configuration();
        thingConfiguration.put("entityIds", List.of(ENTITY_ID));
        Thing thing = ThingBuilder.create(HassBridgeBindingConstants.THING_TYPE_DEVICE, thingUID).withBridge(bridgeUID)
                .withConfiguration(thingConfiguration).build();
        // the framework sets INITIALIZING before it calls initialize()
        thing.setStatusInfo(ThingStatusInfoBuilder.create(ThingStatus.INITIALIZING).build());

        ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        Bridge bridge = mock(Bridge.class);
        HassBridgeBridgeHandler bridgeHandler = new HassBridgeBridgeHandler(bridge, mock(WebSocketFactory.class));
        when(bridge.getConfiguration()).thenReturn(new Configuration());
        when(callback.getBridge(bridgeUID)).thenReturn(bridge);
        when(bridge.getHandler()).thenReturn(bridgeHandler);
        // like the thing registry, keep the status when the handler updates its thing
        AtomicReference<Thing> currentThing = new AtomicReference<>(thing);
        doAnswer(invocation -> {
            Thing updatedThing = invocation.getArgument(0);
            ((ThingImpl) updatedThing).setStatusInfo(currentThing.get().getStatusInfo());
            currentThing.set(updatedThing);
            return null;
        }).when(callback).thingUpdated(any(Thing.class));

        bridgeHandler.onDeviceRegistrySnapshot(List.of());
        bridgeHandler.onEntityRegistrySnapshot(List
                .of(JsonParser.parseString("{\"entity_id\":\"event.test_button\",\"labels\":[],\"disabled_by\":null}")
                        .getAsJsonObject()));

        HassBridgeDeviceHandler handler = new HassBridgeDeviceHandler(thing,
                mock(HassBridgeDynamicStateDescriptionProvider.class),
                mock(HassBridgeDynamicCommandDescriptionProvider.class));
        handler.setCallback(callback);

        handler.initialize();
        bridgeHandler.dispose();
        bridgeHandler.initialize();
        bridgeHandler.onDeviceRegistrySnapshot(List.of());
        bridgeHandler.onEntityRegistrySnapshot(List
                .of(JsonParser.parseString("{\"entity_id\":\"event.test_button\",\"labels\":[],\"disabled_by\":null}")
                        .getAsJsonObject()));
        handler.onRegistryUpdated();

        CompressedEntityState compressedState = new CompressedEntityState();
        compressedState.state = "button_pressed";
        compressedState.attributes = Map.of("event_type", new JsonPrimitive("button_pressed"));
        EntityStateCompressedEvent event = new EntityStateCompressedEvent();
        event.a = Map.of(ENTITY_ID, compressedState);
        sendInitialEntityStates(bridgeHandler, event);

        verify(callback, atLeastOnce()).statusUpdated(any(Thing.class),
                argThat(statusInfo -> statusInfo.getStatus() == ThingStatus.ONLINE));
        handler.dispose();
    }

    @Test
    void createsChannelsWhenSnapshotArrivesDuringSubscriptionReconciliation() {
        ThingUID thingUID = new ThingUID(HassBridgeBindingConstants.THING_TYPE_DEVICE, "test_device");
        ThingUID bridgeUID = new ThingUID(HassBridgeBindingConstants.THING_TYPE_BRIDGE, "test_server");
        Configuration thingConfiguration = new Configuration(Map.of("entityIds", List.of(ENTITY_ID)));
        AtomicReference<Thing> thingRef = new AtomicReference<>(
                ThingBuilder.create(HassBridgeBindingConstants.THING_TYPE_DEVICE, thingUID).withBridge(bridgeUID)
                        .withConfiguration(thingConfiguration).build());

        ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        Bridge bridge = mock(Bridge.class);
        HassBridgeBridgeHandler bridgeHandler = mock(HassBridgeBridgeHandler.class);
        when(callback.getBridge(bridgeUID)).thenReturn(bridge);
        when(bridge.getHandler()).thenReturn(bridgeHandler);
        HomeAssistantRegistry registry = new HomeAssistantRegistry();
        registry.updateDeviceSnapshot(List.of());
        registry.updateEntitySnapshot(List.of(
                JsonParser.parseString("{\"entity_id\":\"event.test_button\",\"labels\":[],\"disabled_by\":null}")
                        .getAsJsonObject(),
                JsonParser.parseString("{\"entity_id\":\"event.second_button\",\"labels\":[],\"disabled_by\":null}")
                        .getAsJsonObject()));
        when(bridgeHandler.getRegistry()).thenReturn(registry);
        when(bridgeHandler.isRegistryLoaded()).thenReturn(true);
        when(bridgeHandler.getEntityType(any(EntityState.class))).thenReturn(new EventEntity());
        doAnswer(invocation -> {
            thingRef.set(invocation.getArgument(0));
            return null;
        }).when(callback).thingUpdated(any(Thing.class));

        EntityState snapshot = new EntityState(ENTITY_ID, "button_pressed",
                Map.of("event_type", new JsonPrimitive("button_pressed")));
        AtomicBoolean snapshotCached = new AtomicBoolean();
        when(bridgeHandler.getCachedEntityState(ENTITY_ID))
                .thenAnswer(invocation -> snapshotCached.get() ? snapshot : null);

        HassBridgeDeviceHandler handler = new HassBridgeDeviceHandler(thingRef.get(),
                mock(HassBridgeDynamicStateDescriptionProvider.class),
                mock(HassBridgeDynamicCommandDescriptionProvider.class));
        handler.setCallback(callback);
        doAnswer(invocation -> {
            snapshotCached.set(true);
            handler.onEntityStateSnapshot(snapshot);
            return null;
        }).when(bridgeHandler).registerDeviceHandler(any(HassBridgeDeviceHandler.class), anyBoolean());

        handler.initialize();

        Assertions.assertEquals(1, thingRef.get().getChannels().size());
        Assertions.assertEquals(ENTITY_ID,
                thingRef.get().getChannels().get(0).getConfiguration().get(HassBridgeDeviceHandler.CONFIG_ENTITY_ID));
        handler.dispose();
    }

    @Test
    void reconcilesSecondSnapshotWithoutRegistryEntry() {
        String secondEntityId = "event.second_button";
        ThingUID thingUID = new ThingUID(HassBridgeBindingConstants.THING_TYPE_DEVICE, "test_device");
        ThingUID bridgeUID = new ThingUID(HassBridgeBindingConstants.THING_TYPE_BRIDGE, "test_server");
        Configuration thingConfiguration = new Configuration(Map.of("entityIds", List.of(ENTITY_ID, secondEntityId)));
        AtomicReference<Thing> thingRef = new AtomicReference<>(
                ThingBuilder.create(HassBridgeBindingConstants.THING_TYPE_DEVICE, thingUID).withBridge(bridgeUID)
                        .withConfiguration(thingConfiguration).build());

        ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        Bridge bridge = mock(Bridge.class);
        HassBridgeBridgeHandler bridgeHandler = mock(HassBridgeBridgeHandler.class);
        when(callback.getBridge(bridgeUID)).thenReturn(bridge);
        when(bridge.getHandler()).thenReturn(bridgeHandler);
        HomeAssistantRegistry registry = new HomeAssistantRegistry();
        registry.updateDeviceSnapshot(List.of());
        registry.updateEntitySnapshot(List.of());
        when(bridgeHandler.getRegistry()).thenReturn(registry);
        when(bridgeHandler.isRegistryLoaded()).thenReturn(true);
        when(bridgeHandler.isEntityStateSnapshotComplete()).thenReturn(false);
        when(bridgeHandler.getEntityType(any(EntityState.class))).thenReturn(new EventEntity());
        doAnswer(invocation -> {
            thingRef.set(invocation.getArgument(0));
            return null;
        }).when(callback).thingUpdated(any(Thing.class));

        Map<String, EntityState> cachedStates = new ConcurrentHashMap<>();
        when(bridgeHandler.getCachedEntityState(any(String.class)))
                .thenAnswer(invocation -> cachedStates.get(invocation.getArgument(0)));

        HassBridgeDeviceHandler handler = new HassBridgeDeviceHandler(thingRef.get(),
                mock(HassBridgeDynamicStateDescriptionProvider.class),
                mock(HassBridgeDynamicCommandDescriptionProvider.class));
        handler.setCallback(callback);

        handler.initialize();
        Assertions.assertTrue(thingRef.get().getChannels().isEmpty());

        EntityState firstSnapshot = new EntityState(ENTITY_ID, "button_pressed",
                Map.of("event_type", new JsonPrimitive("button_pressed")));
        cachedStates.put(ENTITY_ID, firstSnapshot);
        handler.onEntityStateSnapshot(firstSnapshot);
        Assertions.assertEquals(1, thingRef.get().getChannels().size());

        EntityState secondSnapshot = new EntityState(secondEntityId, "button_pressed",
                Map.of("event_type", new JsonPrimitive("button_pressed")));
        cachedStates.put(secondEntityId, secondSnapshot);
        handler.onEntityStateSnapshot(secondSnapshot);

        Assertions.assertEquals(2, thingRef.get().getChannels().size());
        handler.dispose();
    }

    @Test
    void reconcilesLateSnapshotWhenOtherChannelsAreInitialized() {
        String secondEntityId = "event.second_button";
        ThingUID thingUID = new ThingUID(HassBridgeBindingConstants.THING_TYPE_DEVICE, "test_device");
        ThingUID bridgeUID = new ThingUID(HassBridgeBindingConstants.THING_TYPE_BRIDGE, "test_server");
        Configuration thingConfiguration = new Configuration(Map.of("entityIds", List.of(ENTITY_ID, secondEntityId)));
        AtomicReference<Thing> thingRef = new AtomicReference<>(
                ThingBuilder.create(HassBridgeBindingConstants.THING_TYPE_DEVICE, thingUID).withBridge(bridgeUID)
                        .withConfiguration(thingConfiguration).build());

        ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        Bridge bridge = mock(Bridge.class);
        HassBridgeBridgeHandler bridgeHandler = mock(HassBridgeBridgeHandler.class);
        when(callback.getBridge(bridgeUID)).thenReturn(bridge);
        when(bridge.getHandler()).thenReturn(bridgeHandler);
        HomeAssistantRegistry registry = new HomeAssistantRegistry();
        registry.updateDeviceSnapshot(List.of());
        registry.updateEntitySnapshot(List.of());
        when(bridgeHandler.getRegistry()).thenReturn(registry);
        when(bridgeHandler.isRegistryLoaded()).thenReturn(true);
        when(bridgeHandler.isEntityStateSnapshotComplete()).thenReturn(true);
        when(bridgeHandler.getEntityType(any(EntityState.class))).thenReturn(new EventEntity());
        doAnswer(invocation -> {
            thingRef.set(invocation.getArgument(0));
            return null;
        }).when(callback).thingUpdated(any(Thing.class));

        Map<String, EntityState> cachedStates = new ConcurrentHashMap<>();
        EntityState secondSnapshot = new EntityState(secondEntityId, "button_pressed",
                Map.of("event_type", new JsonPrimitive("button_pressed")));
        cachedStates.put(secondEntityId, secondSnapshot);
        when(bridgeHandler.getCachedEntityState(any(String.class)))
                .thenAnswer(invocation -> cachedStates.get(invocation.getArgument(0)));

        HassBridgeDeviceHandler handler = new HassBridgeDeviceHandler(thingRef.get(),
                mock(HassBridgeDynamicStateDescriptionProvider.class),
                mock(HassBridgeDynamicCommandDescriptionProvider.class));
        handler.setCallback(callback);

        handler.initialize();
        Assertions.assertEquals(1, thingRef.get().getChannels().size());

        EntityState firstSnapshot = new EntityState(ENTITY_ID, "button_pressed",
                Map.of("event_type", new JsonPrimitive("button_pressed")));
        cachedStates.put(ENTITY_ID, firstSnapshot);
        handler.onEntityStateSnapshot(firstSnapshot);

        Assertions.assertEquals(2, thingRef.get().getChannels().size());
        handler.dispose();
    }

    @Test
    void waitsForAllEntitySnapshotsBeforeCreatingChannels() {
        String secondEntityId = "event.second_button";
        ThingUID thingUID = new ThingUID(HassBridgeBindingConstants.THING_TYPE_DEVICE, "test_device");
        ThingUID bridgeUID = new ThingUID(HassBridgeBindingConstants.THING_TYPE_BRIDGE, "test_server");
        Configuration thingConfiguration = new Configuration(Map.of("entityIds", List.of(ENTITY_ID, secondEntityId)));
        AtomicReference<Thing> thingRef = new AtomicReference<>(
                ThingBuilder.create(HassBridgeBindingConstants.THING_TYPE_DEVICE, thingUID).withBridge(bridgeUID)
                        .withConfiguration(thingConfiguration).build());

        ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        Bridge bridge = mock(Bridge.class);
        HassBridgeBridgeHandler bridgeHandler = mock(HassBridgeBridgeHandler.class);
        when(callback.getBridge(bridgeUID)).thenReturn(bridge);
        when(bridge.getHandler()).thenReturn(bridgeHandler);
        HomeAssistantRegistry registry = new HomeAssistantRegistry();
        registry.updateDeviceSnapshot(List.of());
        registry.updateEntitySnapshot(List.of(
                JsonParser.parseString("{\"entity_id\":\"event.test_button\",\"labels\":[],\"disabled_by\":null}")
                        .getAsJsonObject(),
                JsonParser.parseString("{\"entity_id\":\"event.second_button\",\"labels\":[],\"disabled_by\":null}")
                        .getAsJsonObject()));
        when(bridgeHandler.getRegistry()).thenReturn(registry);
        when(bridgeHandler.isRegistryLoaded()).thenReturn(true);
        when(bridgeHandler.getEntityType(any(EntityState.class))).thenReturn(new EventEntity());
        doAnswer(invocation -> {
            thingRef.set(invocation.getArgument(0));
            return null;
        }).when(callback).thingUpdated(any(Thing.class));

        Map<String, EntityState> cachedStates = new ConcurrentHashMap<>();
        when(bridgeHandler.getCachedEntityState(any(String.class)))
                .thenAnswer(invocation -> cachedStates.get(invocation.getArgument(0)));

        HassBridgeDeviceHandler handler = new HassBridgeDeviceHandler(thingRef.get(),
                mock(HassBridgeDynamicStateDescriptionProvider.class),
                mock(HassBridgeDynamicCommandDescriptionProvider.class));
        handler.setCallback(callback);

        handler.initialize();
        Assertions.assertTrue(thingRef.get().getChannels().isEmpty());

        EntityState firstSnapshot = new EntityState(ENTITY_ID, "button_pressed",
                Map.of("event_type", new JsonPrimitive("button_pressed")));
        cachedStates.put(ENTITY_ID, firstSnapshot);
        handler.onEntityStateSnapshot(firstSnapshot);
        Assertions.assertTrue(thingRef.get().getChannels().isEmpty());

        EntityState secondSnapshot = new EntityState(secondEntityId, "button_pressed",
                Map.of("event_type", new JsonPrimitive("button_pressed")));
        cachedStates.put(secondEntityId, secondSnapshot);
        handler.onEntityStateSnapshot(secondSnapshot);

        Assertions.assertEquals(2, thingRef.get().getChannels().size());
        handler.dispose();
    }

    @Test
    void createsAvailableChannelsAfterSnapshotAndIgnoresRegistryEntityWithoutState() {
        String missingEntityId = "event.missing_button";
        ThingUID thingUID = new ThingUID(HassBridgeBindingConstants.THING_TYPE_DEVICE, "test_device");
        ThingUID bridgeUID = new ThingUID(HassBridgeBindingConstants.THING_TYPE_BRIDGE, "test_server");
        Configuration thingConfiguration = new Configuration(Map.of("entityIds", List.of(ENTITY_ID, missingEntityId)));
        AtomicReference<Thing> thingRef = new AtomicReference<>(
                ThingBuilder.create(HassBridgeBindingConstants.THING_TYPE_DEVICE, thingUID).withBridge(bridgeUID)
                        .withConfiguration(thingConfiguration).build());

        ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        Bridge bridge = mock(Bridge.class);
        HassBridgeBridgeHandler bridgeHandler = new HassBridgeBridgeHandler(bridge, mock(WebSocketFactory.class));
        when(callback.getBridge(bridgeUID)).thenReturn(bridge);
        when(bridge.getHandler()).thenReturn(bridgeHandler);
        bridgeHandler.onDeviceRegistrySnapshot(List.of());
        bridgeHandler.onEntityRegistrySnapshot(List.of(
                JsonParser.parseString("{\"entity_id\":\"event.test_button\",\"labels\":[],\"disabled_by\":null}")
                        .getAsJsonObject(),
                JsonParser.parseString("{\"entity_id\":\"event.missing_button\",\"labels\":[],\"disabled_by\":null}")
                        .getAsJsonObject()));
        doAnswer(invocation -> {
            // like the thing registry, keep the status when the handler updates its thing
            Thing updatedThing = invocation.getArgument(0);
            ((ThingImpl) updatedThing).setStatusInfo(thingRef.get().getStatusInfo());
            thingRef.set(updatedThing);
            return null;
        }).when(callback).thingUpdated(any(Thing.class));
        doAnswer(invocation -> {
            ((ThingImpl) invocation.getArgument(0)).setStatusInfo(invocation.getArgument(1));
            return null;
        }).when(callback).statusUpdated(any(Thing.class), any(ThingStatusInfo.class));

        HassBridgeDeviceHandler handler = new HassBridgeDeviceHandler(thingRef.get(),
                mock(HassBridgeDynamicStateDescriptionProvider.class),
                mock(HassBridgeDynamicCommandDescriptionProvider.class));
        handler.setCallback(callback);
        // the framework sets INITIALIZING before it calls initialize()
        ((ThingImpl) thingRef.get()).setStatusInfo(ThingStatusInfoBuilder.create(ThingStatus.INITIALIZING).build());
        handler.initialize();

        CompressedEntityState availableState = new CompressedEntityState();
        availableState.state = "button_pressed";
        availableState.attributes = Map.of("event_type", new JsonPrimitive("button_pressed"));
        EntityStateCompressedEvent snapshot = new EntityStateCompressedEvent();
        snapshot.a = Map.of(ENTITY_ID, availableState);
        sendInitialEntityStates(bridgeHandler, snapshot);

        Assertions.assertEquals(1, thingRef.get().getChannels().size());
        Assertions.assertEquals(ENTITY_ID,
                thingRef.get().getChannels().get(0).getConfiguration().get(HassBridgeDeviceHandler.CONFIG_ENTITY_ID));
        verify(callback, atLeastOnce()).statusUpdated(any(Thing.class),
                argThat(statusInfo -> statusInfo.getStatus() == ThingStatus.ONLINE));
        handler.dispose();
    }

    @Test
    void invalidConfiguredEntityDoesNotBlockValidChannels() {
        String invalidEntityId = "event.invalid_button";
        ThingUID thingUID = new ThingUID(HassBridgeBindingConstants.THING_TYPE_DEVICE, "test_device");
        ThingUID bridgeUID = new ThingUID(HassBridgeBindingConstants.THING_TYPE_BRIDGE, "test_server");
        Configuration thingConfiguration = new Configuration(Map.of("entityIds", List.of(ENTITY_ID, invalidEntityId)));
        AtomicReference<Thing> thingRef = new AtomicReference<>(
                ThingBuilder.create(HassBridgeBindingConstants.THING_TYPE_DEVICE, thingUID).withBridge(bridgeUID)
                        .withConfiguration(thingConfiguration).build());

        ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        Bridge bridge = mock(Bridge.class);
        HassBridgeBridgeHandler bridgeHandler = mock(HassBridgeBridgeHandler.class);
        when(callback.getBridge(bridgeUID)).thenReturn(bridge);
        when(bridge.getHandler()).thenReturn(bridgeHandler);

        HomeAssistantRegistry registry = new HomeAssistantRegistry();
        registry.updateDeviceSnapshot(List.of());
        JsonObject entityRegistryEntry = JsonParser
                .parseString("{\"entity_id\":\"event.test_button\",\"labels\":[],\"disabled_by\":null}")
                .getAsJsonObject();
        registry.updateEntitySnapshot(List.of(entityRegistryEntry));
        when(bridgeHandler.getRegistry()).thenReturn(registry);
        when(bridgeHandler.isRegistryLoaded()).thenReturn(true);
        when(bridgeHandler.getEntityType(any(EntityState.class))).thenReturn(new EventEntity());

        EntityState validSnapshot = new EntityState(ENTITY_ID, "button_pressed",
                Map.of("event_type", new JsonPrimitive("button_pressed")));
        when(bridgeHandler.getCachedEntityState(ENTITY_ID)).thenReturn(validSnapshot);
        when(bridgeHandler.getCachedEntityState(invalidEntityId)).thenReturn(null);

        doAnswer(invocation -> {
            thingRef.set(invocation.getArgument(0));
            return null;
        }).when(callback).thingUpdated(any(Thing.class));

        HassBridgeDeviceHandler handler = new HassBridgeDeviceHandler(thingRef.get(),
                mock(HassBridgeDynamicStateDescriptionProvider.class),
                mock(HassBridgeDynamicCommandDescriptionProvider.class));
        handler.setCallback(callback);

        handler.initialize();

        Assertions.assertEquals(1, thingRef.get().getChannels().size());
        Assertions.assertEquals(ENTITY_ID,
                thingRef.get().getChannels().get(0).getConfiguration().get(HassBridgeDeviceHandler.CONFIG_ENTITY_ID));
        handler.dispose();
    }

    @Test
    void waitsForEntityRegistryBeforeBuildingExplicitEntityChannels() {
        ThingUID thingUID = new ThingUID(HassBridgeBindingConstants.THING_TYPE_DEVICE, "test_device");
        ThingUID bridgeUID = new ThingUID(HassBridgeBindingConstants.THING_TYPE_BRIDGE, "test_server");
        Configuration thingConfiguration = new Configuration(Map.of("entityIds", List.of(ENTITY_ID)));
        AtomicReference<Thing> thingRef = new AtomicReference<>(
                ThingBuilder.create(HassBridgeBindingConstants.THING_TYPE_DEVICE, thingUID).withBridge(bridgeUID)
                        .withConfiguration(thingConfiguration).build());

        ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        Bridge bridge = mock(Bridge.class);
        HassBridgeBridgeHandler bridgeHandler = mock(HassBridgeBridgeHandler.class);
        when(callback.getBridge(bridgeUID)).thenReturn(bridge);
        when(bridge.getHandler()).thenReturn(bridgeHandler);
        when(bridgeHandler.isRegistryLoaded()).thenReturn(false);
        when(bridgeHandler.getRegistry()).thenReturn(new HomeAssistantRegistry());

        HassBridgeDeviceHandler handler = new HassBridgeDeviceHandler(thingRef.get(),
                mock(HassBridgeDynamicStateDescriptionProvider.class),
                mock(HassBridgeDynamicCommandDescriptionProvider.class));
        handler.setCallback(callback);

        handler.initialize();

        Assertions.assertTrue(thingRef.get().getChannels().isEmpty());
        verify(callback).statusUpdated(any(Thing.class),
                argThat(statusInfo -> statusInfo.getStatus() == ThingStatus.OFFLINE
                        && statusInfo.getStatusDetail() == ThingStatusDetail.CONFIGURATION_PENDING));
        handler.dispose();
    }

    @Test
    void createsChannelsFromSnapshotAfterChangingEntityIds() {
        String oldEntityId = "event.old_button";
        String newEntityId = "event.new_button";
        ThingUID thingUID = new ThingUID(HassBridgeBindingConstants.THING_TYPE_DEVICE, "test_device");
        ThingUID bridgeUID = new ThingUID(HassBridgeBindingConstants.THING_TYPE_BRIDGE, "test_server");
        Configuration thingConfiguration = new Configuration(Map.of("entityIds", List.of(oldEntityId)));
        AtomicReference<Thing> thingRef = new AtomicReference<>(
                ThingBuilder.create(HassBridgeBindingConstants.THING_TYPE_DEVICE, thingUID).withBridge(bridgeUID)
                        .withConfiguration(thingConfiguration).build());
        // the framework sets INITIALIZING before it calls initialize()
        thingRef.get().setStatusInfo(ThingStatusInfoBuilder.create(ThingStatus.INITIALIZING).build());

        ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        Bridge bridge = mock(Bridge.class);
        HassBridgeBridgeHandler bridgeHandler = new HassBridgeBridgeHandler(bridge, mock(WebSocketFactory.class));
        when(callback.getBridge(bridgeUID)).thenReturn(bridge);
        when(bridge.getHandler()).thenReturn(bridgeHandler);
        bridgeHandler.onDeviceRegistrySnapshot(List.of());
        bridgeHandler.onEntityRegistrySnapshot(List.of(
                JsonParser.parseString("{\"entity_id\":\"event.old_button\",\"labels\":[],\"disabled_by\":null}")
                        .getAsJsonObject(),
                JsonParser.parseString("{\"entity_id\":\"event.new_button\",\"labels\":[],\"disabled_by\":null}")
                        .getAsJsonObject()));
        doAnswer(invocation -> {
            // like the thing registry, keep the status when the handler updates its thing
            Thing updatedThing = invocation.getArgument(0);
            ((ThingImpl) updatedThing).setStatusInfo(thingRef.get().getStatusInfo());
            thingRef.set(updatedThing);
            return null;
        }).when(callback).thingUpdated(any(Thing.class));
        doAnswer(invocation -> {
            ((ThingImpl) invocation.getArgument(0)).setStatusInfo(invocation.getArgument(1));
            return null;
        }).when(callback).statusUpdated(any(Thing.class), any(ThingStatusInfo.class));

        HassBridgeDeviceHandler handler = new HassBridgeDeviceHandler(thingRef.get(),
                mock(HassBridgeDynamicStateDescriptionProvider.class),
                mock(HassBridgeDynamicCommandDescriptionProvider.class));
        handler.setCallback(callback);

        CompressedEntityState oldState = new CompressedEntityState();
        oldState.state = "button_pressed";
        oldState.attributes = Map.of("event_type", new JsonPrimitive("button_pressed"));
        EntityStateCompressedEvent oldSnapshot = new EntityStateCompressedEvent();
        oldSnapshot.a = Map.of(oldEntityId, oldState);
        sendInitialEntityStates(bridgeHandler, oldSnapshot);

        handler.initialize();
        // registering the entities changes the subscription, and Home Assistant answers it with a new snapshot
        sendInitialEntityStates(bridgeHandler, oldSnapshot);

        verify(callback, atLeastOnce()).statusUpdated(any(Thing.class),
                argThat(statusInfo -> statusInfo.getStatus() == ThingStatus.ONLINE));
        Assertions.assertEquals(oldEntityId,
                thingRef.get().getChannels().get(0).getConfiguration().get(HassBridgeDeviceHandler.CONFIG_ENTITY_ID));
        Assertions.assertNull(bridgeHandler.getCachedEntityState(newEntityId));
        clearInvocations(callback);

        handler.handleConfigurationUpdate(Map.of("entityIds", List.of(newEntityId)));
        Assertions.assertEquals(List.of(newEntityId), handler.getThing().getConfiguration().get("entityIds"));

        verify(callback).statusUpdated(any(Thing.class),
                argThat(statusInfo -> statusInfo.getStatus() == ThingStatus.OFFLINE
                        && statusInfo.getStatusDetail() == ThingStatusDetail.CONFIGURATION_PENDING));
        clearInvocations(callback);

        CompressedEntityState newState = new CompressedEntityState();
        newState.state = "button_pressed";
        newState.attributes = Map.of("event_type", new JsonPrimitive("button_pressed"));
        EntityStateCompressedEvent newSnapshot = new EntityStateCompressedEvent();
        newSnapshot.a = Map.of(newEntityId, newState);
        sendInitialEntityStates(bridgeHandler, newSnapshot);

        verify(callback, atLeastOnce()).statusUpdated(any(Thing.class),
                argThat(statusInfo -> statusInfo.getStatus() == ThingStatus.ONLINE));
        Assertions.assertEquals(1, thingRef.get().getChannels().size());
        Assertions.assertEquals(newEntityId,
                thingRef.get().getChannels().get(0).getConfiguration().get(HassBridgeDeviceHandler.CONFIG_ENTITY_ID));
        handler.dispose();
    }

    @Test
    void goesOfflineWhenAllEntitiesAreUnavailable() throws ReflectiveOperationException {
        HandlerFixture fixture = new HandlerFixture(ChannelKind.STATE);
        EntityState unavailable = fixture.cache(new EntityState(ENTITY_ID, "unavailable", Map.of()));

        fixture.handler.onEntityStateUpdate(unavailable);

        verify(fixture.callback).statusUpdated(any(Thing.class), argThat(info -> info.getStatus() == ThingStatus.OFFLINE
                && info.getStatusDetail() == ThingStatusDetail.COMMUNICATION_ERROR));
    }

    @Test
    void goesOnlineAgainWhenAnEntityRecovers() throws ReflectiveOperationException {
        HandlerFixture fixture = new HandlerFixture(ChannelKind.STATE);
        fixture.handler.onEntityStateUpdate(fixture.cache(new EntityState(ENTITY_ID, "unavailable", Map.of())));

        fixture.handler.onEntityStateUpdate(fixture.cache(fixture.entityState));

        verify(fixture.callback).statusUpdated(any(Thing.class),
                argThat(info -> info.getStatus() == ThingStatus.ONLINE));
    }

    @Test
    void staysOnlineWhenOnlySomeEntitiesAreUnavailable() throws ReflectiveOperationException {
        HandlerFixture fixture = new HandlerFixture(ChannelKind.STATE);
        String otherEntityId = "sensor.other";
        fixture.mappings.put(otherEntityId, Set.of(new ChannelUID(fixture.thing.getUID(), "other")));
        fixture.cache(new EntityState(otherEntityId, "21.5", Map.of()));

        fixture.handler.onEntityStateUpdate(fixture.cache(new EntityState(ENTITY_ID, "unavailable", Map.of())));

        verify(fixture.callback).statusUpdated(any(Thing.class),
                argThat(info -> info.getStatus() == ThingStatus.ONLINE));
        verify(fixture.callback, never()).statusUpdated(any(Thing.class),
                argThat(info -> info.getStatus() == ThingStatus.OFFLINE));
    }

    @Test
    void staysOnlineWhenEntityStateIsUnknown() throws ReflectiveOperationException {
        HandlerFixture fixture = new HandlerFixture(ChannelKind.STATE);

        fixture.handler.onEntityStateUpdate(fixture.cache(new EntityState(ENTITY_ID, "unknown", Map.of())));

        verify(fixture.callback, never()).statusUpdated(any(Thing.class),
                argThat(info -> info.getStatus() == ThingStatus.OFFLINE));
        verify(fixture.callback).statusUpdated(any(Thing.class),
                argThat(info -> info.getStatus() == ThingStatus.ONLINE));
    }

    @Test
    void goesOfflineWhenLastAvailableEntityIsRemoved() throws ReflectiveOperationException {
        HandlerFixture fixture = new HandlerFixture(ChannelKind.STATE);
        String otherEntityId = "sensor.other";
        fixture.mappings.put(otherEntityId, Set.of(new ChannelUID(fixture.thing.getUID(), "other")));
        fixture.cache(new EntityState(ENTITY_ID, "unavailable", Map.of()));
        fixture.handler.onEntityStateUpdate(fixture.cache(new EntityState(otherEntityId, "21.5", Map.of())));
        verify(fixture.callback).statusUpdated(any(Thing.class),
                argThat(info -> info.getStatus() == ThingStatus.ONLINE));

        when(fixture.bridgeHandler.getCachedEntityState(otherEntityId)).thenReturn(null);
        fixture.handler.onEntityStatesRemoved();

        verify(fixture.callback).statusUpdated(any(Thing.class), argThat(info -> info.getStatus() == ThingStatus.OFFLINE
                && info.getStatusDetail() == ThingStatusDetail.COMMUNICATION_ERROR));
    }

    @Test
    void waitsForSnapshotAfterReconnectWithManualChannel() throws ReflectiveOperationException {
        HandlerFixture fixture = new HandlerFixture(ChannelKind.STATE);
        when(fixture.bridgeHandler.getRegistry()).thenReturn(mock(HomeAssistantRegistry.class));

        fixture.handler.bridgeStatusChanged(ThingStatusInfoBuilder.create(ThingStatus.ONLINE).build());

        verify(fixture.callback).statusUpdated(any(Thing.class), argThat(info -> info.getStatus() == ThingStatus.OFFLINE
                && info.getStatusDetail() == ThingStatusDetail.CONFIGURATION_PENDING));

        fixture.handler.onEntityStateSnapshot(fixture.cache(new EntityState(ENTITY_ID, "unavailable", Map.of())));

        verify(fixture.callback).statusUpdated(any(Thing.class), argThat(info -> info.getStatus() == ThingStatus.OFFLINE
                && info.getStatusDetail() == ThingStatusDetail.COMMUNICATION_ERROR));
        verify(fixture.callback, never()).statusUpdated(any(Thing.class),
                argThat(info -> info.getStatus() == ThingStatus.ONLINE));
    }

    @Test
    void doesNotUpdateStatusWhenDisposedWhileApplyingEntityState() throws ReflectiveOperationException {
        HandlerFixture fixture = new HandlerFixture(ChannelKind.STATE);
        fixture.cache(fixture.entityState);
        // Dispose the handler after the event has passed the entity mapping check and is about to update the status,
        // as a concurrent dispose would
        Bridge bridge = fixture.bridge;
        when(fixture.callback.getBridge(bridge.getUID())).thenAnswer(invocation -> {
            fixture.handler.dispose();
            return bridge;
        });

        fixture.handler.onEntityStateUpdate(fixture.entityState);

        verify(fixture.callback, never()).statusUpdated(any(Thing.class), any(ThingStatusInfo.class));
    }

    @Test
    void doesNotUpdateStatusWhileFrameworkIsDisposingThing() throws ReflectiveOperationException {
        HandlerFixture fixture = new HandlerFixture(ChannelKind.STATE);
        fixture.thing.setStatusInfo(ThingStatusInfoBuilder.create(ThingStatus.UNINITIALIZED).build());

        fixture.handler.onEntityStateSnapshot(fixture.cache(new EntityState(ENTITY_ID, "21.5", Map.of())));

        verify(fixture.callback, never()).statusUpdated(any(Thing.class), any(ThingStatusInfo.class));
    }

    @Test
    void readsCachedStatesUnderStatusLock() throws ReflectiveOperationException {
        HandlerFixture fixture = new HandlerFixture(ChannelKind.STATE);
        List<Boolean> readUnderLock = new ArrayList<>();
        when(fixture.bridgeHandler.getCachedEntityState(ENTITY_ID)).thenAnswer(invocation -> {
            readUnderLock.add(Thread.holdsLock(fixture.handler));
            return fixture.entityState;
        });

        fixture.handler.onEntityStateSnapshot(fixture.entityState);

        assertEquals(List.of(true), readUnderLock);
    }

    @Test
    void ignoresEntityStateAfterDispose() throws ReflectiveOperationException {
        HandlerFixture fixture = new HandlerFixture(ChannelKind.TRIGGER);
        fixture.cache(fixture.entityState);
        fixture.handler.dispose();
        // keep the entity mapped, so only the dispose guard can stop the event
        fixture.restoreMappings();

        fixture.handler.onEntityStateUpdate(fixture.entityState);

        verify(fixture.callback, never()).statusUpdated(any(Thing.class), any(ThingStatusInfo.class));
        verify(fixture.callback, never()).channelTriggered(any(Thing.class), any(ChannelUID.class), any(String.class));
    }

    @Test
    void keepsStatusWhileSnapshotIsIncomplete() throws ReflectiveOperationException {
        HandlerFixture fixture = new HandlerFixture(ChannelKind.STATE);
        fixture.thing.setStatusInfo(ThingStatusInfoBuilder.create(ThingStatus.ONLINE).build());
        // the reconnect snapshot is being cached: the first entity is cached, later ones are not yet
        when(fixture.bridgeHandler.isEntityStateSnapshotComplete()).thenReturn(false);
        fixture.cache(new EntityState(ENTITY_ID, "unavailable", Map.of()));

        fixture.handler.channelLinked(fixture.channelUID);

        verify(fixture.callback, never()).statusUpdated(any(Thing.class), any(ThingStatusInfo.class));
    }

    @Test
    void waitsForEntityStatesWhileSnapshotIsIncomplete() throws ReflectiveOperationException {
        HandlerFixture fixture = new HandlerFixture(ChannelKind.STATE);
        when(fixture.bridgeHandler.isEntityStateSnapshotComplete()).thenReturn(false);

        fixture.handler.onEntityStateSnapshot(fixture.cache(fixture.entityState));

        verify(fixture.callback).statusUpdated(any(Thing.class), argThat(info -> info.getStatus() == ThingStatus.OFFLINE
                && info.getStatusDetail() == ThingStatusDetail.CONFIGURATION_PENDING));
        verify(fixture.callback, never()).statusUpdated(any(Thing.class),
                argThat(info -> info.getStatus() == ThingStatus.ONLINE));
    }

    @Test
    void dropsImageOfOlderStateThatCompletesLast() throws ReflectiveOperationException {
        HandlerFixture fixture = new HandlerFixture(ChannelKind.STATE);
        when(fixture.callback.isChannelLinked(fixture.channelUID)).thenReturn(true);
        when(fixture.bridgeHandler.getEntityType(any(EntityState.class))).thenReturn(new ImageEntity());
        List<Consumer<RawType>> pendingFetches = new ArrayList<>();
        doAnswer(invocation -> pendingFetches.add(invocation.getArgument(2))).when(fixture.bridgeHandler)
                .fetchImage(any(String.class), any(), any());
        RawType olderImage = new RawType(new byte[] { 1 }, "image/png");
        RawType newerImage = new RawType(new byte[] { 2 }, "image/png");

        fixture.handler.onEntityStateUpdate(fixture.cache(new EntityState(ENTITY_ID, "/api/image_proxy/1",
                Map.of("image_last_updated", new JsonPrimitive("2026-12-21T08:00:00")))));
        fixture.handler.onEntityStateUpdate(fixture.cache(new EntityState(ENTITY_ID, "/api/image_proxy/1",
                Map.of("image_last_updated", new JsonPrimitive("2026-12-21T08:01:00")))));
        // the newer fetch finishes first
        pendingFetches.get(1).accept(newerImage);
        pendingFetches.get(0).accept(olderImage);

        verify(fixture.callback).stateUpdated(fixture.channelUID, newerImage);
        verify(fixture.callback, never()).stateUpdated(fixture.channelUID, olderImage);
    }

    @Test
    void dropsImageOfOlderEqualStateThatCompletesLast() throws ReflectiveOperationException {
        HandlerFixture fixture = new HandlerFixture(ChannelKind.STATE);
        when(fixture.callback.isChannelLinked(fixture.channelUID)).thenReturn(true);
        when(fixture.bridgeHandler.getEntityType(any(EntityState.class))).thenReturn(new ImageEntity());
        List<Consumer<RawType>> pendingFetches = new ArrayList<>();
        doAnswer(invocation -> pendingFetches.add(invocation.getArgument(2))).when(fixture.bridgeHandler)
                .fetchImage(any(String.class), any(), any());
        RawType olderImage = new RawType(new byte[] { 1 }, "image/png");
        RawType newerImage = new RawType(new byte[] { 2 }, "image/png");

        // a camera serving a new frame at the same URL, with unchanged state and attributes
        fixture.handler.onEntityStateUpdate(fixture.cache(new EntityState(ENTITY_ID, "/api/camera_proxy/1", Map.of())));
        fixture.handler.onEntityStateUpdate(fixture.cache(new EntityState(ENTITY_ID, "/api/camera_proxy/1", Map.of())));
        pendingFetches.get(1).accept(newerImage);
        pendingFetches.get(0).accept(olderImage);

        verify(fixture.callback).stateUpdated(fixture.channelUID, newerImage);
        verify(fixture.callback, never()).stateUpdated(fixture.channelUID, olderImage);
    }

    @Test
    void dropsImageForChannelRemappedToAnotherEntity() throws ReflectiveOperationException {
        HandlerFixture fixture = new HandlerFixture(ChannelKind.STATE);
        when(fixture.callback.isChannelLinked(fixture.channelUID)).thenReturn(true);
        when(fixture.bridgeHandler.getEntityType(any(EntityState.class))).thenReturn(new ImageEntity());
        List<Consumer<RawType>> pendingFetches = new ArrayList<>();
        doAnswer(invocation -> pendingFetches.add(invocation.getArgument(2))).when(fixture.bridgeHandler)
                .fetchImage(any(String.class), any(), any());
        RawType image = new RawType(new byte[] { 1 }, "image/png");
        fixture.handler.onEntityStateUpdate(fixture.cache(new EntityState(ENTITY_ID, "/api/image_proxy/1", Map.of())));

        // the channel now belongs to another entity, while the entity remains mapped to another channel
        fixture.mappings.put(ENTITY_ID, Set.of(new ChannelUID(fixture.channelUID.getThingUID(), "other")));
        fixture.mappings.put("image.other", Set.of(fixture.channelUID));
        fixture.restoreMappings();
        pendingFetches.getFirst().accept(image);

        verify(fixture.callback, never()).stateUpdated(fixture.channelUID, image);
    }

    /**
     * Delivers a snapshot like Home Assistant does: as the initial states of the bridge's current subscription.
     */
    private static void sendInitialEntityStates(HassBridgeBridgeHandler bridgeHandler,
            EntityStateCompressedEvent snapshot) {
        try {
            Field field = HassBridgeBridgeHandler.class.getDeclaredField("entitySubscriptionRequestId");
            field.setAccessible(true);
            bridgeHandler.onInitialEntityStates(field.getLong(bridgeHandler), snapshot);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    @Test
    void dropsImageOfEntityRemovedBeforeFetchCompletes() throws ReflectiveOperationException {
        HandlerFixture fixture = new HandlerFixture(ChannelKind.STATE);
        when(fixture.callback.isChannelLinked(fixture.channelUID)).thenReturn(true);
        when(fixture.bridgeHandler.getEntityType(any(EntityState.class))).thenReturn(new ImageEntity());
        List<Consumer<RawType>> pendingFetches = new ArrayList<>();
        doAnswer(invocation -> pendingFetches.add(invocation.getArgument(2))).when(fixture.bridgeHandler)
                .fetchImage(any(String.class), any(), any());
        RawType image = new RawType(new byte[] { 1 }, "image/png");
        fixture.handler.onEntityStateUpdate(fixture.cache(new EntityState(ENTITY_ID, "/api/image_proxy/1", Map.of())));

        when(fixture.bridgeHandler.getCachedEntityState(ENTITY_ID)).thenReturn(null);
        fixture.handler.onEntityStatesRemoved();
        pendingFetches.getFirst().accept(image);

        verify(fixture.callback, never()).stateUpdated(fixture.channelUID, image);
    }

    @Test
    void dropsImageForChannelConfiguredForAnotherEntityBeforeMappingIsUpdated() throws ReflectiveOperationException {
        HandlerFixture fixture = new HandlerFixture(ChannelKind.STATE);
        when(fixture.callback.isChannelLinked(fixture.channelUID)).thenReturn(true);
        when(fixture.bridgeHandler.getEntityType(any(EntityState.class))).thenReturn(new ImageEntity());
        List<Consumer<RawType>> pendingFetches = new ArrayList<>();
        doAnswer(invocation -> pendingFetches.add(invocation.getArgument(2))).when(fixture.bridgeHandler)
                .fetchImage(any(String.class), any(), any());
        RawType image = new RawType(new byte[] { 1 }, "image/png");
        fixture.handler.onEntityStateUpdate(fixture.cache(new EntityState(ENTITY_ID, "/api/image_proxy/1", Map.of())));

        // the rebuilt Thing assigns the channel to another entity; the mapping still lists it under the old one
        Configuration configuration = new Configuration();
        configuration.put(HassBridgeDeviceHandler.CONFIG_ENTITY_ID, "image.other");
        ((ThingImpl) fixture.thing).setChannels(List.of(ChannelBuilder.create(fixture.channelUID)
                .withKind(ChannelKind.STATE).withConfiguration(configuration).build()));
        pendingFetches.getFirst().accept(image);

        verify(fixture.callback, never()).stateUpdated(fixture.channelUID, image);
    }

    private static final class HandlerFixture {
        private final Thing thing;
        private final ChannelUID channelUID;
        private final EntityState entityState = new EntityState(ENTITY_ID, "event",
                Map.of("event_type", new JsonPrimitive("button_pressed")));
        private final ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        private final HassBridgeBridgeHandler bridgeHandler = mock(HassBridgeBridgeHandler.class);
        private final Bridge bridge;
        private final HassBridgeDeviceHandler handler;
        private final Map<String, Set<ChannelUID>> mappings = new HashMap<>();
        private final Field mappingsField;
        private final Object channelStateLock;

        HandlerFixture(ChannelKind channelKind) throws ReflectiveOperationException {
            ThingUID thingUID = new ThingUID(HassBridgeBindingConstants.THING_TYPE_DEVICE, "test_device");
            ThingUID bridgeUID = new ThingUID(HassBridgeBindingConstants.THING_TYPE_BRIDGE, "test_server");
            channelUID = new ChannelUID(thingUID, "event");
            Configuration channelConfiguration = new Configuration();
            channelConfiguration.put(HassBridgeDeviceHandler.CONFIG_ENTITY_ID, ENTITY_ID);
            Channel channel = ChannelBuilder.create(channelUID).withKind(channelKind)
                    .withConfiguration(channelConfiguration).build();
            thing = ThingBuilder.create(HassBridgeBindingConstants.THING_TYPE_DEVICE, thingUID).withBridge(bridgeUID)
                    .withChannel(channel).build();
            thing.setStatusInfo(ThingStatusInfoBuilder.create(ThingStatus.INITIALIZING).build());

            bridge = mock(Bridge.class);
            when(bridge.getUID()).thenReturn(bridgeUID);
            when(callback.getBridge(bridgeUID)).thenReturn(bridge);
            when(bridge.getHandler()).thenReturn(bridgeHandler);
            when(bridgeHandler.isEntityStateSnapshotComplete()).thenReturn(true);
            when(callback.isChannelLinked(channelUID)).thenReturn(false);
            when(bridgeHandler.getEntityType(entityState)).thenReturn(new EventEntity());

            handler = new HassBridgeDeviceHandler(thing, mock(HassBridgeDynamicStateDescriptionProvider.class),
                    mock(HassBridgeDynamicCommandDescriptionProvider.class));
            handler.setCallback(callback);

            Field channelsInitialized = HassBridgeDeviceHandler.class.getDeclaredField("channelsInitialized");
            channelsInitialized.setAccessible(true);
            channelsInitialized.setBoolean(handler, true);

            mappings.put(ENTITY_ID, Set.of(channelUID));
            mappingsField = HassBridgeDeviceHandler.class.getDeclaredField("entityToChannelsMap");
            mappingsField.setAccessible(true);
            restoreMappings();

            Field lockField = HassBridgeDeviceHandler.class.getDeclaredField("channelStateLock");
            lockField.setAccessible(true);
            channelStateLock = Objects.requireNonNull(lockField.get(handler));
        }

        void restoreMappings() throws ReflectiveOperationException {
            mappingsField.set(handler, mappings);
        }

        EntityState cache(EntityState state) {
            when(bridgeHandler.getCachedEntityState(state.entityId())).thenReturn(state);
            return state;
        }
    }
}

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
package org.openhab.binding.lutron.internal.handler;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.List;
import java.util.Map;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.Channel;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingTypeUID;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.thing.binding.builder.ChannelBuilder;
import org.openhab.core.thing.binding.builder.ThingBuilder;
import org.openhab.core.types.RefreshType;
import org.openhab.core.types.UnDefType;

/**
 * Tests the LEAP button mapping of {@link PicoKeypadHandler}.
 *
 * @author Christopher Smith - Initial contribution
 */
@NonNullByDefault
public class PicoKeypadHandlerTest {

    private static final ThingUID BRIDGE_UID = new ThingUID("lutron", "bridge", "test");
    private static final ThingUID PICO_UID = new ThingUID("lutron", "pico", "test");
    private static final ChannelUID LOW_BATTERY = new ChannelUID(PICO_UID, "lowBattery");

    @Test
    public void leapButtonMapIsClearedWhenThePicoMovesToAnIpBridge() {
        Thing thing = ThingBuilder.create(new ThingTypeUID("lutron", "pico"), new ThingUID("lutron", "pico", "test"))
                .withBridge(BRIDGE_UID).withConfiguration(new Configuration(Map.of("integrationId", 2))).build();
        Bridge bridge = mock(Bridge.class);
        ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        when(callback.getBridge(BRIDGE_UID)).thenReturn(bridge);
        PicoKeypadHandler handler = new PicoKeypadHandler(thing);
        handler.setCallback(callback);

        when(bridge.getHandler()).thenReturn(mock(LeapBridgeHandler.class));
        handler.configureComponents("3BRL");
        assertNotNull(handler.leapButtonInverseMap);

        when(bridge.getHandler()).thenReturn(mock(IPBridgeHandler.class));
        handler.configureComponents("3BRL");
        assertNull(handler.leapButtonInverseMap);
    }

    @Test
    public void lowBatteryChannelExistsOnlyOnACasetaBridge() {
        Bridge bridge = mock(Bridge.class);
        PicoKeypadHandler handler = createHandler(bridge, mock(ThingHandlerCallback.class));
        LeapBridgeHandler leapBridge = mock(LeapBridgeHandler.class);
        when(bridge.getHandler()).thenReturn(leapBridge);

        when(leapBridge.reportsBatteryLevels()).thenReturn(true);
        List<Channel> channels = handler.extraChannels();
        assertEquals(1, channels.size());
        assertEquals(LOW_BATTERY, channels.get(0).getUID());
        assertEquals("system:low-battery", String.valueOf(channels.get(0).getChannelTypeUID()));

        when(leapBridge.reportsBatteryLevels()).thenReturn(false);
        assertTrue(handler.extraChannels().isEmpty());

        when(bridge.getHandler()).thenReturn(mock(IPBridgeHandler.class));
        assertTrue(handler.extraChannels().isEmpty());
    }

    @Test
    public void lowBatteryChannelStaysAsItIsUntilTheSystemTypeIsKnown() {
        Bridge bridge = mock(Bridge.class);
        LeapBridgeHandler leapBridge = mock(LeapBridgeHandler.class);
        when(leapBridge.reportsBatteryLevels()).thenReturn(null);
        when(bridge.getHandler()).thenReturn(leapBridge);

        assertTrue(createHandler(bridge, mock(ThingHandlerCallback.class)).extraChannels().isEmpty());

        Thing withChannel = ThingBuilder.create(new ThingTypeUID("lutron", "pico"), PICO_UID).withBridge(BRIDGE_UID)
                .withConfiguration(new Configuration(Map.of("integrationId", 2)))
                .withChannel(ChannelBuilder.create(LOW_BATTERY, "Switch").build()).build();
        ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        when(callback.getBridge(BRIDGE_UID)).thenReturn(bridge);
        PicoKeypadHandler handler = new PicoKeypadHandler(withChannel);
        handler.setCallback(callback);
        assertEquals(1, handler.extraChannels().size());
    }

    @Test
    public void lowBatteryChannelIsAddedOnceTheBridgeFindsACasetaSystem() {
        Bridge bridge = mock(Bridge.class);
        ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        PicoKeypadHandler handler = createHandler(bridge, callback);
        LeapBridgeHandler leapBridge = mock(LeapBridgeHandler.class);
        when(bridge.getHandler()).thenReturn(leapBridge);
        when(leapBridge.reportsBatteryLevels()).thenReturn(true);

        handler.initDeviceState();

        ArgumentCaptor<Thing> updated = ArgumentCaptor.forClass(Thing.class);
        verify(callback).thingUpdated(updated.capture());
        assertNotNull(updated.getValue().getChannel(LOW_BATTERY.getId()));
    }

    @Test
    public void batteryLevelSetsLowBatteryChannel() {
        ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        PicoKeypadHandler handler = createHandler(mock(Bridge.class), callback);

        handler.handleBatteryLevel("Low");
        verify(callback).stateUpdated(LOW_BATTERY, OnOffType.ON);
        handler.handleBatteryLevel("Good");
        verify(callback).stateUpdated(LOW_BATTERY, OnOffType.OFF);
        handler.handleBatteryLevel("Unknown");
        verify(callback).stateUpdated(LOW_BATTERY, UnDefType.UNDEF);
    }

    @Test
    public void refreshUsesTheLevelTheBridgeLastReported() {
        Bridge bridge = mock(Bridge.class);
        ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        PicoKeypadHandler handler = createHandler(bridge, callback);
        LeapBridgeHandler leapBridge = mock(LeapBridgeHandler.class);
        when(leapBridge.getBatteryLevel(anyInt())).thenReturn("Low");
        when(bridge.getHandler()).thenReturn(leapBridge);

        handler.handleCommand(LOW_BATTERY, RefreshType.REFRESH);
        verify(callback).stateUpdated(LOW_BATTERY, OnOffType.ON);

        handler.channelLinked(LOW_BATTERY);
        verify(callback, times(2)).stateUpdated(LOW_BATTERY, OnOffType.ON);
    }

    private static PicoKeypadHandler createHandler(Bridge bridge, ThingHandlerCallback callback) {
        Thing thing = ThingBuilder.create(new ThingTypeUID("lutron", "pico"), PICO_UID).withBridge(BRIDGE_UID)
                .withConfiguration(new Configuration(Map.of("integrationId", 2))).build();
        when(callback.getBridge(BRIDGE_UID)).thenReturn(bridge);
        PicoKeypadHandler handler = new PicoKeypadHandler(thing);
        handler.setCallback(callback);
        return handler;
    }
}

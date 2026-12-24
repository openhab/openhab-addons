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
import org.openhab.binding.lutron.internal.handler.LeapBridgeHandler.KeypadButton;
import org.openhab.binding.lutron.internal.protocol.LutronCommandNew;
import org.openhab.binding.lutron.internal.protocol.leap.Request;
import org.openhab.binding.lutron.internal.protocol.lip.LutronCommandType;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.Channel;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.ThingTypeUID;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.thing.binding.builder.ChannelBuilder;
import org.openhab.core.thing.binding.builder.ThingBuilder;

/**
 * Tests that {@link LeapKeypadHandler} takes its buttons and LEDs from the processor.
 *
 * @author Christopher Smith - Initial contribution
 */
@NonNullByDefault
class LeapKeypadHandlerTest {
    private static final ThingUID BRIDGE_UID = new ThingUID("lutron", "leapbridge", "test");
    private static final ThingUID KEYPAD_UID = new ThingUID("lutron", "leapkeypad", "test");
    private static final ChannelUID LED1 = new ChannelUID(KEYPAD_UID, "led1");

    private final LeapBridgeHandler leapBridge = mock(LeapBridgeHandler.class);
    private final ThingHandlerCallback callback = mock(ThingHandlerCallback.class);

    @Test
    void channelsComeFromTheButtonsTheProcessorReports() {
        createHandler();

        List<String> ids = thing().getChannels().stream().map(channel -> channel.getUID().getId()).toList();
        assertEquals(List.of("button1", "button2", "led1"), ids);
        Channel button1 = thing().getChannel("button1");
        assertNotNull(button1);
        assertEquals("Welcome", button1.getLabel());
    }

    @Test
    void ledStatusSetsTheLedChannel() {
        LeapKeypadHandler handler = createHandler();

        handler.handleUpdate(LutronCommandType.DEVICE, "1", "9", "1");
        verify(callback).stateUpdated(LED1, OnOffType.ON);
        handler.handleUpdate(LutronCommandType.DEVICE, "1", "9", "0");
        verify(callback).stateUpdated(LED1, OnOffType.OFF);
    }

    @Test
    void ledCommandUpdatesTheLed() {
        LeapKeypadHandler handler = createHandler();
        when(leapBridge.getLed(12, 1)).thenReturn(1414);
        clearInvocations(leapBridge);

        handler.handleCommand(LED1, OnOffType.ON);

        ArgumentCaptor<LutronCommandNew> sent = ArgumentCaptor.forClass(LutronCommandNew.class);
        verify(leapBridge).sendCommand(sent.capture());
        assertEquals(Request.setLedStatus(1414, true), String.valueOf(sent.getValue().leapCommand(leapBridge, null)));
    }

    @Test
    void channelsAreKeptUntilTheProcessorReportsTheButtons() {
        Thing thing = ThingBuilder.create(new ThingTypeUID("lutron", "leapkeypad"), KEYPAD_UID).withBridge(BRIDGE_UID)
                .withConfiguration(new Configuration(Map.of("integrationId", 12)))
                .withChannel(ChannelBuilder.create(LED1).build()).build();
        Bridge bridge = mock(Bridge.class);
        when(bridge.getHandler()).thenReturn(leapBridge);
        when(callback.getBridge(BRIDGE_UID)).thenReturn(bridge);
        when(leapBridge.getKeypadButtons(12)).thenReturn(List.of());
        LeapKeypadHandler handler = new LeapKeypadHandler(thing);
        handler.setCallback(callback);

        handler.initialize();

        ArgumentCaptor<ThingStatusInfo> status = ArgumentCaptor.forClass(ThingStatusInfo.class);
        verify(callback).statusUpdated(eq(thing), status.capture());
        assertEquals(ThingStatus.UNKNOWN, status.getValue().getStatus());
        verify(callback, after(500).never()).thingUpdated(any());
        // The bridge files the waiting handler under its ID, so the buttons can reach it later
        assertEquals(12, handler.getIntegrationId());
    }

    @Test
    void buttonsDoNotReinitializeAHandlerThatIsNotInitialized() {
        Thing thing = ThingBuilder.create(new ThingTypeUID("lutron", "leapkeypad"), KEYPAD_UID).withBridge(BRIDGE_UID)
                .withConfiguration(new Configuration(Map.of("integrationId", 12))).build();
        Bridge bridge = mock(Bridge.class);
        when(bridge.getHandler()).thenReturn(leapBridge);
        when(callback.getBridge(BRIDGE_UID)).thenReturn(bridge);
        when(leapBridge.getKeypadButtons(12)).thenReturn(List.of(new KeypadButton(1422, "Welcome", 1414)));
        LeapKeypadHandler handler = new LeapKeypadHandler(thing);
        handler.setCallback(callback);

        handler.buttonsChanged();

        verify(callback, after(500).never()).thingUpdated(any());
    }

    @Test
    void buttonsRebuildTheChannelsOfAnInitializedHandler() {
        Thing thing = ThingBuilder.create(new ThingTypeUID("lutron", "leapkeypad"), KEYPAD_UID).withBridge(BRIDGE_UID)
                .withConfiguration(new Configuration(Map.of("integrationId", 12))).build();
        thing.setStatusInfo(new ThingStatusInfo(ThingStatus.UNKNOWN, ThingStatusDetail.NONE, null));
        Bridge bridge = mock(Bridge.class);
        when(bridge.getHandler()).thenReturn(leapBridge);
        when(callback.getBridge(BRIDGE_UID)).thenReturn(bridge);
        when(leapBridge.getKeypadButtons(12)).thenReturn(List.of(new KeypadButton(1422, "Welcome", 1414)));
        LeapKeypadHandler handler = new LeapKeypadHandler(thing);
        handler.setCallback(callback);

        handler.buttonsChanged();

        assertTrue(thing().getChannels().stream().anyMatch(channel -> "button1".equals(channel.getUID().getId())));
    }

    @Test
    void aCasetaBridgeGetsAConfigurationError() {
        Thing thing = ThingBuilder.create(new ThingTypeUID("lutron", "leapkeypad"), KEYPAD_UID).withBridge(BRIDGE_UID)
                .withConfiguration(new Configuration(Map.of("integrationId", 12))).build();
        Bridge bridge = mock(Bridge.class);
        when(bridge.getHandler()).thenReturn(leapBridge);
        when(callback.getBridge(BRIDGE_UID)).thenReturn(bridge);
        when(leapBridge.isKnownNonProcessor()).thenReturn(true);
        LeapKeypadHandler handler = new LeapKeypadHandler(thing);
        handler.setCallback(callback);

        handler.initialize();
        handler.initDeviceState();

        ArgumentCaptor<ThingStatusInfo> status = ArgumentCaptor.forClass(ThingStatusInfo.class);
        verify(callback, times(2)).statusUpdated(eq(thing), status.capture());
        for (ThingStatusInfo info : status.getAllValues()) {
            assertEquals(ThingStatus.OFFLINE, info.getStatus());
            assertEquals(ThingStatusDetail.CONFIGURATION_ERROR, info.getStatusDetail());
        }
        verify(callback, after(500).never()).thingUpdated(any());
    }

    private Thing thing() {
        ArgumentCaptor<Thing> updated = ArgumentCaptor.forClass(Thing.class);
        verify(callback, timeout(5_000).atLeastOnce()).thingUpdated(updated.capture());
        return updated.getValue();
    }

    private LeapKeypadHandler createHandler() {
        Thing thing = ThingBuilder.create(new ThingTypeUID("lutron", "leapkeypad"), KEYPAD_UID).withBridge(BRIDGE_UID)
                .withConfiguration(new Configuration(Map.of("integrationId", 12))).build();
        Bridge bridge = mock(Bridge.class);
        when(bridge.getHandler()).thenReturn(leapBridge);
        when(callback.getBridge(BRIDGE_UID)).thenReturn(bridge);
        when(leapBridge.getKeypadButtons(12))
                .thenReturn(List.of(new KeypadButton(1422, "Welcome", 1414), new KeypadButton(1425, "Off", 0)));
        LeapKeypadHandler handler = new LeapKeypadHandler(thing);
        handler.setCallback(callback);
        handler.initialize();
        thing();
        return handler;
    }
}

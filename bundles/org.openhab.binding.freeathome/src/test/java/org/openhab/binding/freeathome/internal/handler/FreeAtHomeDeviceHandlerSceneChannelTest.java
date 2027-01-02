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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.openhab.binding.freeathome.internal.FreeAtHomeBindingConstants.BRIDGE_TYPE_UID;
import static org.openhab.binding.freeathome.internal.FreeAtHomeBindingConstants.DEVICE_TYPE_UID;
import static org.openhab.binding.freeathome.internal.FreeAtHomeBindingConstants.SCENE_CHANNEL_TYPE_UID;

import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.openhab.binding.freeathome.internal.datamodel.FreeAtHomeDeviceDescription;
import org.openhab.binding.freeathome.internal.type.FreeAtHomeChannelTypeProvider;
import org.openhab.binding.freeathome.internal.util.FreeAtHomeHttpCommunicationException;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.i18n.LocaleProvider;
import org.openhab.core.i18n.TranslationProvider;
import org.openhab.core.library.types.OnOffType;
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
import org.openhab.core.thing.type.ChannelKind;
import org.openhab.core.types.RefreshType;

import com.google.gson.JsonParser;

/**
 * Tests that every scene start triggers the scene channel of a virtual device, and nothing else does.
 *
 * @author Martin Littkovsky - Initial contribution
 */
@NonNullByDefault
public class FreeAtHomeDeviceHandlerSceneChannelTest {

    private static final ThingUID BRIDGE_UID = new ThingUID(BRIDGE_TYPE_UID, "bridge");
    private static final ThingUID DEVICE_UID = new ThingUID(DEVICE_TYPE_UID, "switch");
    private static final String DEVICE_ID = "600000000001";
    private static final String SCENE_EVENT = DEVICE_ID + "/ch0000/idp0003";
    private static final String SECOND_SCENE_EVENT = DEVICE_ID + "/ch0001/idp0003";
    private static final String SWITCH_EVENT = DEVICE_ID + "/ch0000/idp0000";
    private static final ChannelUID SCENE_CHANNEL = new ChannelUID(DEVICE_UID, "ch0000", "scene");
    private static final ChannelUID SECOND_SCENE_CHANNEL = new ChannelUID(DEVICE_UID, "ch0001", "scene");
    private static final ChannelUID SWITCH_CHANNEL = new ChannelUID(DEVICE_UID, "ch0000", "switch-on-off");

    private static final String VIRTUAL = "vdev:installer@example.org";
    private static final String SWITCH_INPUT = "\"idp0000\": { \"pairingID\": 1 }";
    private static final String SWITCH_AND_SCENE_INPUT = SWITCH_INPUT + ", \"idp0003\": { \"pairingID\": 4 }";

    private @NonNullByDefault({}) Bridge bridge;
    private @NonNullByDefault({}) FreeAtHomeBridgeHandler bridgeHandler;
    private @NonNullByDefault({}) LocaleProvider localeProvider;
    private @NonNullByDefault({}) FreeAtHomeChannelTypeProvider channelTypeProvider;
    private @NonNullByDefault({}) TranslationProvider i18nProvider;
    private @NonNullByDefault({}) ThingHandlerCallback callback;
    private @NonNullByDefault({}) FreeAtHomeDeviceHandler handler;

    @BeforeEach
    public void setUp() {
        bridgeHandler = mock(FreeAtHomeBridgeHandler.class);

        bridge = mock(Bridge.class);
        when(bridge.getStatus()).thenReturn(ThingStatus.ONLINE);
        when(bridge.getHandler()).thenReturn(bridgeHandler);

        callback = mock(ThingHandlerCallback.class);
        when(callback.getBridge(BRIDGE_UID)).thenReturn(bridge);

        localeProvider = mock(LocaleProvider.class);
        when(localeProvider.getLocale()).thenReturn(Locale.GERMAN);

        channelTypeProvider = mock(FreeAtHomeChannelTypeProvider.class);
        i18nProvider = mock(TranslationProvider.class);
    }

    private static String switchChannel(String channelId, String inputs) {
        return """
                "%s": { "functionID": "7", "displayName": "Switch",
                "inputs": { %s }, "outputs": { "odp0000": { "pairingID": 256 } } }
                """.formatted(channelId, inputs);
    }

    private void initialize(String interfaceName, String inputs, List<Channel> existingChannels)
            throws FreeAtHomeHttpCommunicationException {
        initializeChannels(interfaceName, switchChannel("ch0000", inputs), existingChannels);
    }

    private void initializeChannels(String interfaceName, String channels, List<Channel> existingChannels)
            throws FreeAtHomeHttpCommunicationException {
        FreeAtHomeDeviceDescription description = new FreeAtHomeDeviceDescription(JsonParser.parseString("""
                { "%s": { "interface": "%s", "displayName": "device", "channels": { %s } } }
                """.formatted(DEVICE_ID, interfaceName, channels)).getAsJsonObject(), DEVICE_ID);
        when(bridgeHandler.getFreeatHomeDeviceDescription(DEVICE_ID)).thenReturn(description);

        Thing thing = ThingBuilder.create(DEVICE_TYPE_UID, DEVICE_UID).withBridge(BRIDGE_UID)
                .withConfiguration(new Configuration(Map.of("deviceId", DEVICE_ID))).withChannels(existingChannels)
                .build();

        handler = new FreeAtHomeDeviceHandler(thing, channelTypeProvider, i18nProvider, localeProvider);
        handler.setCallback(callback);
        handler.initializeDevice(handler.currentInitializationGeneration());
    }

    private void verifyTriggered(int count, String sceneNumber) {
        verify(callback, times(count)).channelTriggered(handler.getThing(), SCENE_CHANNEL, sceneNumber);
    }

    @SuppressWarnings("null")
    private void verifyNeverTriggered() {
        verify(callback, never()).channelTriggered(any(), any(), any());
    }

    @Test
    public void virtualSwitchGetsATriggerChannelNextToItsState() throws FreeAtHomeHttpCommunicationException {
        initialize(VIRTUAL, SWITCH_AND_SCENE_INPUT, List.of());

        Channel channel = handler.getThing().getChannel(SCENE_CHANNEL);

        assertNotNull(channel);
        assertEquals(ChannelKind.TRIGGER, channel.getKind());
        assertEquals(SCENE_CHANNEL_TYPE_UID, channel.getChannelTypeUID());
        assertNotNull(handler.getThing().getChannel(SWITCH_CHANNEL));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = { VIRTUAL + "|" + SWITCH_INPUT, "TP|" + SWITCH_AND_SCENE_INPUT })
    public void deviceWithoutSceneInputOrPhysicalDeviceGetsNoSceneChannel(String interfaceName, String inputs)
            throws FreeAtHomeHttpCommunicationException {
        initialize(interfaceName, inputs, List.of());

        handler.onDeviceStateChanged(SCENE_EVENT, "4");

        assertNull(handler.getThing().getChannel(SCENE_CHANNEL));
        verifyNeverTriggered();
    }

    @Test
    public void existingThingGetsTheSceneChannelOnce() throws FreeAtHomeHttpCommunicationException {
        initialize(VIRTUAL, SWITCH_AND_SCENE_INPUT, List.of(ChannelBuilder.create(SWITCH_CHANNEL).build()));
        handler.initializeDevice(handler.currentInitializationGeneration());

        handler.onDeviceStateChanged(SCENE_EVENT, "4");

        assertEquals(List.of(SWITCH_CHANNEL, SCENE_CHANNEL),
                handler.getThing().getChannels().stream().map(Channel::getUID).toList());
        verify(callback).thingUpdated(any());
        verifyTriggered(1, "4");
    }

    @Test
    public void sceneChannelOfAnEarlierStartTriggersWithoutAThingUpdate() throws FreeAtHomeHttpCommunicationException {
        initialize(VIRTUAL, SWITCH_AND_SCENE_INPUT, List.of(ChannelBuilder.create(SWITCH_CHANNEL).build(),
                ChannelBuilder.create(SCENE_CHANNEL).withKind(ChannelKind.TRIGGER).build()));

        handler.onDeviceStateChanged(SCENE_EVENT, "4");

        verifyTriggered(1, "4");
        verify(callback, never()).thingUpdated(handler.getThing());
    }

    @Test
    public void eachChannelWithASceneInputTriggersOnlyItsOwn() throws FreeAtHomeHttpCommunicationException {
        initializeChannels(VIRTUAL,
                switchChannel("ch0000", SWITCH_AND_SCENE_INPUT) + "," + switchChannel("ch0001", SWITCH_AND_SCENE_INPUT),
                List.of());

        handler.onDeviceStateChanged(SCENE_EVENT, "4");
        verify(callback).channelTriggered(handler.getThing(), SCENE_CHANNEL, "4");
        verify(callback, never()).channelTriggered(handler.getThing(), SECOND_SCENE_CHANNEL, "4");

        handler.onDeviceStateChanged(SECOND_SCENE_EVENT, "5");
        verify(callback).channelTriggered(handler.getThing(), SECOND_SCENE_CHANNEL, "5");
        verify(callback, never()).channelTriggered(handler.getThing(), SCENE_CHANNEL, "5");
    }

    @Test
    public void sameSceneStartedThreeTimesTriggersThreeTimes() throws FreeAtHomeHttpCommunicationException {
        initialize(VIRTUAL, SWITCH_AND_SCENE_INPUT, List.of());

        handler.onDeviceStateChanged(SCENE_EVENT, "4");
        handler.onDeviceStateChanged(SCENE_EVENT, "4");
        handler.onDeviceStateChanged(SCENE_EVENT, "4");

        verifyTriggered(3, "4");
    }

    @Test
    public void switchingChangesTheStateWithoutATrigger() throws FreeAtHomeHttpCommunicationException {
        initialize(VIRTUAL, SWITCH_AND_SCENE_INPUT, List.of());

        handler.onDeviceStateChanged(SWITCH_EVENT, "1");

        verify(callback).stateUpdated(SWITCH_CHANNEL, OnOffType.ON);
        verifyNeverTriggered();
    }

    @Test
    public void sceneNumberWithDecimalsTriggers() throws FreeAtHomeHttpCommunicationException {
        initialize(VIRTUAL, SWITCH_AND_SCENE_INPUT, List.of());

        handler.onDeviceStateChanged(SCENE_EVENT, "4.0");

        verifyTriggered(1, "4.0");
    }

    @ParameterizedTest
    @ValueSource(strings = { "", "invalid", "-1", "0,1" })
    public void valueThatIsNoSceneNumberDoesNotTrigger(String value) throws FreeAtHomeHttpCommunicationException {
        initialize(VIRTUAL, SWITCH_AND_SCENE_INPUT, List.of());

        handler.onDeviceStateChanged(SCENE_EVENT, value);

        verifyNeverTriggered();
    }

    @Test
    public void storedSceneNumberIsNeitherReadNorTriggered() throws FreeAtHomeHttpCommunicationException {
        when(callback.isChannelLinked(any())).thenReturn(true);
        when(bridgeHandler.getDatapoint(any(), any(), any())).thenReturn("4");

        initialize(VIRTUAL, SWITCH_AND_SCENE_INPUT, List.of());
        handler.handleCommand(SCENE_CHANNEL, RefreshType.REFRESH);

        verify(bridgeHandler, never()).getDatapoint(DEVICE_ID, "ch0000", "idp0003");
        verifyNeverTriggered();
        verify(callback, never()).statusUpdated(handler.getThing(), new ThingStatusInfo(ThingStatus.OFFLINE,
                ThingStatusDetail.CONFIGURATION_ERROR, "@text/conf-error.invalid-deviceconfig"));
    }
}

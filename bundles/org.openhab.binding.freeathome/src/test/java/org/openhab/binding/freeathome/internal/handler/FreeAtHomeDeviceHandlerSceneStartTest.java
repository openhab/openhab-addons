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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.openhab.binding.freeathome.internal.FreeAtHomeBindingConstants.BRIDGE_TYPE_UID;
import static org.openhab.binding.freeathome.internal.FreeAtHomeBindingConstants.DEVICE_TYPE_UID;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.openhab.binding.freeathome.internal.datamodel.FreeAtHomeDeviceDescription;
import org.openhab.binding.freeathome.internal.type.FreeAtHomeChannelTypeProvider;
import org.openhab.binding.freeathome.internal.util.FreeAtHomeHttpCommunicationException;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.i18n.LocaleProvider;
import org.openhab.core.i18n.TranslationProvider;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.StopMoveType;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.Channel;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.thing.binding.builder.ChannelBuilder;
import org.openhab.core.thing.binding.builder.ThingBuilder;
import org.openhab.core.thing.type.AutoUpdatePolicy;
import org.openhab.core.thing.type.ChannelType;
import org.openhab.core.thing.type.ChannelTypeUID;
import org.openhab.core.types.Command;
import org.openhab.core.types.RefreshType;
import org.openhab.core.types.StateDescription;

import com.google.gson.JsonParser;

/**
 * Tests that ON starts a scene, and nothing else does.
 *
 * @author Martin Littkovsky - Initial contribution
 */
@NonNullByDefault
public class FreeAtHomeDeviceHandlerSceneStartTest {

    private static final ThingUID BRIDGE_UID = new ThingUID(BRIDGE_TYPE_UID, "bridge");
    private static final ThingUID DEVICE_UID = new ThingUID(DEVICE_TYPE_UID, "scene");
    private static final String SCENE_ID = "FFFF48000004";
    private static final String OTHER_DEVICE_ID = "ABB700000004";
    private static final ChannelUID SCENE_CHANNEL = new ChannelUID(DEVICE_UID, "ch0000", "scene-control");
    private static final ChannelTypeUID READ_ONLY_TYPE = new ChannelTypeUID("freeathome", "boolean-ro");
    private static final ChannelTypeUID COMMAND_TYPE = new ChannelTypeUID("freeathome", "boolean");

    private @NonNullByDefault({}) Bridge bridge;
    private @NonNullByDefault({}) FreeAtHomeBridgeHandler bridgeHandler;
    private @NonNullByDefault({}) LocaleProvider localeProvider;
    private @NonNullByDefault({}) FreeAtHomeChannelTypeProvider channelTypeProvider;
    private @NonNullByDefault({}) TranslationProvider i18nProvider;
    private @NonNullByDefault({}) ThingHandlerCallback callback;
    private @NonNullByDefault({}) FreeAtHomeDeviceHandler handler;
    private String interfaceType = "";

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

    private void initializeScene(String functionId, List<Channel> existingChannels)
            throws FreeAtHomeHttpCommunicationException {
        initializeDevice(SCENE_ID, functionId, existingChannels);
    }

    private void initializeDevice(String deviceId, String functionId, List<Channel> existingChannels)
            throws FreeAtHomeHttpCommunicationException {
        FreeAtHomeDeviceDescription description = new FreeAtHomeDeviceDescription(JsonParser.parseString("""
                { "%s": { "displayName": "Morning", "interface": "%s", "channels": { "ch0000": { "functionID": "%s",
                "displayName": "Morning", "inputs": {}, "outputs": { "odp0000": { "pairingID": 4 } } } } } }
                """.formatted(deviceId, interfaceType, functionId)).getAsJsonObject(), deviceId);
        when(bridgeHandler.getFreeatHomeDeviceDescription(deviceId)).thenReturn(description);

        Thing thing = ThingBuilder.create(DEVICE_TYPE_UID, DEVICE_UID).withBridge(BRIDGE_UID)
                .withConfiguration(new Configuration(Map.of("deviceId", deviceId))).withChannels(existingChannels)
                .build();

        handler = new FreeAtHomeDeviceHandler(thing, channelTypeProvider, i18nProvider, localeProvider);
        handler.setCallback(callback);
        handler.initializeDevice(handler.currentInitializationGeneration());
    }

    private Channel sceneChannel() {
        Channel channel = handler.getThing().getChannel(SCENE_CHANNEL);
        assertNotNull(channel);
        return channel;
    }

    @SuppressWarnings("null")
    private void verifyStarted(int count) throws FreeAtHomeHttpCommunicationException {
        verify(bridgeHandler, times(count)).setDatapoint(SCENE_ID, "ch0000", "odp0000", "1");
        verify(bridgeHandler, times(count)).setDatapoint(any(), any(), any(), any());
    }

    @SuppressWarnings("null")
    private void verifyNothingWritten() throws FreeAtHomeHttpCommunicationException {
        verify(bridgeHandler, never()).setDatapoint(any(), any(), any(), any());
    }

    @SuppressWarnings("null")
    private void verifyNoStatePublished() {
        verify(callback, never()).stateUpdated(eq(SCENE_CHANNEL), any());
    }

    @ParameterizedTest
    @ValueSource(strings = { "4800", "4801", "4804" })
    public void everyOnStartsTheSceneWithoutAState(String functionId) throws FreeAtHomeHttpCommunicationException {
        initializeScene(functionId, List.of());

        handler.handleCommand(SCENE_CHANNEL, OnOffType.ON);
        handler.handleCommand(SCENE_CHANNEL, OnOffType.ON);

        verifyStarted(2);
        verifyNoStatePublished();
    }

    private static Stream<Command> commandsOtherThanOn() {
        return Stream.of(OnOffType.OFF, StopMoveType.STOP, new DecimalType(1));
    }

    @ParameterizedTest
    @MethodSource("commandsOtherThanOn")
    public void otherCommandsAreIgnored(Command command) throws FreeAtHomeHttpCommunicationException {
        initializeScene("4800", List.of());

        handler.handleCommand(SCENE_CHANNEL, command);

        verifyNothingWritten();
        verifyNoStatePublished();
    }

    @Test
    public void nextOnStartsTheSceneAfterAFailedStart() throws FreeAtHomeHttpCommunicationException {
        initializeScene("4800", List.of());
        when(bridgeHandler.setDatapoint(SCENE_ID, "ch0000", "odp0000", "1"))
                .thenThrow(new FreeAtHomeHttpCommunicationException(404, "Not Found")).thenReturn(true);

        handler.handleCommand(SCENE_CHANNEL, OnOffType.ON);
        handler.handleCommand(SCENE_CHANNEL, OnOffType.ON);

        verifyStarted(2);
    }

    @Test
    @SuppressWarnings("null")
    public void sceneThatHasNotBeenReadIsNotStarted() throws FreeAtHomeHttpCommunicationException {
        when(bridge.getStatus()).thenReturn(ThingStatus.OFFLINE);
        initializeScene("4800", List.of());
        clearInvocations(callback);

        handler.handleCommand(SCENE_CHANNEL, OnOffType.ON);

        verifyNothingWritten();
        verify(callback).statusUpdated(any(), argThat(info -> info.getStatus() == ThingStatus.OFFLINE));
    }

    @Test
    public void linkedSceneIsOffFromTheStart() throws FreeAtHomeHttpCommunicationException {
        when(callback.isChannelLinked(SCENE_CHANNEL)).thenReturn(true);

        initializeScene("4800", List.of());

        verify(callback).stateUpdated(SCENE_CHANNEL, OnOffType.OFF);
        verifyNothingWritten();
    }

    @Test
    @SuppressWarnings("null")
    public void refreshReportsOffWithoutReadingTheScene() throws FreeAtHomeHttpCommunicationException {
        initializeScene("4800", List.of());

        handler.handleCommand(SCENE_CHANNEL, RefreshType.REFRESH);

        verify(callback).stateUpdated(SCENE_CHANNEL, OnOffType.OFF);
        verify(bridgeHandler, never()).getDatapoint(any(), any(), any());
        verifyNothingWritten();
    }

    @Test
    @SuppressWarnings("null")
    public void newSceneGetsAChannelThatTakesCommands() throws FreeAtHomeHttpCommunicationException {
        initializeScene("4800", List.of());

        assertEquals(COMMAND_TYPE, sceneChannel().getChannelTypeUID());
        assertEquals(AutoUpdatePolicy.VETO, sceneChannel().getAutoUpdatePolicy());

        ArgumentCaptor<ChannelType> channelType = ArgumentCaptor.forClass(ChannelType.class);
        verify(channelTypeProvider).addChannelType(channelType.capture());
        StateDescription state = channelType.getValue().getState();
        assertNotNull(state);
        assertFalse(state.isReadOnly());
    }

    @Test
    @SuppressWarnings("null")
    public void readOnlyChannelOfAnExistingSceneTakesCommandsAfterOneUpdate()
            throws FreeAtHomeHttpCommunicationException {
        when(i18nProvider.getText(any(), eq("pid-scene-start-text"), any(), any())).thenReturn("ON starts the scene");
        when(i18nProvider.getText(any(), eq("pid-scene-control-text"), any(), any())).thenReturn("Recall a scene");
        Channel storedChannel = ChannelBuilder.create(SCENE_CHANNEL, "Switch").withType(READ_ONLY_TYPE)
                .withLabel("My label").withDescription("(Old name) Recall a scene")
                .withProperties(Map.of("output", "odp0000", "note", "kept")).withAutoUpdatePolicy(AutoUpdatePolicy.VETO)
                .build();
        initializeScene("4800", List.of(storedChannel));
        handler.initializeDevice(handler.currentInitializationGeneration());

        handler.handleCommand(SCENE_CHANNEL, OnOffType.ON);

        assertEquals(1, handler.getThing().getChannels().size());
        assertEquals(COMMAND_TYPE, sceneChannel().getChannelTypeUID());
        assertEquals("My label", sceneChannel().getLabel());
        assertEquals("(Morning) ON starts the scene", sceneChannel().getDescription());
        assertEquals("Switch", sceneChannel().getAcceptedItemType());
        assertEquals(Map.of("input", "odp0000", "output", "odp0000", "note", "kept"), sceneChannel().getProperties());
        assertEquals(AutoUpdatePolicy.VETO, sceneChannel().getAutoUpdatePolicy());
        verify(callback).thingUpdated(any());
        verifyStarted(1);
    }

    @Test
    @SuppressWarnings("null")
    public void editedSceneChannelGetsItsAutoUpdatePolicyBack() throws FreeAtHomeHttpCommunicationException {
        initializeScene("4800", List.of(ChannelBuilder.create(SCENE_CHANNEL, "Switch").withType(COMMAND_TYPE).build()));
        handler.initializeDevice(handler.currentInitializationGeneration());

        assertEquals(AutoUpdatePolicy.VETO, sceneChannel().getAutoUpdatePolicy());
        verify(callback).thingUpdated(any());
    }

    @ParameterizedTest
    @ValueSource(strings = { "boolean-ro", "boolean" })
    public void ownDescriptionOfASceneChannelIsKept(String storedType) throws FreeAtHomeHttpCommunicationException {
        when(i18nProvider.getText(any(), any(), any(), any())).thenReturn("Text of the binding");

        initializeScene("4800", List.of(ChannelBuilder.create(SCENE_CHANNEL, "Switch")
                .withType(new ChannelTypeUID("freeathome", storedType)).withDescription("My description").build()));

        assertEquals(COMMAND_TYPE, sceneChannel().getChannelTypeUID());
        assertEquals(AutoUpdatePolicy.VETO, sceneChannel().getAutoUpdatePolicy());
        assertEquals("My description", sceneChannel().getDescription());
    }

    @Test
    public void sceneFunctionOfAnotherDeviceStaysReadOnly() throws FreeAtHomeHttpCommunicationException {
        initializeDevice(OTHER_DEVICE_ID, "4800", List.of());

        handler.handleCommand(SCENE_CHANNEL, OnOffType.ON);
        handler.handleCommand(SCENE_CHANNEL, OnOffType.OFF);

        assertEquals(READ_ONLY_TYPE, sceneChannel().getChannelTypeUID());
        verifyNothingWritten();
    }

    @Test
    public void existingChannelOfAnotherDeviceKeepsItsType() throws FreeAtHomeHttpCommunicationException {
        initializeDevice(OTHER_DEVICE_ID, "4800",
                List.of(ChannelBuilder.create(SCENE_CHANNEL, "Switch").withType(COMMAND_TYPE).build()));

        assertEquals(COMMAND_TYPE, sceneChannel().getChannelTypeUID());
    }

    @Test
    public void reportedStartOfAVirtualSceneDoesNotStartItAgain() throws FreeAtHomeHttpCommunicationException {
        interfaceType = "vdev:scene";
        initializeScene("4800", List.of());

        handler.handleCommand(SCENE_CHANNEL, OnOffType.ON);
        handler.onDeviceStateChanged(SCENE_ID + "/ch0000/odp0000", "1");
        handler.onSceneTriggered(JsonParser.parseString("""
                { "ch0000": { "outputs": { "odp0000": { "value": "1" } } } }
                """).getAsJsonObject());

        verifyStarted(1);
        verifyNoStatePublished();
    }

    @ParameterizedTest
    @ValueSource(strings = { "0", "1", "2" })
    public void reportedValueOfASceneIsIgnored(String reportedValue) throws FreeAtHomeHttpCommunicationException {
        initializeScene("4800", List.of());

        handler.onDeviceStateChanged(SCENE_ID + "/ch0000/odp0000", reportedValue);

        verifyNoStatePublished();
        verifyNothingWritten();
    }

    @Test
    public void sceneFunctionOfAnotherDeviceStillReportsOn() throws FreeAtHomeHttpCommunicationException {
        initializeDevice(OTHER_DEVICE_ID, "4800", List.of());

        handler.onDeviceStateChanged(OTHER_DEVICE_ID + "/ch0000/odp0000", "1");

        verify(callback).stateUpdated(SCENE_CHANNEL, OnOffType.ON);
    }
}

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
package org.openhab.binding.huesync.internal.handler;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.ArgumentCaptor.forClass;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.http.HttpMethod;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Answers;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.invocation.Invocation;
import org.mockito.junit.jupiter.MockitoExtension;
import org.openhab.binding.huesync.internal.HueSyncConstants;
import org.openhab.binding.huesync.internal.api.dto.device.HueSyncDeviceDetailed;
import org.openhab.binding.huesync.internal.api.dto.device.HueSyncDeviceDetailedWifiInfo;
import org.openhab.binding.huesync.internal.api.dto.execution.HueSyncExecution;
import org.openhab.binding.huesync.internal.api.dto.execution.HueSyncExecutionGame;
import org.openhab.binding.huesync.internal.api.dto.execution.HueSyncExecutionMusic;
import org.openhab.binding.huesync.internal.api.dto.execution.HueSyncExecutionVideo;
import org.openhab.binding.huesync.internal.config.HueSyncConfiguration;
import org.openhab.binding.huesync.internal.connection.HueSyncConnection;
import org.openhab.binding.huesync.internal.connection.HueSyncDeviceConnection;
import org.openhab.binding.huesync.internal.exceptions.HueSyncConnectionException;
import org.openhab.binding.huesync.internal.handler.tasks.HueSyncUpdateTaskResult;
import org.openhab.binding.huesync.internal.types.HueSyncExceptionHandler;
import org.openhab.core.io.net.http.HttpClientFactory;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.IncreaseDecreaseType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.PercentType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.library.unit.Units;
import org.openhab.core.thing.Channel;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.BaseThingHandler;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.types.Command;
import org.openhab.core.types.RefreshType;
import org.openhab.core.types.UnDefType;

/**
 * Regression tests for {@link HueSyncHandler}.
 *
 * <p>
 * Verifies the safe Optional handling introduced by Issue #19079:
 * <ul>
 * <li>dispose() does not throw NoSuchElementException when connection is empty</li>
 * <li>Handler lifecycle is safe against concurrent state changes</li>
 * </ul>
 *
 * @author Patrik Gfeller - Initial contribution
 * @author Patrik Gfeller - Issue #19079, Regression tests
 * @author Holger Friedrich - Tests for reconnect loop and connection leaks
 * @author Rouven Weiler - Added tests for device information and command channel state transitions
 */
@NonNullByDefault
@ExtendWith(MockitoExtension.class)
public class HueSyncHandlerTest {

    @SuppressWarnings("null")
    @Mock
    private @Nullable Thing thing;

    @SuppressWarnings("null")
    @Mock
    private @Nullable HttpClientFactory httpClientFactory;

    @SuppressWarnings("null")
    @Mock
    private @Nullable ThingHandlerCallback callback;
    private @Nullable HueSyncHandler handler;

    @SuppressWarnings("null")
    @Mock
    private @Nullable ScheduledExecutorService mockScheduler;

    @BeforeEach
    void setup() {
        when(httpClientFactory.getCommonHttpClient())
                .thenReturn(org.mockito.Mockito.mock(org.eclipse.jetty.client.HttpClient.class));
        handler = new HueSyncHandler(Objects.requireNonNull(thing), Objects.requireNonNull(httpClientFactory));
        Objects.requireNonNull(handler).setCallback(callback);
    }

    @Test
    @DisplayName("dispose() should not throw NoSuchElementException when connection is empty")
    void disposeWithEmptyConnection() {
        assertDoesNotThrow(Objects.requireNonNull(handler)::dispose);
    }

    @Test
    @DisplayName("Multiple successive dispose() calls should be safe")
    void multipleSuccessiveDisposeCalls() {
        HueSyncHandler h = Objects.requireNonNull(handler);
        assertDoesNotThrow(() -> {
            h.dispose();
            h.dispose();
        });
    }

    @Test
    @DisplayName("Initialize and dispose sequence should work correctly")
    void initializeAndDisposeSequence() {
        HueSyncHandler h = Objects.requireNonNull(handler);
        when(thing.getUID()).thenReturn(new ThingUID("huesync", "box", "test"));
        assertDoesNotThrow(() -> {
            h.initialize();
            h.dispose();
        });
    }

    @Test
    @DisplayName("handleUpdate with null DTO fields should set thing OFFLINE and trigger recovery")
    void handleUpdateWithNullDtoFieldsSetsThingOffline() throws Exception {
        // Arrange: inject a mock scheduler so exceptionHandler.handle() can call scheduler.execute()
        ScheduledExecutorService mockScheduler = this.mockScheduler;
        Field schedulerField = BaseThingHandler.class.getDeclaredField("scheduler");
        schedulerField.setAccessible(true);
        schedulerField.set(handler, mockScheduler);

        when(Objects.requireNonNull(thing).getUID()).thenReturn(new ThingUID("huesync", "box", "test"));

        // Act: invoke private handleUpdate with an all-null result (simulates connection returning
        // null for device info — possible when device becomes unregistered mid-poll)
        Method handleUpdate = HueSyncHandler.class.getDeclaredMethod("handleUpdate", HueSyncUpdateTaskResult.class);
        handleUpdate.setAccessible(true);
        handleUpdate.invoke(Objects.requireNonNull(handler), new HueSyncUpdateTaskResult());

        // Assert: thing must have been set OFFLINE so the recovery path can trigger re-init
        ArgumentCaptor<ThingStatusInfo> captor = forClass(ThingStatusInfo.class);
        verify(Objects.requireNonNull(thing)).setStatusInfo(captor.capture());
        assertThat(captor.getValue().getStatus(), is(ThingStatus.OFFLINE));
    }

    @Test
    @DisplayName("Device information is published to the new information channels")
    void deviceInformationUpdatesNewChannels() throws Exception {
        HueSyncHandler h = Objects.requireNonNull(handler);
        var thingUID = new ThingUID("huesync", "box", "test");
        when(Objects.requireNonNull(thing).getUID()).thenReturn(thingUID);

        HueSyncDeviceDetailed device = new HueSyncDeviceDetailed();
        device.name = "Sync Box";
        device.deviceType = "huesyncbox";
        device.uniqueId = "AABBCCDDEEFF";
        device.apiLevel = 7;
        device.wifiState = "lan";
        device.wifi = new HueSyncDeviceDetailedWifiInfo();
        device.wifi.ssid = "Test Network";
        device.wifi.strength = 4;
        device.ipAddress = "192.0.2.10";

        Method update = HueSyncHandler.class.getDeclaredMethod("updateDeviceInformation", HueSyncDeviceDetailed.class);
        update.setAccessible(true);
        update.invoke(h, device);

        var thingCallback = Objects.requireNonNull(callback);
        verify(thingCallback).stateUpdated(new ChannelUID(thingUID, HueSyncConstants.CHANNELS.DEVICE.INFORMATION.NAME),
                new StringType("Sync Box"));
        verify(thingCallback).stateUpdated(new ChannelUID(thingUID, HueSyncConstants.CHANNELS.DEVICE.INFORMATION.TYPE),
                new StringType("huesyncbox"));
        verify(thingCallback).stateUpdated(
                new ChannelUID(thingUID, HueSyncConstants.CHANNELS.DEVICE.INFORMATION.UNIQUEID),
                new StringType("AABBCCDDEEFF"));
        verify(thingCallback).stateUpdated(
                new ChannelUID(thingUID, HueSyncConstants.CHANNELS.DEVICE.INFORMATION.APILEVEL), new StringType("7"));
        verify(thingCallback).stateUpdated(
                new ChannelUID(thingUID, HueSyncConstants.CHANNELS.DEVICE.INFORMATION.WIFISTATE),
                new StringType("lan"));
        verify(thingCallback).stateUpdated(
                new ChannelUID(thingUID, HueSyncConstants.CHANNELS.DEVICE.INFORMATION.WIFI.STRENGTH),
                new DecimalType(4));
        verify(thingCallback).stateUpdated(
                new ChannelUID(thingUID, HueSyncConstants.CHANNELS.DEVICE.INFORMATION.IPADDRESS),
                new StringType("192.0.2.10"));
    }

    @Test
    @DisplayName("Execution information updates new channels and preserves existing channel IDs")
    void executionInformationUpdatesNewChannelsWithoutRenamingExistingChannels() throws Exception {
        HueSyncHandler h = Objects.requireNonNull(handler);
        var thingUID = new ThingUID("huesync", "box", "test");
        when(Objects.requireNonNull(thing).getUID()).thenReturn(thingUID);

        HueSyncExecution execution = new HueSyncExecution();
        execution.setMode("game");
        execution.syncActive = true;
        execution.hdmiActive = true;
        execution.brightness = 125;
        execution.hdmiSource = "input1";
        HueSyncExecutionGame game = new HueSyncExecutionGame();
        game.intensity = "high";
        game.backgroundLighting = true;
        execution.game = game;
        HueSyncExecutionMusic music = new HueSyncExecutionMusic();
        music.intensity = "moderate";
        music.palette = "happyCalm";
        execution.music = music;
        HueSyncExecutionVideo video = new HueSyncExecutionVideo();
        video.intensity = "subtle";
        video.backgroundLighting = false;
        execution.video = video;

        Method update = HueSyncHandler.class.getDeclaredMethod("updateExecutionInformation", HueSyncExecution.class);
        update.setAccessible(true);
        update.invoke(h, execution);

        var thingCallback = Objects.requireNonNull(callback);
        verify(thingCallback).stateUpdated(new ChannelUID(thingUID, HueSyncConstants.CHANNELS.COMMANDS.POWER),
                OnOffType.ON);
        verify(thingCallback, never()).stateUpdated(
                org.mockito.ArgumentMatchers.eq(new ChannelUID(thingUID, HueSyncConstants.CHANNELS.COMMANDS.INTENSITY)),
                any());
        verify(thingCallback, never()).stateUpdated(
                new ChannelUID(thingUID, HueSyncConstants.CHANNELS.COMMANDS.BRIGHTNESS_DIMMER), OnOffType.ON);
        verify(thingCallback).stateUpdated(
                new ChannelUID(thingUID, HueSyncConstants.CHANNELS.COMMANDS.BRIGHTNESS_DIMMER), new PercentType(63));
        verify(thingCallback).stateUpdated(new ChannelUID(thingUID, HueSyncConstants.CHANNELS.COMMANDS.GAME.INTENSITY),
                new StringType("high"));
        verify(thingCallback).stateUpdated(
                new ChannelUID(thingUID, HueSyncConstants.CHANNELS.COMMANDS.GAME.BACKGROUNDLIGHTING), OnOffType.ON);
        verify(thingCallback).stateUpdated(new ChannelUID(thingUID, HueSyncConstants.CHANNELS.COMMANDS.MUSIC.INTENSITY),
                new StringType("moderate"));
        verify(thingCallback).stateUpdated(new ChannelUID(thingUID, HueSyncConstants.CHANNELS.COMMANDS.MUSIC.PALETTE),
                new StringType("happyCalm"));
        verify(thingCallback).stateUpdated(new ChannelUID(thingUID, HueSyncConstants.CHANNELS.COMMANDS.VIDEO.INTENSITY),
                new StringType("subtle"));
        verify(thingCallback).stateUpdated(
                new ChannelUID(thingUID, HueSyncConstants.CHANNELS.COMMANDS.VIDEO.BACKGROUNDLIGHTING), OnOffType.OFF);
        verify(thingCallback).stateUpdated(new ChannelUID(thingUID, HueSyncConstants.CHANNELS.COMMANDS.SYNCACTIVE),
                OnOffType.ON);
        verify(thingCallback).stateUpdated(new ChannelUID(thingUID, HueSyncConstants.CHANNELS.COMMANDS.HDMIACTIVE),
                OnOffType.ON);
        verify(thingCallback).stateUpdated(new ChannelUID(thingUID, HueSyncConstants.CHANNELS.COMMANDS.HDMISOURCE),
                new StringType("input1"));

        execution.syncActive = false;
        update.invoke(h, execution);
        verify(thingCallback).stateUpdated(
                new ChannelUID(thingUID, HueSyncConstants.CHANNELS.COMMANDS.BRIGHTNESS_DIMMER), OnOffType.OFF);
        verify(thingCallback).stateUpdated(
                new ChannelUID(thingUID, HueSyncConstants.CHANNELS.COMMANDS.BRIGHTNESS_DIMMER), new PercentType(63));
    }

    @Test
    @DisplayName("General intensity retains the last successful command across polling and refresh")
    void generalIntensityRetainsLastSuccessfulCommand() throws Exception {
        HueSyncHandler h = Objects.requireNonNull(handler);
        var thingUID = new ThingUID("huesync", "box", "test");
        var channelUID = new ChannelUID(thingUID, HueSyncConstants.CHANNELS.COMMANDS.INTENSITY);
        when(thing.getUID()).thenReturn(thingUID);
        when(thing.getStatus()).thenReturn(ThingStatus.ONLINE);
        Channel channel = mock(Channel.class);
        when(thing.getChannel(channelUID)).thenReturn(channel);
        HueSyncDeviceConnection connection = mock(HueSyncDeviceConnection.class);
        var accepted = new StringType("high");
        var rejected = new StringType("moderate");
        when(connection.executeCommand(channel, accepted)).thenReturn(true);
        when(connection.executeCommand(channel, rejected)).thenReturn(false);
        Field connectionField = HueSyncHandler.class.getDeclaredField("connection");
        connectionField.setAccessible(true);
        connectionField.set(h, connection);

        h.handleCommand(channelUID, accepted);
        h.handleCommand(channelUID, rejected);
        HueSyncExecution execution = new HueSyncExecution();
        execution.setMode("game");
        execution.syncActive = true;
        execution.game = new HueSyncExecutionGame();
        execution.game.intensity = "subtle";
        Method update = HueSyncHandler.class.getDeclaredMethod("updateExecutionInformation", HueSyncExecution.class);
        update.setAccessible(true);
        update.invoke(h, execution);
        h.handleCommand(channelUID, RefreshType.REFRESH);

        var thingCallback = Objects.requireNonNull(callback);
        verify(thingCallback, org.mockito.Mockito.times(2)).stateUpdated(channelUID, accepted);
        verify(thingCallback, never()).stateUpdated(channelUID, rejected);
        verify(thingCallback, never()).stateUpdated(channelUID, new StringType("subtle"));
        verify(connection, never()).executeCommand(channel, RefreshType.REFRESH);
        Field schedulerField = BaseThingHandler.class.getDeclaredField("scheduler");
        schedulerField.setAccessible(true);
        schedulerField.set(h, mockScheduler);
        h.initialize();
        h.handleCommand(channelUID, RefreshType.REFRESH);
        verify(thingCallback, org.mockito.Mockito.times(2)).stateUpdated(channelUID, UnDefType.UNDEF);
    }

    @Test
    @DisplayName("Sync commands publish the last polled brightness or UNDEF")
    void syncCommandsPublishPolledBrightness() throws Exception {
        HueSyncHandler h = Objects.requireNonNull(handler);
        var thingUID = new ThingUID("huesync", "box", "test");
        var syncUID = new ChannelUID(thingUID, HueSyncConstants.CHANNELS.COMMANDS.SYNCACTIVE);
        var dimmerUID = new ChannelUID(thingUID, HueSyncConstants.CHANNELS.COMMANDS.BRIGHTNESS_DIMMER);
        when(thing.getUID()).thenReturn(thingUID);
        when(thing.getStatus()).thenReturn(ThingStatus.ONLINE);
        Channel channel = mock(Channel.class);
        when(thing.getChannel(syncUID)).thenReturn(channel);
        HueSyncDeviceConnection connection = mock(HueSyncDeviceConnection.class);
        when(connection.executeCommand(channel, OnOffType.ON)).thenReturn(true, true, false, true, true);
        when(connection.executeCommand(channel, OnOffType.OFF)).thenReturn(true);
        Field connectionField = HueSyncHandler.class.getDeclaredField("connection");
        connectionField.setAccessible(true);
        connectionField.set(h, connection);

        h.handleCommand(syncUID, OnOffType.ON);
        verify(Objects.requireNonNull(callback)).stateUpdated(dimmerUID, UnDefType.UNDEF);

        HueSyncExecution execution = new HueSyncExecution();
        execution.brightness = 125;
        execution.syncActive = false;
        Method update = HueSyncHandler.class.getDeclaredMethod("updateExecutionInformation", HueSyncExecution.class);
        update.setAccessible(true);
        update.invoke(h, execution);
        h.handleCommand(syncUID, OnOffType.ON);
        h.handleCommand(syncUID, OnOffType.OFF);
        h.handleCommand(syncUID, OnOffType.ON);

        var thingCallback = Objects.requireNonNull(callback);
        verify(thingCallback).stateUpdated(dimmerUID, new PercentType(63));
        verify(thingCallback, org.mockito.Mockito.times(2)).stateUpdated(dimmerUID, OnOffType.OFF);
        verify(thingCallback, never()).stateUpdated(dimmerUID, OnOffType.ON);

        injectScheduler(h);
        h.initialize();
        h.handleCommand(syncUID, OnOffType.ON);
        verify(thingCallback, org.mockito.Mockito.times(2)).stateUpdated(dimmerUID, UnDefType.UNDEF);

        execution.brightness = 201;
        update.invoke(h, execution);
        h.handleCommand(syncUID, OnOffType.ON);
        verify(thingCallback, org.mockito.Mockito.times(3)).stateUpdated(dimmerUID, UnDefType.UNDEF);
        verify(thingCallback, org.mockito.Mockito.times(3)).stateUpdated(dimmerUID, OnOffType.OFF);
    }

    @Test
    @DisplayName("Failed linked command execution does not optimistically update channels")
    void failedLinkedCommandDoesNotUpdateLinkedChannels() throws Exception {
        HueSyncHandler h = Objects.requireNonNull(handler);
        var thingUID = new ThingUID("huesync", "box", "test");
        when(thing.getStatus()).thenReturn(ThingStatus.ONLINE);

        Channel dimmerChannel = mock(Channel.class);
        ChannelUID dimmerUID = new ChannelUID(thingUID, "device-commands#brightness-dimmer");
        when(thing.getChannel(dimmerUID)).thenReturn(dimmerChannel);

        HueSyncDeviceConnection connection = mock(HueSyncDeviceConnection.class);
        when(connection.executeCommand(dimmerChannel, OnOffType.ON)).thenReturn(false);
        Field connectionField = HueSyncHandler.class.getDeclaredField("connection");
        connectionField.setAccessible(true);
        connectionField.set(h, connection);

        h.handleCommand(dimmerUID, OnOffType.ON);

        verify(Objects.requireNonNull(callback), never())
                .stateUpdated(new ChannelUID(thingUID, HueSyncConstants.CHANNELS.COMMANDS.SYNCACTIVE), OnOffType.ON);

        Channel syncChannel = mock(Channel.class);
        ChannelUID syncUID = new ChannelUID(thingUID, "device-commands#sync-active");
        when(thing.getChannel(syncUID)).thenReturn(syncChannel);
        when(connection.executeCommand(syncChannel, OnOffType.OFF)).thenReturn(false);

        h.handleCommand(syncUID, OnOffType.OFF);

        verify(Objects.requireNonNull(callback), never()).stateUpdated(
                new ChannelUID(thingUID, HueSyncConstants.CHANNELS.COMMANDS.BRIGHTNESS_DIMMER), OnOffType.OFF);
    }

    @Test
    @DisplayName("Null WiFi data publishes UNDEF for WiFi strength")
    void nullWifiStrengthPublishesUndef() throws Exception {
        HueSyncHandler h = Objects.requireNonNull(handler);
        var thingUID = new ThingUID("huesync", "box", "test");
        when(Objects.requireNonNull(thing).getUID()).thenReturn(thingUID);

        HueSyncDeviceDetailed device = new HueSyncDeviceDetailed();
        device.wifi = null;

        Method update = HueSyncHandler.class.getDeclaredMethod("updateDeviceInformation", HueSyncDeviceDetailed.class);
        update.setAccessible(true);
        update.invoke(h, device);

        verify(Objects.requireNonNull(callback)).stateUpdated(
                new ChannelUID(thingUID, HueSyncConstants.CHANNELS.DEVICE.INFORMATION.WIFI.STRENGTH), UnDefType.UNDEF);
    }

    @Test
    @DisplayName("Null nested execution data clears stale nested states")
    void nullNestedExecutionDataClearsStaleStates() throws Exception {
        HueSyncHandler h = Objects.requireNonNull(handler);
        var thingUID = new ThingUID("huesync", "box", "test");
        when(Objects.requireNonNull(thing).getUID()).thenReturn(thingUID);

        HueSyncExecution execution = new HueSyncExecution();
        execution.setMode("game");
        execution.syncActive = true;
        execution.game = null;
        execution.music = null;
        execution.video = null;

        Method update = HueSyncHandler.class.getDeclaredMethod("updateExecutionInformation", HueSyncExecution.class);
        update.setAccessible(true);
        update.invoke(h, execution);

        var thingCallback = Objects.requireNonNull(callback);
        verify(thingCallback).stateUpdated(new ChannelUID(thingUID, HueSyncConstants.CHANNELS.COMMANDS.MODE),
                new StringType("game"));
        verify(thingCallback, never()).stateUpdated(
                org.mockito.ArgumentMatchers.eq(new ChannelUID(thingUID, HueSyncConstants.CHANNELS.COMMANDS.INTENSITY)),
                any());
        verify(thingCallback).stateUpdated(new ChannelUID(thingUID, HueSyncConstants.CHANNELS.COMMANDS.GAME.INTENSITY),
                UnDefType.UNDEF);
        verify(thingCallback).stateUpdated(
                new ChannelUID(thingUID, HueSyncConstants.CHANNELS.COMMANDS.GAME.BACKGROUNDLIGHTING), UnDefType.UNDEF);
        verify(thingCallback).stateUpdated(new ChannelUID(thingUID, HueSyncConstants.CHANNELS.COMMANDS.MUSIC.INTENSITY),
                UnDefType.UNDEF);
        verify(thingCallback).stateUpdated(new ChannelUID(thingUID, HueSyncConstants.CHANNELS.COMMANDS.MUSIC.PALETTE),
                UnDefType.UNDEF);
        verify(thingCallback).stateUpdated(new ChannelUID(thingUID, HueSyncConstants.CHANNELS.COMMANDS.VIDEO.INTENSITY),
                UnDefType.UNDEF);
        verify(thingCallback).stateUpdated(
                new ChannelUID(thingUID, HueSyncConstants.CHANNELS.COMMANDS.VIDEO.BACKGROUNDLIGHTING), UnDefType.UNDEF);
    }

    @Test
    @DisplayName("New channel commands produce the expected execution payloads")
    void newChannelCommandsProduceExpectedExecutionPayloads() throws Exception {
        try (var connections = mockConstruction(HueSyncConnection.class, withSettings().defaultAnswer(invocation -> {
            if ("isRegistered".equals(invocation.getMethod().getName())) {
                return true;
            }
            return Answers.RETURNS_DEFAULTS.answer(invocation);
        }))) {
            HueSyncDeviceConnection deviceConnection = new HueSyncDeviceConnection(mock(HttpClient.class),
                    mock(HueSyncConfiguration.class), exception -> {
                        throw new AssertionError(exception);
                    });
            HueSyncConnection connection = connections.constructed().getFirst();
            Channel dimmerChannel = mock(Channel.class);
            when(dimmerChannel.getUID()).thenReturn(new ChannelUID(new ThingUID("huesync", "box", "test"),
                    HueSyncConstants.CHANNELS.COMMANDS.BRIGHTNESS_DIMMER));
            assertThat(deviceConnection.executeCommand(dimmerChannel, IncreaseDecreaseType.INCREASE), is(false));
            assertThat(deviceConnection.executeCommand(dimmerChannel, IncreaseDecreaseType.DECREASE), is(false));
            assertThat(mockingDetails(connection).getInvocations().stream()
                    .anyMatch(invocation -> "executeRequest".equals(invocation.getMethod().getName())), is(false));

            verifyCommandPayload(deviceConnection, connection, "power", OnOffType.ON, "{\"mode\":\"passthrough\"}");
            verifyCommandPayload(deviceConnection, connection, "intensity", new StringType("high"),
                    "{\"intensity\":\"high\"}");
            verifyCommandPayload(deviceConnection, connection, "brightness-dimmer", new PercentType(25),
                    "{\"brightness\":50}");
            verifyCommandPayload(deviceConnection, connection, "brightness-dimmer", OnOffType.ON,
                    "{\"syncActive\":true}");
            verifyCommandPayload(deviceConnection, connection, "brightness-dimmer", OnOffType.OFF,
                    "{\"syncActive\":false}");
            verifyCommandPayload(deviceConnection, connection, "game-intensity", new StringType("high"),
                    "{\"game\":{\"intensity\":\"high\"}}");
            verifyCommandPayload(deviceConnection, connection, "game-backgroundlighting", OnOffType.ON,
                    "{\"game\":{\"backgroundLighting\":true}}");
            verifyCommandPayload(deviceConnection, connection, "music-intensity", new StringType("moderate"),
                    "{\"music\":{\"intensity\":\"moderate\"}}");
            verifyCommandPayload(deviceConnection, connection, "music-palette", new StringType("happyCalm"),
                    "{\"music\":{\"palette\":\"happyCalm\"}}");
            verifyCommandPayload(deviceConnection, connection, "video-intensity", new StringType("subtle"),
                    "{\"video\":{\"intensity\":\"subtle\"}}");
            verifyCommandPayload(deviceConnection, connection, "video-backgroundlighting", OnOffType.OFF,
                    "{\"video\":{\"backgroundLighting\":false}}");
        }
    }

    @Test
    @DisplayName("Brightness commands outside the supported range are rejected")
    void brightnessCommandsRespectSupportedRange() throws Exception {
        try (var connections = mockConstruction(HueSyncConnection.class, withSettings().defaultAnswer(invocation -> {
            if ("isRegistered".equals(invocation.getMethod().getName())) {
                return true;
            }
            return Answers.RETURNS_DEFAULTS.answer(invocation);
        }))) {
            HueSyncDeviceConnection deviceConnection = new HueSyncDeviceConnection(mock(HttpClient.class),
                    mock(HueSyncConfiguration.class), exception -> {
                        throw new AssertionError(exception);
                    });
            HueSyncConnection connection = connections.constructed().getFirst();
            Channel channel = mock(Channel.class);
            when(channel.getUID()).thenReturn(new ChannelUID(new ThingUID("huesync", "box", "test"),
                    HueSyncConstants.CHANNELS.COMMANDS.BRIGHTNESS));

            for (String value : List.of("-1", "201", "-0.1", "200.1", "4294967296")) {
                assertThat(
                        deviceConnection.executeCommand(channel, new QuantityType<>(new BigDecimal(value), Units.ONE)),
                        is(false));
            }
            assertThat(mockingDetails(connection).getInvocations().stream()
                    .anyMatch(invocation -> "executeRequest".equals(invocation.getMethod().getName())), is(false));

            verifyCommandPayload(deviceConnection, connection, "brightness", new QuantityType<>(0, Units.ONE),
                    "{\"brightness\":0}");
            verifyCommandPayload(deviceConnection, connection, "brightness", new QuantityType<>(200, Units.ONE),
                    "{\"brightness\":200}");
        }
    }

    private void verifyCommandPayload(HueSyncDeviceConnection deviceConnection, HueSyncConnection connection,
            String channelId, Command command, String expectedPayload) {
        Channel channel = mock(Channel.class);
        ChannelUID channelUID = new ChannelUID(new ThingUID("huesync", "box", "test"), "device-commands#" + channelId);
        when(channel.getUID()).thenReturn(channelUID);

        assertThat(deviceConnection.executeCommand(channel, command), is(true));

        boolean requestSent = mockingDetails(connection).getInvocations().stream()
                .filter(invocation -> "executeRequest".equals(invocation.getMethod().getName()))
                .map(Invocation::getArguments)
                .anyMatch(arguments -> HttpMethod.PUT.equals(arguments[0])
                        && HueSyncConstants.ENDPOINTS.EXECUTION.equals(arguments[1])
                        && expectedPayload.equals(arguments[2]));
        assertThat(requestSent, is(true));
    }

    @Test
    @DisplayName("An error while the connect task is active must not restart it without delay")
    void errorWhileConnectTaskIsActiveDoesNotRestart() throws Exception {
        HueSyncHandler h = Objects.requireNonNull(handler);
        injectScheduler(h);
        h.tasks.put(HueSyncHandler.TASKS.CONNECT, mock(ScheduledFuture.class));

        getExceptionHandler(h).handle(new HueSyncConnectionException("@text/connection.generic-error"));

        ArgumentCaptor<ThingStatusInfo> captor = forClass(ThingStatusInfo.class);
        verify(Objects.requireNonNull(thing)).setStatusInfo(captor.capture());
        assertThat(captor.getValue().getStatus(), is(ThingStatus.OFFLINE));
        verify(Objects.requireNonNull(mockScheduler), never()).execute(any());
    }

    @Test
    @DisplayName("An error reported after dispose() must neither update the status nor restart tasks")
    void errorAfterDisposeIsIgnored() throws Exception {
        HueSyncHandler h = Objects.requireNonNull(handler);
        injectScheduler(h);
        h.dispose();

        getExceptionHandler(h).handle(new HueSyncConnectionException("@text/connection.generic-error"));

        verify(Objects.requireNonNull(thing), never()).setStatusInfo(any());
        verify(Objects.requireNonNull(mockScheduler), never()).execute(any());
    }

    @Test
    @DisplayName("A connection that cannot provide device information is disposed")
    void failedConnectionIsDisposed() throws Exception {
        HueSyncHandler h = Objects.requireNonNull(handler);
        injectScheduler(h);
        h.tasks.put(HueSyncHandler.TASKS.CONNECT, mock(ScheduledFuture.class));
        HueSyncDeviceConnection connection = mock(HueSyncDeviceConnection.class);
        when(connection.getDeviceInfo()).thenThrow(new HueSyncConnectionException("@text/connection.generic-error"));

        invokeHandleConnection(h, connection);

        verify(connection).dispose();
        verify(Objects.requireNonNull(mockScheduler), never()).execute(any());
    }

    @Test
    @DisplayName("A connection established after dispose() is disposed and not used")
    void connectionAfterDisposeIsDisposed() throws Exception {
        HueSyncHandler h = Objects.requireNonNull(handler);
        injectScheduler(h);
        h.dispose();
        HueSyncDeviceConnection connection = mock(HueSyncDeviceConnection.class);

        invokeHandleConnection(h, connection);

        verify(connection).dispose();
        verify(connection, never()).getDeviceInfo();
        verify(Objects.requireNonNull(mockScheduler), never()).execute(any());
    }

    private void injectScheduler(HueSyncHandler h) throws Exception {
        Field schedulerField = BaseThingHandler.class.getDeclaredField("scheduler");
        schedulerField.setAccessible(true);
        schedulerField.set(h, mockScheduler);
    }

    private HueSyncExceptionHandler getExceptionHandler(HueSyncHandler h) throws Exception {
        Field field = HueSyncHandler.class.getDeclaredField("exceptionHandler");
        field.setAccessible(true);
        return (HueSyncExceptionHandler) Objects.requireNonNull(field.get(h));
    }

    private void invokeHandleConnection(HueSyncHandler h, HueSyncDeviceConnection connection) throws Exception {
        Method handleConnection = HueSyncHandler.class.getDeclaredMethod("handleConnection",
                HueSyncDeviceConnection.class);
        handleConnection.setAccessible(true);
        handleConnection.invoke(h, connection);
    }
}

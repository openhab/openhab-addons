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
package org.openhab.binding.ecovacs.internal.handler;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.*;
import static org.openhab.binding.ecovacs.internal.EcovacsBindingConstants.*;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.openhab.binding.ecovacs.internal.api.EcovacsApi;
import org.openhab.binding.ecovacs.internal.api.EcovacsApiException;
import org.openhab.binding.ecovacs.internal.api.EcovacsDevice;
import org.openhab.binding.ecovacs.internal.api.commands.GetActiveMapIdCommand;
import org.openhab.binding.ecovacs.internal.api.commands.GetBatteryInfoCommand;
import org.openhab.binding.ecovacs.internal.api.commands.GetChargeStateCommand;
import org.openhab.binding.ecovacs.internal.api.commands.GetLastTimeStatsCommand;
import org.openhab.binding.ecovacs.internal.api.commands.GetMowerStateCommand;
import org.openhab.binding.ecovacs.internal.api.commands.GetMowerStateCommand.MowerState;
import org.openhab.binding.ecovacs.internal.api.commands.GetProtectStateCommand;
import org.openhab.binding.ecovacs.internal.api.commands.GetTotalStatsCommand;
import org.openhab.binding.ecovacs.internal.api.commands.GoChargingCommand;
import org.openhab.binding.ecovacs.internal.api.commands.MowerCleanCommand;
import org.openhab.binding.ecovacs.internal.api.impl.ProtocolVersion;
import org.openhab.binding.ecovacs.internal.api.impl.dto.response.deviceapi.json.LastTimeStatsReport;
import org.openhab.binding.ecovacs.internal.api.impl.dto.response.deviceapi.json.ProtectStateReport.Flags;
import org.openhab.binding.ecovacs.internal.api.model.ChargeMode;
import org.openhab.binding.ecovacs.internal.api.model.CleanMode;
import org.openhab.binding.ecovacs.internal.api.model.DeviceCapability;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.i18n.LocaleProvider;
import org.openhab.core.i18n.TranslationProvider;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.library.unit.SIUnits;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.types.RefreshType;
import org.openhab.core.types.State;

import com.google.gson.Gson;
import com.google.gson.JsonObject;

/**
 * Tests how the mower reports its state during a return to the dock.
 *
 * @author Stefan Höhn - Initial contribution
 */
@NonNullByDefault
class EcovacsMowerHandlerTest {
    private final ThingUID thingUID = new ThingUID(THING_TYPE_MOWER, "test");
    private final Thing thing = mock(Thing.class);
    private final Bridge bridge = mock(Bridge.class);
    private final EcovacsDevice device = mock(EcovacsDevice.class);
    private final ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
    private final List<Long> scheduledPolls = new ArrayList<>();
    private final EcovacsApiHandler apiHandler = mock(EcovacsApiHandler.class);
    private final AtomicLong nanoTime = new AtomicLong();
    private final TestMowerHandler handler = new TestMowerHandler();

    private class TestMowerHandler extends EcovacsMowerHandler {
        boolean reconnectRequested;

        TestMowerHandler() {
            super(EcovacsMowerHandlerTest.this.thing, mock(TranslationProvider.class), mock(LocaleProvider.class),
                    nanoTime::get);
        }

        @Override
        protected synchronized void scheduleNextPoll(long delaySeconds) {
            scheduledPolls.add(delaySeconds);
        }

        @Override
        protected @Nullable Bridge getBridge() {
            return bridge;
        }

        @Override
        protected @Nullable EcovacsApiHandler getApiHandler() {
            return apiHandler;
        }

        @Override
        protected void teardownAndScheduleReconnection() {
            teardown(false);
            reconnectRequested = true;
        }
    }

    @BeforeEach
    void setUp() throws Exception {
        when(thing.getUID()).thenReturn(thingUID);
        when(thing.getConfiguration()).thenReturn(new Configuration());
        handler.device = device;
        handler.setCallback(callback);
        when(device.sendCommand(any(GetBatteryInfoCommand.class))).thenReturn(99);
        when(device.sendCommand(any(GetChargeStateCommand.class))).thenReturn(ChargeMode.IDLE);
        when(device.sendCommand(any(GetMowerStateCommand.class)))
                .thenReturn(new MowerState(CleanMode.IDLE, null, true));
        handler.onChargingStateUpdated(device, false);
    }

    @Test
    void reportsReturningThroughIdleAndPausedReportsUntilCharging() {
        handler.onCleaningModeUpdated(device, CleanMode.IDLE, Optional.empty());
        handler.onReturningToDockUpdated(device, true);
        handler.onCleaningModeUpdated(device, CleanMode.IDLE, Optional.empty());
        handler.onCleaningModeUpdated(device, CleanMode.PAUSE, Optional.empty());
        handler.onChargingStateUpdated(device, true);
        handler.onChargingStateUpdated(device, false);

        assertEquals(List.of("idle", "returning", "returning", "returning", "charging", "paused"), reportedStates());
    }

    @Test
    void clearsReturningWhenTheTravelEndsOrMowingResumes() {
        handler.onCleaningModeUpdated(device, CleanMode.PAUSE, Optional.empty());
        handler.onReturningToDockUpdated(device, true);
        handler.onReturningToDockUpdated(device, false);
        handler.onReturningToDockUpdated(device, true);
        handler.onCleaningModeUpdated(device, CleanMode.AUTO, Optional.empty());

        assertEquals(List.of("paused", "returning", "paused", "returning", "mowing"), reportedStates());
    }

    @Test
    void clearsReturningWhenTheMowerReportsAnError() {
        handler.onCleaningModeUpdated(device, CleanMode.IDLE, Optional.empty());
        handler.onReturningToDockUpdated(device, true);
        handler.onErrorReported(device, 0);
        handler.onErrorReported(device, 200);
        handler.onErrorReported(device, 102);

        assertEquals(List.of("idle", "returning", "idle"), reportedStates());
    }

    @Test
    void clearsReturningWhenAnotherMowerCommandIsSent() {
        when(thing.getConfiguration()).thenReturn(new Configuration());
        handler.device = device;
        ChannelUID commandChannel = new ChannelUID(thingUID, CHANNEL_ID_COMMAND);
        handler.onCleaningModeUpdated(device, CleanMode.IDLE, Optional.empty());
        handler.onReturningToDockUpdated(device, true);

        handler.handleCommand(commandChannel, new StringType(CMD_DOCK));
        handler.handleCommand(commandChannel, new StringType(CMD_STOP));

        assertEquals(List.of("idle", "returning", "idle"), reportedStates());
    }

    @Test
    void readsProtectStateWhenEventOnlyChannelIsRefreshed() throws Exception {
        handler.device = device;
        when(device.hasCapability(DeviceCapability.RAIN_DETECTION)).thenReturn(true);
        when(device.sendCommand(any(GetProtectStateCommand.class))).thenReturn(new Flags(true, false, true));

        handler.handleCommand(new ChannelUID(thingUID, CHANNEL_ID_RAIN_DELAY), RefreshType.REFRESH);

        verify(callback, timeout(10000)).stateUpdated(new ChannelUID(thingUID, CHANNEL_ID_PANEL_LOCKED), OnOffType.ON);
        verify(callback, timeout(10000)).stateUpdated(new ChannelUID(thingUID, CHANNEL_ID_RAIN_DELAY), OnOffType.ON);
    }

    @Test
    void ignoresRefreshForPolledChannels() throws Exception {
        handler.device = device;

        handler.handleCommand(new ChannelUID(thingUID, CHANNEL_ID_VOICE_VOLUME), RefreshType.REFRESH);

        verify(device, never()).sendCommand(any());
    }

    @Test
    void preservesO500StartPauseResumeStopAndHomeCommands() throws Exception {
        connectMower("GOAT O500 Panorama");
        handler.handleCommand(new ChannelUID(thingUID, CHANNEL_ID_COMMAND), new StringType(CMD_MOW));
        handler.handleCommand(new ChannelUID(thingUID, CHANNEL_ID_COMMAND), new StringType(CMD_PAUSE));
        handler.onMowerStateUpdated(device, CleanMode.PAUSE, Optional.of("auto"));
        handler.handleCommand(new ChannelUID(thingUID, CHANNEL_ID_COMMAND), new StringType(CMD_MOW));
        handler.handleCommand(new ChannelUID(thingUID, CHANNEL_ID_COMMAND), new StringType(CMD_STOP));
        handler.handleCommand(new ChannelUID(thingUID, CHANNEL_ID_COMMAND), new StringType(CMD_DOCK));

        var clean = ArgumentCaptor.forClass(MowerCleanCommand.class);
        verify(device, times(4)).sendCommand(clean.capture());
        var commands = clean.getAllValues();
        assertEquals(List.of("start", "pause", "resume", "stop"),
                commands.stream().map(cmd -> commandData(cmd).get("act").getAsString()).toList());
        for (MowerCleanCommand command : commands) {
            assertEquals("clean", command.getName(ProtocolVersion.JSON_V2));
            assertEquals("auto", commandData(command).getAsJsonObject("content").get("type").getAsString());
        }
        var dock = ArgumentCaptor.forClass(GoChargingCommand.class);
        verify(device).sendCommand(dock.capture());
        GoChargingCommand home = dock.getValue();
        assertEquals("charge", home.getName(ProtocolVersion.JSON_V2));
        JsonObject payload = home.getJsonPayload(ProtocolVersion.JSON_V2, new Gson()).getAsJsonObject();
        assertEquals("0.0.50", payload.getAsJsonObject("header").get("ver").getAsString());
        assertEquals("go", payload.getAsJsonObject("body").getAsJsonObject("data").get("act").getAsString());
        verify(device).sendCommand(argThat(cmd -> "getCleanInfo".equals(cmd.getName(ProtocolVersion.JSON_V2))));
        verify(device, never())
                .sendCommand(argThat(cmd -> "getCleanInfo_V2".equals(cmd.getName(ProtocolVersion.JSON_V2))));
    }

    @Test
    void usesV2OnG1WhenReadProbeSucceeds() throws Exception {
        connectMower("GOAT G1");
        handler.handleCommand(new ChannelUID(thingUID, CHANNEL_ID_COMMAND), new StringType(CMD_RESUME));

        var command = ArgumentCaptor.forClass(MowerCleanCommand.class);
        verify(device).sendCommand(command.capture());
        assertEquals("clean_V2", command.getValue().getName(ProtocolVersion.JSON_V2));
        assertEquals(new JsonObject(), commandData(command.getValue()).getAsJsonObject("content"));
    }

    @Test
    void fallsBackToLegacyOnG1WhenOnlyLegacyReadSucceeds() throws Exception {
        when(device.sendCommand(any(GetMowerStateCommand.class))).thenAnswer(invocation -> {
            GetMowerStateCommand read = invocation.getArgument(0);
            if ("getCleanInfo_V2".equals(read.getName(ProtocolVersion.JSON_V2))) {
                throw new EcovacsApiException("Unsupported");
            }
            return new MowerState(CleanMode.IDLE, null, true);
        });
        connectMower("GOAT G1-800");
        handler.handleCommand(new ChannelUID(thingUID, CHANNEL_ID_COMMAND), new StringType(CMD_PAUSE));

        var command = ArgumentCaptor.forClass(MowerCleanCommand.class);
        verify(device).sendCommand(command.capture());
        assertEquals("clean", command.getValue().getName(ProtocolVersion.JSON_V2));
    }

    @Test
    void retainsPausedZoneJobWhenO1200PollReturnsBareIdle() throws Exception {
        connectMower("GOAT O1200 LiDAR Pro");
        handler.onMowerStateUpdated(device, CleanMode.PAUSE, Optional.of("spotArea"));
        handler.pollData();
        handler.handleCommand(new ChannelUID(thingUID, CHANNEL_ID_COMMAND), new StringType(CMD_MOW));

        var command = ArgumentCaptor.forClass(MowerCleanCommand.class);
        verify(device).sendCommand(command.capture());
        JsonObject data = commandData(command.getValue());
        assertEquals("resume", data.get("act").getAsString());
        assertEquals("spotArea", data.getAsJsonObject("content").get("type").getAsString());
        assertEquals("paused", reportedStates().getLast());
    }

    @Test
    void resumesPollingAfterRequiredReadFailsAndReconnectCompletes() throws Exception {
        connectMower("GOAT O500 Panorama");
        when(device.sendCommand(any(GetBatteryInfoCommand.class))).thenThrow(new EcovacsApiException("Timeout"))
                .thenReturn(77);
        scheduledPolls.clear();

        handler.pollData();

        assertTrue(handler.reconnectRequested);
        assertEquals(List.of(), scheduledPolls);
        handler.connectToDevice();
        handler.pollData();
        verify(callback, atLeastOnce()).stateUpdated(new ChannelUID(thingUID, CHANNEL_ID_BATTERY_LEVEL),
                new DecimalType(77));
        assertEquals(List.of(-1L, -1L), scheduledPolls);
    }

    @Test
    void skipsFailedOptionalReadsAndRefreshesMissedSessionWithoutOverwritingNewerEvent() throws Exception {
        connectMower("GOAT O500 Panorama");
        when(device.sendCommand(any(GetTotalStatsCommand.class))).thenThrow(new EcovacsApiException("Unsupported"));
        LastTimeStatsReport stats = new LastTimeStatsReport();
        stats.startTimestamp = 1700000000L;
        stats.durationSeconds = 120;
        stats.areaSqCm = 100000;
        when(device.sendCommand(any(GetLastTimeStatsCommand.class))).thenReturn(stats);
        handler.pollData();
        handler.onMowingSessionFinished(device, 1700000300L, 140, 200000);
        handler.pollData();

        ChannelUID area = new ChannelUID(thingUID, CHANNEL_ID_LAST_MOW_AREA);
        verify(callback).stateUpdated(area, new QuantityType<>(10.0, SIUnits.SQUARE_METRE));
        verify(callback).stateUpdated(area, new QuantityType<>(20.0, SIUnits.SQUARE_METRE));
        assertEquals(List.of(-1L, -1L, -1L), scheduledPolls);
    }

    @Test
    void doesNotRestartPollingWhenDisposedDuringARead() throws Exception {
        connectMower("GOAT O500 Panorama");
        scheduledPolls.clear();
        when(device.sendCommand(any(GetMowerStateCommand.class))).thenAnswer(invocation -> {
            handler.dispose();
            throw new EcovacsApiException("Disconnected");
        });

        handler.pollData();

        assertFalse(handler.reconnectRequested);
        assertEquals(List.of(), scheduledPolls);
        verify(device, never()).sendCommand(any(GetTotalStatsCommand.class));
    }

    @Test
    void reportsExpiredLoginFromOptionalPollWithoutSchedulingReconnect() throws Exception {
        connectMower("GOAT O500 Panorama");
        scheduledPolls.clear();
        when(device.sendCommand(any(GetTotalStatsCommand.class)))
                .thenThrow(new EcovacsApiException("Login expired", true));

        handler.pollData();

        verify(apiHandler).onLoginExpired();
        assertFalse(handler.reconnectRequested);
        assertEquals(List.of(), scheduledPolls);
    }

    @Test
    void keepsMqttStateDeliveredWhilePollIsWaitingForAResponse() throws Exception {
        connectMower("GOAT O500 Panorama");
        when(device.sendCommand(any(GetMowerStateCommand.class))).thenAnswer(invocation -> {
            handler.onMowerStateUpdated(device, CleanMode.EDGE, Optional.of("border"));
            return new MowerState(CleanMode.IDLE, null, true);
        });

        handler.pollData();

        assertEquals("edgeCutting", reportedStates().getLast());
        assertEquals(List.of(-1L, 30L), scheduledPolls);
    }

    @Test
    void mergesPartialPanelLockReports() {
        ChannelUID lock = new ChannelUID(thingUID, CHANNEL_ID_PANEL_LOCKED);
        handler.onProtectStateUpdated(device, new Flags(true, null, null));
        handler.onProtectStateUpdated(device, new Flags(null, false, null));
        verify(callback, times(2)).stateUpdated(lock, OnOffType.ON);
        verify(callback, never()).stateUpdated(lock, OnOffType.OFF);

        handler.onProtectStateUpdated(device, new Flags(false, null, null));
        verify(callback).stateUpdated(lock, OnOffType.OFF);
    }

    @Test
    void chargingWinsOverReturningEvenWhenTheO1200PollOnlyReturnsBareIdle() throws Exception {
        connectMower("GOAT O1200 LiDAR Pro");
        handler.onMowerStateUpdated(device, CleanMode.RETURNING, Optional.empty());
        assertEquals("returning", reportedStates().getLast());

        handler.onChargingStateUpdated(device, true);
        when(device.sendCommand(any(GetChargeStateCommand.class))).thenReturn(ChargeMode.CHARGING);
        handler.pollData();

        assertEquals("charging", reportedStates().getLast());
    }

    @Test
    void rejectedStopLeavesReturningStateIntact() throws Exception {
        handler.onMowerStateUpdated(device, CleanMode.IDLE, Optional.empty());
        handler.onReturningToDockUpdated(device, true);
        when(device.sendCommand(any(MowerCleanCommand.class)))
                .thenThrow(new EcovacsApiException("Device rejected stop"));
        handler.handleCommand(new ChannelUID(thingUID, CHANNEL_ID_COMMAND), new StringType(CMD_STOP));

        assertEquals("returning", reportedStates().getLast());
    }

    @Test
    void skipsEdgeMowingWhenCapabilityIsMissing() throws Exception {
        connectMower("GOAT G1");
        handler.handleCommand(new ChannelUID(thingUID, CHANNEL_ID_COMMAND), new StringType(CMD_EDGE_CUT));

        verify(device, never()).sendCommand(any(GetActiveMapIdCommand.class));
        verify(device, never()).sendCommand(any(MowerCleanCommand.class));
    }

    @Test
    void g1EdgeMowingUsesActiveMapAndSkipsSendWithoutIt() throws Exception {
        connectMower("GOAT G1");
        when(device.hasCapability(DeviceCapability.EDGE_MOWING)).thenReturn(true);
        when(device.sendCommand(any(GetActiveMapIdCommand.class))).thenReturn("", "2049987783");
        var channel = new ChannelUID(thingUID, CHANNEL_ID_COMMAND);
        handler.handleCommand(channel, new StringType(CMD_EDGE_CUT));
        verify(device, never()).sendCommand(any(MowerCleanCommand.class));

        handler.handleCommand(channel, new StringType(CMD_EDGE_CUT));
        var command = ArgumentCaptor.forClass(MowerCleanCommand.class);
        verify(device).sendCommand(command.capture());
        assertEquals("clean_V2", command.getValue().getName(ProtocolVersion.JSON_V2));
        assertEquals("mid:2049987783",
                commandData(command.getValue()).getAsJsonObject("content").get("value").getAsString());
    }

    @ParameterizedTest
    @ValueSource(booleans = { true, false })
    void ignoresDiscoveryThatCompletesAfterTeardown(boolean disposeHandler) throws Exception {
        handler.device = null;
        handler.serialNumber = "mower";
        EcovacsApi api = mock(EcovacsApi.class);
        when(bridge.getHandler()).thenReturn(apiHandler);
        when(bridge.getStatus()).thenReturn(ThingStatus.ONLINE);
        when(apiHandler.getApi()).thenReturn(api);
        when(device.getSerialNumber()).thenReturn("mower");
        when(api.getDevices()).thenAnswer(invocation -> {
            if (disposeHandler) {
                handler.dispose();
            } else {
                ThingStatusInfo statusInfo = mock(ThingStatusInfo.class);
                when(statusInfo.getStatus()).thenReturn(ThingStatus.OFFLINE);
                handler.bridgeStatusChanged(statusInfo);
            }
            return List.of(device);
        });

        handler.initTask.run();

        assertNull(handler.device);
        assertTrue(scheduledPolls.isEmpty());
        verify(device, never()).connect(any(), any());
    }

    @Test
    void retriesAnInconclusiveG1ProbeAndUsesV2AfterRecovery() throws Exception {
        var idle = new MowerState(CleanMode.IDLE, null, true);
        when(device.<MowerState> sendCommand(argThat(command -> command instanceof GetMowerStateCommand read
                && "getCleanInfo_V2".equals(read.getName(ProtocolVersion.JSON_V2)))))
                .thenThrow(new EcovacsApiException("Timed out")).thenReturn(idle);
        connectMower("GOAT G1-800");
        var channel = new ChannelUID(thingUID, CHANNEL_ID_COMMAND);
        handler.pollData();
        handler.handleCommand(channel, new StringType(CMD_MOW));

        nanoTime.addAndGet(TimeUnit.MINUTES.toNanos(5));
        handler.pollData();
        handler.handleCommand(channel, new StringType(CMD_STOP));

        var commands = ArgumentCaptor.forClass(MowerCleanCommand.class);
        verify(device, times(2)).sendCommand(commands.capture());
        assertEquals(List.of("clean", "clean_V2"),
                commands.getAllValues().stream().map(command -> command.getName(ProtocolVersion.JSON_V2)).toList());
    }

    @ParameterizedTest
    @ValueSource(booleans = { true, false })
    void reconcilesO1200TaskWhenCompletedRunArrivesWithoutFinalState(boolean paused) throws Exception {
        connectMower("GOAT O1200 LiDAR Pro");
        handler.onMowerStateUpdated(device, paused ? CleanMode.PAUSE : CleanMode.AUTO, Optional.of("spotArea"));
        long now = Instant.now().getEpochSecond();
        var previousRun = new LastTimeStatsReport();
        previousRun.startTimestamp = now - 3600;
        previousRun.durationSeconds = 120;
        previousRun.areaSqCm = 100000;
        var completedRun = new LastTimeStatsReport();
        completedRun.startTimestamp = now - 120;
        completedRun.durationSeconds = 120;
        completedRun.areaSqCm = 200000;
        when(device.sendCommand(any(GetLastTimeStatsCommand.class))).thenReturn(previousRun, completedRun);

        handler.pollData();
        assertEquals(paused ? "paused" : "mowing", reportedStates().getLast());
        handler.pollData();
        assertEquals("idle", reportedStates().getLast());

        handler.handleCommand(new ChannelUID(thingUID, CHANNEL_ID_COMMAND), new StringType(CMD_MOW));
        var command = ArgumentCaptor.forClass(MowerCleanCommand.class);
        verify(device).sendCommand(command.capture());
        assertEquals("start", commandData(command.getValue()).get("act").getAsString());
    }

    private void connectMower(String model) throws Exception {
        when(device.getModelName()).thenReturn(model);
        handler.connectToDevice();
        handler.onChargingStateUpdated(device, false);
    }

    private JsonObject commandData(MowerCleanCommand command) {
        return command.getJsonPayload(ProtocolVersion.JSON_V2, new Gson()).getAsJsonObject().getAsJsonObject("body")
                .getAsJsonObject("data");
    }

    private List<String> reportedStates() {
        var states = ArgumentCaptor.forClass(State.class);
        verify(callback, atLeastOnce()).stateUpdated(eq(new ChannelUID(thingUID, CHANNEL_ID_MOWER_STATE)),
                states.capture());
        return states.getAllValues().stream().map(State::toString).toList();
    }
}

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
package org.openhab.binding.dreame.internal.handler;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.openhab.binding.dreame.internal.DreameStateDescriptionProvider;
import org.openhab.binding.dreame.internal.api.DreameCloudException;
import org.openhab.binding.dreame.internal.model.DreameDevice;
import org.openhab.binding.dreame.internal.model.DreameVacuumProperties;
import org.openhab.binding.dreame.internal.util.DreameVacuumMapImage.MapListRevision;
import org.openhab.binding.dreame.internal.util.DreameVacuumMapStateTest;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.thing.Channel;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.types.RefreshType;
import org.openhab.core.types.StateOption;
import org.openhab.core.types.UnDefType;

/**
 * Restricts vacuum MQTT subscriptions to models with a known protocol mapping.
 *
 * @author Ronny Grun - Initial contribution
 */
@NonNullByDefault
class DreameVacuumHandlerTest {
    @Test
    void homeAssistantMappedModelsEnableMqttDiagnostics() {
        assertTrue(DreameVacuumHandler.supportsMqttDiagnostics(device("dreame.vacuum.r9445d")));
        assertTrue(DreameVacuumHandler.supportsMqttDiagnostics(device("dreame.vacuum.r2205")));
        assertTrue(DreameVacuumHandler.supportsMqttDiagnostics(device("dreame.vacuum.r9533a")));
        assertFalse(DreameVacuumHandler.supportsMqttDiagnostics(device("dreame.vacuum.other")));
        assertFalse(DreameVacuumHandler.supportsMqttDiagnostics(device("dreame.mower.g2540d")));
        assertFalse(DreameVacuumHandler.supportsMqttDiagnostics(device("mova.mower.g2584d")));
    }

    @Test
    void cachesPartialUpdatesAndRejectsObsoleteCallbacks() {
        Thing thing = Objects.requireNonNull(mock(Thing.class));
        ThingUID uid = new ThingUID("dreame:vacuum:test");
        when(thing.getUID()).thenReturn(uid);
        when(thing.getChannels()).thenReturn(java.util.List.of());
        doReturn(mock(Channel.class)).when(thing).getChannel(anyString());
        when(thing.getConfiguration()).thenReturn(new Configuration());
        ThingHandlerCallback callback = Objects.requireNonNull(mock(ThingHandlerCallback.class));
        DreameVacuumHandler handler = new DreameVacuumHandler(thing, provider());
        handler.setCallback(callback);
        handler.initialize();
        ChannelUID battery = new ChannelUID(uid, "battery-level");
        verify(callback).stateUpdated(battery, UnDefType.UNDEF);
        clearInvocations(callback);
        // Deliver updates for the current lifecycle, followed by unrelated partial updates.
        ChannelUID map = new ChannelUID(uid, "map-svg");
        handler.receiveMapData(1, 1, DreameVacuumMapStateTest.frame(1, 1, 'I', 0, 0, 1, 1, new byte[] { 1 }, "{}"));
        handler.handleCommand(map, RefreshType.REFRESH);
        ArgumentCaptor<org.openhab.core.types.State> mapState = ArgumentCaptor
                .forClass(org.openhab.core.types.State.class);
        verify(callback, times(2)).stateUpdated(eq(map), mapState.capture());
        assertEquals(mapState.getAllValues().get(0), mapState.getAllValues().get(1));
        handler.handleCommand(new ChannelUID(uid, "map-png"), RefreshType.REFRESH);
        verify(callback, times(2)).stateUpdated(eq(new ChannelUID(uid, "map-png")), any());
        handler.handleCommand(new ChannelUID(uid, "rooms"), RefreshType.REFRESH);
        verify(callback, times(2)).stateUpdated(new ChannelUID(uid, "rooms"), new StringType("1"));
        handler.receiveProperties(1, 1, Map.of("3/1", 99));
        handler.receiveProperties(1, 1, Map.of("2/1", 3));
        handler.handleCommand(battery, RefreshType.REFRESH);
        verify(callback, times(2)).stateUpdated(battery, new DecimalType(99));
        clearInvocations(callback);
        handler.receiveMapData(0, 1, "invalid");
        handler.receiveMapData(1, 0, "invalid");
        handler.receiveProperties(0, 1, Map.of("3/1", 1));
        handler.receiveProperties(1, 0, Map.of("3/1", 1));
        handler.handleCommand(battery, OnOffType.ON);
        verifyNoInteractions(callback);
        handler.dispose();
        verify(callback).stateUpdated(battery, UnDefType.UNDEF);
        clearInvocations(callback);
        handler.receiveMapData(1, 1, "invalid");
        handler.receiveProperties(1, 1, Map.of("3/1", 1));
        handler.handleCommand(battery, RefreshType.REFRESH);
        verifyNoInteractions(callback);
        handler.initialize();
        clearInvocations(callback);
        handler.handleCommand(battery, RefreshType.REFRESH);
        verify(callback).stateUpdated(battery, UnDefType.UNDEF);
        handler.dispose();
    }

    @Test
    void snapshotFillsMissingPropertiesWithoutOverwritingNewerPushes() throws Exception {
        SnapshotFixture f = new SnapshotFixture();
        doAnswer(invocation -> {
            f.handler.receiveProperties(1, 1, Map.of("3/1", 98));
            return new DreameVacuumProperties(Map.of("3/1", 99, "2/2", 0), Map.of());
        }).when(f.account).getVacuumProperties(any(), any(), any());
        f.handler.refreshProperties(f.account, device("dreame.vacuum.r9445d"), 1);
        verify(f.callback).stateUpdated(new ChannelUID(f.uid, "battery-level"), new DecimalType(98));
        verify(f.callback, never()).stateUpdated(new ChannelUID(f.uid, "battery-level"), new DecimalType(99));
        verify(f.callback).stateUpdated(new ChannelUID(f.uid, "error-code"), DecimalType.ZERO);
        verify(f.callback, atLeastOnce()).statusUpdated(eq(f.handler.getThing()),
                argThat(status -> status.getStatus() == ThingStatus.ONLINE));
        f.handler.dispose();
    }

    @Test
    void repeatedFailedQueriesGoOfflineAndSuccessfulQueriesRecover() throws Exception {
        SnapshotFixture f = new SnapshotFixture();
        when(f.account.getVacuumProperties(any(), any(), any())).thenThrow(new DreameCloudException("test"))
                .thenThrow(new DreameCloudException("test"))
                .thenReturn(new DreameVacuumProperties(Map.of("2/1", 13), Map.of()));
        f.handler.refreshProperties(f.account, device("dreame.vacuum.r9445d"), 1);
        verify(f.callback, never()).statusUpdated(any(), argThat(status -> status.getStatus() == ThingStatus.OFFLINE));
        f.handler.refreshProperties(f.account, device("dreame.vacuum.r9445d"), 1);
        verify(f.callback).statusUpdated(eq(f.handler.getThing()),
                argThat(status -> status.getStatus() == ThingStatus.OFFLINE));
        f.handler.refreshProperties(f.account, device("dreame.vacuum.r9445d"), 1);
        verify(f.callback).statusUpdated(eq(f.handler.getThing()),
                argThat(status -> status.getStatus() == ThingStatus.ONLINE));
        verify(f.callback).stateUpdated(new ChannelUID(f.uid, "state"), new StringType("CHARGING_COMPLETED"));
        f.handler.dispose();
    }

    @Test
    void failedQueryDoesNotOverrideNewerPushAndDisposalRejectsSnapshot() throws Exception {
        SnapshotFixture f = new SnapshotFixture();
        doAnswer(invocation -> {
            f.handler.receiveProperties(1, 1, Map.of("2/1", 22));
            throw new DreameCloudException("test");
        }).when(f.account).getVacuumProperties(any(), any(), any());
        f.handler.refreshProperties(f.account, device("dreame.vacuum.r9445d"), 1);
        verify(f.callback, never()).statusUpdated(any(), argThat(status -> status.getStatus() == ThingStatus.OFFLINE));
        doAnswer(invocation -> {
            BooleanSupplier guard = invocation.getArgument(2);
            assertTrue(guard.getAsBoolean());
            f.handler.dispose();
            assertFalse(guard.getAsBoolean());
            clearInvocations(f.callback);
            return new DreameVacuumProperties(Map.of("3/1", 99), Map.of());
        }).when(f.account).getVacuumProperties(any(), any(), any());
        f.handler.refreshProperties(f.account, device("dreame.vacuum.r9445d"), 1);
        verifyNoInteractions(f.callback);
    }

    @Test
    void mqttReplacementClearsInFlightMapQuery() throws Exception {
        SnapshotFixture f = new SnapshotFixture();
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        when(f.account.getVacuumMap(any(), any())).thenAnswer(invocation -> {
            started.countDown();
            assertTrue(release.await(5, TimeUnit.SECONDS));
            return null;
        }).thenReturn(null);
        Thread query = new Thread(() -> f.handler.refreshMap(f.account, device("dreame.vacuum.r9445d"), 1));
        query.start();
        assertTrue(started.await(5, TimeUnit.SECONDS));

        f.handler.bridgeStatusChanged(new org.openhab.core.thing.ThingStatusInfo(ThingStatus.OFFLINE,
                org.openhab.core.thing.ThingStatusDetail.NONE, null));
        release.countDown();
        query.join(5000);
        assertFalse(query.isAlive());

        f.handler.refreshMap(f.account, device("dreame.vacuum.r9445d"), 2);
        verify(f.account, times(2)).getVacuumMap(any(), any());
        f.handler.dispose();
    }

    @Test
    void mapListChecksumChangeInvalidatesSameObjectName() {
        MapListRevision first = new MapListRevision("device/map-list", "md5-a");
        MapListRevision changed = new MapListRevision("device/map-list", "md5-b");

        assertFalse(DreameVacuumHandler.isNewMapListRevision(first, first));
        assertTrue(DreameVacuumHandler.isNewMapListRevision(first, changed));
        assertTrue(DreameVacuumHandler.isNewMapListRevision(null, first));
    }

    @Test
    void offersMoppingAfterSweepingOnlyWhereSupported() {
        assertTrue(DreameVacuumHandler.moppingAfterSweepingAllowed(device("dreame.vacuum.r2538a"), null, null, false,
                null));
        // Mop-pad lifting without the mode, a non-lifting model, and a model that needs firmware build 1513.
        assertFalse(DreameVacuumHandler.moppingAfterSweepingAllowed(device("dreame.vacuum.p2114a"), null, null, false,
                null));
        assertFalse(DreameVacuumHandler.moppingAfterSweepingAllowed(device("dreame.vacuum.p2008"), null, null, false,
                null));
        assertFalse(DreameVacuumHandler.moppingAfterSweepingAllowed(
                new DreameDevice("test", "test", "dreame.vacuum.r2215", "4.1.9_1512", "", "", ""), null, null, false,
                null));
        assertTrue(DreameVacuumHandler.moppingAfterSweepingAllowed(
                new DreameDevice("test", "test", "dreame.vacuum.r2215", "4.1.9_1513", "", "", ""), null, null, false,
                null));
        assertEquals(List.of("SWEEPING", "MOPPING", "SWEEPING_AND_MOPPING", "MOPPING_AFTER_SWEEPING"),
                optionValues(true));
        assertEquals(List.of("SWEEPING", "MOPPING", "SWEEPING_AND_MOPPING"), optionValues(false));
    }

    @Test
    void hidesMoppingAfterSweepingDuringOtherRunningTask() {
        DreameDevice x50 = device("dreame.vacuum.r2538a");
        StringType mopping = new StringType("MOPPING");
        assertTrue(DreameVacuumHandler.moppingAfterSweepingAllowed(x50, new StringType("COMPLETED"), null, false,
                mopping));
        assertTrue(DreameVacuumHandler.moppingAfterSweepingAllowed(x50, new StringType("DOCKING_PAUSED"), null, false,
                mopping));
        assertFalse(DreameVacuumHandler.moppingAfterSweepingAllowed(x50, new StringType("AUTO_CLEANING"), null, false,
                mopping));
        assertFalse(DreameVacuumHandler.moppingAfterSweepingAllowed(x50, new StringType("UNKNOWN_99"), null, false,
                mopping));
        assertFalse(
                DreameVacuumHandler.moppingAfterSweepingAllowed(x50, null, new StringType("CLEANING"), false, mopping));
        // An already active mode stays available.
        assertTrue(DreameVacuumHandler.moppingAfterSweepingAllowed(x50, new StringType("AUTO_CLEANING"), null, false,
                new StringType("MOPPING_AFTER_SWEEPING")));
        // Docked to recharge, but the clean will resume.
        assertFalse(DreameVacuumHandler.moppingAfterSweepingAllowed(x50, new StringType("DOCKING_PAUSED"),
                new StringType("CHARGING"), true, mopping));
        assertTrue(DreameVacuumHandler.moppingAfterSweepingAllowed(x50, new StringType("DOCKING_PAUSED"),
                new StringType("CHARGING"), true, new StringType("MOPPING_AFTER_SWEEPING")));
    }

    @Test
    void updatesModeOptionsWhenCleanIsPausedForRecharging() throws Exception {
        SnapshotFixture f = new SnapshotFixture();
        DreameDevice x50 = device("dreame.vacuum.r2538a");
        ChannelUID cleaningMode = new ChannelUID(f.uid, "cleaning-mode");
        Map<String, Integer> docked = Map.of("4/1", 6, "4/7", 11, "4/23", 5121);
        when(f.account.getVacuumProperties(any(), any(), any()))
                .thenReturn(new DreameVacuumProperties(docked, Map.of()))
                .thenReturn(new DreameVacuumProperties(Map.of("4/1", 6, "4/7", 11, "4/17", 1), Map.of()))
                .thenAnswer(invocation -> {
                    // A push received during the request is newer than the snapshot.
                    f.handler.receiveProperties(1, 1, Map.of("4/17", 1));
                    return new DreameVacuumProperties(Map.of("4/7", 11, "4/17", 0), Map.of());
                }).thenReturn(new DreameVacuumProperties(Map.of("4/7", 11, "4/17", 0), Map.of()));

        f.handler.refreshProperties(f.account, x50, 1);
        verify(f.provider).setStateOptions(cleaningMode, DreameVacuumHandler.cleaningModeOptions(true));
        clearInvocations(f.provider);
        f.handler.refreshProperties(f.account, x50, 1);
        verify(f.provider).setStateOptions(cleaningMode, DreameVacuumHandler.cleaningModeOptions(false));
        clearInvocations(f.provider);
        f.handler.refreshProperties(f.account, x50, 1);
        verifyNoInteractions(f.provider);
        f.handler.refreshProperties(f.account, x50, 1);
        verify(f.provider).setStateOptions(cleaningMode, DreameVacuumHandler.cleaningModeOptions(true));
        f.handler.dispose();
    }

    @Test
    void removesDynamicOptionsOnDispose() {
        SnapshotFixture f = new SnapshotFixture();

        f.handler.dispose();

        verify(f.provider).removeDescriptionsForThing(f.uid);
    }

    private static List<String> optionValues(boolean withMoppingAfterSweeping) {
        return DreameVacuumHandler.cleaningModeOptions(withMoppingAfterSweeping).stream().map(StateOption::getValue)
                .toList();
    }

    private static DreameStateDescriptionProvider provider() {
        return Objects.requireNonNull(mock(DreameStateDescriptionProvider.class));
    }

    private static class SnapshotFixture {
        final ThingUID uid = new ThingUID("dreame:vacuum:test");
        final ThingHandlerCallback callback = Objects.requireNonNull(mock(ThingHandlerCallback.class));
        final DreameAccountHandler account = Objects.requireNonNull(mock(DreameAccountHandler.class));
        final DreameStateDescriptionProvider provider = provider();
        final DreameVacuumHandler handler;

        SnapshotFixture() {
            Thing thing = Objects.requireNonNull(mock(Thing.class));
            when(thing.getUID()).thenReturn(uid);
            when(thing.getChannels()).thenReturn(java.util.List.of());
            when(thing.getConfiguration()).thenReturn(new Configuration());
            doReturn(mock(Channel.class)).when(thing).getChannel(anyString());
            handler = new DreameVacuumHandler(thing, provider);
            handler.setCallback(callback);
            handler.initialize();
            clearInvocations(callback);
        }
    }

    private static DreameDevice device(String model) {
        return new DreameDevice("test", "test", model, "", "", "", "");
    }
}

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
package org.openhab.binding.roborock.internal;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.util.List;
import java.util.Map;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.openhab.binding.roborock.internal.api.HomeData;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.thing.type.ChannelTypeRegistry;

/**
 * Tests the {@link RoborockVacuumHandler} status when the cloud reports the vacuum as offline, in cloud and in direct
 * communication mode.
 *
 * @author Arne Seime - Initial contribution
 */
@NonNullByDefault({})
class RoborockVacuumHandlerOfflineStatusTest {

    private static final String DUID = "duid1";

    private final ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
    private final RoborockAccountHandler accountHandler = mock(RoborockAccountHandler.class);
    private Thing thing;
    private RoborockVacuumHandler handler;

    @BeforeEach
    void setUp() {
        when(accountHandler.getToken()).thenReturn("token");
        when(accountHandler.getEndpointPrefix()).thenReturn("");
    }

    private void start(String communication) {
        ThingUID bridgeUID = new ThingUID(RoborockBindingConstants.ROBOROCK_ACCOUNT, "account");
        Bridge bridge = mock(Bridge.class);
        when(bridge.getUID()).thenReturn(bridgeUID);
        when(bridge.getHandler()).thenReturn(accountHandler);
        when(bridge.getStatus()).thenReturn(ThingStatus.ONLINE);
        when(accountHandler.getThing()).thenReturn(bridge);
        when(callback.getBridge(bridgeUID)).thenReturn(bridge);

        thing = mock(Thing.class);
        when(thing.getUID()).thenReturn(new ThingUID(RoborockBindingConstants.ROBOROCK_VACUUM, bridgeUID, "nede"));
        when(thing.getBridgeUID()).thenReturn(bridgeUID);
        when(thing.getConfiguration())
                .thenReturn(new Configuration(Map.of("duid", DUID, "communication", communication)));

        handler = new RoborockVacuumHandler(thing, mock(ChannelTypeRegistry.class),
                mock(RoborockStateDescriptionOptionProvider.class));
        handler.setCallback(callback);
        handler.initialize();
    }

    @AfterEach
    void tearDown() {
        if (handler != null) {
            handler.dispose();
        }
    }

    @Test
    void vacuumReportedOfflineStaysOffline() {
        when(accountHandler.getHomeData()).thenReturn(homeData(false));
        start("cloud");

        handler.pollData();
        handler.pollData();

        List<ThingStatusInfo> statuses = statuses();
        assertFalse(statuses.stream().anyMatch(s -> s.getStatus() == ThingStatus.ONLINE), statuses.toString());
        assertEquals(ThingStatus.OFFLINE, statuses.getLast().getStatus());
        assertEquals(ThingStatusDetail.COMMUNICATION_ERROR, statuses.getLast().getStatusDetail());
    }

    @Test
    void vacuumIsOnlineAgainWhenTheCloudReportsItOnline() {
        when(accountHandler.getHomeData()).thenReturn(homeData(false));
        start("cloud");
        handler.pollData();

        when(accountHandler.getHomeData()).thenReturn(homeData(true));
        handler.pollData();

        assertEquals(ThingStatus.ONLINE, statuses().getLast().getStatus());
    }

    @Test
    void initializationInCloudModeWaitsForThePoll() {
        when(accountHandler.getHomeData()).thenReturn(homeData(false));
        start("cloud");

        handler.initDevice();

        // the poll runs right away and finds the vacuum offline; it was never reported online before
        verify(callback, timeout(10000)).statusUpdated(eq(thing),
                argThat(status -> status.getStatus() == ThingStatus.OFFLINE));
        List<ThingStatusInfo> statuses = statuses();
        assertFalse(statuses.stream().anyMatch(s -> s.getStatus() == ThingStatus.ONLINE), statuses.toString());
    }

    @Test
    void directModeIgnoresTheCloudOnlineState() {
        when(accountHandler.getHomeData()).thenReturn(homeData(false));
        start("direct");

        handler.pollData();
        handler.pollData();

        // the vacuum may be reachable locally while it is not connected to the cloud
        List<ThingStatusInfo> statuses = statuses();
        assertFalse(statuses.stream().anyMatch(s -> s.getStatus() == ThingStatus.OFFLINE), statuses.toString());
        assertEquals(ThingStatus.ONLINE, statuses.getLast().getStatus());
    }

    @Test
    void initializationInDirectModeIsOnlineRightAway() {
        // the poll that the initialization schedules fails, so only the initialization can report the vacuum online
        when(accountHandler.getHomeData()).thenReturn(null);
        start("direct");

        handler.initDevice();

        verify(callback).statusUpdated(eq(thing), argThat(status -> status.getStatus() == ThingStatus.ONLINE));
    }

    @Test
    void vacuumMissingFromTheCloudResponseKeepsItsStatus() {
        when(accountHandler.getHomeData()).thenReturn(homeData(false));
        start("cloud");
        handler.pollData();

        when(accountHandler.getHomeData()).thenReturn(homeDataWithoutVacuum());
        handler.pollData();

        List<ThingStatusInfo> statuses = statuses();
        assertFalse(statuses.stream().anyMatch(s -> s.getStatus() == ThingStatus.ONLINE), statuses.toString());
        assertEquals(ThingStatus.OFFLINE, statuses.getLast().getStatus());
    }

    @Test
    void vacuumMissingFromTheCloudResponseIsNotReportedOnline() {
        when(accountHandler.getHomeData()).thenReturn(homeDataWithoutVacuum());
        start("cloud");

        handler.pollData();

        List<ThingStatusInfo> statuses = statuses();
        assertEquals(List.of(ThingStatus.UNKNOWN), statuses.stream().map(ThingStatusInfo::getStatus).toList());
    }

    @Test
    void directModeIsOnlineWhenTheCloudDoesNotListTheVacuum() {
        when(accountHandler.getHomeData()).thenReturn(homeDataWithoutVacuum());
        start("direct");

        handler.pollData();

        assertEquals(ThingStatus.ONLINE, statuses().getLast().getStatus());
    }

    private List<ThingStatusInfo> statuses() {
        ArgumentCaptor<ThingStatusInfo> captor = ArgumentCaptor.forClass(ThingStatusInfo.class);
        verify(callback, atLeastOnce()).statusUpdated(eq(thing), captor.capture());
        return captor.getAllValues();
    }

    private static HomeData homeDataWithoutVacuum() {
        HomeData.Devices other = new HomeData.Devices();
        other.duid = "other";
        other.online = true;
        HomeData homeData = new HomeData();
        homeData.result = new HomeData.Result();
        homeData.result.devices = new HomeData.Devices[] { other };
        return homeData;
    }

    private static HomeData homeData(boolean online) {
        HomeData.Devices device = new HomeData.Devices();
        device.duid = DUID;
        device.online = online;
        HomeData homeData = new HomeData();
        homeData.result = new HomeData.Result();
        homeData.result.devices = new HomeData.Devices[] { device };
        return homeData;
    }
}

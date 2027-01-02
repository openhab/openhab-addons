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
package org.openhab.binding.xsense.internal.handler;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.openhab.binding.xsense.internal.XSenseBindingConstants.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openhab.binding.xsense.internal.api.dto.XSenseApiDto.Device;
import org.openhab.binding.xsense.internal.api.dto.XSenseApiDto.House;
import org.openhab.binding.xsense.internal.api.dto.XSenseApiDto.Station;
import org.openhab.binding.xsense.internal.api.dto.XSenseApiDto.StationList;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.library.types.StringType;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandler;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.thing.binding.builder.BridgeBuilder;
import org.openhab.core.thing.binding.builder.ThingBuilder;

/**
 * Tests how the home, station and sensor handlers apply the inventory and follow the bridge status.
 *
 * @author Markus Michels - Initial contribution
 */
@NonNullByDefault
public class XSenseChildHandlerTest {

    private static final ThingUID ACCOUNT_UID = new ThingUID(THING_TYPE_ACCOUNT, "acc");
    private static final ThingUID HOME_UID = new ThingUID(THING_TYPE_HOME, ACCOUNT_UID, "h1");
    private static final ThingUID STATION_UID = new ThingUID(THING_TYPE_STATION, HOME_UID, "SN1");
    private static final ThingUID SENSOR_UID = new ThingUID(THING_TYPE_SMOKE, STATION_UID, "D1");
    private static final XSensePath HOME_PATH = XSensePath.account("acc").withHome("h1", "Home");

    private final ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
    private final Bridge parent = mock(Bridge.class);
    private final XSenseAccountHandler accountHandler = mock(XSenseAccountHandler.class);
    private final List<ThingStatusInfo> statuses = new ArrayList<>();

    @BeforeEach
    public void setUp() {
        doAnswer(invocation -> {
            Thing thing = invocation.getArgument(0);
            ThingStatusInfo status = invocation.getArgument(1);
            thing.setStatusInfo(status);
            return statuses.add(status);
        }).when(callback).statusUpdated(any(), any());
        when(callback.getBridge(any())).thenReturn(parent);
        when(parent.getStatus()).thenReturn(ThingStatus.ONLINE);
    }

    private XSenseHomeHandler homeHandler(ThingHandler... children) {
        Bridge home = spy(BridgeBuilder.create(THING_TYPE_HOME, HOME_UID).withBridge(ACCOUNT_UID)
                .withConfiguration(new Configuration(Map.of(CONFIG_HOUSE_ID, "h1"))).build());
        doReturn(things(children)).when(home).getThings();
        XSenseHomeHandler handler = new XSenseHomeHandler(home);
        handler.setCallback(callback);
        when(parent.getHandler()).thenReturn(accountHandler);
        return handler;
    }

    private XSenseStationHandler stationHandler(ThingHandler... children) {
        Bridge station = spy(BridgeBuilder.create(THING_TYPE_STATION, STATION_UID).withBridge(HOME_UID)
                .withConfiguration(new Configuration(Map.of(CONFIG_STATION_SN, "SN1"))).build());
        doReturn(things(children)).when(station).getThings();
        XSenseStationHandler handler = new XSenseStationHandler(station);
        handler.setCallback(callback);
        return handler;
    }

    private XSenseSensorHandler sensorHandler() {
        XSenseSensorHandler handler = new XSenseSensorHandler(ThingBuilder.create(THING_TYPE_SMOKE, SENSOR_UID)
                .withBridge(STATION_UID).withConfiguration(new Configuration(Map.of(CONFIG_DEVICE_SN, "D1"))).build());
        handler.setCallback(callback);
        return handler;
    }

    private static List<Thing> things(ThingHandler... handlers) {
        List<Thing> things = new ArrayList<>();
        for (ThingHandler handler : handlers) {
            Thing thing = mock(Thing.class);
            when(thing.getHandler()).thenReturn(handler);
            things.add(thing);
        }
        return things;
    }

    private void assertLastStatus(ThingStatus status, ThingStatusDetail detail) {
        ThingStatusInfo last = statuses.get(statuses.size() - 1);
        assertEquals(status, last.getStatus());
        assertEquals(detail, last.getStatusDetail());
    }

    @Test
    public void childrenAreOfflineWhenTheirBridgeIsOffline() {
        when(parent.getStatus()).thenReturn(ThingStatus.OFFLINE);
        for (ThingHandler handler : List.of(homeHandler(), stationHandler(), sensorHandler())) {
            statuses.clear();
            handler.initialize();
            assertLastStatus(ThingStatus.OFFLINE, ThingStatusDetail.BRIDGE_OFFLINE);
        }
        verify(accountHandler, never()).requestRefresh();
    }

    @Test
    public void homeRequestsTheInventoryAndGoesOnline() {
        XSenseHomeHandler handler = homeHandler();
        handler.initialize();
        assertLastStatus(ThingStatus.UNKNOWN, ThingStatusDetail.NONE);
        verify(accountHandler).requestRefresh();

        handler.updateFromInventory(house(), stationList(List.of()), "acc");
        assertLastStatus(ThingStatus.ONLINE, ThingStatusDetail.NONE);
        verify(callback).stateUpdated(new ChannelUID(HOME_UID, CHANNEL_PATH), new StringType(HOME_PATH.toJson()));

        handler.updateFromInventory(null, null, "acc");
        assertLastStatus(ThingStatus.OFFLINE, ThingStatusDetail.GONE);
    }

    @Test
    public void incompleteInventoryKeepsTheStationState() {
        XSenseStationHandler stationHandler = mock(XSenseStationHandler.class);
        when(stationHandler.getStationSn()).thenReturn("SN1");
        XSenseHomeHandler handler = homeHandler(stationHandler);
        handler.initialize();

        handler.updateFromInventory(house(), null, "acc");
        handler.updateFromInventory(house(), new StationList(), "acc");
        verify(stationHandler, never()).updateFromInventory(any(), any());

        handler.updateFromInventory(house(), stationList(List.of(new Station())), "acc");
        verify(stationHandler, never()).updateFromInventory(any(), any());

        Station station = station(null);
        handler.updateFromInventory(house(), stationList(List.of(new Station(), station)), "acc");
        verify(stationHandler).updateFromInventory(eq(station), any());

        handler.updateFromInventory(house(), stationList(List.of()), "acc");
        verify(stationHandler).updateFromInventory(isNull(), any());
    }

    @Test
    public void incompleteInventoryKeepsTheSensorState() {
        XSenseSensorHandler sensorHandler = mock(XSenseSensorHandler.class);
        when(sensorHandler.getDeviceSn()).thenReturn("D1");
        XSenseStationHandler handler = stationHandler(sensorHandler);
        handler.initialize();

        handler.updateFromInventory(station(null), HOME_PATH);
        verify(sensorHandler, never()).updateFromInventory(any(), any());

        Device blank = new Device();
        blank.deviceSn = " ";
        handler.updateFromInventory(station(List.of(blank)), HOME_PATH);
        verify(sensorHandler, never()).updateFromInventory(any(), any());

        Device device = new Device();
        device.deviceSn = "D1";
        handler.updateFromInventory(station(List.of(blank, device)), HOME_PATH);
        verify(sensorHandler).updateFromInventory(eq(device), any());

        handler.updateFromInventory(station(List.of()), HOME_PATH);
        verify(sensorHandler).updateFromInventory(isNull(), any());
    }

    @Test
    public void bridgeOfflineIsClearedWhenTheBridgeIsOnlineAgain() {
        ThingStatusInfo online = new ThingStatusInfo(ThingStatus.ONLINE, ThingStatusDetail.NONE, null);
        ThingStatusInfo offline = new ThingStatusInfo(ThingStatus.OFFLINE, ThingStatusDetail.NONE, null);
        for (ThingHandler handler : List.of(homeHandler(), stationHandler(), sensorHandler())) {
            handler.bridgeStatusChanged(offline);
            assertLastStatus(ThingStatus.OFFLINE, ThingStatusDetail.BRIDGE_OFFLINE);

            handler.bridgeStatusChanged(online);
            assertLastStatus(ThingStatus.UNKNOWN, ThingStatusDetail.NONE);
        }
    }

    @Test
    public void bridgeOnlineKeepsTheStatusSetByTheInventory() {
        XSenseSensorHandler handler = sensorHandler();
        handler.updateFromInventory(null, HOME_PATH.withStation("SN1", "Hall"));

        handler.bridgeStatusChanged(new ThingStatusInfo(ThingStatus.ONLINE, ThingStatusDetail.NONE, null));
        assertLastStatus(ThingStatus.OFFLINE, ThingStatusDetail.GONE);
    }

    @Test
    public void sensorIsGoneWhenRemovedAndRecovers() {
        XSensePath stationPath = HOME_PATH.withStation("SN1", "Hall");
        XSenseSensorHandler handler = sensorHandler();
        handler.initialize();

        handler.updateFromInventory(null, stationPath);
        assertLastStatus(ThingStatus.OFFLINE, ThingStatusDetail.GONE);

        Device device = new Device();
        device.deviceSn = "D1";
        device.deviceType = "XS01-M";
        device.deviceName = "Kitchen";
        handler.updateFromInventory(device, stationPath);
        assertLastStatus(ThingStatus.ONLINE, ThingStatusDetail.NONE);
        assertEquals("XS01-M", handler.getThing().getProperties().get(Thing.PROPERTY_MODEL_ID));
    }

    @Test
    public void propertiesMissingInTheInventoryAreRemoved() {
        XSensePath stationPath = HOME_PATH.withStation("SN1", "Hall");
        XSenseSensorHandler handler = sensorHandler();
        Device device = new Device();
        device.deviceSn = "D1";
        device.roomName = "Kitchen";
        handler.updateFromInventory(device, stationPath);
        assertEquals("Kitchen", handler.getThing().getProperties().get(PROPERTY_ROOM_NAME));

        device.roomName = null;
        handler.updateFromInventory(device, stationPath);
        assertNull(handler.getThing().getProperties().get(PROPERTY_ROOM_NAME));
    }

    private static House house() {
        House house = new House();
        house.houseId = "h1";
        house.houseName = "Home";
        return house;
    }

    private static Station station(@Nullable List<Device> devices) {
        Station station = new Station();
        station.stationSn = "SN1";
        station.stationName = "Hall";
        station.onLine = 1;
        station.devices = devices;
        return station;
    }

    private static StationList stationList(List<Station> stations) {
        StationList stationList = new StationList();
        stationList.stations = stations;
        return stationList;
    }
}

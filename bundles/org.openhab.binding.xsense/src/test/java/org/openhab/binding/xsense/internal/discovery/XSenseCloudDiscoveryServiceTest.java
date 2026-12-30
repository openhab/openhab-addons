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
package org.openhab.binding.xsense.internal.discovery;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.openhab.binding.xsense.internal.XSenseBindingConstants.*;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openhab.binding.xsense.internal.api.dto.XSenseApiDto.Device;
import org.openhab.binding.xsense.internal.api.dto.XSenseApiDto.House;
import org.openhab.binding.xsense.internal.api.dto.XSenseApiDto.Station;
import org.openhab.binding.xsense.internal.api.dto.XSenseApiDto.StationList;
import org.openhab.binding.xsense.internal.handler.XSenseAccountHandler;
import org.openhab.binding.xsense.internal.handler.XSenseAccountHandler.CloudDataListener;
import org.openhab.binding.xsense.internal.handler.XSenseAccountHandler.Inventory;
import org.openhab.binding.xsense.internal.handler.XSenseHomeHandler;
import org.openhab.binding.xsense.internal.handler.XSenseStationHandler;
import org.openhab.core.config.discovery.DiscoveryResult;
import org.openhab.core.config.discovery.DiscoveryService;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingUID;

/**
 * Tests for {@link XSenseCloudDiscoveryService}.
 *
 * @author Markus Michels - Initial contribution
 */
@NonNullByDefault
public class XSenseCloudDiscoveryServiceTest {

    private static final ThingUID ACCOUNT_UID = new ThingUID(THING_TYPE_ACCOUNT, "acc");
    private static final ThingUID HOME_UID = new ThingUID(THING_TYPE_HOME, ACCOUNT_UID, "h1");
    private static final ThingUID STATION_UID = new ThingUID(THING_TYPE_STATION, HOME_UID, "SN1");

    private final List<DiscoveryResult> results = new ArrayList<>();
    private final List<@Nullable ThingUID> removedBridges = new ArrayList<>();
    private final XSenseAccountHandler accountHandler = mock(XSenseAccountHandler.class);
    private final Bridge account = mock(Bridge.class);
    private final List<Thing> accountChildren = new ArrayList<>();
    private @Nullable CloudDataListener listener;
    private Consumer<DiscoveryResult> onDiscovered = result -> {
    };

    private final XSenseCloudDiscoveryService service = new XSenseCloudDiscoveryService() {
        @Override
        protected void thingDiscovered(DiscoveryResult discoveryResult) {
            results.add(discoveryResult);
            onDiscovered.accept(discoveryResult);
        }

        @Override
        protected void removeOlderResults(Instant timestamp, @Nullable ThingUID bridgeUID) {
            removedBridges.add(bridgeUID);
        }
    };

    @BeforeEach
    public void setUp() {
        when(account.getUID()).thenReturn(ACCOUNT_UID);
        when(account.getThings()).thenReturn(accountChildren);
        when(accountHandler.getThing()).thenReturn(account);
        when(accountHandler.getAccountId()).thenReturn("acc");
        service.setThingHandler(accountHandler);
        doAnswer(invocation -> listener = invocation.getArgument(0)).when(accountHandler).setCloudDataListener(any());
        doAnswer(invocation -> {
            cloudDataChanged(true);
            return null;
        }).when(accountHandler).requestScan();
        service.initialize();

        Station station = station("SN1", device("D1", "XS01-M"), device("D2", "XX99-M"), device(null, "SWS51"));
        when(accountHandler.getInventory()).thenReturn(new Inventory(List.of(house("h1"), house("h2")),
                Map.of("h1", stationList(station), "h2", stationList(station("SN2")))));
    }

    @Test
    public void onlyHomesArePublishedBeforeAHomeThingExists() {
        service.startScan();

        assertEquals(List.of(new ThingUID(THING_TYPE_HOME, ACCOUNT_UID, "h1"),
                new ThingUID(THING_TYPE_HOME, ACCOUNT_UID, "h2")), uids());
        DiscoveryResult home = results.get(0);
        assertEquals(ACCOUNT_UID, home.getBridgeUID());
        assertEquals("h1", home.getProperties().get(CONFIG_HOUSE_ID));
        assertEquals(CONFIG_HOUSE_ID, home.getRepresentationProperty());
    }

    @Test
    public void stationAndSupportedSensorsArePublishedBelowAnAddedHome() {
        addHomeThing("h1");

        service.startScan();

        ThingUID smokeUID = new ThingUID(THING_TYPE_SMOKE, STATION_UID, "D1");
        // h2 has no home thing yet, so SN2 must not appear; D2 is an unsupported model and the
        // SWS51 entry lacks a serial number
        assertEquals(List.of(new ThingUID(THING_TYPE_HOME, ACCOUNT_UID, "h1"), STATION_UID, smokeUID,
                new ThingUID(THING_TYPE_HOME, ACCOUNT_UID, "h2")), uids());

        DiscoveryResult station = results.get(1);
        assertEquals(HOME_UID, station.getBridgeUID());
        assertEquals("SN1", station.getProperties().get(CONFIG_STATION_SN));
        assertEquals(Thing.PROPERTY_SERIAL_NUMBER, station.getRepresentationProperty());

        DiscoveryResult smoke = results.get(2);
        assertEquals(STATION_UID, smoke.getBridgeUID());
        assertEquals("D1", smoke.getProperties().get(CONFIG_DEVICE_SN));
        assertEquals("XS01-M", smoke.getProperties().get(Thing.PROPERTY_MODEL_ID));
        assertEquals(Thing.PROPERTY_SERIAL_NUMBER, smoke.getRepresentationProperty());
    }

    @Test
    public void disabledBackgroundDiscoveryPublishesOnlyRequestedScans() {
        cloudDataChanged();
        assertEquals(2, results.size());
        results.clear();

        service.modified(Map.of(DiscoveryService.CONFIG_PROPERTY_BACKGROUND_DISCOVERY, false));
        cloudDataChanged();
        assertTrue(results.isEmpty());

        service.startScan();
        assertEquals(2, results.size());
        cloudDataChanged();
        assertEquals(2, results.size());
    }

    @Test
    public void sensorsUseTheUidOfAManuallyDefinedStation() {
        Bridge home = addHomeThing("h1");
        ThingUID manualUID = new ThingUID(THING_TYPE_STATION, HOME_UID, "sbs50");
        XSenseStationHandler stationHandler = mock(XSenseStationHandler.class);
        when(stationHandler.getStationSn()).thenReturn("SN1");
        Thing station = mock(Thing.class);
        when(station.getUID()).thenReturn(manualUID);
        when(station.getHandler()).thenReturn(stationHandler);
        when(home.getThings()).thenReturn(List.of(station));

        service.startScan();

        assertEquals(manualUID, results.get(1).getThingUID());
        assertEquals(new ThingUID(THING_TYPE_SMOKE, manualUID, "D1"), results.get(2).getThingUID());
        assertEquals(manualUID, results.get(2).getBridgeUID());
    }

    @Test
    public void idsAndNamesFromTheCloudAreSanitized() {
        House house = house("h:1/a");
        house.houseName = "Haus, \"Garten\"";
        when(accountHandler.getInventory()).thenReturn(new Inventory(List.of(house(" "), house), Map.of()));

        service.startScan();

        assertEquals(1, results.size());
        DiscoveryResult home = results.get(0);
        assertEquals(new ThingUID(THING_TYPE_HOME, ACCOUNT_UID, "h_1_a"), home.getThingUID());
        assertEquals("h:1/a", home.getProperties().get(CONFIG_HOUSE_ID));
        assertEquals("@text/discovery.home.label [ \"Haus Garten\" ]", home.getLabel());
    }

    @Test
    public void disposeRemovesTheResultsOfAllLevels() {
        addHomeThing("h1");
        service.startScan();
        removedBridges.clear();

        service.dispose();

        assertEquals(Set.of(ACCOUNT_UID, HOME_UID, STATION_UID), Set.copyOf(removedBridges));
    }

    @Test
    public void disposeWhilePublishingLeavesNoResultsBehind() {
        addHomeThing("h1");
        onDiscovered = result -> {
            if (STATION_UID.equals(result.getThingUID())) {
                service.dispose();
                removedBridges.clear();
            }
        };

        service.startScan();

        // Nothing is published after the station and its result is removed once more
        assertEquals(List.of(new ThingUID(THING_TYPE_HOME, ACCOUNT_UID, "h1"), STATION_UID), uids());
        assertEquals(Set.of(ACCOUNT_UID, HOME_UID, STATION_UID), Set.copyOf(removedBridges));
    }

    private void cloudDataChanged() {
        cloudDataChanged(false);
    }

    private void cloudDataChanged(boolean scanRequested) {
        CloudDataListener listener = this.listener;
        assertNotNull(listener);
        listener.onCloudDataChanged(scanRequested);
    }

    private Bridge addHomeThing(String houseId) {
        XSenseHomeHandler homeHandler = mock(XSenseHomeHandler.class);
        when(homeHandler.getHouseId()).thenReturn(houseId);
        Bridge home = mock(Bridge.class);
        when(home.getUID()).thenReturn(new ThingUID(THING_TYPE_HOME, ACCOUNT_UID, houseId));
        when(home.getHandler()).thenReturn(homeHandler);
        when(home.getThings()).thenReturn(List.of());
        accountChildren.add(home);
        return home;
    }

    private List<ThingUID> uids() {
        return results.stream().map(DiscoveryResult::getThingUID).toList();
    }

    private static House house(String houseId) {
        House house = new House();
        house.houseId = houseId;
        house.houseName = "Home " + houseId;
        return house;
    }

    private static Station station(String stationSn, Device... devices) {
        Station station = new Station();
        station.stationSn = stationSn;
        station.stationName = "Hall";
        station.category = STATION_TYPE_SBS50;
        station.devices = List.of(devices);
        return station;
    }

    private static Device device(@Nullable String deviceSn, String deviceType) {
        Device device = new Device();
        device.deviceSn = deviceSn;
        device.deviceType = deviceType;
        device.deviceName = "Kitchen";
        return device;
    }

    private static StationList stationList(Station station) {
        StationList stationList = new StationList();
        stationList.stations = List.of(station);
        return stationList;
    }
}

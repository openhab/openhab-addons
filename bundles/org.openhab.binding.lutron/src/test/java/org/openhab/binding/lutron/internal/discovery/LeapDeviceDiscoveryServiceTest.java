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
package org.openhab.binding.lutron.internal.discovery;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.openhab.binding.lutron.internal.handler.LeapBridgeHandler;
import org.openhab.binding.lutron.internal.protocol.leap.dto.Area;
import org.openhab.binding.lutron.internal.protocol.leap.dto.Device;
import org.openhab.binding.lutron.internal.protocol.leap.dto.OccupancyGroup;
import org.openhab.core.config.discovery.DiscoveryListener;
import org.openhab.core.config.discovery.DiscoveryResult;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ThingUID;

import com.google.gson.Gson;

/**
 * Tests which Thing types {@link LeapDeviceDiscoveryService} proposes for LEAP device types.
 *
 * @author Christopher Smith - Initial contribution
 */
@NonNullByDefault
class LeapDeviceDiscoveryServiceTest {
    private final LeapDeviceDiscoveryService service = new LeapDeviceDiscoveryService();
    private final DiscoveryListener listener = mock(DiscoveryListener.class);

    @BeforeEach
    void setUp() {
        LeapBridgeHandler handler = mock(LeapBridgeHandler.class);
        Bridge bridge = mock(Bridge.class);
        when(bridge.getUID()).thenReturn(new ThingUID("lutron:leapbridge:test"));
        when(handler.getThing()).thenReturn(bridge);
        service.setThingHandler(handler);
        service.addDiscoveryListener(listener);
    }

    @ParameterizedTest
    @CsvSource({ "Pico3Button, pico, 3B", "Pico4Button, pico, 4B", "Pico4ButtonScene, pico, 4B",
            "Pico4ButtonZone, pico, 4B", "InLineDimmer, dimmer,", "WallDimmerWithPreset, dimmer,",
            "TempInWallPaddleDimmer, dimmer,", "InLineSwitch, switch,", "OutdoorPlugInSwitch, switch,",
            "PowPakSwitch, switch,", "SunnataSwitch, switch,", "TempInWallPaddleSwitch, switch,",
            "SerenaEssentialsRollerShade, shade,", "TriathlonEssentialsRollerShade, shade,",
            "PalladiomWireFreeShade, shade,", "HWQSProcessor, virtualkeypad, Other",
            "AthenaProcessor, virtualkeypad, Other" })
    void deviceTypeIsDiscoveredAs(String deviceType, String thingType, @Nullable String model) {
        DiscoveryResult result = discover(deviceType);

        assertEquals(new ThingUID("lutron", "leapbridge", "test").getAsString(), String.valueOf(result.getBridgeUID()));
        assertEquals(thingType, result.getThingTypeUID().getId());
        assertEquals("12", result.getThingUID().getId());
        assertEquals(model, result.getProperties().get("model"));
    }

    @Test
    void ceilingOccupancySensorIsNotDiscovered() {
        process("RPSCeilingMountedOccupancySensor");

        // Results are delivered in order, so the Pico result arriving alone shows the sensor was skipped
        assertEquals("pico", discover("Pico3Button").getThingTypeUID().getId());
    }

    @Test
    void occupancyGroupWithoutAreasKeepsTheDefaultLabel() {
        Gson gson = new Gson();
        service.setAreas(List.of(Objects.requireNonNull(gson.fromJson("""
                {"href":"/area/5","Name":"Kitchen"}""", Area.class))));
        service.setOccupancyGroups(List.of(Objects.requireNonNull(gson.fromJson("""
                [{"href":"/occupancygroup/1","AssociatedSensors":[]},\
                {"href":"/occupancygroup/2","AssociatedSensors":[],"AssociatedAreas":[null]},\
                {"href":"/occupancygroup/3","AssociatedSensors":[],"AssociatedAreas":[{}]},\
                {"href":"/occupancygroup/4","AssociatedSensors":[],"AssociatedAreas":[{"Area":{"href":"/area/5"}}]}]""",
                OccupancyGroup[].class))));

        ArgumentCaptor<DiscoveryResult> results = ArgumentCaptor.forClass(DiscoveryResult.class);
        verify(listener, timeout(5_000).times(3)).thingDiscovered(any(), results.capture());
        Map<String, String> labels = results.getAllValues().stream()
                .collect(Collectors.toMap(r -> r.getThingUID().getId(), DiscoveryResult::getLabel));
        // Group 3's area entry has no area, so it has no known name and is not proposed
        assertEquals(Map.of("1", "Occupancy Group", "2", "Occupancy Group", "4", "Kitchen"), labels);
    }

    private DiscoveryResult discover(String deviceType) {
        process(deviceType);
        ArgumentCaptor<DiscoveryResult> result = ArgumentCaptor.forClass(DiscoveryResult.class);
        verify(listener, timeout(5_000)).thingDiscovered(any(), result.capture());
        return result.getValue();
    }

    private void process(String deviceType) {
        Device device = Objects.requireNonNull(new Gson().fromJson("""
                {"href":"/device/12","Name":"Device","FullyQualifiedName":["Kitchen","Device"],\
                "DeviceType":"%s"}""".formatted(deviceType), Device.class));
        service.processDeviceDefinitions(List.of(device), Map.of(), Map.of());
    }
}

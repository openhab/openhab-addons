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
import java.util.stream.Stream;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.openhab.binding.lutron.internal.handler.LeapBridgeHandler;
import org.openhab.binding.lutron.internal.protocol.leap.dto.Device;
import org.openhab.binding.lutron.internal.protocol.leap.dto.Zone;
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
            "AthenaProcessor, virtualkeypad, Other", "PowPak0-10V, dimmer,", "RightDrawDrape, shade," })
    void deviceTypeIsDiscoveredAs(String deviceType, String thingType, @Nullable String model) {
        DiscoveryResult result = discover(deviceType);

        assertEquals(new ThingUID("lutron", "leapbridge", "test").getAsString(), String.valueOf(result.getBridgeUID()));
        assertEquals(thingType, result.getThingTypeUID().getId());
        assertEquals("12", result.getThingUID().getId());
        assertEquals(model, result.getProperties().get("model"));
    }

    @ParameterizedTest
    @MethodSource("loadDeviceTypes")
    void everyDeviceTypeThatClaimsItsZoneIsDiscovered(String deviceType) {
        assertEquals("12", discover(deviceType).getThingUID().getId());
    }

    static Stream<String> loadDeviceTypes() {
        return LeapDeviceDiscoveryService.LOAD_DEVICE_TYPES.stream();
    }

    @Test
    void ketraAndLumarisDevicesAreLeftToZoneDiscovery() {
        process("KetraD3");
        process("Lumaris");
        process("AthenaWirelessNode");

        // Results are delivered in order, so the Pico result arriving alone shows the devices were skipped
        assertEquals("pico", discover("Pico3Button").getThingTypeUID().getId());
    }

    @Test
    void ceilingOccupancySensorIsNotDiscovered() {
        process("RPSCeilingMountedOccupancySensor");

        // Results are delivered in order, so the Pico result arriving alone shows the sensor was skipped
        assertEquals("pico", discover("Pico3Button").getThingTypeUID().getId());
    }

    @ParameterizedTest
    @ValueSource(strings = { "SunnataKeypad", "SeeTouchKeypad", "PalladiomKeypad", "SeeTouchInternational" })
    void processorKeypadIsDiscoveredAsLeapKeypad(String deviceType) {
        assertEquals("leapkeypad", discover(deviceType).getThingTypeUID().getId());
    }

    @ParameterizedTest
    @CsvSource({ "QsWirelessHorizontalSheerBlind, Sheer", "QsWirelessWoodBlind, Venetian",
            "SerenaTiltOnlyWoodBlind, Venetian", "TriathlonTiltOnlyWoodBlind, Venetian" })
    void blindDeviceTypeIsDiscoveredWithItsType(String deviceType, String blindType) {
        DiscoveryResult result = discover(deviceType);

        assertEquals("blind", result.getThingTypeUID().getId());
        assertEquals(blindType, result.getProperties().get("type"));
    }

    @ParameterizedTest
    @CsvSource({ "Dimmed, dimmer", "Switched, switch", "FanSpeed, fan", "Shade, shade", "OpenCloseStop, shade" })
    void zoneIsDiscoveredByControlType(String controlType, String thingType) {
        service.processZoneDefinitions(List.of(zone(1361, controlType)), Map.of(547, "Primary Bath"));

        ArgumentCaptor<DiscoveryResult> result = ArgumentCaptor.forClass(DiscoveryResult.class);
        verify(listener, timeout(5_000)).thingDiscovered(any(), result.capture());
        assertEquals(thingType, result.getValue().getThingTypeUID().getId());
        assertEquals("1361", result.getValue().getThingUID().getId());
        assertEquals("Primary Bath - Vanities", result.getValue().getLabel());
        assertEquals(1361, result.getValue().getProperties().get("integrationId"));
    }

    @Test
    void ccoZoneIsDiscoveredAsMaintainedOutput() {
        service.processZoneDefinitions(List.of(zone(1393, "CCO")), Map.of());

        ArgumentCaptor<DiscoveryResult> result = ArgumentCaptor.forClass(DiscoveryResult.class);
        verify(listener, timeout(5_000)).thingDiscovered(any(), result.capture());
        assertEquals("cco", result.getValue().getThingTypeUID().getId());
        assertEquals("Maintained", result.getValue().getProperties().get("outputType"));
    }

    @ParameterizedTest
    @ValueSource(strings = { "SpectrumTune", "ColorTune", "WhiteTune" })
    void tunedZoneIsDiscoveredAsTunableLight(String controlType) {
        service.processZoneDefinitions(List.of(zone(985, controlType)), Map.of());

        ArgumentCaptor<DiscoveryResult> result = ArgumentCaptor.forClass(DiscoveryResult.class);
        verify(listener, timeout(5_000)).thingDiscovered(any(), result.capture());
        assertEquals("tunablelight", result.getValue().getThingTypeUID().getId());
        assertEquals(controlType, result.getValue().getProperties().get("controlType"));
    }

    @Test
    void tiltZoneIsDiscoveredAsVenetianBlind() {
        service.processZoneDefinitions(List.of(zone(1393, "Tilt")), Map.of());

        ArgumentCaptor<DiscoveryResult> result = ArgumentCaptor.forClass(DiscoveryResult.class);
        verify(listener, timeout(5_000)).thingDiscovered(any(), result.capture());
        assertEquals("blind", result.getValue().getThingTypeUID().getId());
        assertEquals("Venetian", result.getValue().getProperties().get("type"));
    }

    @Test
    void areaWithAnOccupancySensorIsDiscoveredAsOccupancyGroup() {
        Device sensor = Objects.requireNonNull(new Gson().fromJson("""
                {"href":"/device/1600","DeviceType":"RPSCeilingMountedOccupancySensor",\
                "AssociatedArea":{"href":"/area/547"}}""", Device.class));
        Device dimmer = Objects.requireNonNull(new Gson().fromJson("""
                {"href":"/device/1354","DeviceType":"SunnataDimmer","AssociatedArea":{"href":"/area/3"}}""",
                Device.class));

        service.processOccupancySensorAreas(List.of(sensor, dimmer), Map.of(547, "Primary Bath", 3, "Home"));

        ArgumentCaptor<DiscoveryResult> result = ArgumentCaptor.forClass(DiscoveryResult.class);
        verify(listener, timeout(5_000)).thingDiscovered(any(), result.capture());
        assertEquals("ogroup", result.getValue().getThingTypeUID().getId());
        assertEquals("547", result.getValue().getThingUID().getId());
        assertEquals("Primary Bath Occupancy", result.getValue().getLabel());
    }

    @Test
    void zoneOfUnknownControlTypeIsNotDiscovered() {
        service.processZoneDefinitions(List.of(zone(1393, "Unknown"), zone(1361, "Dimmed")), Map.of());

        ArgumentCaptor<DiscoveryResult> result = ArgumentCaptor.forClass(DiscoveryResult.class);
        verify(listener, timeout(5_000)).thingDiscovered(any(), result.capture());
        assertEquals("1361", result.getValue().getThingUID().getId());
        assertEquals("Vanities", result.getValue().getLabel());
    }

    static Zone zone(int id, String controlType) {
        return Objects.requireNonNull(new Gson().fromJson("""
                {"href":"/zone/%d","Name":"Vanities","ControlType":"%s","Category":{"Type":"","IsLight":true},\
                "AssociatedArea":{"href":"/area/547"},"SortOrder":0}""".formatted(id, controlType), Zone.class));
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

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
package org.openhab.binding.pleos.internal.handler;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import javax.measure.Unit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jetty.client.ContentResponse;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.Request;
import org.eclipse.jetty.http.HttpMethod;
import org.eclipse.jetty.http.HttpStatus;
import org.junit.jupiter.api.Test;
import org.openhab.binding.pleos.internal.PleosBindingConstants;
import org.openhab.binding.pleos.internal.api.PleosApiClient;
import org.openhab.binding.pleos.internal.api.PleosApiException;
import org.openhab.binding.pleos.internal.api.model.PleosVehicleModels.BatteryResponse;
import org.openhab.binding.pleos.internal.api.model.PleosVehicleModels.DrivingResponse;
import org.openhab.binding.pleos.internal.api.model.PleosVehicleModels.DrivingResponse.DrivingData;
import org.openhab.binding.pleos.internal.api.model.PleosVehicleModels.DrivingResponse.OdometerInfo;
import org.openhab.binding.pleos.internal.api.model.PleosVehicleModels.FreezerResponse;
import org.openhab.binding.pleos.internal.api.model.PleosVehicleModels.LocationResponse;
import org.openhab.binding.pleos.internal.api.model.PleosVehicleModels.PowertrainResponse;
import org.openhab.binding.pleos.internal.api.model.PleosVehicleModels.PowertrainResponse.DistanceInfo;
import org.openhab.binding.pleos.internal.api.model.PleosVehicleModels.PowertrainResponse.EngineInfo;
import org.openhab.binding.pleos.internal.api.model.PleosVehicleModels.PowertrainResponse.PowertrainData;
import org.openhab.binding.pleos.internal.api.model.PleosVehicleModels.VehicleStatusResponse;
import org.openhab.binding.pleos.internal.api.model.PleosVehicleModels.VehicleStatusResponse.ValueWithUnit;
import org.openhab.binding.pleos.internal.api.model.PleosVehicleModels.VehiclesResponse;
import org.openhab.binding.pleos.internal.model.VehicleType;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.i18n.TimeZoneProvider;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.library.unit.ImperialUnits;
import org.openhab.core.library.unit.MetricPrefix;
import org.openhab.core.library.unit.SIUnits;
import org.openhab.core.library.unit.Units;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.Channel;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingTypeUID;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.thing.binding.builder.ChannelBuilder;
import org.openhab.core.types.RefreshType;
import org.openhab.core.types.State;
import org.openhab.core.types.UnDefType;

import com.google.gson.JsonNull;
import com.google.gson.JsonPrimitive;

/**
 * Unit tests for {@link PleosVehicleHandler} data conversion methods.
 *
 * @author Stephan Sandmann - Initial contribution
 */
@NonNullByDefault
public class PleosVehicleHandlerTest {

    @Test
    public void testFormatTireValueUndefOnNullOrSentinel() {
        Unit<?> bar = Units.BAR;
        assertEquals(UnDefType.UNDEF, PleosVehicleHandler.formatTireValue(null, "bar", bar));
        assertEquals(UnDefType.UNDEF, PleosVehicleHandler.formatTireValue(0.0, "bar", bar));
        assertEquals(UnDefType.UNDEF, PleosVehicleHandler.formatTireValue(255.0, "bar", bar));
    }

    @Test
    public void testFormatTireValueBar() {
        State state = PleosVehicleHandler.formatTireValue(24.0, "bar", Units.BAR);
        assertNotNull(state);
        assertEquals("2.4 bar", state.toString());
    }

    @Test
    public void testFormatTireValueKpa() {
        State state = PleosVehicleHandler.formatTireValue(50.0, "kpa", MetricPrefix.KILO(SIUnits.PASCAL));
        assertNotNull(state);
        assertEquals("250 kPa", state.toString());
    }

    @Test
    public void testFormatTireValuePsi() {
        State state = PleosVehicleHandler.formatTireValue(35.0, "psi", ImperialUnits.POUND_FORCE_SQUARE_INCH);
        assertNotNull(state);
        assertEquals("35 psi", state.toString());
    }

    @Test
    public void testResolveSeatLevelNumeric() {
        assertEquals(new StringType("OFF"), PleosVehicleHandler.resolveSeatLevel(new JsonPrimitive(0)));
        assertEquals(new StringType("LOW"), PleosVehicleHandler.resolveSeatLevel(new JsonPrimitive(1)));
        assertEquals(new StringType("MIDDLE"), PleosVehicleHandler.resolveSeatLevel(new JsonPrimitive(2)));
        assertEquals(new StringType("HIGH"), PleosVehicleHandler.resolveSeatLevel(new JsonPrimitive(3)));
        assertEquals(new StringType("OFF"), PleosVehicleHandler.resolveSeatLevel(new JsonPrimitive(99)));
    }

    @Test
    public void testResolveSeatLevelString() {
        assertEquals(new StringType("OFF"), PleosVehicleHandler.resolveSeatLevel(new JsonPrimitive("OFF")));
        assertEquals(new StringType("LOW"), PleosVehicleHandler.resolveSeatLevel(new JsonPrimitive("LOW")));
        assertEquals(new StringType("LOW"), PleosVehicleHandler.resolveSeatLevel(new JsonPrimitive("1")));
        assertEquals(new StringType("MIDDLE"), PleosVehicleHandler.resolveSeatLevel(new JsonPrimitive("MIDDLE")));
        assertEquals(new StringType("MIDDLE"), PleosVehicleHandler.resolveSeatLevel(new JsonPrimitive("MID")));
        assertEquals(new StringType("MIDDLE"), PleosVehicleHandler.resolveSeatLevel(new JsonPrimitive("2")));
        assertEquals(new StringType("HIGH"), PleosVehicleHandler.resolveSeatLevel(new JsonPrimitive("HIGH")));
        assertEquals(new StringType("HIGH"), PleosVehicleHandler.resolveSeatLevel(new JsonPrimitive("3")));
        assertEquals(new StringType("OFF"), PleosVehicleHandler.resolveSeatLevel(new JsonPrimitive("INVALID")));
    }

    @Test
    public void testResolveSeatLevelNullAndJsonNull() {
        assertEquals(UnDefType.UNDEF, PleosVehicleHandler.resolveSeatLevel(null));
        assertEquals(UnDefType.UNDEF, PleosVehicleHandler.resolveSeatLevel(JsonNull.INSTANCE));
    }

    @Test
    public void testToTemperatureOrUndef() {
        assertEquals(UnDefType.UNDEF, PleosVehicleHandler.toTemperatureOrUndef(null));
        assertEquals(UnDefType.UNDEF, PleosVehicleHandler.toTemperatureOrUndef(new ValueWithUnit(null, "C")));

        State celsius = PleosVehicleHandler.toTemperatureOrUndef(new ValueWithUnit(21.5, "C"));
        assertEquals("21.5 °C", celsius.toString());

        State fahrenheit = PleosVehicleHandler.toTemperatureOrUndef(new ValueWithUnit(72.0, "F"));
        assertEquals("72 °F", fahrenheit.toString());
    }

    @Test
    public void testUpdateBatteryStatusPublishesCapacityQuantity() {
        ThingUID thingUID = new ThingUID("pleos", "vehicle", "testvin");

        Thing thing = mock(Thing.class);
        when(thing.getUID()).thenReturn(thingUID);

        ThingHandlerCallback callback = mock(ThingHandlerCallback.class);

        PleosVehicleHandler handler = new PleosVehicleHandler(thing);
        handler.setCallback(callback);

        var charge = new BatteryResponse.ChargeInfo("80", false, "disconnected", "notcharging", "0", "77400", null);
        var response = new BatteryResponse(new BatteryResponse.BatteryData(charge));

        handler.updateBatteryStatus(response);

        ChannelUID expectedChannel = new ChannelUID(thingUID, PleosBindingConstants.GROUP_CHARGING,
                PleosBindingConstants.CHANNEL_CAPACITY);
        verify(callback).stateUpdated(eq(expectedChannel), eq(UnDefType.UNDEF));
    }

    @Test
    public void testSleepModeOnIgnoresZeroValuesAndKeepsPreviousState() throws Exception {
        ThingUID thingUID = new ThingUID("pleos", "vehicle", "testvin");

        Thing thing = mock(Thing.class);
        when(thing.getUID()).thenReturn(thingUID);
        when(thing.getConfiguration()).thenReturn(new Configuration(Map.of("vin", "KMHKR81AFNU104300")));
        when(thing.getProperties()).thenReturn(Map.of(PleosBindingConstants.PROPERTY_VIN, "KMHKR81AFNU104300",
                PleosBindingConstants.PROPERTY_VEHICLE_TYPE, "EV"));
        when(thing.getStatus()).thenReturn(ThingStatus.UNKNOWN);

        ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        PleosAccountHandler accountHandler = mock(PleosAccountHandler.class);
        PleosApiClient apiClient = mock(PleosApiClient.class);

        Bridge bridge = mock(Bridge.class);
        when(bridge.getHandler()).thenReturn(accountHandler);
        when(accountHandler.getApiClient()).thenReturn(apiClient);
        stubActiveClient(accountHandler, apiClient);
        when(thing.getBridgeUID()).thenReturn(new ThingUID("pleos", "account", "testaccount"));
        when(callback.getBridge(any())).thenReturn(bridge);

        // 1. Poll: sleepMode = "off" with real values
        var awakeDriving = new DrivingResponse(
                new DrivingData(null, "off", new OdometerInfo(76906.8, "km"), null, null));
        var awakeCharge = new BatteryResponse.ChargeInfo("52.0", false, "disconnected", "notCharging", "0", null,
                new BatteryResponse.TargetSoC("100", "100"));
        var awakeBattery = new BatteryResponse(new BatteryResponse.BatteryData(awakeCharge));
        var awakePowertrain = new PowertrainResponse(
                new PowertrainData(null, List.of(new DistanceInfo("EV", "km", "320"))));

        // 2. Poll: sleepMode = "on" with zero dummy values from API
        var asleepDriving = new DrivingResponse(new DrivingData(null, "on", new OdometerInfo(0.0, "km"), null, null));
        var asleepCharge = new BatteryResponse.ChargeInfo("0.0", false, "disconnected", "notCharging", "0", null,
                new BatteryResponse.TargetSoC("0", "0"));
        var asleepBattery = new BatteryResponse(new BatteryResponse.BatteryData(asleepCharge));
        var asleepPowertrain = new PowertrainResponse(
                new PowertrainData(null, List.of(new DistanceInfo("EV", "km", "0"))));

        when(apiClient.getOperationStatus("KMHKR81AFNU104300")).thenReturn(awakeDriving, asleepDriving);
        when(apiClient.getBatteryStatus("KMHKR81AFNU104300")).thenReturn(awakeBattery, asleepBattery);
        when(apiClient.getPowertrainStatus("KMHKR81AFNU104300")).thenReturn(awakePowertrain, asleepPowertrain);
        when(apiClient.getLocationInfo(any())).thenReturn(new LocationResponse(null));
        when(apiClient.getVehicleStatus(any())).thenReturn(new VehicleStatusResponse(null));
        when(apiClient.getFreezerStatus(any())).thenReturn(new FreezerResponse(null));

        PleosVehicleHandler handler = new PleosVehicleHandler(thing);
        handler.setCallback(callback);

        try {
            handler.initialize();

            ChannelUID sleepModeChannel = new ChannelUID(thingUID, PleosBindingConstants.GROUP_VEHICLE,
                    PleosBindingConstants.CHANNEL_SLEEP_MODE);
            ChannelUID socChannel = new ChannelUID(thingUID, PleosBindingConstants.GROUP_CHARGING,
                    PleosBindingConstants.CHANNEL_SOC);
            ChannelUID targetStdChannel = new ChannelUID(thingUID, PleosBindingConstants.GROUP_CHARGING,
                    PleosBindingConstants.CHANNEL_TARGET_SOC_STANDARD);
            ChannelUID distanceChannel = new ChannelUID(thingUID, PleosBindingConstants.GROUP_VEHICLE,
                    PleosBindingConstants.CHANNEL_DISTANCE_TO_EMPTY);
            ChannelUID odometerChannel = new ChannelUID(thingUID, PleosBindingConstants.GROUP_VEHICLE,
                    PleosBindingConstants.CHANNEL_ODOMETER);

            // Wait for 1st poll to complete
            verify(callback, timeout(2000)).stateUpdated(eq(socChannel), eq(new QuantityType<>(52.0, Units.PERCENT)));
            verify(callback).stateUpdated(eq(sleepModeChannel), eq(new StringType("OFF")));

            // Trigger 2nd poll while vehicle is asleep
            handler.handleCommand(socChannel, RefreshType.REFRESH);

            // Wait until the 2nd poll has actually fetched battery & powertrain data
            verify(apiClient, timeout(2000).times(2)).getBatteryStatus("KMHKR81AFNU104300");
            verify(apiClient, timeout(2000).times(2)).getPowertrainStatus("KMHKR81AFNU104300");
            verify(callback, timeout(2000)).stateUpdated(eq(sleepModeChannel), eq(new StringType("ON")));

            // Ensure zero values during sleepMode=on were NOT published
            verify(callback, never()).stateUpdated(eq(socChannel), eq(new QuantityType<>(0.0, Units.PERCENT)));
            verify(callback, never()).stateUpdated(eq(socChannel), eq(UnDefType.UNDEF));
            verify(callback, never()).stateUpdated(eq(targetStdChannel), eq(new QuantityType<>(0.0, Units.PERCENT)));
            verify(callback, never()).stateUpdated(eq(distanceChannel),
                    eq(new QuantityType<>(0.0, MetricPrefix.KILO(SIUnits.METRE))));
            verify(callback, never()).stateUpdated(eq(odometerChannel),
                    eq(new QuantityType<>(0.0, MetricPrefix.KILO(SIUnits.METRE))));
        } finally {
            handler.dispose();
        }
    }

    @Test
    public void testSleepModeOffAllowsZeroValues() throws Exception {
        ThingUID thingUID = new ThingUID("pleos", "vehicle", "testvin");

        Thing thing = mock(Thing.class);
        when(thing.getUID()).thenReturn(thingUID);
        when(thing.getConfiguration()).thenReturn(new Configuration(Map.of("vin", "KMHKR81AFNU104300")));
        when(thing.getProperties()).thenReturn(Map.of(PleosBindingConstants.PROPERTY_VIN, "KMHKR81AFNU104300",
                PleosBindingConstants.PROPERTY_VEHICLE_TYPE, "EV"));
        when(thing.getStatus()).thenReturn(ThingStatus.UNKNOWN);

        ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        PleosAccountHandler accountHandler = mock(PleosAccountHandler.class);
        PleosApiClient apiClient = mock(PleosApiClient.class);

        Bridge bridge = mock(Bridge.class);
        when(bridge.getHandler()).thenReturn(accountHandler);
        when(accountHandler.getApiClient()).thenReturn(apiClient);
        stubActiveClient(accountHandler, apiClient);
        when(thing.getBridgeUID()).thenReturn(new ThingUID("pleos", "account", "testaccount"));
        when(callback.getBridge(any())).thenReturn(bridge);

        var awakeDriving = new DrivingResponse(new DrivingData(null, "off", new OdometerInfo(0.0, "km"), null, null));
        var awakeCharge = new BatteryResponse.ChargeInfo("0.0", false, "disconnected", "notCharging", "0", null,
                new BatteryResponse.TargetSoC("0", "0"));
        var awakeBattery = new BatteryResponse(new BatteryResponse.BatteryData(awakeCharge));
        var awakePowertrain = new PowertrainResponse(
                new PowertrainData(null, List.of(new DistanceInfo("EV", "km", "0"))));

        when(apiClient.getOperationStatus("KMHKR81AFNU104300")).thenReturn(awakeDriving);
        when(apiClient.getBatteryStatus("KMHKR81AFNU104300")).thenReturn(awakeBattery);
        when(apiClient.getPowertrainStatus("KMHKR81AFNU104300")).thenReturn(awakePowertrain);
        when(apiClient.getLocationInfo(any())).thenReturn(new LocationResponse(null));
        when(apiClient.getVehicleStatus(any())).thenReturn(new VehicleStatusResponse(null));
        when(apiClient.getFreezerStatus(any())).thenReturn(new FreezerResponse(null));

        PleosVehicleHandler handler = new PleosVehicleHandler(thing);
        handler.setCallback(callback);

        try {
            handler.initialize();

            ChannelUID socChannel = new ChannelUID(thingUID, PleosBindingConstants.GROUP_CHARGING,
                    PleosBindingConstants.CHANNEL_SOC);
            ChannelUID targetStdChannel = new ChannelUID(thingUID, PleosBindingConstants.GROUP_CHARGING,
                    PleosBindingConstants.CHANNEL_TARGET_SOC_STANDARD);
            ChannelUID distanceChannel = new ChannelUID(thingUID, PleosBindingConstants.GROUP_VEHICLE,
                    PleosBindingConstants.CHANNEL_DISTANCE_TO_EMPTY);
            ChannelUID odometerChannel = new ChannelUID(thingUID, PleosBindingConstants.GROUP_VEHICLE,
                    PleosBindingConstants.CHANNEL_ODOMETER);

            verify(callback, timeout(2000)).stateUpdated(eq(socChannel), eq(new QuantityType<>(0.0, Units.PERCENT)));
            verify(callback, timeout(2000)).stateUpdated(eq(targetStdChannel),
                    eq(new QuantityType<>(0.0, Units.PERCENT)));
            verify(callback, timeout(2000)).stateUpdated(eq(distanceChannel),
                    eq(new QuantityType<>(0.0, MetricPrefix.KILO(SIUnits.METRE))));
            verify(callback, timeout(2000)).stateUpdated(eq(odometerChannel),
                    eq(new QuantityType<>(0.0, MetricPrefix.KILO(SIUnits.METRE))));
        } finally {
            handler.dispose();
        }
    }

    @Test
    public void testVinChangeClearsCachedTypeReloadsMetadataAndReconcilesChannels() throws Exception {
        ThingUID thingUID = new ThingUID("pleos", "vehicle", "testvin");

        Channel oldSocChannel = ChannelBuilder.create(
                new ChannelUID(thingUID, PleosBindingConstants.GROUP_CHARGING, PleosBindingConstants.CHANNEL_SOC),
                "Number:Dimensionless").build();

        Thing thing = mock(Thing.class);
        when(thing.getUID()).thenReturn(thingUID);
        when(thing.getConfiguration()).thenReturn(new Configuration(Map.of("vin", "NEWICEVIN456")));
        when(thing.getProperties()).thenReturn(Map.of(PleosBindingConstants.PROPERTY_VIN, "OLDVIN123",
                PleosBindingConstants.PROPERTY_VEHICLE_TYPE, "EV"));
        when(thing.getChannels()).thenReturn(List.of(oldSocChannel));
        when(thing.getChannelsOfGroup(PleosBindingConstants.GROUP_CHARGING)).thenReturn(List.of(oldSocChannel));
        when(thing.getChannelsOfGroup(PleosBindingConstants.GROUP_FUEL)).thenReturn(List.of());
        when(thing.getStatus()).thenReturn(ThingStatus.UNKNOWN);

        ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        PleosAccountHandler accountHandler = mock(PleosAccountHandler.class);
        PleosApiClient apiClient = mock(PleosApiClient.class);

        Bridge bridge = mock(Bridge.class);
        when(bridge.getHandler()).thenReturn(accountHandler);
        when(accountHandler.getApiClient()).thenReturn(apiClient);
        stubActiveClient(accountHandler, apiClient);
        when(thing.getBridgeUID()).thenReturn(new ThingUID("pleos", "account", "testaccount"));
        when(callback.getBridge(any())).thenReturn(bridge);

        var iceInfo = new VehiclesResponse.VehicleInfo("NEWICEVIN456", "Daily", "i30", VehicleType.GN.name(), "PD");
        when(apiClient.getVehicles())
                .thenReturn(new VehiclesResponse(new VehiclesResponse.VehiclesData(List.of(iceInfo))));
        when(apiClient.getPowertrainStatus(any()))
                .thenReturn(new PowertrainResponse(new PowertrainData(new EngineInfo("65"), List.of())));
        when(apiClient.getLocationInfo(any())).thenReturn(new LocationResponse(null));
        when(apiClient.getOperationStatus(any())).thenReturn(new DrivingResponse(null));
        when(apiClient.getVehicleStatus(any())).thenReturn(new VehicleStatusResponse(null));
        when(apiClient.getFreezerStatus(any())).thenReturn(new FreezerResponse(null));

        PleosVehicleHandler handler = new PleosVehicleHandler(thing);
        handler.setCallback(callback);
        handler.initialize();

        verify(callback, timeout(2000).atLeastOnce()).statusUpdated(any(Thing.class),
                argThat(status -> status.getStatus() == ThingStatus.ONLINE));

        verify(apiClient, never()).getBatteryStatus(any());
        verify(callback).stateUpdated(eq(
                new ChannelUID(thingUID, PleosBindingConstants.GROUP_FUEL, PleosBindingConstants.CHANNEL_FUEL_LEVEL)),
                eq(new QuantityType<>(65, Units.PERCENT)));

        handler.dispose();
    }

    @Test
    public void testEndpointPermissionDeniedDoesNotStopAccountOrOtherEndpoints() throws Exception {
        ThingUID thingUID = new ThingUID("pleos", "vehicle", "testvin");

        Thing thing = mock(Thing.class);
        when(thing.getUID()).thenReturn(thingUID);
        when(thing.getConfiguration()).thenReturn(new Configuration(Map.of("vin", "TESTVIN123")));
        when(thing.getProperties()).thenReturn(Map.of(PleosBindingConstants.PROPERTY_VEHICLE_TYPE, "EV"));
        when(thing.getStatus()).thenReturn(ThingStatus.UNKNOWN);

        ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        PleosAccountHandler accountHandler = mock(PleosAccountHandler.class);
        PleosApiClient apiClient = mock(PleosApiClient.class);

        Bridge bridge = mock(Bridge.class);
        when(bridge.getHandler()).thenReturn(accountHandler);
        when(accountHandler.getApiClient()).thenReturn(apiClient);
        stubActiveClient(accountHandler, apiClient);
        when(thing.getBridgeUID()).thenReturn(new ThingUID("pleos", "account", "testaccount"));
        when(callback.getBridge(any())).thenReturn(bridge);

        var vehicleInfo = new VehiclesResponse.VehicleInfo("TESTVIN123", "EV", "IONIQ 5", "My Car", "NE");
        when(apiClient.getVehicles())
                .thenReturn(new VehiclesResponse(new VehiclesResponse.VehiclesData(List.of(vehicleInfo))));

        var charge = new BatteryResponse.ChargeInfo("75", false, "disconnected", "notcharging", "0", "77400", null);
        when(apiClient.getBatteryStatus(any()))
                .thenReturn(new BatteryResponse(new BatteryResponse.BatteryData(charge)));
        when(apiClient.getPowertrainStatus(any())).thenReturn(new PowertrainResponse(null));
        when(apiClient.getLocationInfo(any())).thenReturn(new LocationResponse(null));
        when(apiClient.getOperationStatus(any())).thenReturn(new DrivingResponse(null));
        when(apiClient.getVehicleStatus(any())).thenReturn(new VehicleStatusResponse(null));
        when(apiClient.getFreezerStatus(any())).thenThrow(new PleosApiException("Forbidden", "403", false));

        PleosVehicleHandler handler = new PleosVehicleHandler(thing);
        handler.setCallback(callback);
        handler.initialize();

        verify(callback, timeout(2000).atLeastOnce()).statusUpdated(any(Thing.class),
                argThat(status -> status.getStatus() == ThingStatus.ONLINE));

        verify(accountHandler, never()).handleFatalAuthError(any(), any(), anyBoolean());

        verify(callback).stateUpdated(
                eq(new ChannelUID(thingUID, PleosBindingConstants.GROUP_CHARGING, PleosBindingConstants.CHANNEL_SOC)),
                eq(new QuantityType<>(75, Units.PERCENT)));

        handler.dispose();
    }

    @Test
    public void testAllEndpointsPermissionDeniedSetsVehicleAuthorizationPendingWithoutStoppingAccount()
            throws Exception {
        ThingUID thingUID = new ThingUID("pleos", "vehicle", "testvin");

        Thing thing = mock(Thing.class);
        when(thing.getUID()).thenReturn(thingUID);
        when(thing.getConfiguration()).thenReturn(new Configuration(Map.of("vin", "TESTVIN123")));
        when(thing.getStatus()).thenReturn(ThingStatus.UNKNOWN);

        ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        PleosAccountHandler accountHandler = mock(PleosAccountHandler.class);
        PleosApiClient apiClient = mock(PleosApiClient.class);

        Bridge bridge = mock(Bridge.class);
        when(bridge.getHandler()).thenReturn(accountHandler);
        when(accountHandler.getApiClient()).thenReturn(apiClient);
        stubActiveClient(accountHandler, apiClient);
        when(thing.getBridgeUID()).thenReturn(new ThingUID("pleos", "account", "testaccount"));
        when(callback.getBridge(any())).thenReturn(bridge);

        var vehicleInfo = new VehiclesResponse.VehicleInfo("TESTVIN123", "EV", "IONIQ 5", "My Car", "NE");
        when(apiClient.getVehicles())
                .thenReturn(new VehiclesResponse(new VehiclesResponse.VehiclesData(List.of(vehicleInfo))));

        PleosApiException forbidden = new PleosApiException("Forbidden", "403", false);
        when(apiClient.getBatteryStatus(any())).thenThrow(forbidden);
        when(apiClient.getPowertrainStatus(any())).thenThrow(forbidden);
        when(apiClient.getLocationInfo(any())).thenThrow(forbidden);
        when(apiClient.getOperationStatus(any())).thenThrow(forbidden);
        when(apiClient.getVehicleStatus(any())).thenThrow(forbidden);
        when(apiClient.getFreezerStatus(any())).thenThrow(forbidden);

        PleosVehicleHandler handler = new PleosVehicleHandler(thing);
        handler.setCallback(callback);
        handler.initialize();

        verify(callback, timeout(2000).atLeastOnce()).statusUpdated(any(Thing.class),
                argThat(status -> status.getStatus() == ThingStatus.OFFLINE
                        && status.getStatusDetail() == ThingStatusDetail.AUTHORIZATION_PENDING));

        verify(accountHandler, never()).handleFatalAuthError(any(), any(), anyBoolean());

        handler.dispose();
    }

    @Test
    public void testNoStatePublishedWhenDisposedDuringInFlightRequest() throws Exception {
        TestHarness harness = createTestHarness();

        CountDownLatch requestStarted = new CountDownLatch(1);
        CountDownLatch releaseResponse = new CountDownLatch(1);
        CountDownLatch requestFinished = new CountDownLatch(1);

        var defaultVehicle = new VehiclesResponse.VehicleInfo("KMH12345678901234", "Test Car", "AE", "GN", "IONIQ");
        when(harness.apiClient.getVehicles())
                .thenReturn(new VehiclesResponse(new VehiclesResponse.VehiclesData(List.of(defaultVehicle))));

        DrivingResponse populatedResponse = new DrivingResponse(
                new DrivingData(null, "off", new OdometerInfo(76906.8, "km"), null, null));
        when(harness.apiClient().getOperationStatus("KMH12345678901234")).thenAnswer(invocation -> {
            requestStarted.countDown();
            releaseResponse.await(5, TimeUnit.SECONDS);
            try {
                return populatedResponse;
            } finally {
                requestFinished.countDown();
            }
        });

        try {
            harness.handler().initialize();

            assertTrue(requestStarted.await(5, TimeUnit.SECONDS), "Timed out waiting for in-flight HTTP request");
            clearInvocations(harness.callback());

            harness.handler().dispose();

            releaseResponse.countDown();
            assertTrue(requestFinished.await(5, TimeUnit.SECONDS), "Timed out waiting for worker thread to finish");

            verify(harness.callback(), after(200).never()).stateUpdated(any(ChannelUID.class), any(State.class));
            verify(harness.callback(), never()).statusUpdated(any(), any());
            verify(harness.apiClient(), never()).getLocationInfo(any());
        } finally {
            releaseResponse.countDown();
            harness.handler().dispose();
        }
    }

    @Test
    public void testStaleResponseDiscardedWhenReinitializedDuringInFlightRequest() throws Exception {
        TestHarness harness = createTestHarness();

        CountDownLatch firstRequestStarted = new CountDownLatch(1);
        CountDownLatch releaseFirstResponse = new CountDownLatch(1);
        CountDownLatch firstRequestFinished = new CountDownLatch(1);
        CountDownLatch secondRequestStarted = new CountDownLatch(1);

        PowertrainResponse staleResponse = new PowertrainResponse(
                new PowertrainData(new EngineInfo("10"), List.of(new DistanceInfo("ICE", "km", "100"))));
        PowertrainResponse freshResponse = new PowertrainResponse(
                new PowertrainData(new EngineInfo("80"), List.of(new DistanceInfo("ICE", "km", "600"))));

        AtomicInteger callCount = new AtomicInteger();
        when(harness.apiClient().getPowertrainStatus("KMH12345678901234")).thenAnswer(invocation -> {
            if (callCount.incrementAndGet() == 1) {
                firstRequestStarted.countDown();
                releaseFirstResponse.await(5, TimeUnit.SECONDS);
                try {
                    return staleResponse;
                } finally {
                    firstRequestFinished.countDown();
                }
            }
            secondRequestStarted.countDown();
            return freshResponse;
        });
        when(harness.apiClient().getLocationInfo("KMH12345678901234")).thenReturn(new LocationResponse(null));
        when(harness.apiClient().getOperationStatus("KMH12345678901234")).thenReturn(new DrivingResponse(null));
        when(harness.apiClient().getVehicleStatus("KMH12345678901234")).thenReturn(new VehicleStatusResponse(null));
        when(harness.apiClient().getFreezerStatus("KMH12345678901234")).thenReturn(new FreezerResponse(null));
        var defaultVehicle = new VehiclesResponse.VehicleInfo("KMH12345678901234", "Test Car", "AE", "GN", "IONIQ");
        when(harness.apiClient.getVehicles())
                .thenReturn(new VehiclesResponse(new VehiclesResponse.VehiclesData(List.of(defaultVehicle))));

        try {
            harness.handler().initialize();
            assertTrue(firstRequestStarted.await(5, TimeUnit.SECONDS),
                    "Timed out waiting for first in-flight HTTP request");

            harness.handler().initialize();

            releaseFirstResponse.countDown();
            assertTrue(firstRequestFinished.await(5, TimeUnit.SECONDS),
                    "Timed out waiting for first worker thread to finish");
            assertTrue(secondRequestStarted.await(5, TimeUnit.SECONDS),
                    "Timed out waiting for second refresh after re-initialization");

            ChannelUID fuelChannelUID = new ChannelUID(harness.vehicleUID(), PleosBindingConstants.GROUP_FUEL,
                    PleosBindingConstants.CHANNEL_FUEL_LEVEL);
            verify(harness.callback(), timeout(2000)).stateUpdated(fuelChannelUID,
                    new QuantityType<>(80, Units.PERCENT));
            verify(harness.callback(), never()).stateUpdated(fuelChannelUID, new QuantityType<>(10, Units.PERCENT));
        } finally {
            releaseFirstResponse.countDown();
            harness.handler().dispose();
        }
    }

    @Test
    public void testClientReplacedBetweenCheckAndPublishDiscardsVehicleUpdate() throws Exception {
        ThingUID bridgeUID = new ThingUID(new ThingTypeUID("pleos", "account"), "test-bridge");
        ThingUID vehicleUID = new ThingUID(new ThingTypeUID("pleos", "vehicle"), bridgeUID, "test-vehicle");

        Thing thing = mock(Thing.class);
        when(thing.getUID()).thenReturn(vehicleUID);
        when(thing.getBridgeUID()).thenReturn(bridgeUID);
        when(thing.getConfiguration()).thenReturn(new Configuration(Map.of("vin", "KMH12345678901234")));
        when(thing.getProperties()).thenReturn(Map.of(PleosBindingConstants.PROPERTY_VIN, "KMH12345678901234",
                PleosBindingConstants.PROPERTY_VEHICLE_TYPE, "GN"));

        Bridge bridge = mock(Bridge.class);
        PleosAccountHandler accountHandler = mock(PleosAccountHandler.class);
        PleosApiClient apiClient = mock(PleosApiClient.class);
        when(bridge.getHandler()).thenReturn(accountHandler);
        when(accountHandler.getApiClient()).thenReturn(apiClient);
        // Simulate client still valid during request, but replaced right as publication enters lifecycle lock
        when(accountHandler.isCurrentClient(apiClient)).thenReturn(true);
        when(accountHandler.runIfCurrentClient(eq(apiClient), any())).thenReturn(false);

        CountDownLatch drivingFinished = new CountDownLatch(1);
        when(apiClient.getOperationStatus("KMH12345678901234")).thenAnswer(invocation -> {
            drivingFinished.countDown();
            return new DrivingResponse(new DrivingData(null, "off", new OdometerInfo(76906.8, "km"), null, null));
        });

        ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        when(callback.getBridge(bridgeUID)).thenReturn(bridge);

        PleosVehicleHandler handler = new PleosVehicleHandler(thing);
        handler.setCallback(callback);
        try {
            handler.initialize();
            assertTrue(drivingFinished.await(5, TimeUnit.SECONDS));
            verify(callback, after(200).never()).stateUpdated(any(ChannelUID.class), any(State.class));
            verify(callback, never()).statusUpdated(any(), argThat(status -> status.getStatus() == ThingStatus.ONLINE));
            verify(apiClient, never()).getPowertrainStatus(any());
        } finally {
            handler.dispose();
        }
    }

    @Test
    public void testRealAccountHandlerClientReplacementDiscardsInFlightVehicleUpdates() throws Exception {
        ThingUID bridgeUID = new ThingUID(PleosBindingConstants.THING_TYPE_BRIDGE, "testaccount");
        ThingUID vehicleUID = new ThingUID(PleosBindingConstants.THING_TYPE_VEHICLE, bridgeUID, "KMH12345678901234");

        Bridge bridge = mock(Bridge.class);
        when(bridge.getUID()).thenReturn(bridgeUID);
        when(bridge.getConfiguration())
                .thenReturn(new Configuration(Map.of("clientId", "id", "clientSecret", "secret", "brand", "HYUNDAI")));

        CountDownLatch vehicleRequestStarted = new CountDownLatch(1);
        CountDownLatch releaseVehicleResponse = new CountDownLatch(1);
        CountDownLatch vehicleRequestFinished = new CountDownLatch(1);

        HttpClient httpClient = mock(HttpClient.class);
        when(httpClient.newRequest(anyString())).thenAnswer(invocation -> {
            String url = invocation.getArgument(0);
            Request request = mock(Request.class);
            when(request.method(any(HttpMethod.class))).thenReturn(request);
            when(request.timeout(anyLong(), any(TimeUnit.class))).thenReturn(request);
            when(request.headers(any())).thenReturn(request);
            when(request.body(any())).thenReturn(request);

            ContentResponse response = mock(ContentResponse.class);
            when(response.getStatus()).thenReturn(HttpStatus.OK_200);
            if (url.contains("personal-token")) {
                when(response.getContentAsString())
                        .thenReturn("{\"data\":{\"accessToken\":\"tok\",\"expiresIn\":3600}}");
            } else if (url.contains("/powertrains")) {
                when(response.getContentAsString())
                        .thenReturn("{\"data\":{\"engine\":{\"fuelLevel\":\"75\"},\"distanceToEmpties\":[]}}");
                when(request.send()).thenAnswer(sendInv -> {
                    vehicleRequestStarted.countDown();
                    releaseVehicleResponse.await(5, TimeUnit.SECONDS);
                    try {
                        return response;
                    } finally {
                        vehicleRequestFinished.countDown();
                    }
                });
                return request;
            } else {
                when(response.getContentAsString()).thenReturn("{\"data\":null}");
            }
            when(request.send()).thenReturn(response);
            return request;
        });

        TimeZoneProvider timeZoneProvider = mock(TimeZoneProvider.class);
        when(timeZoneProvider.getTimeZone()).thenReturn(java.time.ZoneId.of("UTC"));
        ThingHandlerCallback bridgeCallback = mock(ThingHandlerCallback.class);

        PleosAccountHandler accountHandler = new PleosAccountHandler(bridge, httpClient, timeZoneProvider);
        accountHandler.setCallback(bridgeCallback);
        when(bridge.getHandler()).thenReturn(accountHandler);

        Thing vehicleThing = mock(Thing.class);
        when(vehicleThing.getUID()).thenReturn(vehicleUID);
        when(vehicleThing.getBridgeUID()).thenReturn(bridgeUID);
        when(vehicleThing.getConfiguration()).thenReturn(new Configuration(Map.of("vin", "KMH12345678901234")));
        when(vehicleThing.getProperties()).thenReturn(Map.of(PleosBindingConstants.PROPERTY_VIN, "KMH12345678901234",
                PleosBindingConstants.PROPERTY_VEHICLE_TYPE, "GN"));

        ThingHandlerCallback vehicleCallback = mock(ThingHandlerCallback.class);
        when(vehicleCallback.getBridge(bridgeUID)).thenReturn(bridge);

        PleosVehicleHandler vehicleHandler = new PleosVehicleHandler(vehicleThing);
        vehicleHandler.setCallback(vehicleCallback);

        try {
            accountHandler.initialize();
            vehicleHandler.initialize();

            assertTrue(vehicleRequestStarted.await(5, TimeUnit.SECONDS));
            clearInvocations(vehicleCallback);

            // Reconfigure/replace API client while the vehicle request is in flight
            accountHandler.initialize();

            releaseVehicleResponse.countDown();
            assertTrue(vehicleRequestFinished.await(5, TimeUnit.SECONDS));

            verify(vehicleCallback, after(200).never()).stateUpdated(any(ChannelUID.class), any(State.class));
            verify(vehicleCallback, never()).statusUpdated(any(),
                    argThat(status -> status.getStatus() == ThingStatus.ONLINE));
        } finally {
            releaseVehicleResponse.countDown();
            vehicleHandler.dispose();
            accountHandler.dispose();
        }
    }

    private static void stubActiveClient(PleosAccountHandler accountHandler, PleosApiClient apiClient) {
        when(accountHandler.isCurrentClient(apiClient)).thenReturn(true);
        when(accountHandler.runIfCurrentClient(eq(apiClient), any())).thenAnswer(invocation -> {
            Runnable action = invocation.getArgument(1);
            action.run();
            return true;
        });
    }

    private record TestHarness(ThingUID vehicleUID, PleosApiClient apiClient, ThingHandlerCallback callback,
            PleosVehicleHandler handler) {
    }

    private TestHarness createTestHarness() {
        ThingUID bridgeUID = new ThingUID(new ThingTypeUID("pleos", "account"), "test-bridge");
        ThingUID vehicleUID = new ThingUID(new ThingTypeUID("pleos", "vehicle"), bridgeUID, "test-vehicle");

        Thing thing = mock(Thing.class);
        when(thing.getUID()).thenReturn(vehicleUID);
        when(thing.getBridgeUID()).thenReturn(bridgeUID);
        when(thing.getConfiguration()).thenReturn(new Configuration(Map.of("vin", "KMH12345678901234")));
        when(thing.getProperties()).thenReturn(Map.of(PleosBindingConstants.PROPERTY_VIN, "KMH12345678901234",
                PleosBindingConstants.PROPERTY_VEHICLE_TYPE, "GN"));

        Bridge bridge = mock(Bridge.class);
        PleosAccountHandler accountHandler = mock(PleosAccountHandler.class);
        PleosApiClient apiClient = mock(PleosApiClient.class);
        when(accountHandler.isCurrentClient(any())).thenReturn(true);
        when(accountHandler.runIfCurrentClient(any(), any())).thenAnswer(invocation -> {
            Runnable action = invocation.getArgument(1);
            action.run();
            return true;
        });
        ThingHandlerCallback callback = mock(ThingHandlerCallback.class);

        when(bridge.getHandler()).thenReturn(accountHandler);
        when(accountHandler.getApiClient()).thenReturn(apiClient);
        when(callback.getBridge(bridgeUID)).thenReturn(bridge);

        PleosVehicleHandler handler = new PleosVehicleHandler(thing);
        handler.setCallback(callback);
        return new TestHarness(vehicleUID, apiClient, callback, handler);
    }
}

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
package org.openhab.binding.mercedesme.internal.handler;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.openhab.binding.mercedesme.internal.Constants.*;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.LockSupport;

import javax.xml.parsers.DocumentBuilderFactory;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.openhab.binding.mercedesme.FileReader;
import org.openhab.binding.mercedesme.internal.Constants;
import org.openhab.binding.mercedesme.internal.MercedesMeCommandOptionProvider;
import org.openhab.binding.mercedesme.internal.MercedesMeStateOptionProvider;
import org.openhab.binding.mercedesme.internal.config.VehicleConfiguration;
import org.openhab.binding.mercedesme.internal.utils.ChannelStateMap;
import org.openhab.binding.mercedesme.internal.utils.Mapper;
import org.openhab.binding.mercedesme.internal.utils.Utils;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.events.EventPublisher;
import org.openhab.core.library.types.DateTimeType;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.library.unit.SIUnits;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.i18n.ChannelTypeI18nLocalizationService;
import org.openhab.core.thing.link.ItemChannelLinkRegistry;
import org.openhab.core.types.RefreshType;
import org.openhab.core.types.State;
import org.openhab.core.types.UnDefType;
import org.slf4j.LoggerFactory;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import com.daimler.mbcarkit.proto.Acp.ACP.CommandType;
import com.daimler.mbcarkit.proto.Acp.VehicleAPI.CommandState;
import com.daimler.mbcarkit.proto.Client.ClientMessage;
import com.daimler.mbcarkit.proto.VehicleCommands.CommandRequest;
import com.daimler.mbcarkit.proto.VehicleCommands.TemperatureConfigure;
import com.daimler.mbcarkit.proto.VehicleCommands.ZEVPreconditioningConfigureSeats;
import com.daimler.mbcarkit.proto.VehicleCommands.ZEVPreconditioningType;
import com.daimler.mbcarkit.proto.VehicleEvents.AttributeStatus;
import com.daimler.mbcarkit.proto.VehicleEvents.ChargingErrorDetails;
import com.daimler.mbcarkit.proto.VehicleEvents.ChargingErrorDetailsEnumAttribute;
import com.daimler.mbcarkit.proto.VehicleEvents.ChargingPredictionSoc;
import com.daimler.mbcarkit.proto.VehicleEvents.ChargingPredictionSocObjectAttribute;
import com.daimler.mbcarkit.proto.VehicleEvents.Chargingstatus;
import com.daimler.mbcarkit.proto.VehicleEvents.ChargingstatusEnumAttribute;
import com.daimler.mbcarkit.proto.VehicleEvents.DoubleAttribute;
import com.daimler.mbcarkit.proto.VehicleEvents.DoubleDistanceAttribute;
import com.daimler.mbcarkit.proto.VehicleEvents.DoublePressureAttribute;
import com.daimler.mbcarkit.proto.VehicleEvents.DoubleTemperatureAttribute;
import com.daimler.mbcarkit.proto.VehicleEvents.Int64ClockHourAttribute;
import com.daimler.mbcarkit.proto.VehicleEvents.Int64DistanceAttribute;
import com.daimler.mbcarkit.proto.VehicleEvents.Int64RatioAttribute;
import com.daimler.mbcarkit.proto.VehicleEvents.PrecondNow;
import com.daimler.mbcarkit.proto.VehicleEvents.PrecondNowEnumAttribute;
import com.daimler.mbcarkit.proto.VehicleEvents.PrecondSeat;
import com.daimler.mbcarkit.proto.VehicleEvents.PrecondSeatEnumAttribute;
import com.daimler.mbcarkit.proto.VehicleEvents.TemperaturePointsArrayAttribute;
import com.daimler.mbcarkit.proto.VehicleEvents.TemperaturePointsArrayAttribute.TemperaturePoint.Zone;
import com.daimler.mbcarkit.proto.VehicleEvents.VSUMetadata;
import com.daimler.mbcarkit.proto.VehicleEvents.VehicleAttributeStatus;
import com.daimler.mbcarkit.proto.VehicleEvents.VehicleStatusUpdate;
import com.daimler.mbcarkit.proto.VehicleEvents.Weekday;
import com.daimler.mbcarkit.proto.VehicleEvents.WeekdayEnumAttribute;
import com.daimler.mbcarkit.proto.Vehicleapi.AppTwinCommandStatus;
import com.daimler.mbcarkit.proto.Vehicleapi.AppTwinCommandStatusUpdatesByPID;
import com.daimler.mbcarkit.proto.Vehicleapi.VehicleAPIError;
import com.google.protobuf.BoolValue;
import com.google.protobuf.Timestamp;
import com.google.protobuf.Value;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

/**
 * {@link VehicleHandlerTest} check state updates and command sending of vehicles
 *
 * @author Bernd Weymann - Initial contribution
 * @author Bernd Weymann - Additional test for https://github.com/openhab/openhab-addons/issues/16932
 * @author Simon Spielmann - Tests for zone temperature channels, whole-vehicle temperature and seat action
 * @author Simon Spielmann - Tests for the setTemperatures action
 * @author Simon Spielmann - Tests for command tracking and the result channels
 */
@NonNullByDefault
class VehicleHandlerTest {
    public static final int GROUP_COUNT = 12;

    public static final int ECOSCORE_UPDATE_COUNT = 4;
    public static final int HVAC_UPDATE_COUNT = 14;
    public static final int POSITIONING_UPDATE_COUNT = 3;

    // 78 instead of 77: the full update also clears the service-distance channel because this vehicle reports days
    private static final int EVENT_STORAGE_COUNT = HVAC_UPDATE_COUNT + POSITIONING_UPDATE_COUNT + ECOSCORE_UPDATE_COUNT
            + 78;

    private static final String DATE_TIME_FORMAT = "%1$tY-%1$tm-%1$td %1$tH:%1$tM";

    @BeforeAll
    public static void init() {
        Utils.initialize(Utils.timeZoneProvider, Utils.localeProvider);
    }

    public static Map<String, Object> createBEV() {
        Thing thingMock = mock(Thing.class);
        when(thingMock.getThingTypeUID()).thenReturn(Constants.THING_TYPE_BEV);
        when(thingMock.getUID()).thenReturn(new ThingUID("test", Constants.BEV));
        when(thingMock.getProperties()).thenReturn(Map.of(MB_KEY_COMMAND_CHARGE_PROGRAM_CONFIGURE, "true"));
        AccountHandlerMock ahm = new AccountHandlerMock();
        MercedesMeCommandOptionProviderMock commandOptionMock = new MercedesMeCommandOptionProviderMock();
        MercedesMeDynamicStateDescriptionProviderMock<?> patternMock = new MercedesMeDynamicStateDescriptionProviderMock<>(
                mock(EventPublisher.class), mock(ItemChannelLinkRegistry.class),
                mock(ChannelTypeI18nLocalizationService.class));
        VehicleHandler vh = new VehicleHandler(thingMock, new LocationProviderMock(), commandOptionMock, patternMock);
        vh.accountHandler = ahm;
        useManualTimers(vh);
        VehicleConfiguration vehicleConfig = new VehicleConfiguration();
        vh.config = vehicleConfig;
        ThingCallbackListener updateListener = new ThingCallbackListener();
        vh.setCallback(updateListener);
        Map<String, Object> instances = new HashMap<>();
        instances.put(Thing.class.getCanonicalName(), thingMock);
        instances.put(ThingCallbackListener.class.getCanonicalName(), updateListener);
        instances.put(VehicleHandler.class.getCanonicalName(), vh);
        instances.put(MercedesMeCommandOptionProviderMock.class.getCanonicalName(), commandOptionMock);
        instances.put(MercedesMeDynamicStateDescriptionProviderMock.class.getCanonicalName(), patternMock);
        return instances;
    }

    public static Map<String, Object> createCombustion() {
        Thing thingMock = mock(Thing.class);
        when(thingMock.getThingTypeUID()).thenReturn(Constants.THING_TYPE_COMB);
        when(thingMock.getUID()).thenReturn(new ThingUID("test", Constants.COMBUSTION));
        AccountHandlerMock ahm = new AccountHandlerMock();
        VehicleHandler vh = new VehicleHandler(thingMock, new LocationProviderMock(),
                mock(MercedesMeCommandOptionProvider.class), mock(MercedesMeStateOptionProvider.class));
        vh.accountHandler = ahm;
        useManualTimers(vh);
        VehicleConfiguration vehicleConfig = new VehicleConfiguration();
        vh.config = vehicleConfig;
        ThingCallbackListener updateListener = new ThingCallbackListener();
        vh.setCallback(updateListener);
        Map<String, Object> instances = new HashMap<>();
        instances.put(ThingCallbackListener.class.getCanonicalName(), updateListener);
        instances.put(VehicleHandler.class.getCanonicalName(), vh);
        instances.put(AccountHandlerMock.class.getCanonicalName(), ahm);
        return instances;
    }

    /** Keeps the 120 s and 600 s limits of recorded commands off the shared thread pool. */
    private static void useManualTimers(VehicleHandler handler) {
        ManualClock clock = new ManualClock(Instant.parse("2026-01-01T00:00:00Z"));
        handler.setCommandTimers(new ManualScheduler(clock), clock::nanoTime);
    }

    private static String loadRaw(String filename) {
        return FileReader.readRawFileInString(filename);
    }

    /**
     * Two-zone temperature update (frontLeft 22 °C, frontRight 19 °C) built directly: no real capture has
     * more than one temperature zone, and the exact zone layout matters for the zone-switch command tests.
     */
    private static VehicleStatusAttributes buildTwoZoneTemperatureUpdate() {
        VSUMetadata metadata = VSUMetadata.newBuilder().setStatus(AttributeStatus.VALUE_VALID).build();
        TemperaturePointsArrayAttribute.TemperaturePoint zone1 = TemperaturePointsArrayAttribute.TemperaturePoint
                .newBuilder().setZone(TemperaturePointsArrayAttribute.TemperaturePoint.Zone.FRONT_LEFT)
                .setTemperature(DoubleTemperatureAttribute.newBuilder().setValue(22.0)
                        .setUnit(VehicleAttributeStatus.TemperatureUnit.CELSIUS).setDisplayValue("22.0").build())
                .setActive(true).build();
        TemperaturePointsArrayAttribute.TemperaturePoint zone2 = TemperaturePointsArrayAttribute.TemperaturePoint
                .newBuilder().setZone(TemperaturePointsArrayAttribute.TemperaturePoint.Zone.FRONT_RIGHT)
                .setTemperature(DoubleTemperatureAttribute.newBuilder().setValue(19.0)
                        .setUnit(VehicleAttributeStatus.TemperatureUnit.CELSIUS).setDisplayValue("19.0").build())
                .setActive(true).build();
        TemperaturePointsArrayAttribute temperaturePoints = TemperaturePointsArrayAttribute.newBuilder().addValue(zone1)
                .addValue(zone2).setMetadata(metadata).build();
        VehicleStatusUpdate vsu = VehicleStatusUpdate.newBuilder().setFinOrVin("UNIT_TEST_VIN").setFullUpdate(true)
                .setTemperaturePoints(temperaturePoints).build();
        return new VehicleStatusAttributes(true, Mapper.fromVehicleStatusUpdate(vsu));
    }

    private record ZonePoint(Zone zone, double celsius) {
    }

    /**
     * Update with the given temperature zones, all in Celsius. Without zones the update has no temperature points.
     */
    private static VehicleStatusAttributes buildTemperatureUpdate(boolean fullUpdate, ZonePoint... points) {
        VSUMetadata metadata = VSUMetadata.newBuilder().setStatus(AttributeStatus.VALUE_VALID).build();
        VehicleStatusUpdate.Builder vsu = VehicleStatusUpdate.newBuilder().setFinOrVin("UNIT_TEST_VIN")
                .setFullUpdate(fullUpdate);
        if (points.length > 0) {
            TemperaturePointsArrayAttribute.Builder temperaturePoints = TemperaturePointsArrayAttribute.newBuilder()
                    .setMetadata(metadata);
            for (ZonePoint point : points) {
                temperaturePoints.addValue(TemperaturePointsArrayAttribute.TemperaturePoint.newBuilder()
                        .setZone(point.zone())
                        .setTemperature(DoubleTemperatureAttribute.newBuilder().setValue(point.celsius())
                                .setUnit(VehicleAttributeStatus.TemperatureUnit.CELSIUS)
                                .setDisplayValue(Double.toString(point.celsius())).build())
                        .setActive(true).build());
            }
            vsu.setTemperaturePoints(temperaturePoints.build());
        }
        return new VehicleStatusAttributes(fullUpdate, Mapper.fromVehicleStatusUpdate(vsu.build()));
    }

    private record HvacFixture(VehicleHandler handler, AccountHandlerMock account, OrderedCallbackListener listener,
            ThingUID thingUid, ManualScheduler scheduler, ManualClock clock) {
        ChannelUID channel(String channelId) {
            return new ChannelUID(thingUid, GROUP_HVAC, channelId);
        }

        State state(String channelId) {
            return listener.getResponse(thingUid + ":" + GROUP_HVAC + "#" + channelId);
        }

        List<ClientMessage> sent() {
            return account.getSentMessages();
        }

        CommandRequest onlyRequest() {
            assertEquals(1, sent().size(), "Number of requests sent");
            return sent().get(0).getCommandRequest();
        }
    }

    private static HvacFixture createHvacFixture(Map<String, String> properties) {
        Thing thingMock = mock(Thing.class);
        when(thingMock.getThingTypeUID()).thenReturn(Constants.THING_TYPE_BEV);
        when(thingMock.getUID()).thenReturn(new ThingUID("test", Constants.BEV));
        when(thingMock.getProperties()).thenReturn(properties);
        AccountHandlerMock ahm = new AccountHandlerMock();
        VehicleHandler vh = new VehicleHandler(thingMock, new LocationProviderMock(),
                mock(MercedesMeCommandOptionProvider.class), mock(MercedesMeStateOptionProvider.class));
        vh.accountHandler = ahm;
        vh.config = new VehicleConfiguration();
        OrderedCallbackListener updateListener = new OrderedCallbackListener();
        vh.setCallback(updateListener);
        ManualClock clock = new ManualClock(Instant.parse("2026-01-01T00:00:00Z"));
        ManualScheduler scheduler = new ManualScheduler(clock);
        vh.setCommandTimers(scheduler, clock::nanoTime);
        return new HvacFixture(vh, ahm, updateListener, thingMock.getUID(), scheduler, clock);
    }

    private static HvacFixture createConfigurableFixture() {
        return createHvacFixture(Map.of(MB_KEY_COMMAND_ZEV_PRECONDITION_CONFIGURE, "true",
                MB_KEY_COMMAND_TEMPERATURE_CONFIGURE, "true"));
    }

    private static HvacFixture createSeatFixture() {
        return createHvacFixture(Map.of(MB_KEY_COMMAND_ZEV_PRECONDITION_CONFIGURE_SEATS, "true"));
    }

    private static TemperatureConfigure temperatureRequest(CommandRequest request) {
        assertTrue(request.hasTemperatureConfigure(), "Request is a temperature configuration");
        return request.getTemperatureConfigure();
    }

    private static void assertSeat(boolean expectedSet, boolean expectedValue, BoolValue seat, boolean present,
            String seatName) {
        assertEquals(expectedSet, present, seatName + " present");
        if (expectedSet) {
            assertEquals(expectedValue, seat.getValue(), seatName + " value");
        }
    }

    @Test
    public void testBEVFullUpdateNoCapacities() {
        Map<String, Object> instances = createBEV();
        ThingCallbackListener updateListener = (ThingCallbackListener) instances
                .get(ThingCallbackListener.class.getCanonicalName());
        VehicleHandler vHandler = (VehicleHandler) instances.get(VehicleHandler.class.getCanonicalName());
        assertNotNull(updateListener);
        assertNotNull(vHandler);

        String raw = loadRaw("src/test/resources/vehiclestatusupdates/vsu-eqa-2.raw");
        VehicleStatusAttributes update = ProtoConverter.raw2Proto(raw, true);
        vHandler.enqueueUpdate(update);
        updateListener.waitForUpdates();

        assertEquals(GROUP_COUNT, updateListener.updatesPerGroupMap.size(), "Group Update Count");
        assertEquals(10, updateListener.getUpdatesForGroup("doors"), "Doors Update Count");
        assertEquals(5, updateListener.getUpdatesForGroup("vehicle"), "Vehcile Update Count");
        assertEquals(8, updateListener.getUpdatesForGroup("windows"), "Windows Update Count");
        assertEquals(12, updateListener.getUpdatesForGroup("trip"), "Trip Update Count");
        assertEquals(10, updateListener.getUpdatesForGroup("tires"), "Tire Update Count");
        // 7 updates: the full update also clears the service-distance channel because this vehicle reports days
        assertEquals(7, updateListener.getUpdatesForGroup("service"), "Service Update Count");
        assertEquals(8, updateListener.getUpdatesForGroup("range"), "Range Update Count");
        assertEquals(POSITIONING_UPDATE_COUNT, updateListener.getUpdatesForGroup("position"), "Position Update Count");
        assertEquals(5, updateListener.getUpdatesForGroup("lock"), "Lock Update Count");
        assertEquals(HVAC_UPDATE_COUNT, updateListener.getUpdatesForGroup("hvac"), "HVAC Update Count");
        assertEquals(12, updateListener.getUpdatesForGroup("charge"), "Charge Update Count");
    }

    @Test
    public void testBEVImperialUnits() {
        Map<String, Object> instances = createBEV();
        ThingCallbackListener updateListener = (ThingCallbackListener) instances
                .get(ThingCallbackListener.class.getCanonicalName());
        VehicleHandler vHandler = (VehicleHandler) instances.get(VehicleHandler.class.getCanonicalName());
        MercedesMeCommandOptionProviderMock commandOptionMock = (MercedesMeCommandOptionProviderMock) instances
                .get(MercedesMeCommandOptionProviderMock.class.getCanonicalName());
        MercedesMeDynamicStateDescriptionProviderMock<?> patternMock = (MercedesMeDynamicStateDescriptionProviderMock<?>) instances
                .get(MercedesMeDynamicStateDescriptionProviderMock.class.getCanonicalName());
        assertNotNull(updateListener);
        assertNotNull(vHandler);
        assertNotNull(commandOptionMock);
        assertNotNull(patternMock);

        // no real capture with imperial units - one representative field per UOM category
        VSUMetadata metadata = VSUMetadata.newBuilder().setStatus(AttributeStatus.VALUE_VALID).build();
        Int64DistanceAttribute rangeElectricMiles = Int64DistanceAttribute.newBuilder().setValue(190)
                .setUnit(VehicleAttributeStatus.DistanceUnit.MILES).setDisplayValue("190").setMetadata(metadata)
                .build();
        DoubleDistanceAttribute distanceStartMiles = DoubleDistanceAttribute.newBuilder().setValue(0.1)
                .setUnit(VehicleAttributeStatus.DistanceUnit.MILES).setDisplayValue("0.1").setMetadata(metadata)
                .build();
        DoublePressureAttribute tirePressurePsi = DoublePressureAttribute.newBuilder().setValue(305.0)
                .setUnit(VehicleAttributeStatus.PressureUnit.PSI).setDisplayValue("3.0").setMetadata(metadata).build();
        TemperaturePointsArrayAttribute.TemperaturePoint zoneF = TemperaturePointsArrayAttribute.TemperaturePoint
                .newBuilder().setZone(TemperaturePointsArrayAttribute.TemperaturePoint.Zone.FRONT_CENTER)
                .setTemperature(DoubleTemperatureAttribute.newBuilder().setValue(68.0)
                        .setUnit(VehicleAttributeStatus.TemperatureUnit.FAHRENHEIT).setDisplayValue("68.0").build())
                .setActive(true).build();
        TemperaturePointsArrayAttribute temperaturePointsF = TemperaturePointsArrayAttribute.newBuilder()
                .addValue(zoneF).setMetadata(metadata).build();
        ChargingstatusEnumAttribute chargingStatus = ChargingstatusEnumAttribute.newBuilder()
                .setValue(Chargingstatus.CHARGINGSTATUS_CHARGE_CABLE_UNPLUGGED).setMetadata(metadata).build();
        ChargingErrorDetailsEnumAttribute chargingError = ChargingErrorDetailsEnumAttribute.newBuilder()
                .setValue(ChargingErrorDetails.CHARGING_ERROR_DETAILS_NO_ERROR).setMetadata(metadata).build();
        VehicleStatusUpdate vsu = VehicleStatusUpdate.newBuilder().setFinOrVin("UNIT_TEST_VIN").setFullUpdate(true)
                .setRangeelectric(rangeElectricMiles).setDistanceStart(distanceStartMiles)
                .setTirepressureFrontLeft(tirePressurePsi).setTemperaturePoints(temperaturePointsF)
                .setChargingstatus(chargingStatus).setChargingErrorDetails(chargingError).build();
        VehicleStatusAttributes update = new VehicleStatusAttributes(true, Mapper.fromVehicleStatusUpdate(vsu));
        vHandler.enqueueUpdate(update);
        updateListener.waitForUpdates();

        // Cable unplugged = 3
        assertEquals("3", updateListener.getResponse("test::bev:charge#status").toFullString(), "Charge Status");
        // No Error = 0
        assertEquals("0", updateListener.getResponse("test::bev:charge#error").toFullString(), "Charge Error");
        assertTrue(updateListener.getResponse("test::bev:range#range-electric").toFullString().endsWith("mi"),
                "Range Electric Unit");
        assertTrue(updateListener.getResponse("test::bev:trip#distance").toFullString().endsWith("mi"),
                "Trip Distance Unit");
        assertTrue(updateListener.getResponse("test::bev:tires#pressure-front-left").toFullString().endsWith("psi"),
                "Pressure Unit");
        assertTrue(updateListener.getResponse("test::bev:hvac#temperature").toFullString().endsWith("°F"),
                "Temperature Unit");
        assertEquals("%.0f °F", patternMock.patternMap.get("test::bev:hvac#temperature"), "Temperature Pattern");
        commandOptionMock.getCommandList("test::bev:hvac#temperature").forEach(cmd -> {
            assertTrue(cmd.getCommand().endsWith(" °F"), "Command Option Fahrenheit Unit");
        });

        // overwrite with EU Units, using a real capture
        String raw = loadRaw("src/test/resources/vehiclestatusupdates/vsu-eqa-2.raw");
        update = ProtoConverter.raw2Proto(raw, true);
        vHandler.enqueueUpdate(update);
        updateListener.waitForUpdates();

        assertEquals("%.1f °C", patternMock.patternMap.get("test::bev:hvac#temperature"), "Temperature Pattern");
        commandOptionMock.getCommandList("test::bev:hvac#temperature").forEach(cmd -> {
            assertTrue(cmd.getCommand().endsWith(" °C"), "Command Option Celsius Unit");
        });
    }

    @Test
    public void testBEVCharging() {
        Map<String, Object> instances = createBEV();
        ThingCallbackListener updateListener = (ThingCallbackListener) instances
                .get(ThingCallbackListener.class.getCanonicalName());
        VehicleHandler vHandler = (VehicleHandler) instances.get(VehicleHandler.class.getCanonicalName());
        assertNotNull(updateListener);
        assertNotNull(vHandler);

        VehicleConfiguration vehicleConfig = new VehicleConfiguration();
        vehicleConfig.batteryCapacity = (float) 66.5;
        vHandler.config = vehicleConfig;

        // no real capture with an active charging session - soc/maxSoc chosen for exact arithmetic
        long timestampMs = 1700000000000L;
        int minutesAfterMidnight = 835; // 13:55
        VSUMetadata metadata = VSUMetadata.newBuilder().setStatus(AttributeStatus.VALUE_VALID)
                .setTimestamp(Timestamp.newBuilder().setSeconds(timestampMs / 1000).build()).build();
        Int64RatioAttribute soc = Int64RatioAttribute.newBuilder().setValue(70)
                .setUnit(VehicleAttributeStatus.RatioUnit.PERCENT).setDisplayValue("70").setMetadata(metadata).build();
        Int64RatioAttribute maxSoc = Int64RatioAttribute.newBuilder().setValue(80)
                .setUnit(VehicleAttributeStatus.RatioUnit.PERCENT).setDisplayValue("80").setMetadata(metadata).build();
        ChargingstatusEnumAttribute chargingStatus = ChargingstatusEnumAttribute.newBuilder()
                .setValue(Chargingstatus.CHARGINGSTATUS_CHARGING).setMetadata(metadata).build();
        ChargingErrorDetailsEnumAttribute chargingError = ChargingErrorDetailsEnumAttribute.newBuilder()
                .setValue(ChargingErrorDetails.CHARGING_ERROR_DETAILS_NO_ERROR).setMetadata(metadata).build();
        Int64ClockHourAttribute endOfCharge = Int64ClockHourAttribute.newBuilder().setValue(minutesAfterMidnight)
                .setMetadata(metadata).build();
        VehicleStatusUpdate vsu = VehicleStatusUpdate.newBuilder().setFinOrVin("UNIT_TEST_VIN").setFullUpdate(true)
                .setSoc(soc).setMaxSoc(maxSoc).setChargingstatus(chargingStatus).setChargingErrorDetails(chargingError)
                .setEndofchargetime(endOfCharge).build();
        VehicleStatusAttributes update = new VehicleStatusAttributes(true, Mapper.fromVehicleStatusUpdate(vsu));
        vHandler.enqueueUpdate(update);
        updateListener.waitForUpdates();

        DateTimeType expectedEndTime = Utils.getEndOfChargeTime(timestampMs, minutesAfterMidnight);
        assertEquals(expectedEndTime.format(DATE_TIME_FORMAT),
                ((DateTimeType) updateListener.getResponse("test::bev:charge#end-time")).format(DATE_TIME_FORMAT),
                "End of Charge Time");
        // Charging = 0
        assertEquals("0", updateListener.getResponse("test::bev:charge#status").toFullString(), "Charge Status");
        // No Error = 0
        assertEquals("0", updateListener.getResponse("test::bev:charge#error").toFullString(), "Charge Error");

        QuantityType<?> energy = (QuantityType<?>) updateListener.getResponse("test::bev:range#energy-to-max-soc");
        assertEquals(6.65, energy.doubleValue(), 0.001, "Energy to max SoC Update");
    }

    @Test
    public void testBEVChargeEndtime() {
        Map<String, Object> instances = createBEV();
        ThingCallbackListener updateListener = (ThingCallbackListener) instances
                .get(ThingCallbackListener.class.getCanonicalName());
        VehicleHandler vHandler = (VehicleHandler) instances.get(VehicleHandler.class.getCanonicalName());
        assertNotNull(updateListener);
        assertNotNull(vHandler);

        // no real capture for the weekday path - reported weekday is 2 days after the first update's timestamp
        long timestampMs = 1700000000000L;
        int minutesAfterMidnight = 835; // 13:55
        VSUMetadata metadata = VSUMetadata.newBuilder().setStatus(AttributeStatus.VALUE_VALID)
                .setTimestamp(Timestamp.newBuilder().setSeconds(timestampMs / 1000).build()).build();
        Int64ClockHourAttribute endOfCharge = Int64ClockHourAttribute.newBuilder().setValue(minutesAfterMidnight)
                .setMetadata(metadata).build();
        VehicleStatusUpdate vsu1 = VehicleStatusUpdate.newBuilder().setFinOrVin("UNIT_TEST_VIN").setFullUpdate(true)
                .setEndofchargetime(endOfCharge).build();
        VehicleStatusAttributes update1 = new VehicleStatusAttributes(true, Mapper.fromVehicleStatusUpdate(vsu1));
        vHandler.enqueueUpdate(update1);
        updateListener.waitForUpdates();

        DateTimeType baseEndTime = (DateTimeType) updateListener.getResponse("test::bev:charge#end-time");
        assertEquals(Utils.getEndOfChargeTime(timestampMs, minutesAfterMidnight).format(DATE_TIME_FORMAT),
                baseEndTime.format(DATE_TIME_FORMAT), "End of Charge Time");

        int storedWeekday = baseEndTime.getZonedDateTime(ZoneId.systemDefault()).getDayOfWeek().getValue();
        int estimatedJavaWeekday = ((storedWeekday - 1 + 2) % 7) + 1;
        // proto Weekday is 0-based starting Monday; java DayOfWeek is 1-based starting Monday
        Weekday estimatedProtoWeekday = Weekday.values()[estimatedJavaWeekday - 1];
        WeekdayEnumAttribute weekdayAttr = WeekdayEnumAttribute.newBuilder().setValue(estimatedProtoWeekday)
                .setMetadata(metadata).build();
        VehicleStatusUpdate vsu2 = VehicleStatusUpdate.newBuilder().setFinOrVin("UNIT_TEST_VIN").setFullUpdate(true)
                .setEndofchargetime(endOfCharge).setEndofChargeTimeWeekday(weekdayAttr).build();
        VehicleStatusAttributes update2 = new VehicleStatusAttributes(true, Mapper.fromVehicleStatusUpdate(vsu2));
        vHandler.enqueueUpdate(update2);
        updateListener.waitForUpdates();

        DateTimeType expectedShifted = new DateTimeType(
                baseEndTime.getZonedDateTime(ZoneId.systemDefault()).plusDays(2));
        assertEquals(expectedShifted.format(DATE_TIME_FORMAT),
                ((DateTimeType) updateListener.getResponse("test::bev:charge#end-time")).format(DATE_TIME_FORMAT),
                "End of Charge Time");
    }

    @Test
    public void testBEVChargeEndtimeMbOs() {
        Map<String, Object> instances = createBEV();
        ThingCallbackListener updateListener = (ThingCallbackListener) instances
                .get(ThingCallbackListener.class.getCanonicalName());
        VehicleHandler vHandler = (VehicleHandler) instances.get(VehicleHandler.class.getCanonicalName());
        assertNotNull(updateListener);
        assertNotNull(vHandler);

        // no capture available - values taken from a GLC EQ log, which reports the charge end time only as
        // charging_prediction_max_soc and has no endofchargetime at all
        long timestampMs = 1700000000000L;
        long predictedEndSeconds = 1700003400L; // timestamp plus 56 minutes
        VSUMetadata metadata = VSUMetadata.newBuilder().setStatus(AttributeStatus.VALUE_VALID)
                .setTimestamp(Timestamp.newBuilder().setSeconds(timestampMs / 1000).build()).build();
        ChargingPredictionSoc prediction = ChargingPredictionSoc.newBuilder()
                .setPredictedEndTime(Timestamp.newBuilder().setSeconds(predictedEndSeconds).build())
                .setPredictedElectricalEnergyRange(370).build();
        VehicleStatusUpdate vsu1 = VehicleStatusUpdate.newBuilder().setFinOrVin("UNIT_TEST_VIN").setFullUpdate(true)
                .setChargingPredictionMaxSoc(ChargingPredictionSocObjectAttribute.newBuilder().setValue(prediction)
                        .setMetadata(metadata).build())
                .build();
        vHandler.enqueueUpdate(new VehicleStatusAttributes(true, Mapper.fromVehicleStatusUpdate(vsu1)));
        updateListener.waitForUpdates();

        DateTimeType expectedEndTime = Utils.getDateTimeType(predictedEndSeconds * 1000);
        assertEquals(expectedEndTime.format(DATE_TIME_FORMAT),
                ((DateTimeType) updateListener.getResponse("test::bev:charge#end-time")).format(DATE_TIME_FORMAT),
                "End of Charge Time");

        // charging ends: the vehicle keeps sending the attribute, but without a prediction - and it does so in a
        // partial update, so the previous value has to be dropped without waiting for the next full update
        ChargingPredictionSoc noPrediction = ChargingPredictionSoc.newBuilder().setPredictedElectricalEnergyRange(370)
                .build();
        VehicleStatusUpdate vsu2 = VehicleStatusUpdate.newBuilder().setFinOrVin("UNIT_TEST_VIN").setFullUpdate(false)
                .setChargingPredictionMaxSoc(ChargingPredictionSocObjectAttribute.newBuilder().setValue(noPrediction)
                        .setMetadata(metadata).build())
                .build();
        vHandler.enqueueUpdate(new VehicleStatusAttributes(false, Mapper.fromVehicleStatusUpdate(vsu2)));
        updateListener.waitForUpdates();

        assertEquals(UnDefType.UNDEF, updateListener.getResponse("test::bev:charge#end-time"),
                "End of Charge Time reset");
    }

    @Test
    public void testBEVChargeEndtimeMbOsCapture() {
        Map<String, Object> instances = createBEV();
        ThingCallbackListener updateListener = (ThingCallbackListener) instances
                .get(ThingCallbackListener.class.getCanonicalName());
        VehicleHandler vHandler = (VehicleHandler) instances.get(VehicleHandler.class.getCanonicalName());
        assertNotNull(updateListener);
        assertNotNull(vHandler);

        // capture of a GLC EQ taken during an active AC charging session at 78 % of a max SoC of 80 %
        String raw = loadRaw("src/test/resources/vehiclestatusupdates/GLC EQ.raw");
        VehicleStatusAttributes update = ProtoConverter.raw2Proto(raw, true);
        vHandler.enqueueUpdate(update);
        updateListener.waitForUpdates();

        assertEquals(Utils.getDateTimeType(1792252144L * 1000).format(DATE_TIME_FORMAT),
                ((DateTimeType) updateListener.getResponse("test::bev:charge#end-time")).format(DATE_TIME_FORMAT),
                "End of Charge Time");
        assertEquals("78 %", updateListener.getResponse("test::bev:range#soc").toFullString(), "SoC");
    }

    @Test
    public void testBEVChargeEndtimeLegacyKeepsPrecedence() {
        Map<String, Object> instances = createBEV();
        ThingCallbackListener updateListener = (ThingCallbackListener) instances
                .get(ThingCallbackListener.class.getCanonicalName());
        VehicleHandler vHandler = (VehicleHandler) instances.get(VehicleHandler.class.getCanonicalName());
        assertNotNull(updateListener);
        assertNotNull(vHandler);

        // vehicles reporting endofchargetime send an empty prediction next to it - that must not overrule them
        long timestampMs = 1700000000000L;
        int minutesAfterMidnight = 835; // 13:55
        VSUMetadata metadata = VSUMetadata.newBuilder().setStatus(AttributeStatus.VALUE_VALID)
                .setTimestamp(Timestamp.newBuilder().setSeconds(timestampMs / 1000).build()).build();
        Int64ClockHourAttribute endOfCharge = Int64ClockHourAttribute.newBuilder().setValue(minutesAfterMidnight)
                .setMetadata(metadata).build();
        VehicleStatusUpdate vsu = VehicleStatusUpdate.newBuilder().setFinOrVin("UNIT_TEST_VIN").setFullUpdate(true)
                .setEndofchargetime(endOfCharge)
                .setChargingPredictionMaxSoc(ChargingPredictionSocObjectAttribute.newBuilder()
                        .setValue(ChargingPredictionSoc.newBuilder().build()).setMetadata(metadata).build())
                .build();
        vHandler.enqueueUpdate(new VehicleStatusAttributes(true, Mapper.fromVehicleStatusUpdate(vsu)));
        updateListener.waitForUpdates();

        assertEquals(Utils.getEndOfChargeTime(timestampMs, minutesAfterMidnight).format(DATE_TIME_FORMAT),
                ((DateTimeType) updateListener.getResponse("test::bev:charge#end-time")).format(DATE_TIME_FORMAT),
                "End of Charge Time");
    }

    @Test
    public void testBEVPartialChargingUpdate() {
        Map<String, Object> instances = createBEV();
        ThingCallbackListener updateListener = (ThingCallbackListener) instances
                .get(ThingCallbackListener.class.getCanonicalName());
        VehicleHandler vHandler = (VehicleHandler) instances.get(VehicleHandler.class.getCanonicalName());
        assertNotNull(updateListener);
        assertNotNull(vHandler);

        // no real capture is a pure two-field delta - built directly
        long timestampMs = 1700000000000L;
        int minutesAfterMidnight = 1245; // 20:45
        VSUMetadata metadata = VSUMetadata.newBuilder().setStatus(AttributeStatus.VALUE_VALID)
                .setTimestamp(Timestamp.newBuilder().setSeconds(timestampMs / 1000).build()).build();
        Int64ClockHourAttribute endOfCharge = Int64ClockHourAttribute.newBuilder().setValue(minutesAfterMidnight)
                .setMetadata(metadata).build();
        DoubleAttribute chargingPower = DoubleAttribute.newBuilder().setValue(2.1).setMetadata(metadata).build();
        VehicleStatusUpdate vsu = VehicleStatusUpdate.newBuilder().setFinOrVin("UNIT_TEST_VIN").setFullUpdate(false)
                .setEndofchargetime(endOfCharge).setChargingPower(chargingPower).build();
        VehicleStatusAttributes update = new VehicleStatusAttributes(false, Mapper.fromVehicleStatusUpdate(vsu));
        vHandler.enqueueUpdate(update);
        updateListener.waitForUpdates();

        assertEquals(2, updateListener.updatesReceived.size(), "Update Count");
        DateTimeType expectedEndTime = Utils.getEndOfChargeTime(timestampMs, minutesAfterMidnight);
        assertEquals(expectedEndTime.format(DATE_TIME_FORMAT),
                ((DateTimeType) updateListener.getResponse("test::bev:charge#end-time")).format(DATE_TIME_FORMAT),
                "End of Charge Time");
        assertEquals("2.1 kW", updateListener.getResponse("test::bev:charge#power").toFullString(), "Charge Power");
    }

    @Test
    public void testBEVPartialGPSUpdate() {
        Map<String, Object> instances = createBEV();
        ThingCallbackListener updateListener = (ThingCallbackListener) instances
                .get(ThingCallbackListener.class.getCanonicalName());
        VehicleHandler vHandler = (VehicleHandler) instances.get(VehicleHandler.class.getCanonicalName());
        assertNotNull(updateListener);
        assertNotNull(vHandler);

        // no real capture for a GPS delta - built with the binding's usual anonymized coordinates
        VSUMetadata metadata = VSUMetadata.newBuilder().setStatus(AttributeStatus.VALUE_VALID).build();
        DoubleAttribute lat = DoubleAttribute.newBuilder().setValue(1.23).setMetadata(metadata).build();
        DoubleAttribute lon = DoubleAttribute.newBuilder().setValue(4.56).setMetadata(metadata).build();
        DoubleAttribute heading = DoubleAttribute.newBuilder().setValue(41.9).setMetadata(metadata).build();
        VehicleStatusUpdate vsu = VehicleStatusUpdate.newBuilder().setFinOrVin("UNIT_TEST_VIN").setFullUpdate(false)
                .setPositionLat(lat).setPositionLong(lon).setPositionHeading(heading).build();
        VehicleStatusAttributes update = new VehicleStatusAttributes(false, Mapper.fromVehicleStatusUpdate(vsu));
        vHandler.enqueueUpdate(update);

        updateListener.waitForUpdates();
        assertEquals(3, updateListener.updatesReceived.size(), "Update Count");
        assertEquals("1.23,4.56", updateListener.getResponse("test::bev:position#gps").toFullString(), "GPS update");
        assertEquals("41.9 °", updateListener.getResponse("test::bev:position#heading").toFullString(),
                "Heading Update");
    }

    @Test
    public void testBEVPartialRangeUpdate() {
        Map<String, Object> instances = createBEV();
        ThingCallbackListener updateListener = (ThingCallbackListener) instances
                .get(ThingCallbackListener.class.getCanonicalName());
        VehicleHandler vHandler = (VehicleHandler) instances.get(VehicleHandler.class.getCanonicalName());
        assertNotNull(updateListener);
        assertNotNull(vHandler);

        String raw = loadRaw("src/test/resources/vehiclestatusupdates/vsu-partial-eqa.raw");
        VehicleStatusAttributes update = ProtoConverter.raw2Proto(raw, false);
        vHandler.enqueueUpdate(update);
        updateListener.waitForUpdates();

        // The capture carries 3 raw fields (maxrange, rangeelectric, overall_range), but maxrange has no
        // channel mapping and overall_range is blocked for a BEV thing, so only rangeelectric yields updates
        assertEquals(2, updateListener.updatesReceived.size(), "Update Count");
        assertEquals("345 km", updateListener.getResponse("test::bev:range#range-electric").toFullString(),
                "Range Electric Update");
        assertEquals("276 km", updateListener.getResponse("test::bev:range#radius-electric").toFullString(),
                "Range Radius Update");
    }

    @Test
    public void testHybridFullUpdateNoCapacities() {
        Thing thingMock = mock(Thing.class);
        when(thingMock.getThingTypeUID()).thenReturn(Constants.THING_TYPE_HYBRID);
        when(thingMock.getUID()).thenReturn(new ThingUID("test", Constants.HYBRID));
        VehicleHandler vh = new VehicleHandler(thingMock, new LocationProviderMock(),
                mock(MercedesMeCommandOptionProvider.class), mock(MercedesMeStateOptionProvider.class));
        vh.accountHandler = mock(AccountHandler.class);
        VehicleConfiguration vehicleConfig = new VehicleConfiguration();
        vh.config = vehicleConfig;
        ThingCallbackListener updateListener = new ThingCallbackListener();
        vh.setCallback(updateListener);

        // No real hybrid capture exists, so this focuses on the hybrid-specific blocking regressions:
        // range-hybrid/fuel-level are blocked for a BEV but must be populated for HYBRID
        VSUMetadata metadata = VSUMetadata.newBuilder().setStatus(AttributeStatus.VALUE_VALID).build();
        DoubleDistanceAttribute overallRange = DoubleDistanceAttribute.newBuilder().setValue(520.0)
                .setUnit(VehicleAttributeStatus.DistanceUnit.KILOMETERS).setDisplayValue("520").setMetadata(metadata)
                .build();
        Int64RatioAttribute tankLevel = Int64RatioAttribute.newBuilder().setValue(60)
                .setUnit(VehicleAttributeStatus.RatioUnit.PERCENT).setDisplayValue("60").setMetadata(metadata).build();
        VehicleStatusUpdate vsu = VehicleStatusUpdate.newBuilder().setFinOrVin("UNIT_TEST_VIN").setFullUpdate(true)
                .setOverallRange(overallRange).setTanklevelpercent(tankLevel).build();
        VehicleStatusAttributes update = new VehicleStatusAttributes(true, Mapper.fromVehicleStatusUpdate(vsu));
        vh.enqueueUpdate(update);
        updateListener.waitForUpdates();

        assertEquals("520 km", updateListener.getResponse("test::hybrid:range#range-hybrid").toFullString(),
                "Range Hybrid Update (blocked for BEV, must be populated for HYBRID)");
        assertEquals("60 %", updateListener.getResponse("test::hybrid:range#fuel-level").toFullString(),
                "Fuel Level Update (blocked for BEV, must be populated for a non-BEV type)");
        assertEquals("0 l", updateListener.getResponse("test::hybrid:range#tank-remain").toFullString(),
                "Tank Remain without configured fuel capacity");
        assertEquals("0 l", updateListener.getResponse("test::hybrid:range#tank-open").toFullString(),
                "Tank Open without configured fuel capacity");
    }

    @Test
    public void testHybridFullUpadteWithCapacities() {
        Thing thingMock = mock(Thing.class);
        when(thingMock.getThingTypeUID()).thenReturn(Constants.THING_TYPE_HYBRID);
        when(thingMock.getUID()).thenReturn(new ThingUID("test", "hybrid"));
        VehicleHandler vh = new VehicleHandler(thingMock, new LocationProviderMock(),
                mock(MercedesMeCommandOptionProvider.class), mock(MercedesMeStateOptionProvider.class));
        vh.accountHandler = mock(AccountHandler.class);
        VehicleConfiguration vehicleConfig = new VehicleConfiguration();
        vehicleConfig.batteryCapacity = (float) 9.2;
        vehicleConfig.fuelCapacity = (float) 59.9;
        vh.config = vehicleConfig;
        ThingCallbackListener updateListener = new ThingCallbackListener();
        vh.setCallback(updateListener);

        // No real hybrid capture exists; soc and tank level are both 50 % so the charged/uncharged/tank
        // arithmetic is exact, and maxSoc stays unset so energy-to-max-soc remains UNDEF
        VSUMetadata metadata = VSUMetadata.newBuilder().setStatus(AttributeStatus.VALUE_VALID).build();
        Int64RatioAttribute soc = Int64RatioAttribute.newBuilder().setValue(50)
                .setUnit(VehicleAttributeStatus.RatioUnit.PERCENT).setDisplayValue("50").setMetadata(metadata).build();
        Int64RatioAttribute tankLevel = Int64RatioAttribute.newBuilder().setValue(50)
                .setUnit(VehicleAttributeStatus.RatioUnit.PERCENT).setDisplayValue("50").setMetadata(metadata).build();
        VehicleStatusUpdate vsu = VehicleStatusUpdate.newBuilder().setFinOrVin("UNIT_TEST_VIN").setFullUpdate(true)
                .setSoc(soc).setTanklevelpercent(tankLevel).build();
        VehicleStatusAttributes update = new VehicleStatusAttributes(true, Mapper.fromVehicleStatusUpdate(vsu));
        vh.enqueueUpdate(update);
        updateListener.waitForUpdates();

        // Test charged / uncharged battery and filled / unfilled tank volume
        QuantityType<?> charged = (QuantityType<?>) updateListener.getResponse("test::hybrid:range#charged");
        assertEquals(4.6, charged.doubleValue(), 0.001, "Battery Charged Update");
        QuantityType<?> uncharged = (QuantityType<?>) updateListener.getResponse("test::hybrid:range#uncharged");
        assertEquals(4.6, uncharged.doubleValue(), 0.001, "Battery Uncharged Update");
        assertEquals(UnDefType.NULL.toFullString(),
                updateListener.getResponse("test::hybrid:range#energy-to-max-soc").toFullString(), "Energy to Max SoC");
        QuantityType<?> tankRemain = (QuantityType<?>) updateListener.getResponse("test::hybrid:range#tank-remain");
        assertEquals(29.95, tankRemain.doubleValue(), 0.001, "Tank Remain Update");
        QuantityType<?> tankOpen = (QuantityType<?>) updateListener.getResponse("test::hybrid:range#tank-open");
        assertEquals(29.95, tankOpen.doubleValue(), 0.001, "Tank Open Update");
    }

    @Test
    public void testEventStorage() {
        Thing thingMock = mock(Thing.class);
        when(thingMock.getThingTypeUID()).thenReturn(Constants.THING_TYPE_BEV);
        when(thingMock.getUID()).thenReturn(new ThingUID("test", Constants.BEV));
        VehicleHandler vh = new VehicleHandler(thingMock, new LocationProviderMock(),
                mock(MercedesMeCommandOptionProvider.class), mock(MercedesMeStateOptionProvider.class));
        vh.accountHandler = mock(AccountHandler.class);
        VehicleConfiguration vehicleConfig = new VehicleConfiguration();
        vh.config = vehicleConfig;
        ThingCallbackListener updateListener = new ThingCallbackListener();
        updateListener.linked = true;
        vh.setCallback(updateListener);

        String raw = loadRaw("src/test/resources/vehiclestatusupdates/vsu-eqa-2.raw");
        VehicleStatusAttributes update = ProtoConverter.raw2Proto(raw, true);
        vh.enqueueUpdate(update);
        updateListener.waitForUpdates();

        assertEquals(GROUP_COUNT, updateListener.updatesPerGroupMap.size(), "Group Update Count");
        assertEquals(10, updateListener.getUpdatesForGroup("doors"), "Doors Update Count");
        // 1 update more due to proto channel connected
        // assertEquals(6, updateListener.getUpdatesForGroup("vehicle"), "Vehcile Update Count");
        assertEquals(8, updateListener.getUpdatesForGroup("windows"), "Windows Update Count");
        assertEquals(12, updateListener.getUpdatesForGroup("trip"), "Trip Update Count");
        assertEquals(10, updateListener.getUpdatesForGroup("tires"), "Tire Update Count");
        // 7 updates: the full update also clears the service-distance channel because this vehicle reports days
        assertEquals(7, updateListener.getUpdatesForGroup("service"), "Service Update Count");
        assertEquals(8, updateListener.getUpdatesForGroup("range"), "Range Update Count");
        assertEquals(POSITIONING_UPDATE_COUNT, updateListener.getUpdatesForGroup("position"), "Position Update Count");
        assertEquals(5, updateListener.getUpdatesForGroup("lock"), "Lock Update Count");
        assertEquals(HVAC_UPDATE_COUNT, updateListener.getUpdatesForGroup("hvac"), "HVAC Update Count");
        assertEquals(12, updateListener.getUpdatesForGroup("charge"), "Charge Update Count");

        /**
         * VehicleHandler fully updated eventStorage shall contain all data
         * Let's simulate an item ad causing a RefreshType command
         * Shall deliver data immediately
         */
        assertEquals(EVENT_STORAGE_COUNT, vh.eventStorage.size());
        assertEquals(EVENT_STORAGE_COUNT, updateListener.updatesReceived.size());
        updateListener = new ThingCallbackListener();
        vh.setCallback(updateListener);
        ChannelUID mileageChannelUID = new ChannelUID(new ThingUID("test", Constants.BEV), Constants.GROUP_RANGE,
                "mileage");

        vh.handleCommand(mileageChannelUID, RefreshType.REFRESH);
        assertEquals(1, updateListener.updatesReceived.size());
    }

    @Test
    public void testProtoChannelLinked() {
        Thing thingMock = mock(Thing.class);
        when(thingMock.getThingTypeUID()).thenReturn(Constants.THING_TYPE_BEV);
        when(thingMock.getUID()).thenReturn(new ThingUID("test", Constants.BEV));
        VehicleHandler vh = new VehicleHandler(thingMock, new LocationProviderMock(),
                mock(MercedesMeCommandOptionProvider.class), mock(MercedesMeStateOptionProvider.class));
        vh.accountHandler = mock(AccountHandler.class);
        VehicleConfiguration vehicleConfig = new VehicleConfiguration();
        vh.config = vehicleConfig;
        ThingCallbackListener updateListener = new ThingCallbackListener();
        vh.setCallback(updateListener);

        String raw = loadRaw("src/test/resources/vehiclestatusupdates/vsu-eqa-2.raw");
        VehicleStatusAttributes update = ProtoConverter.raw2Proto(raw, true);
        vh.enqueueUpdate(update);
        updateListener.waitForUpdates();
        assertFalse(updateListener.updatesReceived.containsKey("test::bev:vehicle#proto-update"),
                "Proto Channel not updated");

        updateListener.linked = true;
        vh.enqueueUpdate(update);
        updateListener.waitForUpdates();
        assertTrue(updateListener.updatesReceived.containsKey("test::bev:vehicle#proto-update"),
                "Proto Channel not updated");
    }

    @Test
    public void testTemperaturePoints() {
        Map<String, Object> instances = createBEV();
        ThingCallbackListener updateListener = (ThingCallbackListener) instances
                .get(ThingCallbackListener.class.getCanonicalName());
        VehicleHandler vHandler = (VehicleHandler) instances.get(VehicleHandler.class.getCanonicalName());
        Thing thing = (Thing) instances.get(Thing.class.getCanonicalName());
        assertNotNull(updateListener);
        assertNotNull(vHandler);
        assertNotNull(thing);

        VehicleStatusAttributes update = buildTwoZoneTemperatureUpdate();
        vHandler.enqueueUpdate(update);
        updateListener.waitForUpdates();
        assertEquals("22 °C", updateListener.getResponse("test::bev:hvac#temperature").toFullString(),
                "Temperature Point One Updated");

        ChannelUID cuid = new ChannelUID(thing.getUID(), Constants.GROUP_HVAC, "zone");
        updateListener = new ThingCallbackListener();
        vHandler.setCallback(updateListener);
        vHandler.handleCommand(cuid, new DecimalType(2));
        assertEquals("2", updateListener.getResponse("test::bev:hvac#zone").toFullString(),
                "Temperature Point One Updated");
        assertEquals("19 °C", updateListener.getResponse("test::bev:hvac#temperature").toFullString(),
                "Temperature Point One Updated");
        vHandler.handleCommand(cuid, new DecimalType(-1));
    }

    @Test
    public void testTemperaturePointSelection() {
        Thing thingMock = mock(Thing.class);
        when(thingMock.getThingTypeUID()).thenReturn(Constants.THING_TYPE_BEV);
        when(thingMock.getUID()).thenReturn(new ThingUID("test", Constants.BEV));
        when(thingMock.getProperties()).thenReturn(Map.of(MB_KEY_COMMAND_TEMPERATURE_CONFIGURE, "true"));
        AccountHandlerMock ahm = new AccountHandlerMock();
        VehicleHandler vh = new VehicleHandler(thingMock, new LocationProviderMock(),
                mock(MercedesMeCommandOptionProvider.class), mock(MercedesMeStateOptionProvider.class));
        vh.accountHandler = ahm;
        useManualTimers(vh);
        VehicleConfiguration vehicleConfig = new VehicleConfiguration();
        vh.config = vehicleConfig;
        ThingCallbackListener updateListener = new ThingCallbackListener();
        vh.setCallback(updateListener);
        VehicleStatusAttributes update = buildTwoZoneTemperatureUpdate();
        vh.enqueueUpdate(update);
        updateListener.waitForUpdates();

        ChannelUID cuid = new ChannelUID(thingMock.getUID(), Constants.GROUP_HVAC, "temperature");
        updateListener = new ThingCallbackListener();
        vh.setCallback(updateListener);
        vh.handleCommand(cuid, QuantityType.valueOf("18 °C"));
        assertEquals("frontLeft", ahm.getCommand().get("zone").toString(), "Zone Selection");
        assertEquals(18, ahm.getCommand().getDouble("temperature_in_celsius"), "Temperature Selection");
        vh.handleCommand(cuid, QuantityType.valueOf("20.5 °C"));
        assertEquals("frontLeft", ahm.getCommand().get("zone").toString(), "Zone Selection");
        assertEquals(20.5, ahm.getCommand().getDouble("temperature_in_celsius"), "Half Degree Temperature Selection");
        // values off the half degree grid must be rounded, not merely cast to double
        vh.handleCommand(cuid, QuantityType.valueOf("20.1 °C"));
        assertEquals(20.0, ahm.getCommand().getDouble("temperature_in_celsius"), "20.1 °C rounds to 20.0 °C");
        vh.handleCommand(cuid, QuantityType.valueOf("20.6 °C"));
        assertEquals(20.5, ahm.getCommand().getDouble("temperature_in_celsius"), "20.6 °C rounds to 20.5 °C");
        vh.handleCommand(cuid, QuantityType.valueOf("20.9 °C"));
        assertEquals(21.0, ahm.getCommand().getDouble("temperature_in_celsius"), "20.9 °C rounds to 21.0 °C");
        vh.handleCommand(cuid, QuantityType.valueOf("20.25 °C"));
        assertEquals(20.5, ahm.getCommand().getDouble("temperature_in_celsius"), "Ties round half up");
        vh.handleCommand(cuid, QuantityType.valueOf("80 °F"));
        assertEquals("frontLeft", ahm.getCommand().get("zone").toString(), "Zone Selection");
        // 80 °F = 26.67 °C, rounded to nearest half degree
        assertEquals(26.5, ahm.getCommand().getDouble("temperature_in_celsius"), "Temperature Selection");
        vh.handleCommand(cuid, QuantityType.valueOf("60 °F"));
        assertEquals(15.5, ahm.getCommand().getDouble("temperature_in_celsius"), "60 °F rounds to 15.5 °C");
        vh.handleCommand(cuid, QuantityType.valueOf("84 °F"));
        assertEquals(29.0, ahm.getCommand().getDouble("temperature_in_celsius"), "84 °F rounds to 29.0 °C");
    }

    @Test
    public void testChargeProgramSelection() {
        Thing thingMock = mock(Thing.class);
        when(thingMock.getThingTypeUID()).thenReturn(Constants.THING_TYPE_BEV);
        when(thingMock.getUID()).thenReturn(new ThingUID("test", Constants.BEV));
        when(thingMock.getProperties()).thenReturn(Map.of(MB_KEY_COMMAND_CHARGE_PROGRAM_CONFIGURE, "true"));
        AccountHandlerMock ahm = new AccountHandlerMock();
        VehicleHandler vh = new VehicleHandler(thingMock, new LocationProviderMock(),
                mock(MercedesMeCommandOptionProvider.class), mock(MercedesMeStateOptionProvider.class));
        vh.accountHandler = ahm;
        useManualTimers(vh);
        VehicleConfiguration vehicleConfig = new VehicleConfiguration();
        vh.config = vehicleConfig;
        ThingCallbackListener updateListener = new ThingCallbackListener();
        vh.setCallback(updateListener);

        String raw = loadRaw("src/test/resources/vehiclestatusupdates/vsu-eqa-2.raw");
        VehicleStatusAttributes update = ProtoConverter.raw2Proto(raw, true);
        vh.enqueueUpdate(update);
        updateListener.waitForUpdates();

        ChannelUID cuid = new ChannelUID(thingMock.getUID(), Constants.GROUP_CHARGE, "max-soc");
        vh.handleCommand(cuid, QuantityType.valueOf("90 %"));
        int selectedChargeProgram = ((DecimalType) updateListener.getResponse("test::bev:charge#program")).intValue();
        // The capture leaves selected_charge_program at its proto3 default (program 0) and protobuf omits
        // default scalar fields, so the outgoing command genuinely carries no "charge_program" key
        assertEquals(0, selectedChargeProgram, "Charge Program initially selected by vehicle");
        assertFalse(ahm.getCommand().has("charge_program"), "Charge Program Command omitted for default (0) program");
        assertEquals(90, ahm.getCommand().getInt("max_soc"), "Charge Program SOC Setting");

        cuid = new ChannelUID(thingMock.getUID(), Constants.GROUP_CHARGE, "program");
        vh.handleCommand(cuid, new DecimalType(3));
        assertEquals(3, Utils.getChargeProgramNumber(ahm.getCommand().get("charge_program").toString()),
                "Charge Program Command");
        assertEquals(100, ahm.getCommand().getInt("max_soc"), "Charge Program SOC Setting");
    }

    @Test
    public void testDoorLockUnlockSelection() {
        Thing thingMock = mock(Thing.class);
        when(thingMock.getThingTypeUID()).thenReturn(Constants.THING_TYPE_BEV);
        when(thingMock.getUID()).thenReturn(new ThingUID("test", Constants.BEV));
        when(thingMock.getProperties()).thenReturn(Map.of(MB_KEY_COMMAND_DOORS_LOCK, "true"));
        AccountHandlerMock ahm = new AccountHandlerMock();
        ahm.config.pin = "1234";
        VehicleHandler vh = new VehicleHandler(thingMock, new LocationProviderMock(),
                mock(MercedesMeCommandOptionProvider.class), mock(MercedesMeStateOptionProvider.class));
        vh.accountHandler = ahm;
        useManualTimers(vh);
        VehicleConfiguration vehicleConfig = new VehicleConfiguration();
        vh.config = vehicleConfig;
        ThingCallbackListener updateListener = new ThingCallbackListener();
        vh.setCallback(updateListener);

        ChannelUID cuid = new ChannelUID(thingMock.getUID(), Constants.GROUP_VEHICLE, "lock");

        // Lock (2) requires no PIN
        vh.handleCommand(cuid, new DecimalType(2));
        assertEquals("doorsLock", ahm.getCommand().get("commandType"), "Lock Command Type");

        // Unlock (0) requires the account's PIN
        vh.handleCommand(cuid, new DecimalType(0));
        assertEquals("doorsUnlock", ahm.getCommand().get("commandType"), "Unlock Command Type");
        assertEquals("1234", ahm.getCommand().get("pin"), "Unlock PIN");

        // Missing PIN must block the unlock command and leave the previous trace untouched
        ahm.config.pin = Constants.NOT_SET;
        vh.handleCommand(cuid, new DecimalType(0));
        assertEquals("doorsUnlock", ahm.getCommand().get("commandType"), "Unlock blocked without PIN");
        assertEquals("1234", ahm.getCommand().get("pin"), "Unlock blocked without PIN keeps last trace");
    }

    @Test
    /**
     * Testing UNRECOGNIZED (-1) values in CommandStatus which throws Exception
     */
    public void testCommandDistribution() {
        Thing thingMock = mock(Thing.class);
        when(thingMock.getThingTypeUID()).thenReturn(Constants.THING_TYPE_BEV);
        when(thingMock.getUID()).thenReturn(new ThingUID("test", Constants.BEV));
        VehicleHandler vh = new VehicleHandler(thingMock, new LocationProviderMock(),
                mock(MercedesMeCommandOptionProvider.class), mock(MercedesMeStateOptionProvider.class));
        AppTwinCommandStatus command = AppTwinCommandStatus.newBuilder().setStateValue(-1).setTypeValue(-1).build();
        AppTwinCommandStatusUpdatesByPID commandPid = AppTwinCommandStatusUpdatesByPID.newBuilder()
                .putUpdatesByPid(Long.MIN_VALUE, command).build();
        try {
            vh.distributeCommandStatus(commandPid);
        } catch (IllegalArgumentException iae) {
            fail();
        }

        // an undecodable status with the request id of the pending command is ignored: no channel changes and it
        // neither links the process nor acknowledges the command
        HvacFixture f = createTrackingFixture();
        String requestId = sendCommand(f);
        f.account().getWriteListeners().get(0).onWritten();
        f.listener().clearUpdates();
        handlerLogger.setLevel(Level.DEBUG);
        logAppender.list.clear();
        f.handler()
                .distributeCommandStatus(AppTwinCommandStatusUpdatesByPID.newBuilder()
                        .putUpdatesByPid(PROCESS, AppTwinCommandStatus.newBuilder().setRequestId(requestId)
                                .setStateValue(-1).setTypeValue(-1).addErrors(error("E-1", "first message")).build())
                        .build());
        assertTrue(f.listener().updates().isEmpty(), "None of the six command channels changed");
        assertTrue(logMessages(Level.DEBUG).isEmpty(), "Nothing logged at debug level for the undecodable status");
        f.scheduler().advance(Duration.ofSeconds(30));
        assertEquals(List.of(EXPECTED_ERROR, resultUpdate("timeout")), commandUpdates(f),
                "The undecodable status did not acknowledge the command");

        // a decodable status keeps the values of the three existing command channels
        HvacFixture g = createTrackingFixture();
        link(g, sendCommand(g));
        g.listener().clearUpdates();
        deliver(g, PROCESS, "", CommandState.FAILED, error("E-1", "first message"));
        assertEquals("350", commandState(g, CMD_NAME).toString(), "Command name");
        assertEquals("6", commandState(g, CMD_STATE).toString(), "Command state");
        assertEquals(Utils.getDateTimeType(STATUS_TIME_MS), commandState(g, CMD_LAST_UPDATE), "Command time");
    }

    @Test
    public void testPositioning() {
        Map<String, Object> instances = createBEV();
        ThingCallbackListener updateListener = (ThingCallbackListener) instances
                .get(ThingCallbackListener.class.getCanonicalName());
        VehicleHandler vHandler = (VehicleHandler) instances.get(VehicleHandler.class.getCanonicalName());
        assertNotNull(updateListener);
        assertNotNull(vHandler);

        String raw = loadRaw("src/test/resources/vehiclestatusupdates/vsu-eqa-2.raw");
        VehicleStatusAttributes update = ProtoConverter.raw2Proto(raw, true);
        vHandler.enqueueUpdate(update);
        updateListener.waitForUpdates();

        assertEquals(POSITIONING_UPDATE_COUNT, updateListener.getUpdatesForGroup("position"), "Position Update Count");
        // position_lat/position_long are anonymized in the fixture (1.23/4.56)
        assertEquals("1.23,4.56", updateListener.getResponse("test::bev:position#gps").toFullString(),
                "Positioning GPS");
        QuantityType<?> heading = (QuantityType<?>) updateListener.getResponse("test::bev:position#heading");
        assertEquals(224.1, heading.doubleValue(), 0.0001, "Positioning Heading");
        assertEquals(5, ((DecimalType) updateListener.getResponse("test::bev:position#status")).intValue(),
                "Positioning Status");
    }

    @Test
    public void testHVAC() {
        Map<String, Object> instances = createBEV();
        ThingCallbackListener updateListener = (ThingCallbackListener) instances
                .get(ThingCallbackListener.class.getCanonicalName());
        VehicleHandler vHandler = (VehicleHandler) instances.get(VehicleHandler.class.getCanonicalName());
        assertNotNull(updateListener);
        assertNotNull(vHandler);

        String raw = loadRaw("src/test/resources/vehiclestatusupdates/vsu-eqa-2.raw");
        VehicleStatusAttributes update = ProtoConverter.raw2Proto(raw, true);
        vHandler.enqueueUpdate(update);
        updateListener.waitForUpdates();

        assertEquals(HVAC_UPDATE_COUNT, updateListener.getUpdatesForGroup("hvac"), "HVAC Update Count");
        assertEquals(0, ((DecimalType) updateListener.getResponse("test::bev:hvac#ac-status")).intValue(),
                "AC Statuns");
        assertEquals(UnDefType.UNDEF, updateListener.getResponse("test::bev:hvac#aux-status"), "Aux Heating Status");
    }

    @Test
    public void testEcoScore() {
        Map<String, Object> instances = createBEV();
        ThingCallbackListener updateListener = (ThingCallbackListener) instances
                .get(ThingCallbackListener.class.getCanonicalName());
        VehicleHandler vHandler = (VehicleHandler) instances.get(VehicleHandler.class.getCanonicalName());
        assertNotNull(updateListener);
        assertNotNull(vHandler);

        String raw = loadRaw("src/test/resources/vehiclestatusupdates/vsu-eqa-2.raw");
        VehicleStatusAttributes update = ProtoConverter.raw2Proto(raw, true);
        vHandler.enqueueUpdate(update);
        updateListener.waitForUpdates();

        assertEquals("2 %", updateListener.getResponse("test::bev:eco#accel").toFullString(), "Eco Acceleration");
        assertEquals("3 %", updateListener.getResponse("test::bev:eco#coasting").toFullString(), "Eco Coasting");
        assertEquals("6 %", updateListener.getResponse("test::bev:eco#constant").toFullString(), "Eco Constant");
        // ecoscorebonusrange is the proto3 default 0.0 in the capture, so compare numerically
        QuantityType<?> bonus = (QuantityType<?>) updateListener.getResponse("test::bev:eco#bonus");
        assertEquals(0.0, bonus.doubleValue(), 0.0001, "Eco Bonus");
        assertEquals(ECOSCORE_UPDATE_COUNT, updateListener.getUpdatesForGroup("eco"), "ECO Update Count");
    }

    @Test
    public void testAdBlue() {
        Map<String, Object> instances = createCombustion();
        ThingCallbackListener updateListener = (ThingCallbackListener) instances
                .get(ThingCallbackListener.class.getCanonicalName());
        VehicleHandler vHandler = (VehicleHandler) instances.get(VehicleHandler.class.getCanonicalName());
        assertNotNull(updateListener);
        assertNotNull(vHandler);

        // no real capture reports AdBlue (CLA 250.raw/GLB 250.raw report VALUE_NOT_AVAILABLE)
        VSUMetadata metadata = VSUMetadata.newBuilder().setStatus(AttributeStatus.VALUE_VALID).build();
        Int64RatioAttribute adBlueLevel = Int64RatioAttribute.newBuilder().setValue(29)
                .setUnit(VehicleAttributeStatus.RatioUnit.PERCENT).setDisplayValue("29").setMetadata(metadata).build();
        VehicleStatusUpdate vsu = VehicleStatusUpdate.newBuilder().setFinOrVin("UNIT_TEST_VIN").setFullUpdate(true)
                .setTankLevelAdBlue(adBlueLevel).build();
        VehicleStatusAttributes update = new VehicleStatusAttributes(true, Mapper.fromVehicleStatusUpdate(vsu));
        vHandler.enqueueUpdate(update);
        updateListener.waitForUpdates();

        assertEquals("29 %", updateListener.getResponse("test::combustion:range#adblue-level").toFullString(),
                "AdBlue Tank Level");
    }

    @Test
    public void testChargeProgramUpdate() {
        Map<String, Object> instances = createBEV();
        ThingCallbackListener updateListener = (ThingCallbackListener) instances
                .get(ThingCallbackListener.class.getCanonicalName());
        VehicleHandler vHandler = (VehicleHandler) instances.get(VehicleHandler.class.getCanonicalName());
        assertNotNull(updateListener);
        assertNotNull(vHandler);

        VehicleConfiguration vehicleConfig = new VehicleConfiguration();
        vehicleConfig.batteryCapacity = (float) 66.5;
        vHandler.config = vehicleConfig;

        // Exercises the flat-maxSoc fallback (no chargePrograms list), with exact arithmetic:
        // (80-70)*66.5/100 = 6.65, then (90-70)*66.5/100 = 13.3
        VSUMetadata metadata = VSUMetadata.newBuilder().setStatus(AttributeStatus.VALUE_VALID).build();
        Int64RatioAttribute soc = Int64RatioAttribute.newBuilder().setValue(70)
                .setUnit(VehicleAttributeStatus.RatioUnit.PERCENT).setDisplayValue("70").setMetadata(metadata).build();
        Int64RatioAttribute maxSoc80 = Int64RatioAttribute.newBuilder().setValue(80)
                .setUnit(VehicleAttributeStatus.RatioUnit.PERCENT).setDisplayValue("80").setMetadata(metadata).build();
        VehicleStatusUpdate initVsu = VehicleStatusUpdate.newBuilder().setFinOrVin("UNIT_TEST_VIN").setFullUpdate(true)
                .setSoc(soc).setMaxSoc(maxSoc80).build();
        VehicleStatusAttributes update = new VehicleStatusAttributes(true, Mapper.fromVehicleStatusUpdate(initVsu));
        vHandler.enqueueUpdate(update);
        updateListener.waitForUpdates();

        assertEquals("80 %", updateListener.getResponse("test::bev:charge#max-soc").toFullString(), "Max SoC init");
        QuantityType<?> energy = (QuantityType<?>) updateListener.getResponse("test::bev:range#energy-to-max-soc");
        assertEquals(6.65, energy.doubleValue(), 0.001, "Energy to max SoC init");

        // Partial update - only maxSoc changes
        Int64RatioAttribute maxSoc90 = Int64RatioAttribute.newBuilder().setValue(90)
                .setUnit(VehicleAttributeStatus.RatioUnit.PERCENT).setDisplayValue("90").setMetadata(metadata).build();
        VehicleStatusUpdate partialVsu = VehicleStatusUpdate.newBuilder().setFinOrVin("UNIT_TEST_VIN")
                .setFullUpdate(false).setMaxSoc(maxSoc90).build();
        update = new VehicleStatusAttributes(false, Mapper.fromVehicleStatusUpdate(partialVsu));
        vHandler.enqueueUpdate(update);
        updateListener.waitForUpdates();

        energy = (QuantityType<?>) updateListener.getResponse("test::bev:range#energy-to-max-soc");
        assertEquals("90 %", updateListener.getResponse("test::bev:charge#max-soc").toFullString(), "Max SoC update");
        assertEquals(13.3, energy.doubleValue(), 0.001, "Energy to max SoC Update");
    }

    /**
     * MB-BEV-CLA reports flat maxSoc attributes with no chargePrograms list: charge#max-soc must still be
     * populated, and commanding it must send ChargingConfigure instead of ChargeProgramConfigure.
     */
    @Test
    public void testMaxSocFallbackWithoutChargePrograms() {
        Thing thingMock = mock(Thing.class);
        when(thingMock.getThingTypeUID()).thenReturn(Constants.THING_TYPE_BEV);
        when(thingMock.getUID()).thenReturn(new ThingUID("test", Constants.BEV));
        when(thingMock.getProperties()).thenReturn(Map.of(MB_KEY_COMMAND_CHARGE_PROGRAM_CONFIGURE, "true"));
        AccountHandlerMock ahm = new AccountHandlerMock();
        VehicleHandler vHandler = new VehicleHandler(thingMock, new LocationProviderMock(),
                mock(MercedesMeCommandOptionProvider.class), mock(MercedesMeStateOptionProvider.class));
        vHandler.accountHandler = ahm;
        useManualTimers(vHandler);
        VehicleConfiguration vehicleConfig = new VehicleConfiguration();
        vHandler.config = vehicleConfig;
        ThingCallbackListener updateListener = new ThingCallbackListener();
        vHandler.setCallback(updateListener);

        // CLA 250.raw is a real capture of this scenario: no chargePrograms list, flat maxSoc (100 %)
        String raw = loadRaw("src/test/resources/vehiclestatusupdates/CLA 250.raw");
        VehicleStatusAttributes update = ProtoConverter.raw2Proto(raw, true);
        vHandler.enqueueUpdate(update);
        updateListener.waitForUpdates();

        assertEquals("100 %", updateListener.getResponse("test::bev:charge#max-soc").toFullString(),
                "Max SoC from flat attribute fallback");

        ChannelUID cuid = new ChannelUID(thingMock.getUID(), Constants.GROUP_CHARGE, "max-soc");
        vHandler.handleCommand(cuid, QuantityType.valueOf("70 %"));
        assertEquals(70, ahm.getCommand().getInt("max_soc"),
                "ChargingConfigure command sent instead of ChargeProgramConfigure");
    }

    @Test
    public void testForceUpdateDelegatesToAccountHandler() {
        Thing thingMock = mock(Thing.class);
        when(thingMock.getThingTypeUID()).thenReturn(Constants.THING_TYPE_BEV);
        when(thingMock.getUID()).thenReturn(new ThingUID("test", Constants.BEV));
        when(thingMock.getProperties()).thenReturn(Map.of());
        VehicleHandler vHandler = new VehicleHandler(thingMock, new LocationProviderMock(),
                mock(MercedesMeCommandOptionProvider.class), mock(MercedesMeStateOptionProvider.class));
        VehicleConfiguration vehicleConfig = new VehicleConfiguration();
        vehicleConfig.vin = "UNIT_TEST_VIN";
        vHandler.config = vehicleConfig;
        AccountHandler accountMock = mock(AccountHandler.class);
        vHandler.accountHandler = accountMock;

        vHandler.forceUpdate();

        verify(accountMock).forceUpdate("UNIT_TEST_VIN");
    }

    @Test
    public void testForceUpdateWithoutAccountIsIgnored() {
        Thing thingMock = mock(Thing.class);
        when(thingMock.getThingTypeUID()).thenReturn(Constants.THING_TYPE_BEV);
        when(thingMock.getUID()).thenReturn(new ThingUID("test", Constants.BEV));
        when(thingMock.getProperties()).thenReturn(Map.of());
        VehicleHandler vHandler = new VehicleHandler(thingMock, new LocationProviderMock(),
                mock(MercedesMeCommandOptionProvider.class), mock(MercedesMeStateOptionProvider.class));
        vHandler.accountHandler = null;

        // no exception means the missing account is ignored instead of breaking the rule
        vHandler.forceUpdate();
    }

    // ---- Setpoint temperature keeps half degrees

    @Test
    void whenHalfDegreeIsCommandedThenRequestContainsHalfDegree() {
        HvacFixture f = createConfigurableFixture();
        f.handler().handleUpdate(buildTwoZoneTemperatureUpdate());

        f.handler().handleCommand(f.channel("temperature"), QuantityType.valueOf("22.5 °C"));

        TemperatureConfigure tc = temperatureRequest(f.onlyRequest());
        assertEquals(1, tc.getTemperaturePointsCount(), "Zones in request");
        assertEquals(1, tc.getTemperaturePoints(0).getZoneValue(), "Selected zone");
        assertEquals(22.5, tc.getTemperaturePoints(0).getTemperatureInCelsius(), "Temperature");
    }

    @Test
    void whenValueBetweenStepsIsCommandedThenRequestIsRoundedToNearestHalfDegree() {
        HvacFixture f = createConfigurableFixture();
        f.handler().handleUpdate(buildTwoZoneTemperatureUpdate());

        f.handler().handleCommand(f.channel("temperature"), QuantityType.valueOf("22.2 °C"));
        f.handler().handleCommand(f.channel("temperature"), QuantityType.valueOf("22.25 °C"));

        assertEquals(2, f.sent().size(), "Number of requests sent");
        assertEquals(22.0, temperatureRequest(f.sent().get(0).getCommandRequest()).getTemperaturePoints(0)
                .getTemperatureInCelsius(), "22.2 °C");
        assertEquals(22.5, temperatureRequest(f.sent().get(1).getCommandRequest()).getTemperaturePoints(0)
                .getTemperatureInCelsius(), "22.25 °C is a tie and rounds up");
    }

    @Test
    void whenFahrenheitIsCommandedThenRequestContainsRoundedCelsius() {
        HvacFixture f = createConfigurableFixture();
        f.handler().handleUpdate(buildTwoZoneTemperatureUpdate());

        f.handler().handleCommand(f.channel("temperature"), QuantityType.valueOf("72 °F"));

        assertEquals(22.0, temperatureRequest(f.onlyRequest()).getTemperaturePoints(0).getTemperatureInCelsius(),
                "72 °F is 22.22 °C");
    }

    @Test
    void whenTemperatureCommandIsNotSupportedThenNothingIsSent() {
        HvacFixture f = createHvacFixture(Map.of(MB_KEY_COMMAND_TEMPERATURE_CONFIGURE, "false"));
        f.handler().handleUpdate(buildTwoZoneTemperatureUpdate());

        f.handler().handleCommand(f.channel("temperature"), QuantityType.valueOf("22.5 °C"));

        assertTrue(f.sent().isEmpty(), "Nothing sent");
    }

    // ---- Zone selection is local

    @Test
    void whenExistingZoneIsSelectedThenNothingIsSent() {
        HvacFixture f = createConfigurableFixture();
        f.handler().handleUpdate(buildTwoZoneTemperatureUpdate());

        f.handler().handleCommand(f.channel("zone"), new DecimalType(2));

        assertEquals("2", f.state("zone").toFullString(), "Selected zone");
        assertEquals("19 °C", f.state("temperature").toFullString(), "Setpoint of selected zone");
        assertTrue(f.sent().isEmpty(), "Nothing sent");
    }

    @Test
    void whenUnknownZoneIsSelectedThenSelectionStaysAndNothingIsSent() {
        HvacFixture f = createConfigurableFixture();
        f.handler().handleUpdate(buildTwoZoneTemperatureUpdate());
        f.handler().handleCommand(f.channel("zone"), new DecimalType(2));

        f.handler().handleCommand(f.channel("zone"), new DecimalType(5));

        assertEquals("2", f.state("zone").toFullString(), "Selected zone");
        assertEquals("19 °C", f.state("temperature").toFullString(), "Setpoint of selected zone");
        assertTrue(f.sent().isEmpty(), "Nothing sent");
    }

    // ---- Zone temperatures are readable

    @Test
    void whenCarReportsTwoZonesThenFrontChannelsShowSetpointsAndRearChannelsAreUndef() {
        HvacFixture f = createConfigurableFixture();

        f.handler().handleUpdate(buildTwoZoneTemperatureUpdate());

        assertEquals("22 °C", f.state(OH_CHANNEL_TEMPERATURE_FRONT_LEFT).toFullString(), "Front left");
        assertEquals("19 °C", f.state(OH_CHANNEL_TEMPERATURE_FRONT_RIGHT).toFullString(), "Front right");
        assertEquals(UnDefType.UNDEF, f.state(OH_CHANNEL_TEMPERATURE_REAR_LEFT), "Rear left");
        assertEquals(UnDefType.UNDEF, f.state(OH_CHANNEL_TEMPERATURE_REAR_RIGHT), "Rear right");
        assertTrue(f.listener().updatesReceived.containsKey("test::bev:hvac#" + OH_CHANNEL_TEMPERATURE_REAR_LEFT),
                "Rear left explicitly set");
    }

    @Test
    void whenCarReportsFourZonesThenEachChannelShowsItsOwnSetpoint() {
        HvacFixture f = createConfigurableFixture();

        f.handler()
                .handleUpdate(buildTemperatureUpdate(true, new ZonePoint(Zone.FRONT_LEFT, 21.0),
                        new ZonePoint(Zone.FRONT_RIGHT, 22.0), new ZonePoint(Zone.REAR_LEFT, 23.0),
                        new ZonePoint(Zone.REAR_RIGHT, 24.5)));

        assertEquals("21 °C", f.state(OH_CHANNEL_TEMPERATURE_FRONT_LEFT).toFullString(), "Front left");
        assertEquals("22 °C", f.state(OH_CHANNEL_TEMPERATURE_FRONT_RIGHT).toFullString(), "Front right");
        assertEquals("23 °C", f.state(OH_CHANNEL_TEMPERATURE_REAR_LEFT).toFullString(), "Rear left");
        assertEquals("24.5 °C", f.state(OH_CHANNEL_TEMPERATURE_REAR_RIGHT).toFullString(), "Rear right");
    }

    @Test
    void whenPartialUpdateHasNoTemperaturePointsThenZoneChannelsAreNotTouched() {
        HvacFixture f = createConfigurableFixture();
        f.handler().handleUpdate(buildTwoZoneTemperatureUpdate());
        ThingCallbackListener afterPartial = new ThingCallbackListener();
        f.handler().setCallback(afterPartial);

        f.handler().handleUpdate(buildTemperatureUpdate(false));

        assertNull(afterPartial.updatesReceived.get("test::bev:hvac#" + OH_CHANNEL_TEMPERATURE_FRONT_LEFT),
                "Front left untouched");
        assertNull(afterPartial.updatesReceived.get("test::bev:hvac#" + OH_CHANNEL_TEMPERATURE_FRONT_RIGHT),
                "Front right untouched");
        assertNull(afterPartial.updatesReceived.get("test::bev:hvac#" + OH_CHANNEL_TEMPERATURE_VEHICLE),
                "Vehicle untouched");
        assertEquals("22 °C", f.state(OH_CHANNEL_TEMPERATURE_FRONT_LEFT).toFullString(), "Value kept");
    }

    @Test
    void whenFullUpdateHasNoTemperaturePointsThenAllZoneChannelsAreUndef() {
        HvacFixture f = createConfigurableFixture();
        f.handler().handleUpdate(buildTwoZoneTemperatureUpdate());

        f.handler().handleUpdate(buildTemperatureUpdate(true));

        for (String channel : List.of(OH_CHANNEL_TEMPERATURE_FRONT_LEFT, OH_CHANNEL_TEMPERATURE_FRONT_RIGHT,
                OH_CHANNEL_TEMPERATURE_REAR_LEFT, OH_CHANNEL_TEMPERATURE_REAR_RIGHT, OH_CHANNEL_TEMPERATURE_VEHICLE)) {
            assertEquals(UnDefType.UNDEF, f.state(channel), channel);
        }
        assertFalse(f.handler().setTemperatures(22, 22, null, null), "no zone is known any more");
        f.handler().handleCommand(f.channel(OH_CHANNEL_TEMPERATURE_VEHICLE), QuantityType.valueOf("22.5 °C"));
        assertTrue(f.sent().isEmpty(), "no request with the old zones");
    }

    @Test
    void whenFullUpdateHasAnEmptyTemperaturePointListThenNoZoneIsUsedForCommands() {
        HvacFixture f = createConfigurableFixture();
        f.handler().handleUpdate(buildTwoZoneTemperatureUpdate());
        VSUMetadata metadata = VSUMetadata.newBuilder().setStatus(AttributeStatus.VALUE_VALID).build();
        VehicleStatusUpdate vsu = VehicleStatusUpdate.newBuilder().setFinOrVin("UNIT_TEST_VIN").setFullUpdate(true)
                .setTemperaturePoints(TemperaturePointsArrayAttribute.newBuilder().setMetadata(metadata)).build();

        f.handler().handleUpdate(new VehicleStatusAttributes(true, Mapper.fromVehicleStatusUpdate(vsu)));

        assertEquals(UnDefType.UNDEF, f.state(OH_CHANNEL_TEMPERATURE_FRONT_LEFT));
        assertFalse(f.handler().setTemperatures(22, 22, null, null), "no zone is known any more");
        assertTrue(f.sent().isEmpty(), "no request with the old zones");
    }

    @Test
    void whenAFullUpdateDropsTheSelectedZoneThenTheFirstReportedZoneIsSelected() {
        HvacFixture f = createConfigurableFixture();
        f.handler().handleUpdate(buildTwoZoneTemperatureUpdate());
        f.handler().handleCommand(f.channel("zone"), new DecimalType(2));

        f.handler().handleUpdate(buildTemperatureUpdate(true, new ZonePoint(Zone.FRONT_LEFT, 21.0)));

        assertEquals("1", f.state("zone").toString(), "selected zone");
        assertEquals("21 °C", f.state(OH_CHANNEL_TEMPERATURE).toFullString(), "temperature of the selected zone");
    }

    @Test
    void whenAFullUpdateDropsTheSelectedZoneThenATemperatureCommandTargetsTheNewSelection() {
        HvacFixture f = createConfigurableFixture();
        f.handler().handleUpdate(buildTwoZoneTemperatureUpdate());
        f.handler().handleCommand(f.channel("zone"), new DecimalType(2));
        f.handler().handleUpdate(buildTemperatureUpdate(true, new ZonePoint(Zone.FRONT_LEFT, 21.0)));

        f.handler().handleCommand(f.channel(OH_CHANNEL_TEMPERATURE), QuantityType.valueOf("23 °C"));

        TemperatureConfigure tc = temperatureRequest(f.onlyRequest());
        assertEquals(1, tc.getTemperaturePointsCount(), "Zones in request");
        assertEquals(1, tc.getTemperaturePoints(0).getZoneValue(), "Front left");
    }

    @Test
    void whenNoZoneIsReportedThenATemperatureCommandSendsNothing() {
        HvacFixture f = createConfigurableFixture();
        f.handler().handleUpdate(buildTwoZoneTemperatureUpdate());
        f.handler().handleUpdate(buildTemperatureUpdate(true));

        f.handler().handleCommand(f.channel(OH_CHANNEL_TEMPERATURE), QuantityType.valueOf("23 °C"));

        assertTrue(f.sent().isEmpty(), "Nothing sent");
    }

    @Test
    void whenFullUpdateHasFewerZonesThenCommandsExcludeTheDroppedZone() {
        HvacFixture f = createConfigurableFixture();
        f.handler().handleUpdate(buildTwoZoneTemperatureUpdate());

        f.handler().handleUpdate(buildTemperatureUpdate(true, new ZonePoint(Zone.FRONT_LEFT, 21.0)));

        assertTrue(f.handler().setTemperatures(22, 23, null, null));
        TemperatureConfigure tc = temperatureRequest(f.onlyRequest());
        assertEquals(1, tc.getTemperaturePointsCount(), "Zones in request");
        assertEquals(1, tc.getTemperaturePoints(0).getZoneValue(), "Front left only");
    }

    @Test
    void whenPartialUpdateFollowsAFullUpdateWithFewerZonesThenTheDroppedZoneIsNotShownAgain() {
        HvacFixture f = createConfigurableFixture();
        f.handler().handleUpdate(buildTwoZoneTemperatureUpdate());
        f.handler().handleUpdate(buildTemperatureUpdate(true, new ZonePoint(Zone.FRONT_LEFT, 21.0)));

        f.handler().handleUpdate(buildTemperatureUpdate(false, new ZonePoint(Zone.FRONT_LEFT, 24.0)));

        assertEquals("24 °C", f.state(OH_CHANNEL_TEMPERATURE_FRONT_LEFT).toFullString(), "Front left updated");
        assertEquals(UnDefType.UNDEF, f.state(OH_CHANNEL_TEMPERATURE_FRONT_RIGHT), "Front right stays unknown");
    }

    @Test
    void whenZoneSetpointChangesThenSelectedZoneTemperatureStaysUnchanged() {
        HvacFixture f = createConfigurableFixture();
        f.handler().handleUpdate(buildTwoZoneTemperatureUpdate());
        f.handler().handleCommand(f.channel("zone"), new DecimalType(2));
        ThingCallbackListener afterChange = new ThingCallbackListener();
        f.handler().setCallback(afterChange);

        f.handler().handleUpdate(buildTemperatureUpdate(false, new ZonePoint(Zone.FRONT_LEFT, 24.0)));

        assertEquals("24 °C",
                afterChange.getResponse("test::bev:hvac#" + OH_CHANNEL_TEMPERATURE_FRONT_LEFT).toFullString(),
                "New front left setpoint");
        assertNull(afterChange.updatesReceived.get("test::bev:hvac#temperature"), "Selected zone temperature");
        assertNull(afterChange.updatesReceived.get("test::bev:hvac#zone"), "Selected zone");
        assertEquals("19 °C", f.state("temperature").toFullString(), "Temperature of zone 2 kept");
    }

    // ---- Whole-vehicle temperature

    @Test
    void whenVehicleTemperatureIsSetOnTwoZoneCarThenOneRequestCarriesBothZones() {
        HvacFixture f = createConfigurableFixture();
        f.handler().handleUpdate(buildTwoZoneTemperatureUpdate());

        f.handler().handleCommand(f.channel(OH_CHANNEL_TEMPERATURE_VEHICLE), QuantityType.valueOf("22.5 °C"));

        TemperatureConfigure tc = temperatureRequest(f.onlyRequest());
        assertEquals(2, tc.getTemperaturePointsCount(), "Zones in request");
        assertEquals(1, tc.getTemperaturePoints(0).getZoneValue(), "First zone");
        assertEquals(22.5, tc.getTemperaturePoints(0).getTemperatureInCelsius(), "First temperature");
        assertEquals(2, tc.getTemperaturePoints(1).getZoneValue(), "Second zone");
        assertEquals(22.5, tc.getTemperaturePoints(1).getTemperatureInCelsius(), "Second temperature");
    }

    @Test
    void whenVehicleTemperatureIsSetOnFourZoneCarThenZonesAreInVehicleOrder() {
        HvacFixture f = createConfigurableFixture();
        // reported in a different order than the vehicle demands for a request
        f.handler()
                .handleUpdate(buildTemperatureUpdate(true, new ZonePoint(Zone.REAR_RIGHT, 20.0),
                        new ZonePoint(Zone.FRONT_LEFT, 22.0), new ZonePoint(Zone.REAR_LEFT, 20.0),
                        new ZonePoint(Zone.FRONT_RIGHT, 22.0)));

        f.handler().handleCommand(f.channel(OH_CHANNEL_TEMPERATURE_VEHICLE), QuantityType.valueOf("21 °C"));

        TemperatureConfigure tc = temperatureRequest(f.onlyRequest());
        assertEquals(4, tc.getTemperaturePointsCount(), "Zones in request");
        // frontLeft = 1, frontRight = 2, rearLeft = 4, rearRight = 5
        int[] expectedZones = { 1, 2, 4, 5 };
        for (int i = 0; i < expectedZones.length; i++) {
            assertEquals(expectedZones[i], tc.getTemperaturePoints(i).getZoneValue(), "Zone at position " + i);
            assertEquals(21.0, tc.getTemperaturePoints(i).getTemperatureInCelsius(), "Temperature at position " + i);
        }
    }

    @Test
    void whenVehicleTemperatureIsBetweenStepsThenItIsRoundedToHalfDegree() {
        HvacFixture f = createConfigurableFixture();
        f.handler().handleUpdate(buildTwoZoneTemperatureUpdate());

        f.handler().handleCommand(f.channel(OH_CHANNEL_TEMPERATURE_VEHICLE), QuantityType.valueOf("72 °F"));

        TemperatureConfigure tc = temperatureRequest(f.onlyRequest());
        assertEquals(22.0, tc.getTemperaturePoints(0).getTemperatureInCelsius(), "First zone");
        assertEquals(22.0, tc.getTemperaturePoints(1).getTemperatureInCelsius(), "Second zone");
    }

    @Test
    void whenNoZoneIsReportedThenVehicleTemperatureSendsNothing() {
        HvacFixture f = createConfigurableFixture();

        f.handler().handleCommand(f.channel(OH_CHANNEL_TEMPERATURE_VEHICLE), QuantityType.valueOf("22 °C"));

        assertTrue(f.sent().isEmpty(), "Nothing sent");
    }

    @Test
    void whenTemperatureCommandIsNotSupportedThenVehicleTemperatureSendsNothing() {
        HvacFixture f = createHvacFixture(Map.of(MB_KEY_COMMAND_TEMPERATURE_CONFIGURE, "false"));
        f.handler().handleUpdate(buildTwoZoneTemperatureUpdate());

        f.handler().handleCommand(f.channel(OH_CHANNEL_TEMPERATURE_VEHICLE), QuantityType.valueOf("22 °C"));

        assertTrue(f.sent().isEmpty(), "Nothing sent");
    }

    @Test
    void whenZonesHaveSameSetpointThenVehicleChannelShowsIt() {
        HvacFixture f = createConfigurableFixture();

        f.handler().handleUpdate(buildTemperatureUpdate(true, new ZonePoint(Zone.FRONT_LEFT, 22.0),
                new ZonePoint(Zone.FRONT_RIGHT, 22.0)));

        assertEquals("22 °C", f.state(OH_CHANNEL_TEMPERATURE_VEHICLE).toFullString(), "Vehicle setpoint");
    }

    @Test
    void whenZonesHaveDifferentSetpointsThenVehicleChannelIsUndef() {
        HvacFixture f = createConfigurableFixture();

        f.handler().handleUpdate(buildTwoZoneTemperatureUpdate());

        assertEquals(UnDefType.UNDEF, f.state(OH_CHANNEL_TEMPERATURE_VEHICLE), "Vehicle setpoint");
        assertTrue(f.listener().updatesReceived.containsKey("test::bev:hvac#" + OH_CHANNEL_TEMPERATURE_VEHICLE),
                "Vehicle channel explicitly set");
    }

    @Test
    void whenVehicleTemperatureIsSetThenSelectedZoneIsNotChanged() {
        HvacFixture f = createConfigurableFixture();
        f.handler().handleUpdate(buildTwoZoneTemperatureUpdate());
        f.handler().handleCommand(f.channel("zone"), new DecimalType(2));
        ThingCallbackListener afterCommand = new ThingCallbackListener();
        f.handler().setCallback(afterCommand);

        f.handler().handleCommand(f.channel(OH_CHANNEL_TEMPERATURE_VEHICLE), QuantityType.valueOf("21 °C"));

        assertNull(afterCommand.updatesReceived.get("test::bev:hvac#zone"), "Zone not touched");
        assertEquals("2", f.state("zone").toFullString(), "Selected zone");
    }

    // ---- Temperature action

    private static void assertPoint(TemperatureConfigure tc, int index, int expectedZone, double expectedCelsius) {
        assertEquals(expectedZone, tc.getTemperaturePoints(index).getZoneValue(), "Zone at position " + index);
        assertEquals(expectedCelsius, tc.getTemperaturePoints(index).getTemperatureInCelsius(),
                "Temperature at position " + index);
    }

    private static HvacFixture createFourZoneFixture() {
        HvacFixture f = createConfigurableFixture();
        f.handler()
                .handleUpdate(buildTemperatureUpdate(true, new ZonePoint(Zone.FRONT_LEFT, 22.0),
                        new ZonePoint(Zone.FRONT_RIGHT, 19.0), new ZonePoint(Zone.REAR_LEFT, 21.0),
                        new ZonePoint(Zone.REAR_RIGHT, 20.0)));
        return f;
    }

    @Test
    void whenTemperaturesAreGivenOnTwoZoneCarThenOneRequestCarriesFrontLeftThenFrontRight() {
        HvacFixture f = createConfigurableFixture();
        f.handler().handleUpdate(buildTwoZoneTemperatureUpdate());

        boolean sent = f.handler().setTemperatures(QuantityType.valueOf("22.5 °C"), 19, null, null);

        assertTrue(sent, "Result");
        TemperatureConfigure tc = temperatureRequest(f.onlyRequest());
        assertEquals(2, tc.getTemperaturePointsCount(), "Zones in request");
        assertPoint(tc, 0, 1, 22.5);
        assertPoint(tc, 1, 2, 19.0);
    }

    @Test
    void whenTemperaturesAreGivenOnFourZoneCarThenPointsAreInVehicleOrderWithOwnValues() {
        HvacFixture f = createFourZoneFixture();

        boolean sent = f.handler().setTemperatures(21, 22, 20, 19);

        assertTrue(sent, "Result");
        TemperatureConfigure tc = temperatureRequest(f.onlyRequest());
        assertEquals(4, tc.getTemperaturePointsCount(), "Zones in request");
        assertPoint(tc, 0, 1, 21.0);
        assertPoint(tc, 1, 2, 22.0);
        assertPoint(tc, 2, 4, 20.0);
        assertPoint(tc, 3, 5, 19.0);
    }

    @Test
    void whenPlainNumberIsGivenThenItIsReadAsCelsius() {
        HvacFixture f = createConfigurableFixture();
        f.handler().handleUpdate(buildTwoZoneTemperatureUpdate());

        f.handler().setTemperatures(22, null, null, null);

        assertPoint(temperatureRequest(f.onlyRequest()), 0, 1, 22.0);
    }

    @Test
    void whenQuantityInFahrenheitIsGivenThenRequestContainsRoundedCelsius() {
        HvacFixture f = createConfigurableFixture();
        f.handler().handleUpdate(buildTwoZoneTemperatureUpdate());

        f.handler().setTemperatures(QuantityType.valueOf("72 °F"), null, null, null);

        assertPoint(temperatureRequest(f.onlyRequest()), 0, 1, 22.0);
    }

    @Test
    void whenValueIsBetweenStepsThenActionRoundsToNearestHalfDegreeWithTiesUp() {
        HvacFixture f = createConfigurableFixture();
        f.handler().handleUpdate(buildTwoZoneTemperatureUpdate());

        f.handler().setTemperatures(QuantityType.valueOf("22.2 °C"), null, null, null);
        f.handler().setTemperatures(QuantityType.valueOf("22.25 °C"), null, null, null);
        f.handler().setTemperatures(QuantityType.valueOf("22.75 °C"), null, null, null);

        assertEquals(3, f.sent().size(), "Number of requests sent");
        assertPoint(temperatureRequest(f.sent().get(0).getCommandRequest()), 0, 1, 22.0);
        assertPoint(temperatureRequest(f.sent().get(1).getCommandRequest()), 0, 1, 22.5);
        assertPoint(temperatureRequest(f.sent().get(2).getCommandRequest()), 0, 1, 23.0);
    }

    @Test
    void whenVehicleReportsOtherSetpointsThenActionStillSendsOnlyTheGivenValue() {
        HvacFixture f = createConfigurableFixture();
        f.handler().handleUpdate(buildTwoZoneTemperatureUpdate());

        f.handler().setTemperatures(null, 22, null, null);

        TemperatureConfigure tc = temperatureRequest(f.onlyRequest());
        assertEquals(1, tc.getTemperaturePointsCount(), "Zones in request");
        assertPoint(tc, 0, 2, 22.0);
    }

    @Test
    void whenTemperaturesAreSetTwiceInQuickSuccessionThenEachRequestCarriesItsOwnValues() {
        HvacFixture f = createConfigurableFixture();
        f.handler().handleUpdate(buildTwoZoneTemperatureUpdate());

        f.handler().setTemperatures(21, null, null, null);
        f.handler().setTemperatures(23, 20, null, null);

        assertEquals(2, f.sent().size(), "Number of requests sent");
        TemperatureConfigure first = temperatureRequest(f.sent().get(0).getCommandRequest());
        assertEquals(1, first.getTemperaturePointsCount(), "Zones in first request");
        assertPoint(first, 0, 1, 21.0);
        TemperatureConfigure second = temperatureRequest(f.sent().get(1).getCommandRequest());
        assertEquals(2, second.getTemperaturePointsCount(), "Zones in second request");
        assertPoint(second, 0, 1, 23.0);
        assertPoint(second, 1, 2, 20.0);
    }

    @Test
    void whenZonesAreGivenAsNullThenTheyAreLeftOutOfRequest() {
        HvacFixture f = createFourZoneFixture();

        f.handler().setTemperatures(22, null, 20, null);

        TemperatureConfigure tc = temperatureRequest(f.onlyRequest());
        assertEquals(2, tc.getTemperaturePointsCount(), "Zones in request");
        assertPoint(tc, 0, 1, 22.0);
        assertPoint(tc, 1, 4, 20.0);
    }

    @Test
    void whenZoneIsNotReportedThenItIsSkippedAndTheOtherZonesAreSent() {
        HvacFixture f = createConfigurableFixture();
        f.handler().handleUpdate(buildTwoZoneTemperatureUpdate());

        boolean sent = f.handler().setTemperatures(22, null, 20, null);

        assertTrue(sent, "Result");
        TemperatureConfigure tc = temperatureRequest(f.onlyRequest());
        assertEquals(1, tc.getTemperaturePointsCount(), "Zones in request");
        assertPoint(tc, 0, 1, 22.0);
    }

    @Test
    void whenOnlyUnreportedZonesAreGivenThenNothingIsSentAndResultIsFalse() {
        HvacFixture f = createConfigurableFixture();
        f.handler().handleUpdate(buildTwoZoneTemperatureUpdate());

        boolean sent = f.handler().setTemperatures(null, null, 20, null);

        assertFalse(sent, "Result");
        assertTrue(f.sent().isEmpty(), "Nothing sent");
    }

    @Test
    void whenNoZoneIsReportedYetThenSetTemperaturesSendsNothingAndReturnsFalse() {
        HvacFixture f = createConfigurableFixture();

        boolean sent = f.handler().setTemperatures(22, null, null, null);

        assertFalse(sent, "Result");
        assertTrue(f.sent().isEmpty(), "Nothing sent");
    }

    @Test
    void whenAllTemperatureValuesAreNullThenNothingIsSentAndResultIsFalse() {
        HvacFixture f = createFourZoneFixture();

        boolean sent = f.handler().setTemperatures(null, null, null, null);

        assertFalse(sent, "Result");
        assertTrue(f.sent().isEmpty(), "Nothing sent");
    }

    @Test
    void whenTemperatureCommandIsNotSupportedThenSetTemperaturesSendsNothingAndReturnsFalse() {
        HvacFixture f = createHvacFixture(Map.of(MB_KEY_COMMAND_TEMPERATURE_CONFIGURE, "false"));
        f.handler().handleUpdate(buildTwoZoneTemperatureUpdate());

        boolean sent = f.handler().setTemperatures(22, null, null, null);

        assertFalse(sent, "Result");
        assertTrue(f.sent().isEmpty(), "Nothing sent");
    }

    @Test
    void whenNoAccountIsAvailableThenSetTemperaturesReturnsFalse() {
        HvacFixture f = createConfigurableFixture();
        f.handler().handleUpdate(buildTwoZoneTemperatureUpdate());
        f.handler().accountHandler = null;

        boolean sent = f.handler().setTemperatures(22, null, null, null);

        assertFalse(sent, "Result");
        assertTrue(f.sent().isEmpty(), "Nothing sent");
    }

    @Test
    void whenTemperaturesAreSetThenZoneSelectionAndChannelsAreNotChanged() {
        HvacFixture f = createConfigurableFixture();
        f.handler().handleUpdate(buildTwoZoneTemperatureUpdate());
        f.handler().handleCommand(f.channel("zone"), new DecimalType(2));
        ThingCallbackListener afterAction = new ThingCallbackListener();
        f.handler().setCallback(afterAction);

        f.handler().setTemperatures(18, null, null, null);

        assertEquals(1, f.sent().size(), "Number of requests sent");
        assertEquals(
                Set.of(f.thingUid() + ":command#cmd-error", f.thingUid() + ":command#cmd-result",
                        f.thingUid() + ":command#cmd-id"),
                afterAction.updatesReceived.keySet(), "Only the command result channels are updated by the action");
        assertEquals("2", f.state("zone").toFullString(), "Selected zone");
        assertEquals("19 °C", f.state("temperature").toFullString(), "Setpoint of selected zone");
        assertEquals("22 °C", f.state(OH_CHANNEL_TEMPERATURE_FRONT_LEFT).toFullString(), "Front left");
        f.handler().handleCommand(f.channel("temperature"), QuantityType.valueOf("20 °C"));
        assertEquals(2, f.sent().size(), "Number of requests sent");
        TemperatureConfigure next = temperatureRequest(f.sent().get(1).getCommandRequest());
        assertEquals(1, next.getTemperaturePointsCount(), "Zones in channel request");
        assertPoint(next, 0, 2, 20.0);
    }

    @Test
    void whenVehicleTemperatureIsSetAfterActionThenChannelRequestStillCarriesAllZones() {
        HvacFixture f = createConfigurableFixture();
        f.handler().handleUpdate(buildTwoZoneTemperatureUpdate());
        f.handler().setTemperatures(null, 20, null, null);

        f.handler().handleCommand(f.channel(OH_CHANNEL_TEMPERATURE_VEHICLE), QuantityType.valueOf("22.5 °C"));

        assertEquals(2, f.sent().size(), "Number of requests sent");
        TemperatureConfigure tc = temperatureRequest(f.sent().get(1).getCommandRequest());
        assertEquals(2, tc.getTemperaturePointsCount(), "Zones in channel request");
        assertPoint(tc, 0, 1, 22.5);
        assertPoint(tc, 1, 2, 22.5);
    }

    @Test
    void whenGivenValueHasUnitWithoutCelsiusConversionThenNothingIsSentAndResultIsFalse() {
        HvacFixture f = createConfigurableFixture();
        f.handler().handleUpdate(buildTwoZoneTemperatureUpdate());

        boolean sent = f.handler().setTemperatures(22, QuantityType.valueOf("5 kg"), null, null);

        assertFalse(sent, "Result");
        assertTrue(f.sent().isEmpty(), "Nothing sent");
    }

    @Test
    void whenGivenValueIsNotANumberThenNothingIsSentAndResultIsFalse() {
        HvacFixture f = createConfigurableFixture();
        f.handler().handleUpdate(buildTwoZoneTemperatureUpdate());

        boolean sent = f.handler().setTemperatures(22, Double.NaN, null, null);

        assertFalse(sent, "Result");
        assertTrue(f.sent().isEmpty(), "Nothing sent");
    }

    @Test
    void whenUnconvertibleValueIsGivenForUnreportedZoneThenNothingIsSentAndResultIsFalse() {
        HvacFixture f = createConfigurableFixture();
        f.handler().handleUpdate(buildTwoZoneTemperatureUpdate());

        boolean sent = f.handler().setTemperatures(22, null, QuantityType.valueOf("5 kg"), null);

        assertFalse(sent, "Result");
        assertTrue(f.sent().isEmpty(), "Nothing sent");
    }

    private static double celsiusSentFor(Number value) {
        HvacFixture f = createConfigurableFixture();
        f.handler().handleUpdate(buildTwoZoneTemperatureUpdate());

        boolean sent = f.handler().setTemperatures(value, null, null, null);

        assertTrue(sent, "Result for " + value);
        TemperatureConfigure tc = temperatureRequest(f.onlyRequest());
        assertEquals(1, tc.getTemperaturePointsCount(), "Zones in request");
        assertEquals(1, tc.getTemperaturePoints(0).getZoneValue(), "Zone");
        return tc.getTemperaturePoints(0).getTemperatureInCelsius();
    }

    @Test
    void whenPlainNumbersOfOtherNumberTypesAreGivenThenTheyAreReadAsCelsius() {
        assertEquals(22.0, celsiusSentFor(Long.valueOf(22)), "Long");
        assertEquals(22.5, celsiusSentFor(new BigDecimal("22.4")), "BigDecimal 22.4");
        assertEquals(22.5, celsiusSentFor(new BigDecimal("22.25")), "BigDecimal tie");
        assertEquals(21.5, celsiusSentFor(Float.valueOf(21.5f)), "Float");
        assertEquals(22.0, celsiusSentFor(new BigInteger("22")), "BigInteger");
    }

    @Test
    void whenZeroOrNegativeValuesAreGivenThenTheyAreRoundedTiesUp() {
        assertEquals(0.0, celsiusSentFor(0), "Zero");
        assertEquals(0.0, celsiusSentFor(-0.0), "Negative zero");
        assertEquals(0.0, celsiusSentFor(-0.25), "-0.25 is a tie and goes up");
        assertEquals(-0.5, celsiusSentFor(-0.3), "-0.3");
        assertEquals(-22.5, celsiusSentFor(-22.75), "-22.75 is a tie and goes up");
        assertEquals(-22.5, celsiusSentFor(QuantityType.valueOf("-22.6 °C")), "Quantity -22.6");
    }

    @Test
    void whenQuantityInKelvinIsGivenThenRequestContainsRoundedCelsius() {
        assertEquals(22.0, celsiusSentFor(QuantityType.valueOf("295.15 K")), "295.15 K");
        assertEquals(0.0, celsiusSentFor(QuantityType.valueOf("273.15 K")), "273.15 K");
        assertEquals(-0.5, celsiusSentFor(QuantityType.valueOf("272.65 K")), "272.65 K");
    }

    @Test
    void whenGivenValueIsInfiniteThenNothingIsSentAndResultIsFalse() {
        HvacFixture f = createConfigurableFixture();
        f.handler().handleUpdate(buildTwoZoneTemperatureUpdate());

        assertFalse(f.handler().setTemperatures(Double.POSITIVE_INFINITY, null, null, null), "Positive infinity");
        assertFalse(f.handler().setTemperatures(22, Double.NEGATIVE_INFINITY, null, null), "Negative infinity");
        assertFalse(f.handler().setTemperatures(Float.NaN, null, null, null), "Float NaN");
        assertFalse(f.handler().setTemperatures(new BigDecimal("1e400"), null, null, null),
                "BigDecimal beyond double range");
        assertTrue(f.sent().isEmpty(), "Nothing sent");
    }

    @Test
    void whenGivenQuantityIsBeyondTheDoubleRangeThenNothingIsSentAndResultIsFalse() {
        HvacFixture f = createConfigurableFixture();
        f.handler().handleUpdate(buildTwoZoneTemperatureUpdate());

        boolean sent = f.handler().setTemperatures(new QuantityType<>(new BigDecimal("1e309"), SIUnits.CELSIUS), 22,
                null, null);

        assertFalse(sent);
        assertTrue(f.sent().isEmpty(), "Nothing sent");
    }

    @Test
    void whenPlainNumberIsCommandedOnTemperatureChannelThenNothingIsSent() {
        HvacFixture f = createConfigurableFixture();
        f.handler().handleUpdate(buildTwoZoneTemperatureUpdate());

        f.handler().handleCommand(f.channel("temperature"), new DecimalType(22));

        assertTrue(f.sent().isEmpty(), "Nothing sent");
    }

    @Test
    void whenPlainNumberIsCommandedOnVehicleTemperatureChannelThenNothingIsSent() {
        HvacFixture f = createConfigurableFixture();
        f.handler().handleUpdate(buildTwoZoneTemperatureUpdate());

        f.handler().handleCommand(f.channel(OH_CHANNEL_TEMPERATURE_VEHICLE), new DecimalType(22));

        assertTrue(f.sent().isEmpty(), "Nothing sent");
    }

    // ---- Seats

    @Test
    void whenSeatsAreGivenThenOneRequestCarriesExactlyThoseValues() {
        HvacFixture f = createSeatFixture();

        boolean sent = f.handler().setSeats(true, false, false, false);

        assertTrue(sent, "Result");
        CommandRequest request = f.onlyRequest();
        assertTrue(request.hasZevPreconditionConfigureSeats(), "Request is a seat configuration");
        ZEVPreconditioningConfigureSeats seats = request.getZevPreconditionConfigureSeats();
        assertSeat(true, true, seats.getFrontLeft(), seats.hasFrontLeft(), "Front left");
        assertSeat(true, false, seats.getFrontRight(), seats.hasFrontRight(), "Front right");
        assertSeat(true, false, seats.getRearLeft(), seats.hasRearLeft(), "Rear left");
        assertSeat(true, false, seats.getRearRight(), seats.hasRearRight(), "Rear right");
    }

    @Test
    void whenSeatValueIsNullThenSeatIsLeftOutOfRequest() {
        HvacFixture f = createSeatFixture();

        boolean sent = f.handler().setSeats(true, null, false, false);

        assertTrue(sent, "Result");
        ZEVPreconditioningConfigureSeats seats = f.onlyRequest().getZevPreconditionConfigureSeats();
        assertSeat(true, true, seats.getFrontLeft(), seats.hasFrontLeft(), "Front left");
        assertSeat(false, false, seats.getFrontRight(), seats.hasFrontRight(), "Front right");
        assertSeat(true, false, seats.getRearLeft(), seats.hasRearLeft(), "Rear left");
        assertSeat(true, false, seats.getRearRight(), seats.hasRearRight(), "Rear right");
    }

    @Test
    void whenAllSeatValuesAreNullThenNothingIsSentAndResultIsFalse() {
        HvacFixture f = createSeatFixture();

        boolean sent = f.handler().setSeats(null, null, null, null);

        assertFalse(sent, "Result");
        assertTrue(f.sent().isEmpty(), "Nothing sent");
    }

    @Test
    void whenSeatCommandIsNotSupportedThenNothingIsSentAndResultIsFalse() {
        HvacFixture f = createHvacFixture(Map.of(MB_KEY_COMMAND_ZEV_PRECONDITION_CONFIGURE_SEATS, "false"));

        boolean sent = f.handler().setSeats(true, true, true, true);

        assertFalse(sent, "Result");
        assertTrue(f.sent().isEmpty(), "Nothing sent");
    }

    @Test
    void whenNoAccountIsAvailableThenSetSeatsReturnsFalse() {
        HvacFixture f = createSeatFixture();
        f.handler().accountHandler = null;

        boolean sent = f.handler().setSeats(true, true, true, true);

        assertFalse(sent, "Result");
        assertTrue(f.sent().isEmpty(), "Nothing sent");
    }

    @Test
    void whenSeatsAreSetTwiceInQuickSuccessionThenEachRequestCarriesItsOwnValues() {
        HvacFixture f = createSeatFixture();

        f.handler().setSeats(true, null, null, null);
        f.handler().setSeats(true, true, null, null);

        assertEquals(2, f.sent().size(), "Number of requests sent");
        ZEVPreconditioningConfigureSeats first = f.sent().get(0).getCommandRequest().getZevPreconditionConfigureSeats();
        assertTrue(first.hasFrontLeft() && first.getFrontLeft().getValue(), "First call front left");
        assertFalse(first.hasFrontRight(), "First call front right");
        ZEVPreconditioningConfigureSeats second = f.sent().get(1).getCommandRequest()
                .getZevPreconditionConfigureSeats();
        assertTrue(second.hasFrontLeft() && second.getFrontLeft().getValue(), "Second call front left");
        assertTrue(second.hasFrontRight() && second.getFrontRight().getValue(), "Second call front right");
    }

    @Test
    void whenVehicleReportsSeatOnThenActionStillSendsTheGivenValue() {
        HvacFixture f = createSeatFixture();
        f.handler().eventStorage.put("hvac#front-right",
                new ChannelStateMap(OH_CHANNEL_FRONT_RIGHT, GROUP_HVAC, OnOffType.ON));

        f.handler().setSeats(null, false, null, null);

        ZEVPreconditioningConfigureSeats seats = f.onlyRequest().getZevPreconditionConfigureSeats();
        assertSeat(true, false, seats.getFrontRight(), seats.hasFrontRight(), "Front right");
        assertFalse(seats.hasFrontLeft(), "Front left not taken from reported state");
    }

    @Test
    void whenCommandIsSentOnSeatChannelThenNothingIsSent() {
        HvacFixture f = createSeatFixture();

        f.handler().handleCommand(f.channel("front-left"), OnOffType.ON);
        f.handler().handleCommand(f.channel("rear-right"), OnOffType.OFF);

        assertTrue(f.sent().isEmpty(), "Nothing sent");
    }

    @Test
    void whenCommandIsSentOnZoneTemperatureChannelThenNothingIsSent() {
        HvacFixture f = createConfigurableFixture();
        f.handler().handleUpdate(buildTwoZoneTemperatureUpdate());

        f.handler().handleCommand(f.channel(OH_CHANNEL_TEMPERATURE_FRONT_LEFT), QuantityType.valueOf("23 °C"));

        assertTrue(f.sent().isEmpty(), "Nothing sent");
    }

    // ---- Start and stop preconditioning now

    @Test
    void whenActiveIsOnThenOneImmediateStartWithoutDepartureTimeIsSent() {
        HvacFixture f = createHvacFixture(Map.of(MB_KEY_COMMAND_ZEV_PRECONDITIONING_START, "true"));

        f.handler().handleCommand(f.channel("active"), OnOffType.ON);

        CommandRequest request = f.onlyRequest();
        assertTrue(request.hasZevPreconditioningStart(), "Request is a start");
        assertEquals(ZEVPreconditioningType.NOW, request.getZevPreconditioningStart().getType(), "Start type");
        assertEquals(0, request.getZevPreconditioningStart().getDepartureTime(), "Departure time");
        assertFalse(request.hasTemperatureConfigure(), "No temperature setting");
        assertFalse(request.hasZevPreconditionConfigureSeats(), "No seat setting");
    }

    @Test
    void whenActiveIsOffThenOneImmediateStopIsSent() {
        HvacFixture f = createHvacFixture(Map.of(MB_KEY_COMMAND_ZEV_PRECONDITIONING_START, "true"));

        f.handler().handleCommand(f.channel("active"), OnOffType.OFF);

        CommandRequest request = f.onlyRequest();
        assertTrue(request.hasZevPreconditioningStop(), "Request is a stop");
        assertEquals(ZEVPreconditioningType.NOW, request.getZevPreconditioningStop().getType(), "Stop type");
    }

    @Test
    void whenStartIsNotSupportedThenNothingIsSent() {
        HvacFixture f = createHvacFixture(Map.of(MB_KEY_COMMAND_ZEV_PRECONDITIONING_START, "false"));

        f.handler().handleCommand(f.channel("active"), OnOffType.ON);

        assertTrue(f.sent().isEmpty(), "Nothing sent");
    }

    // ---- Scenarios of the delta spec without a test before the QA review

    private static VehicleStatusAttributes buildPrecondUpdate(PrecondNow now, PrecondSeat frontLeft,
            PrecondSeat others) {
        VSUMetadata metadata = VSUMetadata.newBuilder().setStatus(AttributeStatus.VALUE_VALID).build();
        VehicleStatusUpdate vsu = VehicleStatusUpdate.newBuilder().setFinOrVin("UNIT_TEST_VIN").setFullUpdate(false)
                .setPrecondNow(PrecondNowEnumAttribute.newBuilder().setValue(now).setMetadata(metadata).build())
                .setPrecondSeatFrontLeft(
                        PrecondSeatEnumAttribute.newBuilder().setValue(frontLeft).setMetadata(metadata).build())
                .setPrecondSeatFrontRight(
                        PrecondSeatEnumAttribute.newBuilder().setValue(others).setMetadata(metadata).build())
                .setPrecondSeatRearLeft(
                        PrecondSeatEnumAttribute.newBuilder().setValue(others).setMetadata(metadata).build())
                .setPrecondSeatRearRight(
                        PrecondSeatEnumAttribute.newBuilder().setValue(others).setMetadata(metadata).build())
                .build();
        return new VehicleStatusAttributes(false, Mapper.fromVehicleStatusUpdate(vsu));
    }

    @Test
    void whenVehicleReportsPreconditioningActiveThenActiveChannelIsOnAndOffWhenInactive() {
        HvacFixture f = createConfigurableFixture();

        f.handler().handleUpdate(buildPrecondUpdate(PrecondNow.PRECOND_NOW_ACTIVE, PrecondSeat.PRECOND_SEAT_OFF,
                PrecondSeat.PRECOND_SEAT_OFF));
        assertEquals(OnOffType.ON, f.state("active"), "Active while running");
        f.handler().handleUpdate(buildPrecondUpdate(PrecondNow.PRECOND_NOW_INACTIVE, PrecondSeat.PRECOND_SEAT_OFF,
                PrecondSeat.PRECOND_SEAT_OFF));

        assertEquals(OnOffType.OFF, f.state("active"), "Active after stop");
    }

    @Test
    void whenVehicleReportsFrontLeftSeatOnThenOnlyThatSeatChannelIsOn() {
        HvacFixture f = createConfigurableFixture();

        f.handler().handleUpdate(buildPrecondUpdate(PrecondNow.PRECOND_NOW_INACTIVE, PrecondSeat.PRECOND_SEAT_ON,
                PrecondSeat.PRECOND_SEAT_OFF));

        assertEquals(OnOffType.ON, f.state("front-left"), "Front left");
        assertEquals(OnOffType.OFF, f.state("front-right"), "Front right");
        assertEquals(OnOffType.OFF, f.state("rear-left"), "Rear left");
        assertEquals(OnOffType.OFF, f.state("rear-right"), "Rear right");
    }

    @Test
    void whenRefreshIsSentOnZoneTemperatureChannelsThenStoredStatesAreDelivered() {
        HvacFixture f = createConfigurableFixture();
        f.handler().handleUpdate(buildTwoZoneTemperatureUpdate());
        ThingCallbackListener afterUpdate = new ThingCallbackListener();
        f.handler().setCallback(afterUpdate);

        f.handler().handleCommand(f.channel(OH_CHANNEL_TEMPERATURE_FRONT_LEFT), RefreshType.REFRESH);
        f.handler().handleCommand(f.channel(OH_CHANNEL_TEMPERATURE_REAR_LEFT), RefreshType.REFRESH);
        f.handler().handleCommand(f.channel(OH_CHANNEL_TEMPERATURE_VEHICLE), RefreshType.REFRESH);

        assertEquals("22 °C",
                afterUpdate.getResponse("test::bev:hvac#" + OH_CHANNEL_TEMPERATURE_FRONT_LEFT).toFullString(),
                "Front left");
        assertEquals(UnDefType.UNDEF, afterUpdate.getResponse("test::bev:hvac#" + OH_CHANNEL_TEMPERATURE_REAR_LEFT),
                "Rear left");
        assertEquals(UnDefType.UNDEF, afterUpdate.getResponse("test::bev:hvac#" + OH_CHANNEL_TEMPERATURE_VEHICLE),
                "Vehicle");
        assertTrue(f.sent().isEmpty(), "Nothing sent");
    }

    @Test
    void whenZonesAreStoredInDifferentUnitsWithSameSetpointThenVehicleChannelShowsIt() {
        HvacFixture f = createConfigurableFixture();
        f.handler().handleUpdate(buildTemperatureUpdate(true, new ZonePoint(Zone.FRONT_LEFT, 20.0)));
        VSUMetadata metadata = VSUMetadata.newBuilder().setStatus(AttributeStatus.VALUE_VALID).build();
        TemperaturePointsArrayAttribute fahrenheit = TemperaturePointsArrayAttribute.newBuilder().setMetadata(metadata)
                .addValue(TemperaturePointsArrayAttribute.TemperaturePoint.newBuilder().setZone(Zone.FRONT_RIGHT)
                        .setTemperature(DoubleTemperatureAttribute.newBuilder().setValue(68.0)
                                .setUnit(VehicleAttributeStatus.TemperatureUnit.FAHRENHEIT).setDisplayValue("68")
                                .build())
                        .setActive(true).build())
                .build();
        VehicleStatusUpdate vsu = VehicleStatusUpdate.newBuilder().setFinOrVin("UNIT_TEST_VIN").setFullUpdate(false)
                .setTemperaturePoints(fahrenheit).build();

        f.handler().handleUpdate(new VehicleStatusAttributes(false, Mapper.fromVehicleStatusUpdate(vsu)));

        assertEquals("20 °C", f.state(OH_CHANNEL_TEMPERATURE_FRONT_LEFT).toFullString(), "Front left");
        assertEquals("68 °F", f.state(OH_CHANNEL_TEMPERATURE_FRONT_RIGHT).toFullString(), "Front right");
        assertEquals("20 °C", f.state(OH_CHANNEL_TEMPERATURE_VEHICLE).toFullString(), "Vehicle");
    }

    @Test
    void whenSeatAndZoneTemperatureChannelTypesAreReadThenTheyAreReadOnlyAndVehicleChannelIsWritable()
            throws Exception {
        Document doc = DocumentBuilderFactory.newInstance().newDocumentBuilder()
                .parse(new java.io.File("src/main/resources/OH-INF/thing/hvac-channel-types.xml"));
        Map<String, Boolean> readOnly = new HashMap<>();
        NodeList types = doc.getElementsByTagName("channel-type");
        for (int i = 0; i < types.getLength(); i++) {
            Element type = (Element) types.item(i);
            NodeList states = type.getElementsByTagName("state");
            readOnly.put(type.getAttribute("id"),
                    states.getLength() > 0 && "true".equals(((Element) states.item(0)).getAttribute("readOnly")));
        }

        for (String id : List.of("front-left-hvac", "front-right-hvac", "rear-left-hvac", "rear-right-hvac",
                "temperature-front-left-hvac", "temperature-front-right-hvac", "temperature-rear-left-hvac",
                "temperature-rear-right-hvac")) {
            assertEquals(Boolean.TRUE, readOnly.get(id), id + " read-only");
        }
        assertEquals(Boolean.FALSE, readOnly.get("temperature-vehicle-hvac"), "Vehicle channel writable");
    }

    private void assertChargeFlapAndCoupler(String fixture, String flap, String coupler, String lock) {
        Map<String, Object> instances = createBEV();
        ThingCallbackListener updateListener = (ThingCallbackListener) instances
                .get(ThingCallbackListener.class.getCanonicalName());
        VehicleHandler vHandler = (VehicleHandler) instances.get(VehicleHandler.class.getCanonicalName());
        assertNotNull(updateListener);
        assertNotNull(vHandler);

        String raw = loadRaw("src/test/resources/vehiclestatusupdates/" + fixture);
        vHandler.enqueueUpdate(ProtoConverter.raw2Proto(raw, true));
        updateListener.waitForUpdates();

        assertEquals(flap, updateListener.getResponse("test::bev:charge#charge-flap").toFullString(),
                fixture + " Charge Flap");
        assertEquals(coupler, updateListener.getResponse("test::bev:charge#coupler-ac").toFullString(),
                fixture + " Coupler AC");
        assertEquals(lock, updateListener.getResponse("test::bev:charge#coupler-lock").toFullString(),
                fixture + " Coupler Lock");
    }

    /**
     * Newer vehicles report charge flap and inlet as lists. The channels must show the same numbers as for vehicles
     * which report the single attributes.
     */
    @Test
    public void testChargeFlapAndCouplerFromListsClosedUnplugged() {
        // CLA 250.raw: flap closed (1), cable not plugged (2), inlet unlocked (1)
        assertChargeFlapAndCoupler("CLA 250.raw", "1", "2", "1");
    }

    @Test
    public void testChargeFlapAndCouplerFromListsOpenPlugged() {
        // GLB 250.raw: flap open (0), cable plugged (0), inlet locked (0)
        assertChargeFlapAndCoupler("GLB 250.raw", "0", "0", "0");
    }

    @Test
    public void testChargeFlapAndCouplerFromListsGlcEq() {
        // GLC EQ.raw (MB.OS) reports only the lists: flap open (0), cable plugged (0), inlet locked (0)
        assertChargeFlapAndCoupler("GLC EQ.raw", "0", "0", "0");
    }

    @Test
    public void testChargeFlapAndCouplerFromSingleAttributes() {
        // vsu-eqa-2.raw reports the single attributes: flap closed (1), not plugged (2), unlocked (1)
        assertChargeFlapAndCoupler("vsu-eqa-2.raw", "1", "2", "1");
    }

    // ---- Command tracking

    private static final String CMD_NAME = "command#cmd-name";
    private static final String CMD_STATE = "command#cmd-state";
    private static final String CMD_LAST_UPDATE = "command#cmd-last-update";
    private static final String CMD_RESULT = "command#cmd-result";
    private static final String CMD_ID = "command#cmd-id";
    private static final String CMD_ERROR = "command#cmd-error";
    private static final String TEST_VIN = "WDD0000000A123456";
    private static final long PROCESS = 100;
    private static final long OTHER_PROCESS = 200;
    private static final long STATUS_TIME_MS = 1_700_000_000_000L;
    private static final String EXPECTED_ERROR = CMD_ERROR + "=UNDEF";
    private static final String LOGGER_NAME = "org.openhab.binding.mercedesme.internal.handler";

    private final Logger handlerLogger = (Logger) LoggerFactory.getLogger(LOGGER_NAME);
    private final ListAppender<ILoggingEvent> logAppender = new ListAppender<>();
    private @Nullable Level originalLogLevel;

    @BeforeEach
    void attachLogAppender() {
        originalLogLevel = handlerLogger.getLevel();
        logAppender.start();
        handlerLogger.addAppender(logAppender);
    }

    @AfterEach
    void detachLogAppender() {
        handlerLogger.detachAppender(logAppender);
        logAppender.stop();
        logAppender.list.clear();
        handlerLogger.setLevel(originalLogLevel);
    }

    private List<String> logMessages(Level level) {
        return logAppender.list.stream().filter(event -> level.equals(event.getLevel()))
                .map(ILoggingEvent::getFormattedMessage).toList();
    }

    private static HvacFixture createTrackingFixture() {
        return createHvacFixture(Map.of(MB_KEY_COMMAND_ZEV_PRECONDITIONING_START, "true",
                MB_KEY_COMMAND_ZEV_PRECONDITION_CONFIGURE, "true", MB_KEY_COMMAND_ZEV_PRECONDITION_CONFIGURE_SEATS,
                "true", MB_KEY_COMMAND_TEMPERATURE_CONFIGURE, "true"));
    }

    /** Runs {@code initialize()} with the account mock as bridge handler, as the framework does after a dispose. */
    private static void initialize(HvacFixture f) {
        Bridge bridge = mock(Bridge.class);
        when(bridge.getHandler()).thenReturn(f.account());
        Thing thing = f.handler().getThing();
        when(thing.getBridgeUID()).thenReturn(new ThingUID("test", "account", "bridge"));
        when(thing.getConfiguration()).thenReturn(new Configuration());
        f.listener().setBridge(bridge);
        f.handler().initialize();
    }

    private static CommandRequest seatRequest() {
        return CommandRequest.newBuilder().setVin(NOT_SET).setRequestId("req-captured")
                .setZevPreconditionConfigureSeats(ZEVPreconditioningConfigureSeats.getDefaultInstance()).build();
    }

    /** Sends one command through a writable channel and returns the request id of the sent message. */
    private static String sendCommand(HvacFixture f) {
        int before = f.sent().size();
        f.handler().handleCommand(f.channel("active"), OnOffType.ON);
        assertEquals(before + 1, f.sent().size(), "Number of requests sent");
        return f.sent().get(before).getCommandRequest().getRequestId();
    }

    private static VehicleAPIError error(String code, String message) {
        return VehicleAPIError.newBuilder().setCode(code).setMessage(message).build();
    }

    private static AppTwinCommandStatus status(String requestId, CommandState state, VehicleAPIError... errors) {
        return AppTwinCommandStatus.newBuilder().setRequestId(requestId).setType(CommandType.TEMPERATURECONFIGURE)
                .setState(state).setTimestampInMs(STATUS_TIME_MS).addAllErrors(List.of(errors)).build();
    }

    private static void deliver(HvacFixture f, long process, String requestId, CommandState state,
            VehicleAPIError... errors) {
        f.handler().distributeCommandStatus(AppTwinCommandStatusUpdatesByPID.newBuilder()
                .putUpdatesByPid(process, status(requestId, state, errors)).build());
    }

    /** First status of a process: carries the request id. */
    private static void link(HvacFixture f, String requestId) {
        deliver(f, PROCESS, requestId, CommandState.ACKED_BY_APPTWIN);
    }

    private static List<String> commandUpdates(HvacFixture f) {
        return f.listener().updates(CMD_ERROR, CMD_RESULT, CMD_ID);
    }

    private static String resultUpdate(String result) {
        return CMD_RESULT + "=" + result;
    }

    private static State commandState(HvacFixture f, String channelWithGroup) {
        return f.listener().getResponse(f.thingUid() + ":" + channelWithGroup);
    }

    private static boolean wasPublished(HvacFixture f, String channelWithGroup) {
        return f.listener().updatesReceived.containsKey(f.thingUid() + ":" + channelWithGroup);
    }

    private static Thread startThread(String name, Runnable task) {
        Thread thread = new Thread(task, name);
        thread.setDaemon(true);
        thread.start();
        return thread;
    }

    private static void awaitBlocked(Thread thread) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (thread.getState() != Thread.State.BLOCKED) {
            if (thread.getState() == Thread.State.TERMINATED || System.nanoTime() > deadline) {
                fail("Thread " + thread.getName() + " is " + thread.getState() + " instead of BLOCKED");
            }
            LockSupport.parkNanos(1_000_000L);
        }
    }

    private static void join(Thread thread) throws InterruptedException {
        thread.join(TimeUnit.SECONDS.toMillis(10));
        assertFalse(thread.isAlive(), "Thread " + thread.getName() + " did not finish");
    }

    /** Blocks the delivery of the next batch of results inside the callback, at its first update. */
    private static final class DeliveryBlocker {
        final CountDownLatch entered = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        private final AtomicBoolean armed = new AtomicBoolean();

        DeliveryBlocker(OrderedCallbackListener listener) {
            listener.setHook((channel, state) -> {
                if (CMD_ERROR.equals(channel) && armed.compareAndSet(true, false)) {
                    entered.countDown();
                    try {
                        release.await(20, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }
            });
        }

        void arm() {
            armed.set(true);
        }
    }

    // Recording of commands and publication when a command is recorded

    @Test
    void whenChannelCommandIsSentThenItIsRecordedAndPublishedBeforeTheCallReturns() {
        HvacFixture f = createTrackingFixture();

        f.handler().handleCommand(f.channel("active"), OnOffType.ON);

        String requestId = f.onlyRequest().getRequestId();
        assertFalse(requestId.isEmpty(), "Request id of the message");
        assertEquals(List.of(EXPECTED_ERROR, resultUpdate("pending"), CMD_ID + "=" + requestId), commandUpdates(f));
    }

    @Test
    void whenSeatsActionIsCalledThenItIsRecordedWithTheRequestIdOfTheMessage() {
        HvacFixture f = createTrackingFixture();

        assertTrue(f.handler().setSeats(null, null, true, true), "Request handed over");

        assertEquals(List.of(EXPECTED_ERROR, resultUpdate("pending"), CMD_ID + "=" + f.onlyRequest().getRequestId()),
                commandUpdates(f));
    }

    @Test
    void whenTemperaturesActionIsCalledThenCmdIdOfTheNewRequestIsPublishedBeforeItReturns() {
        HvacFixture f = createTrackingFixture();
        f.handler().handleUpdate(buildTwoZoneTemperatureUpdate());
        sendCommand(f);
        f.listener().clearUpdates();

        assertTrue(f.handler().setTemperatures(22, null, null, null), "Request handed over");

        String requestId = f.sent().get(1).getCommandRequest().getRequestId();
        assertEquals(List.of(EXPECTED_ERROR, resultUpdate("pending"), CMD_ID + "=" + requestId), commandUpdates(f));
    }

    @Test
    void whenActionIsRefusedThenNothingIsRecordedAndNothingIsPublished() {
        HvacFixture f = createTrackingFixture();
        sendCommand(f);
        f.listener().clearUpdates();

        assertFalse(f.handler().setTemperatures(null, null, null, null), "Temperatures refused");
        assertFalse(f.handler().setSeats(null, null, null, null), "Seats refused");

        assertEquals(1, f.sent().size(), "Only the earlier request was sent");
        assertEquals(List.of(), commandUpdates(f));
    }

    @Test
    void whenCommandIsNotSupportedThenNothingIsRecordedAndNothingIsPublished() {
        HvacFixture f = createHvacFixture(Map.of(MB_KEY_COMMAND_ZEV_PRECONDITIONING_START, "false"));

        f.handler().handleCommand(f.channel("active"), OnOffType.ON);

        assertTrue(f.sent().isEmpty(), "Nothing sent");
        assertEquals(List.of(), commandUpdates(f));
        assertEquals(0, f.scheduler().pendingTasks(), "No limit started");
    }

    @Test
    void whenCommandIsSentToAResultChannelThenNothingIsSentOrRecorded() {
        HvacFixture f = createTrackingFixture();

        for (String channel : List.of("cmd-result", "cmd-id", "cmd-error")) {
            f.handler().handleCommand(new ChannelUID(f.thingUid(), GROUP_COMMAND, channel), new StringType("x"));
        }

        assertTrue(f.sent().isEmpty(), "Nothing sent");
        assertEquals(List.of(), commandUpdates(f));
    }

    @Test
    void whenTwoCommandsAreSentThenTheRequestIdsDiffer() {
        HvacFixture f = createTrackingFixture();

        String first = sendCommand(f);
        String second = sendCommand(f);

        assertNotEquals(first, second);
        assertEquals(second, commandState(f, CMD_ID).toString());
    }

    @Test
    void whenNextCommandIsRecordedThenTheErrorOfTheEarlierCommandDoesNotStay() {
        HvacFixture f = createTrackingFixture();
        link(f, sendCommand(f));
        deliver(f, PROCESS, "", CommandState.FAILED, error("E-1", "first message"));
        assertEquals("E-1: first message", commandState(f, CMD_ERROR).toString());
        f.listener().clearUpdates();

        String requestId = sendCommand(f);

        assertEquals(List.of(EXPECTED_ERROR, resultUpdate("pending"), CMD_ID + "=" + requestId), commandUpdates(f));
    }

    // Result of a command from its statuses

    @Test
    void whenNormalCommandRunsThenResultIsPublishedTwiceAndTheStatusChannelsShowEveryStatus() {
        HvacFixture f = createTrackingFixture();
        String requestId = sendCommand(f);

        link(f, requestId);
        for (CommandState state : List.of(CommandState.INITIATION, CommandState.ENQUEUED, CommandState.COMMAND_SENT,
                CommandState.WAITING, CommandState.PROCESSING)) {
            deliver(f, PROCESS, "", state);
        }
        assertEquals(List.of(resultUpdate("pending")), f.listener().updates(CMD_RESULT), "pending after six statuses");
        f.listener().clearUpdates();
        deliver(f, PROCESS, "", CommandState.FINISHED);

        assertEquals(List.of(CMD_NAME, CMD_STATE, CMD_LAST_UPDATE, CMD_ERROR, CMD_RESULT),
                f.listener().updates().stream().map(OrderedCallbackListener.Update::channel).toList(),
                "status channels before the result");
        assertEquals(List.of(EXPECTED_ERROR, resultUpdate("ok")), commandUpdates(f));
        assertEquals("5", commandState(f, CMD_STATE).toString());
    }

    @Test
    void whenCommandFailsWithoutErrorListThenResultIsFailedAndErrorIsUndef() {
        HvacFixture f = createTrackingFixture();
        link(f, sendCommand(f));
        f.listener().clearUpdates();

        deliver(f, PROCESS, "", CommandState.FAILED);

        assertEquals(List.of(EXPECTED_ERROR, resultUpdate("failed")), commandUpdates(f));
    }

    @Test
    void whenCommandFailsWithErrorListThenErrorIsPublishedBeforeResult() {
        HvacFixture f = createTrackingFixture();
        link(f, sendCommand(f));
        f.listener().clearUpdates();

        deliver(f, PROCESS, "", CommandState.FAILED, error("E-1", "first message"));

        assertEquals(List.of(CMD_ERROR + "=E-1: first message", resultUpdate("failed")), commandUpdates(f));
    }

    @Test
    void whenEndStateIsFinishedWithErrorsThenResultIsOkAndErrorIsUndef() {
        HvacFixture f = createTrackingFixture();
        link(f, sendCommand(f));
        f.listener().clearUpdates();

        deliver(f, PROCESS, "", CommandState.FINISHED, error("E-1", "first message"));

        assertEquals(List.of(EXPECTED_ERROR, resultUpdate("ok")), commandUpdates(f));
    }

    @Test
    void whenNonFinalStatusHasErrorsThenCommandStaysPending() {
        HvacFixture f = createTrackingFixture();
        link(f, sendCommand(f));
        f.listener().clearUpdates();

        deliver(f, PROCESS, "", CommandState.PROCESSING, error("E-1", "first message"));

        assertEquals(List.of(), commandUpdates(f));
    }

    @Test
    void whenStatusOfAnotherAppArrivesThenResultIdAndErrorStayAndStatusChannelsShowIt() {
        HvacFixture f = createTrackingFixture();
        link(f, sendCommand(f));
        f.listener().clearUpdates();

        deliver(f, OTHER_PROCESS, "req-X", CommandState.ACKED_BY_APPTWIN);
        deliver(f, OTHER_PROCESS, "", CommandState.PROCESSING);
        deliver(f, OTHER_PROCESS, "", CommandState.FAILED, error("E-9", "other message"));

        assertEquals(List.of(), commandUpdates(f));
        assertEquals("6", commandState(f, CMD_STATE).toString());
        assertEquals("350", commandState(f, CMD_NAME).toString());
    }

    @Test
    void whenNothingWasSentThenStatusOfAnotherProcessPublishesNoResultChannel() {
        HvacFixture f = createTrackingFixture();

        deliver(f, OTHER_PROCESS, "", CommandState.FINISHED);

        assertFalse(wasPublished(f, CMD_RESULT), "cmd-result");
        assertFalse(wasPublished(f, CMD_ID), "cmd-id");
        assertFalse(wasPublished(f, CMD_ERROR), "cmd-error");
        assertEquals("5", commandState(f, CMD_STATE).toString());
    }

    @Test
    void whenNothingWasSentThenResultChannelsAreNullAfterStart() {
        HvacFixture f = createTrackingFixture();

        assertFalse(wasPublished(f, CMD_RESULT), "cmd-result");
        assertFalse(wasPublished(f, CMD_ID), "cmd-id");
        assertFalse(wasPublished(f, CMD_ERROR), "cmd-error");
    }

    @Test
    void whenStatusCarriesTheRequestIdOfAReplacedCommandThenItIsIgnored() {
        HvacFixture f = createTrackingFixture();
        String older = sendCommand(f);
        String newer = sendCommand(f);
        f.listener().clearUpdates();

        deliver(f, PROCESS, older, CommandState.FINISHED);

        assertEquals(List.of(), commandUpdates(f));
        assertEquals(newer, commandState(f, CMD_ID).toString());
        assertEquals("pending", commandState(f, CMD_RESULT).toString());
    }

    @Test
    void whenEndStatusIsDeliveredTwiceThenNothingChangesTheSecondTime() {
        HvacFixture f = createTrackingFixture();
        link(f, sendCommand(f));
        deliver(f, PROCESS, "", CommandState.FINISHED);
        f.listener().clearUpdates();

        deliver(f, PROCESS, "", CommandState.FINISHED);

        assertEquals(List.of(), commandUpdates(f));
    }

    @Test
    void whenNonFinalStatusArrivesAfterTheEndThenResultStaysAndStateChannelShowsIt() {
        HvacFixture f = createTrackingFixture();
        link(f, sendCommand(f));
        deliver(f, PROCESS, "", CommandState.FINISHED);
        f.listener().clearUpdates();

        deliver(f, PROCESS, "", CommandState.PROCESSING);

        assertEquals(List.of(), commandUpdates(f));
        assertEquals("3", commandState(f, CMD_STATE).toString());
        assertEquals("ok", commandState(f, CMD_RESULT).toString());
    }

    @Test
    void whenSecondEndStateArrivesThenTheFirstResultAndErrorStay() {
        HvacFixture f = createTrackingFixture();
        link(f, sendCommand(f));
        deliver(f, PROCESS, "", CommandState.FAILED, error("E-1", "first message"));
        f.listener().clearUpdates();

        deliver(f, PROCESS, "", CommandState.FINISHED);

        assertEquals(List.of(), commandUpdates(f));
        assertEquals("E-1: first message", commandState(f, CMD_ERROR).toString());
        assertEquals("failed", commandState(f, CMD_RESULT).toString());
    }

    @ParameterizedTest
    @ValueSource(booleans = { true, false })
    void whenOneDeliveryHasSeveralProcessesThenTheOrderDoesNotChangeTheLink(boolean ownProcessFirst) {
        HvacFixture f = createTrackingFixture();
        String requestId = sendCommand(f);
        f.listener().clearUpdates();
        AppTwinCommandStatus own = status(requestId, CommandState.ACKED_BY_APPTWIN);
        AppTwinCommandStatus other = status("", CommandState.FINISHED);
        AppTwinCommandStatusUpdatesByPID.Builder delivery = AppTwinCommandStatusUpdatesByPID.newBuilder();
        if (ownProcessFirst) {
            delivery.putUpdatesByPid(PROCESS, own).putUpdatesByPid(OTHER_PROCESS, other);
        } else {
            delivery.putUpdatesByPid(OTHER_PROCESS, other).putUpdatesByPid(PROCESS, own);
        }

        f.handler().distributeCommandStatus(delivery.build());

        // the first published state tells which status was handled first, so the test cannot pass by accident
        assertEquals(ownProcessFirst ? "7" : "5", f.listener().updates(CMD_STATE).get(0).split("=")[1],
                "order of the statuses in the delivery");
        assertEquals(List.of(), commandUpdates(f));
        assertEquals("pending", commandState(f, CMD_RESULT).toString());
    }

    @Test
    void whenCommandsEndFailedTimedOutAndUnconnectedThenTheThingStatusIsNotChanged() {
        HvacFixture f = createTrackingFixture();

        link(f, sendCommand(f));
        deliver(f, PROCESS, "", CommandState.FAILED);
        sendCommand(f);
        f.account().getWriteListeners().get(1).onWritten();
        f.scheduler().advance(Duration.ofSeconds(30));
        sendCommand(f);
        f.account().getWriteListeners().get(2).onNotWritten();

        assertEquals(
                List.of(resultUpdate("pending"), resultUpdate("failed"), resultUpdate("pending"),
                        resultUpdate("timeout"), resultUpdate("pending"), resultUpdate("no-connection")),
                f.listener().updates(CMD_RESULT), "results of the three commands");
        assertThrows(IllegalStateException.class, f.listener()::getThingStatus,
                "no status update was handed to the framework");
    }

    // Acknowledgement limit, overall limit and no connection through the handler

    @Test
    void whenNoStatusArrivesAfterTheWriteThenCommandTimesOutAfter30Seconds() {
        HvacFixture f = createTrackingFixture();
        sendCommand(f);
        f.account().getWriteListeners().get(0).onWritten();
        f.listener().clearUpdates();

        f.scheduler().advance(Duration.ofSeconds(29));
        assertEquals(List.of(), commandUpdates(f), "in time after 29 seconds");
        f.scheduler().advance(Duration.ofSeconds(1));

        assertEquals(List.of(EXPECTED_ERROR, resultUpdate("timeout")), commandUpdates(f));
        assertEquals(1, f.sent().size(), "The message is not sent again");
    }

    @Test
    void whenProcessStopsEarlyThenCommandTimesOutAfter600SecondsAfterRecording() {
        HvacFixture f = createTrackingFixture();
        String requestId = sendCommand(f);
        f.account().getWriteListeners().get(0).onWritten();
        link(f, requestId);
        deliver(f, PROCESS, "", CommandState.INITIATION);
        deliver(f, PROCESS, "", CommandState.ENQUEUED);
        f.listener().clearUpdates();

        f.scheduler().advance(Duration.ofSeconds(599));
        assertEquals(List.of(), commandUpdates(f), "still pending after 599 seconds");
        f.scheduler().advance(Duration.ofSeconds(1));

        assertEquals(List.of(EXPECTED_ERROR, resultUpdate("timeout")), commandUpdates(f));
        assertEquals(0, f.scheduler().pendingTasks());
    }

    @Test
    void whenMessageCannotBeWrittenThenResultIsNoConnection() {
        HvacFixture f = createTrackingFixture();
        sendCommand(f);
        f.listener().clearUpdates();

        f.account().getWriteListeners().get(0).onNotWritten();

        assertEquals(List.of(EXPECTED_ERROR, resultUpdate("no-connection")), commandUpdates(f));
        assertEquals(0, f.scheduler().pendingTasks(), "No limit left");
    }

    @Test
    void whenConnectionOpensLateThenCommandContinuesLikeAnyOtherCommand() {
        HvacFixture f = createTrackingFixture();
        String requestId = sendCommand(f);
        f.scheduler().advance(Duration.ofSeconds(5));
        f.account().getWriteListeners().get(0).onWritten();

        link(f, requestId);
        deliver(f, PROCESS, "", CommandState.FINISHED);

        assertEquals(List.of(resultUpdate("pending"), resultUpdate("ok")), f.listener().updates(CMD_RESULT));
    }

    @Test
    void whenConnectionNeverOpensThenResultIsNoConnectionAfter120Seconds() {
        HvacFixture f = createTrackingFixture();
        sendCommand(f);
        f.listener().clearUpdates();

        f.scheduler().advance(Duration.ofSeconds(119));
        assertEquals(List.of(), commandUpdates(f));
        f.scheduler().advance(Duration.ofSeconds(1));

        assertEquals(List.of(EXPECTED_ERROR, resultUpdate("no-connection")), commandUpdates(f));
    }

    @Test
    void whenConnectionOpensAfterTheNoConnectionResultThenTheCommandIsNotWritten() {
        HvacFixture f = createTrackingFixture();
        sendCommand(f);
        f.scheduler().advance(Duration.ofSeconds(120));
        f.listener().clearUpdates();

        boolean mayWrite = f.account().getWriteListeners().get(0).beforeWrite();

        assertFalse(mayWrite);
        assertEquals(List.of(), commandUpdates(f));
    }

    @Test
    void whenWriteErrorArrivesAfterTheEndThenResultStays() {
        HvacFixture f = createTrackingFixture();
        link(f, sendCommand(f));
        deliver(f, PROCESS, "", CommandState.FINISHED);
        f.listener().clearUpdates();

        f.account().getWriteListeners().get(0).onNotWritten();

        assertEquals(List.of(), commandUpdates(f));
    }

    // Values before the first command and lifecycle

    @Test
    void whenHandlerIsDisposedThenLimitsAreCancelledAndNothingIsPublishedLater() {
        HvacFixture f = createTrackingFixture();
        sendCommand(f);
        f.account().getWriteListeners().get(0).onWritten();
        f.listener().clearUpdates();

        f.handler().dispose();
        f.scheduler().advance(Duration.ofSeconds(600));

        assertEquals(0, f.scheduler().pendingTasks());
        assertEquals(List.of(), commandUpdates(f));
    }

    @Test
    void whenStatusOrWriteResultArriveAfterDisposeThenNothingIsPublishedAndNoLimitStarts() {
        HvacFixture f = createTrackingFixture();
        String requestId = sendCommand(f);
        f.handler().dispose();
        f.listener().clearUpdates();

        link(f, requestId);
        deliver(f, PROCESS, "", CommandState.FINISHED);
        f.account().getWriteListeners().get(0).onNotWritten();
        f.account().getWriteListeners().get(0).onWritten();

        assertEquals(List.of(), commandUpdates(f));
        assertEquals(0, f.scheduler().pendingTasks());
    }

    @Test
    void whenHandlerIsDisposedThenAQueuedCommandIsNotWrittenLater() {
        HvacFixture f = createTrackingFixture();
        sendCommand(f);

        f.handler().dispose();

        assertFalse(f.account().getWriteListeners().get(0).beforeWrite());
    }

    @Test
    void whenHandlerIsDisposedThenAQueuedCommandIsDiscarded() {
        HvacFixture f = createTrackingFixture();
        sendCommand(f);

        f.handler().dispose();

        assertTrue(f.account().getWriteListeners().get(0).isDiscarded());
    }

    @Test
    void whenHandlerIsUsedAgainAfterDisposeThenOnlyTheLimitsOfTheNewCommandRun() {
        HvacFixture f = createTrackingFixture();
        sendCommand(f);
        f.handler().dispose();
        initialize(f);
        f.listener().clearUpdates();

        String requestId = sendCommand(f);
        f.scheduler().advance(Duration.ofSeconds(120));

        assertEquals(List.of(EXPECTED_ERROR, resultUpdate("pending"), CMD_ID + "=" + requestId, EXPECTED_ERROR,
                resultUpdate("no-connection")), commandUpdates(f));
    }

    @Test
    void whenActionIsCalledAfterDisposeThenNothingIsSentOrPublished() {
        HvacFixture f = createTrackingFixture();
        f.handler().dispose();
        f.listener().clearUpdates();

        boolean sent = f.handler().setSeats(true, null, null, null);

        assertFalse(sent);
        assertEquals(List.of(), f.sent());
        assertEquals(List.of(), commandUpdates(f));
        assertEquals(0, f.scheduler().pendingTasks());
    }

    @Test
    void whenChannelCommandArrivesAfterDisposeThenNothingIsSent() {
        HvacFixture f = createTrackingFixture();
        f.handler().dispose();

        f.handler().handleCommand(f.channel("active"), OnOffType.ON);

        assertEquals(List.of(), f.sent());
        assertEquals(List.of(), commandUpdates(f));
    }

    @Test
    void whenAccountWasCapturedBeforeDisposeThenTheSubmissionSendsNothing() {
        HvacFixture f = createTrackingFixture();
        VehicleHandler.CommandTarget target = f.handler().commandTarget();
        assertNotNull(target);
        f.handler().dispose();
        f.listener().clearUpdates();

        boolean sent = f.handler().submitCommand(target, seatRequest());

        assertFalse(sent);
        assertEquals(List.of(), f.sent());
        assertEquals(List.of(), commandUpdates(f));
        assertEquals(0, f.scheduler().pendingTasks());
    }

    @Test
    void whenAccountWasCapturedBeforeDisposeAndInitializeThenTheSubmissionSendsNothing() {
        HvacFixture f = createTrackingFixture();
        VehicleHandler.CommandTarget target = f.handler().commandTarget();
        assertNotNull(target);
        f.handler().dispose();
        initialize(f);
        f.listener().clearUpdates();

        boolean sent = f.handler().submitCommand(target, seatRequest());

        assertFalse(sent);
        assertEquals(List.of(), f.sent());
        assertEquals(List.of(), commandUpdates(f));
        assertEquals(0, f.scheduler().pendingTasks());
    }

    @Test
    void whenHandlerIsInitializedAgainAfterDisposeThenAnActionSendsAgain() {
        HvacFixture f = createTrackingFixture();
        f.handler().dispose();
        initialize(f);

        boolean sent = f.handler().setSeats(true, null, null, null);

        assertTrue(sent);
        assertEquals(1, f.sent().size());
        assertTrue(f.account().getWriteListeners().get(0).beforeWrite());
    }

    @Test
    void whenResultChannelsAreRefreshedThenTheCurrentStateIsPublishedAgain() {
        HvacFixture f = createTrackingFixture();
        String requestId = sendCommand(f);
        link(f, requestId);
        deliver(f, PROCESS, "", CommandState.FAILED, error("E-1", "first message"));
        f.listener().clearUpdates();

        for (String channel : List.of("cmd-result", "cmd-id", "cmd-error")) {
            f.handler().handleCommand(new ChannelUID(f.thingUid(), GROUP_COMMAND, channel), RefreshType.REFRESH);
        }

        assertEquals(List.of(resultUpdate("failed"), CMD_ID + "=" + requestId, CMD_ERROR + "=E-1: first message"),
                commandUpdates(f));
    }

    @Test
    void whenResultChannelsAreRefreshedAfterDisposeThenNothingIsPublished() {
        HvacFixture f = createTrackingFixture();
        link(f, sendCommand(f));
        deliver(f, PROCESS, "", CommandState.FINISHED);
        f.handler().dispose();
        f.listener().clearUpdates();

        for (String channel : List.of("cmd-result", "cmd-id", "cmd-error")) {
            f.handler().handleCommand(new ChannelUID(f.thingUid(), GROUP_COMMAND, channel), RefreshType.REFRESH);
        }

        assertEquals(List.of(), commandUpdates(f));
    }

    // Concurrent events

    @Test
    @Timeout(60)
    void whenDeliveryIsBlockedThenASecondCommandWaitsAndThePublicationOrderIsKept() throws InterruptedException {
        HvacFixture f = createTrackingFixture();
        DeliveryBlocker blocker = new DeliveryBlocker(f.listener());
        link(f, sendCommand(f));
        f.listener().clearUpdates();
        blocker.arm();
        Thread ender = startThread("ender", () -> deliver(f, PROCESS, "", CommandState.FINISHED));
        assertTrue(blocker.entered.await(10, TimeUnit.SECONDS), "delivery of the result started");
        Thread recorder = startThread("recorder", () -> f.handler().handleCommand(f.channel("active"), OnOffType.OFF));

        try {
            awaitBlocked(recorder);
        } finally {
            blocker.release.countDown();
        }
        join(ender);
        join(recorder);

        String second = f.sent().get(1).getCommandRequest().getRequestId();
        assertEquals(List.of(EXPECTED_ERROR, resultUpdate("ok"), EXPECTED_ERROR, resultUpdate("pending"),
                CMD_ID + "=" + second), commandUpdates(f));
    }

    @Test
    void whenStatusEndsTheCommandBeforeTheOverallLimitThenTheLimitPublishesNothing() {
        HvacFixture f = createTrackingFixture();
        link(f, sendCommand(f));
        f.scheduler().advance(Duration.ofSeconds(599));
        f.listener().clearUpdates();

        deliver(f, PROCESS, "", CommandState.FINISHED);
        f.scheduler().advance(Duration.ofSeconds(1));

        assertEquals(List.of(EXPECTED_ERROR, resultUpdate("ok")), commandUpdates(f));
    }

    @Test
    void whenOverallLimitEndsTheCommandBeforeTheStatusThenTheStatusPublishesNothing() {
        HvacFixture f = createTrackingFixture();
        link(f, sendCommand(f));
        f.scheduler().advance(Duration.ofSeconds(600));
        f.listener().clearUpdates();

        deliver(f, PROCESS, "", CommandState.FINISHED);

        assertEquals(List.of(), commandUpdates(f));
        assertEquals("timeout", commandState(f, CMD_RESULT).toString());
    }

    @Test
    @Timeout(60)
    void whenListenerSendsTheNextCommandFromTheResultThenItIsPublishedDirectlyAfterwards() throws InterruptedException {
        HvacFixture f = createTrackingFixture();
        f.listener().setHook((channel, state) -> {
            if (CMD_RESULT.equals(channel) && "ok".equals(state.toString())) {
                f.handler().handleCommand(f.channel("active"), OnOffType.OFF);
            }
        });
        link(f, sendCommand(f));
        f.listener().clearUpdates();

        Thread ender = startThread("ender", () -> deliver(f, PROCESS, "", CommandState.FINISHED));
        join(ender);

        String second = f.sent().get(1).getCommandRequest().getRequestId();
        assertEquals(List.of(EXPECTED_ERROR, resultUpdate("ok"), EXPECTED_ERROR, resultUpdate("pending"),
                CMD_ID + "=" + second), commandUpdates(f));
        assertEquals(second, commandState(f, CMD_ID).toString());
    }

    @Test
    @Timeout(60)
    void whenListenerSendsTheNextCommandFromTheErrorThenTheResultOfTheEarlierCommandIsNotLeftNextToTheNewId() {
        HvacFixture f = createTrackingFixture();
        f.listener().setHook((channel, state) -> {
            if (CMD_ERROR.equals(channel) && "E-1: first message".equals(state.toString())) {
                f.handler().handleCommand(f.channel("active"), OnOffType.OFF);
            }
        });
        link(f, sendCommand(f));
        f.listener().clearUpdates();

        deliver(f, PROCESS, "", CommandState.FAILED, error("E-1", "first message"));

        String second = f.sent().get(1).getCommandRequest().getRequestId();
        assertEquals(
                List.of(CMD_ERROR + "=E-1: first message", resultUpdate("failed"), EXPECTED_ERROR,
                        resultUpdate("pending"), CMD_ID + "=" + second),
                commandUpdates(f), "the nested batch follows the batch in progress");
        assertEquals("pending", commandState(f, CMD_RESULT).toString());
        assertEquals(second, commandState(f, CMD_ID).toString());
    }

    @Test
    @Timeout(60)
    void whenDisposeRunsWhileAResultIsDeliveredThenItWaitsAndNothingIsPublishedAfterwards()
            throws InterruptedException {
        HvacFixture f = createTrackingFixture();
        DeliveryBlocker blocker = new DeliveryBlocker(f.listener());
        link(f, sendCommand(f));
        f.listener().clearUpdates();
        blocker.arm();
        Thread ender = startThread("ender", () -> deliver(f, PROCESS, "", CommandState.FINISHED));
        assertTrue(blocker.entered.await(10, TimeUnit.SECONDS), "delivery of the result started");
        Thread disposer = startThread("disposer", f.handler()::dispose);

        try {
            awaitBlocked(disposer);
        } finally {
            blocker.release.countDown();
        }
        join(disposer);
        List<String> afterDispose = commandUpdates(f);
        join(ender);

        assertEquals(List.of(EXPECTED_ERROR, resultUpdate("ok")), afterDispose,
                "the result in delivery is published before dispose returns");
        assertEquals(afterDispose, commandUpdates(f), "nothing is published after dispose returned");
        assertFalse(f.handler().eventStorage.containsKey(CMD_RESULT), "stored state of cmd-result is removed");
        assertFalse(f.handler().eventStorage.containsKey(CMD_ID), "stored state of cmd-id is removed");
        assertFalse(f.handler().eventStorage.containsKey(CMD_ERROR), "stored state of cmd-error is removed");
    }

    @Test
    @Timeout(60)
    void whenARefreshRacesWithTheResultThenTheResultIsNotOverwrittenByPending() throws InterruptedException {
        HvacFixture f = createTrackingFixture();
        link(f, sendCommand(f));
        f.listener().clearUpdates();
        ChannelUID resultChannel = new ChannelUID(f.thingUid(), GROUP_COMMAND, "cmd-result");
        Thread refresher;
        // the test thread holds the handler monitor, so the refresh waits while the result is published
        synchronized (f.handler()) {
            refresher = startThread("refresher", () -> f.handler().handleCommand(resultChannel, RefreshType.REFRESH));
            awaitBlocked(refresher);
            deliver(f, PROCESS, "", CommandState.FINISHED);
        }
        join(refresher);

        List<String> results = f.listener().updates(CMD_RESULT);
        assertEquals(resultUpdate("ok"), results.get(results.size() - 1), "last published result");
        assertEquals("ok", commandState(f, CMD_RESULT).toString());
        ChannelStateMap stored = f.handler().eventStorage.get(CMD_RESULT);
        assertNotNull(stored);
        assertEquals("ok", stored.getState().toString(), "stored result");
    }

    @Test
    @Timeout(60)
    void whenARefreshRacesWithDisposeThenNothingIsPublishedOrStoredAfterwards() throws InterruptedException {
        HvacFixture f = createTrackingFixture();
        link(f, sendCommand(f));
        ChannelUID resultChannel = new ChannelUID(f.thingUid(), GROUP_COMMAND, "cmd-result");
        Thread refresher;
        synchronized (f.handler()) {
            refresher = startThread("refresher", () -> f.handler().handleCommand(resultChannel, RefreshType.REFRESH));
            awaitBlocked(refresher);
            f.handler().dispose();
            f.listener().clearUpdates();
        }
        join(refresher);

        assertEquals(List.of(), commandUpdates(f), "nothing is published after dispose");
        assertFalse(f.handler().eventStorage.containsKey(CMD_RESULT), "stored state of cmd-result stays removed");
    }

    // Logging

    @Test
    void whenStatusCarriesErrorsThenOneDebugEntryNamesProcessTypeStateAndText() {
        HvacFixture f = createTrackingFixture();
        handlerLogger.setLevel(Level.DEBUG);
        link(f, sendCommand(f));
        logAppender.list.clear();

        deliver(f, PROCESS, "", CommandState.FAILED, error("E-1", "first message"));

        List<String> reported = logMessages(Level.DEBUG).stream().filter(message -> message.contains("reported errors"))
                .toList();
        assertEquals(1, reported.size());
        assertTrue(reported.get(0).contains(" process 100 type 350 state 6 "), reported.get(0));
        assertTrue(reported.get(0).endsWith("E-1: first message"), reported.get(0));
    }

    @Test
    void whenStatusOfAnotherAppCarriesErrorsThenItIsLoggedAndNothingElseChanges() {
        HvacFixture f = createTrackingFixture();
        handlerLogger.setLevel(Level.DEBUG);
        link(f, sendCommand(f));
        f.listener().clearUpdates();
        logAppender.list.clear();

        deliver(f, OTHER_PROCESS, "req-X", CommandState.FAILED, error("E-9", "other message"));

        List<String> reported = logMessages(Level.DEBUG).stream().filter(message -> message.contains("reported errors"))
                .toList();
        assertEquals(1, reported.size());
        assertTrue(reported.get(0).contains(" process 200 "), reported.get(0));
        assertTrue(reported.get(0).endsWith("E-9: other message"), reported.get(0));
        assertEquals(List.of(), commandUpdates(f));
    }

    @Test
    void whenNonFinalStatusCarriesErrorsThenItIsLoggedWithItsState() {
        HvacFixture f = createTrackingFixture();
        handlerLogger.setLevel(Level.DEBUG);
        link(f, sendCommand(f));
        logAppender.list.clear();

        deliver(f, PROCESS, "", CommandState.PROCESSING, error("E-1", "first message"));

        List<String> reported = logMessages(Level.DEBUG).stream().filter(message -> message.contains("reported errors"))
                .toList();
        assertEquals(1, reported.size());
        assertTrue(reported.get(0).contains(" state 3 "), reported.get(0));
    }

    @Test
    void whenErrorTextIsLongThenTheLogHasItCompletelyAndTheChannelIsShortened() {
        HvacFixture f = createTrackingFixture();
        handlerLogger.setLevel(Level.DEBUG);
        link(f, sendCommand(f));
        logAppender.list.clear();
        String message = "word ".repeat(60).trim();

        deliver(f, PROCESS, "", CommandState.FAILED, error("E-1", message));

        assertTrue(logMessages(Level.DEBUG).stream().anyMatch(line -> line.endsWith("E-1: " + message)),
                "complete text in the log");
        String published = commandState(f, CMD_ERROR).toString();
        assertEquals(255, published.length());
        assertTrue(published.endsWith("..."), published);
    }

    @Test
    void whenErrorTextHasAVinThenLogAndChannelShowItMasked() {
        HvacFixture f = createTrackingFixture();
        f.handler().config.vin = TEST_VIN;
        handlerLogger.setLevel(Level.DEBUG);
        link(f, sendCommand(f));
        logAppender.list.clear();

        deliver(f, PROCESS, "", CommandState.FAILED, error("E-1", "vehicle " + TEST_VIN + " not reachable"));

        assertEquals("E-1: vehicle *************3456 not reachable", commandState(f, CMD_ERROR).toString());
        assertFalse(logMessages(Level.DEBUG).stream().anyMatch(line -> line.contains(TEST_VIN)), "VIN in log");
        assertTrue(logMessages(Level.DEBUG).stream().anyMatch(line -> line.contains("*************3456 command")),
                "vehicle id of the entry is masked");
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void whenStatusHasAttributesAndForeignRequestIdThenNoLogEntryAtTraceContainsThem(boolean unknownState) {
        HvacFixture f = createTrackingFixture();
        handlerLogger.setLevel(Level.TRACE);
        sendCommand(f);
        logAppender.list.clear();
        VehicleAPIError withAttributes = VehicleAPIError.newBuilder().setCode("E-1").setMessage("first message")
                .putAttributes("detail", Value.newBuilder().setStringValue("secret-value").build()).build();
        AppTwinCommandStatus.Builder status = AppTwinCommandStatus.newBuilder().setRequestId("req-foreign")
                .setType(CommandType.TEMPERATURECONFIGURE).setTimestampInMs(STATUS_TIME_MS).addErrors(withAttributes);
        if (unknownState) {
            // an enum value unknown to the proto makes getState() fail, the status cannot be decoded
            status.setStateValue(999);
        } else {
            status.setState(CommandState.FAILED);
        }

        f.handler().distributeCommandStatus(
                AppTwinCommandStatusUpdatesByPID.newBuilder().putUpdatesByPid(OTHER_PROCESS, status.build()).build());

        if (unknownState) {
            assertTrue(
                    logMessages(Level.TRACE).stream()
                            .anyMatch(message -> message.toLowerCase(Locale.ROOT).contains("cannot decode")),
                    "the decode failure is logged");
        }
        for (ILoggingEvent event : logAppender.list) {
            String message = event.getFormattedMessage();
            assertFalse(message.contains("secret-value"), message);
            assertFalse(message.contains("detail"), message);
            assertFalse(message.contains("req-foreign"), message);
        }
    }

    @Test
    void whenCommandsEndFailedTimedOutOrUnconnectedThenNothingIsLoggedAboveDebug() {
        HvacFixture f = createTrackingFixture();
        handlerLogger.setLevel(Level.DEBUG);

        link(f, sendCommand(f));
        deliver(f, PROCESS, "", CommandState.FAILED, error("E-1", "first message"));
        sendCommand(f);
        f.account().getWriteListeners().get(1).onWritten();
        f.scheduler().advance(Duration.ofSeconds(30));
        sendCommand(f);
        f.account().getWriteListeners().get(2).onNotWritten();

        assertEquals(List.of(), logMessages(Level.WARN));
        assertEquals(List.of(), logMessages(Level.ERROR));
    }

    @Test
    void whenCommandIsRecordedLinkedAndEndedThenDebugEntriesHaveItsOwnIdAndNoVin() {
        HvacFixture f = createTrackingFixture();
        f.handler().config.vin = TEST_VIN;
        handlerLogger.setLevel(Level.DEBUG);

        String requestId = sendCommand(f);
        link(f, requestId);
        deliver(f, PROCESS, "", CommandState.FINISHED);

        List<String> lines = logMessages(Level.DEBUG).stream().filter(line -> line.contains(requestId)).toList();
        assertEquals(3, lines.size(), "recorded, linked, ended: " + lines);
        assertTrue(lines.get(2).contains(" ended ok after "), lines.get(2));
        assertFalse(logMessages(Level.DEBUG).stream().anyMatch(line -> line.contains(TEST_VIN)), "VIN in log");
    }

    @Test
    void whenCommandReplacesAPendingOneThenDebugEntryNamesTheOlderIdAndItsResult() {
        HvacFixture f = createTrackingFixture();
        handlerLogger.setLevel(Level.DEBUG);
        String older = sendCommand(f);
        logAppender.list.clear();

        sendCommand(f);

        assertTrue(
                logMessages(Level.DEBUG).stream().anyMatch(
                        line -> line.contains(older) && line.contains("replaced") && line.endsWith("pending")),
                logMessages(Level.DEBUG).toString());
    }

    @Test
    void whenStatusDoesNotBelongToThePendingCommandThenDebugEntryHasProcessAndStateOnly() {
        HvacFixture f = createTrackingFixture();
        handlerLogger.setLevel(Level.DEBUG);
        sendCommand(f);
        logAppender.list.clear();

        deliver(f, OTHER_PROCESS, "req-foreign", CommandState.PROCESSING);

        List<String> lines = logMessages(Level.DEBUG).stream().filter(line -> line.contains("pending command"))
                .toList();
        assertEquals(1, lines.size());
        assertTrue(lines.get(0).contains("process 200 state 3"), lines.get(0));
        assertFalse(lines.get(0).contains("req-foreign"), lines.get(0));
    }
}

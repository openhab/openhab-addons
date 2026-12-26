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
import static org.mockito.Mockito.verify;
import static org.openhab.binding.mercedesme.internal.Constants.*;
import static org.openhab.binding.mercedesme.internal.handler.VehicleFixture.*;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.openhab.binding.mercedesme.internal.handler.VehicleFixture.ZonePoint;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.unit.SIUnits;
import org.openhab.core.thing.ChannelUID;

import com.daimler.mbcarkit.proto.VehicleCommands.CommandRequest;
import com.daimler.mbcarkit.proto.VehicleCommands.ZEVPreconditioningConfigureSeats;
import com.daimler.mbcarkit.proto.VehicleCommands.ZEVPreconditioningType;
import com.daimler.mbcarkit.proto.VehicleEvents.TemperaturePointsArrayAttribute.TemperaturePoint.Zone;

/**
 * {@link VehicleHandlerClimateTest} checks the zone and seat channels, the temperature and seat commands and the
 * actions {@code setTemperatures} and {@code setSeats} of the {@link VehicleHandler}.
 *
 * @author Simon Spielmann - Initial contribution
 */
@NonNullByDefault
class VehicleHandlerClimateTest {
    private static final List<String> ZONE_CHANNELS = List.of(OH_CHANNEL_TEMPERATURE_FRONT_LEFT,
            OH_CHANNEL_TEMPERATURE_FRONT_RIGHT, OH_CHANNEL_TEMPERATURE_REAR_LEFT, OH_CHANNEL_TEMPERATURE_REAR_RIGHT,
            OH_CHANNEL_TEMPERATURE_VEHICLE);

    private VehicleFixture f = new VehicleFixture(ALL_COMMANDS);

    private ChannelUID hvac(String id) {
        return f.channel(GROUP_HVAC, id);
    }

    private String hvacState(String id) {
        return f.state(GROUP_HVAC, id).toFullString();
    }

    /** The points of a temperature request as {@code zone=celsius}, in the order of the request. */
    private static List<String> points(CommandRequest request) {
        assertTrue(request.hasTemperatureConfigure(), "Request is a temperature configuration");
        return request.getTemperatureConfigure().getTemperaturePointsList().stream()
                .map(point -> point.getZoneValue() + "=" + point.getTemperatureInCelsius()).toList();
    }

    /** All four zones, reported in another order than the vehicle wants them in a request. */
    private void reportFourZones() {
        f.handler.handleUpdate(
                temperatureUpdate(true, new ZonePoint(Zone.REAR_RIGHT, 20.0), new ZonePoint(Zone.FRONT_LEFT, 22.0),
                        new ZonePoint(Zone.REAR_LEFT, 20.0), new ZonePoint(Zone.FRONT_RIGHT, 22.0)));
    }

    @Test
    void whenCarReportsTwoZonesThenFrontChannelsShowSetpointsAndTheOthersAreUndef() {
        f.handler.handleUpdate(twoZones());

        assertEquals(List.of("22 °C", "19 °C", "UNDEF", "UNDEF", "UNDEF"),
                ZONE_CHANNELS.stream().map(this::hvacState).toList());
    }

    @ParameterizedTest
    @CsvSource({ "2, 2, 19 °C", "5, 1, 22 °C" })
    void whenAZoneIsSelectedThenOnlyAReportedZoneIsTakenAndNothingIsSent(int zone, String selected, String setpoint) {
        f.handler.handleUpdate(twoZones());

        f.handler.handleCommand(hvac("zone"), new DecimalType(zone));

        assertEquals(selected, hvacState("zone"));
        assertEquals(setpoint, hvacState(OH_CHANNEL_TEMPERATURE));
        assertTrue(f.sent().isEmpty());
    }

    private void assertNoZoneIsOffered() {
        verify(f.commandOptions).setCommandOptions(hvac("zone"), List.of());
        verify(f.stateOptions).setStateOptions(hvac("zone"), List.of());
    }

    private void assertNoZoneIsUsed() {
        assertEquals("UNDEF", hvacState(OH_CHANNEL_TEMPERATURE_FRONT_LEFT));
        assertFalse(f.handler.setTemperatures(22, 22, null, null));
        f.handler.handleCommand(hvac(OH_CHANNEL_TEMPERATURE_VEHICLE), QuantityType.valueOf("22.5 °C"));
        f.handler.handleCommand(hvac(OH_CHANNEL_TEMPERATURE), QuantityType.valueOf("22.5 °C"));
        assertTrue(f.sent().isEmpty(), "no request with the old zones");
    }

    @Test
    void whenFullUpdateHasNoTemperaturePointsThenNoZoneIsUsedForCommands() {
        f.handler.handleUpdate(twoZones());

        f.handler.handleUpdate(temperatureUpdate(true));

        assertNoZoneIsUsed();
        assertNoZoneIsOffered();
    }

    @Test
    void whenFullUpdateHasAnEmptyTemperaturePointListThenNoZoneIsUsedForCommands() {
        f.handler.handleUpdate(twoZones());

        f.handler.handleUpdate(emptyTemperaturePointList());

        assertNoZoneIsUsed();
        assertNoZoneIsOffered();
    }

    @Test
    void whenNoZoneWasReportedThenTemperatureCommandsSendNothing() {
        assertNoZoneIsUsed();
    }

    @Test
    void whenFullUpdateHasFewerZonesThenCommandsExcludeTheDroppedZone() {
        f.handler.handleUpdate(twoZones());

        f.handler.handleUpdate(temperatureUpdate(true, new ZonePoint(Zone.FRONT_LEFT, 21.0)));

        assertTrue(f.handler.setTemperatures(22, 23, null, null));
        f.handler.handleCommand(hvac(OH_CHANNEL_TEMPERATURE_VEHICLE), QuantityType.valueOf("21 °C"));
        assertEquals(List.of("1=22.0"), points(f.request(0)));
        assertEquals(List.of("1=21.0"), points(f.request(1)));
    }

    @Test
    void whenPartialUpdateFollowsAFullUpdateWithFewerZonesThenTheDroppedZoneIsNotShownAgain() {
        f.handler.handleUpdate(twoZones());
        f.handler.handleUpdate(temperatureUpdate(true, new ZonePoint(Zone.FRONT_LEFT, 21.0)));

        f.handler.handleUpdate(temperatureUpdate(false, new ZonePoint(Zone.FRONT_LEFT, 24.0)));

        assertEquals("24 °C", hvacState(OH_CHANNEL_TEMPERATURE_FRONT_LEFT));
        assertEquals("UNDEF", hvacState(OH_CHANNEL_TEMPERATURE_FRONT_RIGHT));
    }

    @Test
    void whenAFullUpdateDropsTheSelectedZoneThenTheLowestReportedZoneIsSelectedAndCommanded() {
        f.handler.handleUpdate(twoZones());
        f.handler.handleCommand(hvac("zone"), new DecimalType(2));

        f.handler.handleUpdate(
                temperatureUpdate(true, new ZonePoint(Zone.REAR_LEFT, 23.0), new ZonePoint(Zone.FRONT_LEFT, 21.0)));
        f.handler.handleCommand(hvac(OH_CHANNEL_TEMPERATURE), QuantityType.valueOf("23 °C"));

        assertEquals("1", hvacState("zone"));
        assertEquals("21 °C", hvacState(OH_CHANNEL_TEMPERATURE));
        assertEquals(List.of("1=23.0"), points(f.onlyRequest()));
    }

    @Test
    void whenAZoneIsCommandedWhileAFullUpdateReplacesTheZonesThenTheCommandSeesTheNewZones()
            throws InterruptedException {
        f.handler.handleUpdate(twoZones());
        AtomicReference<@Nullable Thread> command = new AtomicReference<>();
        f.listener.hook = (id, state) -> {
            if ((GROUP_HVAC + "#zone").equals(id) && command.get() == null) {
                // the full update publishes its zones: select front right from another thread now
                Thread thread = new Thread(() -> f.handler.handleCommand(hvac("zone"), new DecimalType(2)));
                command.set(thread);
                thread.start();
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
                while (thread.getState() != Thread.State.BLOCKED && thread.getState() != Thread.State.TERMINATED
                        && System.nanoTime() < deadline) {
                    Thread.onSpinWait();
                }
            }
        };
        f.listener.clearUpdates();

        f.handler.handleUpdate(temperatureUpdate(true, new ZonePoint(Zone.FRONT_LEFT, 21.0)));
        f.listener.hook = null;
        Thread thread = command.get();
        assertNotNull(thread);
        thread.join(10_000);

        assertEquals(List.of(),
                f.listener.updates(GROUP_HVAC + "#zone").stream().filter(u -> u.endsWith("=2")).toList(),
                "front right is not reported any more and must not be selected");
        assertEquals("1", hvacState("zone"));
    }

    @ParameterizedTest
    @CsvSource({ "22.5 °C, 22.5", "22.2 °C, 22.0", "22.25 °C, 22.5", "72 °F, 22.0" })
    void whenZoneTemperatureIsCommandedThenRequestCarriesTheRoundedCelsiusOfTheSelectedZone(String value,
            double celsius) {
        f.handler.handleUpdate(twoZones());

        f.handler.handleCommand(hvac(OH_CHANNEL_TEMPERATURE), QuantityType.valueOf(value));

        assertEquals(List.of("1=" + celsius), points(f.onlyRequest()));
    }

    @ParameterizedTest
    @CsvSource({ "22.5 °C, 22.5", "70 °F, 21.0" })
    void whenVehicleTemperatureIsCommandedThenOneRequestCarriesAllReportedZonesInVehicleOrder(String value,
            double celsius) {
        reportFourZones();

        f.handler.handleCommand(hvac(OH_CHANNEL_TEMPERATURE_VEHICLE), QuantityType.valueOf(value));

        assertEquals(List.of("1=" + celsius, "2=" + celsius, "4=" + celsius, "5=" + celsius), points(f.onlyRequest()));
    }

    @ParameterizedTest
    @ValueSource(strings = { OH_CHANNEL_TEMPERATURE, OH_CHANNEL_TEMPERATURE_VEHICLE })
    void whenAPlainNumberIsCommandedThenNothingIsSent(String channel) {
        f.handler.handleUpdate(twoZones());

        f.handler.handleCommand(hvac(channel), new DecimalType(22));

        assertTrue(f.sent().isEmpty());
    }

    @Test
    void whenCommandsAreNotSupportedThenNothingIsSentAndActionsReturnFalse() {
        f = new VehicleFixture(Map.of());
        f.handler.handleUpdate(twoZones());

        f.handler.handleCommand(hvac(OH_CHANNEL_TEMPERATURE), QuantityType.valueOf("22.5 °C"));
        f.handler.handleCommand(hvac(OH_CHANNEL_TEMPERATURE_VEHICLE), QuantityType.valueOf("22.5 °C"));
        f.handler.handleCommand(hvac("active"), OnOffType.ON);

        assertFalse(f.handler.setTemperatures(22, null, null, null));
        assertFalse(f.handler.setSeats(true, true, true, true));
        assertTrue(f.sent().isEmpty());
    }

    static Stream<Arguments> celsiusValues() {
        return Stream.of(Arguments.of(Long.valueOf(22), 22.0), Arguments.of(new BigDecimal("22.25"), 22.5),
                Arguments.of(Float.valueOf(21.5f), 21.5), Arguments.of(-0.25, 0.0), Arguments.of(-0.3, -0.5),
                Arguments.of(QuantityType.valueOf("72 °F"), 22.0), Arguments.of(QuantityType.valueOf("273.15 K"), 0.0));
    }

    @ParameterizedTest
    @MethodSource("celsiusValues")
    void whenAValueIsGivenThenItIsReadAsCelsiusAndRoundedToHalfDegreesWithTiesUp(Number value, double celsius) {
        f.handler.handleUpdate(twoZones());

        assertTrue(f.handler.setTemperatures(value, null, null, null));

        assertEquals(List.of("1=" + celsius), points(f.onlyRequest()));
    }

    static Stream<Number> unusableValues() {
        return Stream.of(QuantityType.valueOf("5 kg"), Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY,
                Float.NaN, new BigDecimal("1e400"), new QuantityType<>(new BigDecimal("1e309"), SIUnits.CELSIUS));
    }

    @ParameterizedTest
    @MethodSource("unusableValues")
    void whenAGivenValueIsNotUsableThenNothingIsSentAndResultIsFalse(Number value) {
        f.handler.handleUpdate(twoZones());

        assertFalse(f.handler.setTemperatures(22, value, null, null), "reported zone");
        assertFalse(f.handler.setTemperatures(22, null, value, null), "zone the vehicle does not report");
        assertTrue(f.sent().isEmpty());
    }

    @Test
    void whenZonesAreGivenThenOneRequestCarriesTheReportedOnesInVehicleOrder() {
        reportFourZones();
        f.handler.setTemperatures(21, 22, 20, 19);
        f.handler.setTemperatures(22, null, 20, null);
        f.handler.handleUpdate(twoZones());

        assertTrue(f.handler.setTemperatures(22, null, 20, null), "zone 1 is reported");

        assertEquals(List.of("1=21.0", "2=22.0", "4=20.0", "5=19.0"), points(f.request(0)));
        assertEquals(List.of("1=22.0", "4=20.0"), points(f.request(1)));
        assertEquals(List.of("1=22.0"), points(f.request(2)));
    }

    @Test
    void whenNothingUsableIsGivenThenNothingIsSentAndResultIsFalse() {
        f.handler.handleUpdate(twoZones());

        assertFalse(f.handler.setTemperatures(null, null, 20, null), "only an unreported zone");
        assertFalse(f.handler.setTemperatures(null, null, null, null), "no temperature");
        assertFalse(f.handler.setSeats(null, null, null, null), "no seat");
        assertTrue(f.sent().isEmpty());
    }

    @Test
    void whenSeatsAreGivenThenOneRequestCarriesExactlyThoseValues() {
        assertTrue(f.handler.setSeats(true, null, false, true));

        ZEVPreconditioningConfigureSeats seats = f.onlyRequest().getZevPreconditionConfigureSeats();
        assertTrue(seats.hasFrontLeft() && seats.getFrontLeft().getValue(), "front left");
        assertFalse(seats.hasFrontRight(), "front right is left out");
        assertTrue(seats.hasRearLeft() && !seats.getRearLeft().getValue(), "rear left");
        assertTrue(seats.hasRearRight() && seats.getRearRight().getValue(), "rear right");
    }

    @ParameterizedTest
    @ValueSource(booleans = { true, false })
    void whenActiveIsCommandedThenOneImmediateStartOrStopIsSent(boolean on) {
        f.handler.handleCommand(hvac("active"), OnOffType.from(on));

        CommandRequest request = f.onlyRequest();
        if (on) {
            assertTrue(request.hasZevPreconditioningStart());
            assertEquals(ZEVPreconditioningType.NOW, request.getZevPreconditioningStart().getType());
            assertEquals(0, request.getZevPreconditioningStart().getDepartureTime());
            assertFalse(request.hasTemperatureConfigure() || request.hasZevPreconditionConfigureSeats());
        } else {
            assertTrue(request.hasZevPreconditioningStop());
            assertEquals(ZEVPreconditioningType.NOW, request.getZevPreconditioningStop().getType());
        }
    }
}

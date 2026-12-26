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
package org.openhab.binding.threedprinter.internal.channel;

import static org.junit.jupiter.api.Assertions.*;
import static org.openhab.binding.threedprinter.internal.channel.PrinterStateTest.json;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Objects;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.QuantityType;

/**
 * @author Martin Grześlowski - Initial contribution
 */
class DerivedChannelCalculatorTest {
    private static final Instant NOW = Instant.parse("2026-03-29T00:45:00Z");
    private final DerivedChannelCalculator calculator = calculatorAt(NOW);

    @Test
    void estimatesJobAndUsesActualTimeAcrossDaylightSavingTransition() {
        var state = printing(1800, 0.25);
        var result = calculator.print(state, null);
        assertEquals(7200, result.duration());
        assertEquals(5400, result.remaining());
        assertEquals(Instant.parse("2026-03-29T02:15:00Z"), result.finishesAt());
        assertEquals(NOW.minusSeconds(1900), result.startedAt());
        assertEquals(75, result.remainingLayers());
        assertEquals(0.25, result.layerProgress());
        assertEquals(900, result.filamentRemaining());
        assertEquals(75, result.averageLayerTime());
        assertEquals(Boolean.TRUE, calculator.printing(state));
    }

    @Test
    void freezesOnPauseAndObservesCompletionOnce() {
        var state = printing(1800, 0.25);
        var active = calculator.print(state, null);
        var paused = state.merge(json("""
                {"print_stats":{"state":"paused"},"virtual_sdcard":{"progress":0.30}}
                """), 2, NOW);
        var frozen = calculator.print(paused, active);
        assertEquals(active.remaining(), frozen.remaining());
        assertNull(frozen.finishesAt());
        assertEquals(Boolean.FALSE, calculator.printing(paused));
        var resumed = paused.merge(json("""
                {"print_stats":{"state":"printing"}}
                """), 3, NOW);
        assertNotNull(calculator.print(resumed, frozen).finishesAt());
        var completed = resumed.merge(json("""
                {"print_stats":{"state":"complete"}}
                """), 4, NOW);
        var complete = calculator.print(completed, frozen);
        assertEquals(0, complete.remaining());
        assertEquals(NOW, complete.finishesAt());
        assertEquals(NOW, calculatorAt(NOW.plusSeconds(60)).print(completed, complete).finishesAt());

        var cancelled = completed.merge(json("""
                {"print_stats":{"state":"cancelled"}}
                """), 5, NOW);
        assertNull(calculator.print(cancelled, complete).remaining());
        var replacement = cancelled.merge(
                json("""
                        {"print_stats":{"state":"printing","print_duration":0,"total_duration":0},"virtual_sdcard":{"progress":0}}
                        """),
                6, NOW);
        assertEquals(NOW, calculator.print(replacement, complete).startedAt());
        assertNull(calculator.print(replacement, complete).duration());
    }

    @Test
    void prefersSlicerAtLowProgressAndRejectsInvalidInputs() {
        var state = printing(10, 0);
        assertEquals(1490, calculator.print(state, null).remaining());
        var noMetadata = state.withMetadata(json("{}"), state.job()).merge(json("""
                {"print_stats":{"info":{"total_layer":null,"current_layer":0},"print_duration":1e999}}
                """), 2, NOW);
        var estimate = calculator.print(noMetadata, null);
        assertNull(estimate.duration());
        assertNull(estimate.remaining());
        assertNull(estimate.averageLayerTime());
        assertNull(estimate.remainingLayers());
        assertNull(estimate.layerProgress());
        var overdue = printing(2000, 0);
        assertEquals(0, calculator.print(overdue, null).remaining());
    }

    @ParameterizedTest
    @CsvSource({ "200,199,1,false,true", "200,198,2,false,true", "200,197.9,2.1,true,false", "200,204,-4,false,false",
            "0,25,-25,false,false" })
    void evaluatesHeaterTolerance(double target, double measured, double difference, boolean heating,
            boolean atTarget) {
        var heater = calculator.heater(json("{\"target\":" + target + ",\"temperature\":" + measured + "}"));
        assertEquals(difference, Objects.requireNonNull(heater.difference()), 0.00001);
        assertEquals(heating, heater.heating());
        assertEquals(atTarget, heater.atTarget());
        assertNull(calculator.heater(json("{\"target\":200}")).atTarget());
    }

    @Test
    void calculatesConnectivityHomingFansAndDiskUsage() {
        var state = printing(1800, 0.25).withServer(json("""
                {"klippy_connected":true,"klippy_state":"ready"}
                """), json("{}"), json("{}"), json("{\"total\":100,\"used\":70}"), NOW);
        state = state.merge(json("""
                {"toolhead":{"homed_axes":"xyz"},"extruder":{"target":200,"temperature":199},"fan":{"speed":0.25}}
                """), 2, NOW);
        assertEquals(Boolean.TRUE, calculator.ready(state));
        assertEquals(Boolean.FALSE, calculator.error(state));
        assertEquals(Boolean.TRUE, calculator.heatersActive(state, Set.of("extruder")));
        assertEquals(Boolean.TRUE, calculator.homed(state.component("toolhead"), "xyz"));
        assertEquals(Boolean.TRUE, calculator.fanRunning(state.component("fan")));
        assertEquals(0.7, calculator.diskUsage(state));
        var failed = state.merge(json("{\"print_stats\":{\"state\":\"error\"}}"), 3, NOW);
        assertEquals(Boolean.TRUE, calculator.error(failed));
        assertNull(calculator
                .diskUsage(failed.withServer(json("{}"), json("{}"), json("{}"), json("{\"total\":0}"), NOW)));

        var components = new ChannelDiscovery().discover(Set.of("extruder", "fan")).components();
        var values = ChannelStates.values(state, calculator.print(state, null), calculator, components, true);
        assertEquals(new DecimalType(1), values.get("extruder#temperatureDifference"));
        var delta = ChannelStates.values(state, calculator.print(state, null), calculator, components, true,
                Set.of("extruder"));
        assertEquals(new DecimalType(1), delta.get("extruder#temperatureDifference"));
        assertFalse(delta.containsKey("print#progress"));
        assertFalse(delta.containsKey("fan#rpm"));
        assertFalse(delta.containsKey("server#diskUsage"));
        assertEquals(OnOffType.ON, values.get("server#webSocketConnected"));
        assertEquals(25, assertInstanceOf(QuantityType.class, values.get("print#progress")).doubleValue());
    }

    private static PrinterState printing(double elapsed, double progress) {
        var state = new PrinterState().merge(json("""
                {"print_stats":{"filename":"cube.gcode","state":"printing","print_duration":%s,"total_duration":%s,
                "filament_used":100,"info":{"current_layer":25,"total_layer":100}},"virtual_sdcard":{"progress":%s}}
                """.formatted(elapsed, elapsed + 100, progress)), 1, NOW);
        return state.withMetadata(json("{\"estimated_time\":1500,\"filament_total\":1000}"), state.job());
    }

    private static DerivedChannelCalculator calculatorAt(Instant instant) {
        return new DerivedChannelCalculator(Clock.fixed(instant, ZoneId.of("Europe/Warsaw")));
    }
}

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
package org.openhab.binding.threedprinter.test;

import static org.junit.jupiter.api.Assertions.*;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.threedprinter.internal.action.PrinterActions;
import org.openhab.binding.threedprinter.test.server.FakeMoonrakerServer;
import org.openhab.binding.threedprinter.test.server.FakeMoonrakerServer.Authentication;
import org.openhab.binding.threedprinter.test.server.FakePrinter;
import org.openhab.core.library.items.DimmerItem;
import org.openhab.core.library.items.StringItem;
import org.openhab.core.library.items.SwitchItem;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.PercentType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.thing.ChannelUID;

/**
 * @author Martin Grześlowski - Initial contribution
 */
@NonNullByDefault
public class MoonrakerActionsOSGiTest extends MoonrakerOSGiSupport {
    @Test
    public void sendsActionAndItemCommandsThroughMoonraker() throws Exception {
        var fake = start(Authentication.TRUSTED, Map.of());
        online(fake);
        var actions = actions();
        var heater = link(numberItem("Number:Temperature", "NozzleTarget"), "extruder1#targetTemperature");
        var fan = link(new DimmerItem("PartFan"), "fan#speed");
        var speed = link(numberItem("Number:Dimensionless", "ToolSpeedFactor"), "toolhead#speedFactor");
        var extrusion = link(numberItem("Number:Dimensionless", "ToolExtrusionFactor"), "toolhead#extrusionFactor");
        var paused = link(new SwitchItem("PrintPaused"), "print#paused");
        var control = link(new StringItem("PrintControl"), "print#control");
        var print = link(new StringItem("PrintState"), "print#state");

        assertEquals("Homing command accepted for all axes.", actions.homeAll());
        actions.homeAxis("z");
        actions.moveAxis("x", 5, 10);
        actions.moveAxisTo("y", 40, 10);
        actions.setExtruderTemperature(0, 195);
        actions.setBedTemperature(55);
        actions.turnOffHeaters();
        actions.setFanSpeed(30);
        actions.setSpeedFactor(110);
        actions.setExtrusionFactor(95);
        command(heater, new QuantityType<>("392 °F"));
        command(fan, new PercentType(50));
        command(speed, new QuantityType<>("120 %"));
        command(extrusion, new QuantityType<>("90 %"));
        waitForAssert(() -> {
            List<String> scripts = scripts(fake);
            for (String expected : List.of("OPENHAB_MOTION MODE=HOME", "OPENHAB_MOTION MODE=HOME AXIS=Z",
                    "SET_HEATER_TEMPERATURE HEATER=extruder TARGET=195",
                    "SET_HEATER_TEMPERATURE HEATER=heater_bed TARGET=55", "TURN_OFF_HEATERS", "M220 S110", "M221 S95",
                    "M106 S77", "M106 S128", "M220 S120", "M221 S90")) {
                assertTrue(scripts.contains(expected), () -> "Missing command " + expected);
            }
            assertTrue(scripts.contains("OPENHAB_MOTION MODE=RELATIVE AXIS=X VALUE=5 SPEED=10"));
            assertTrue(scripts.contains("OPENHAB_MOTION MODE=ABSOLUTE AXIS=Y VALUE=40 SPEED=10"));
            assertTrue(
                    scripts.stream().anyMatch(script -> script.startsWith("SET_HEATER_TEMPERATURE HEATER=extruder1")));
            assertEquals(200.0, quantityValue(heater, "°C"), 0.001);
        }, 15000, 50);

        assertEquals("Start print request accepted for models/test cube.gcode.",
                PrinterActions.startPrint(actions, "models/test cube.gcode"));
        assertEquals("Printer synchronization requested.", actions.refresh());
        state(print, "printing");
        assertThrows(IllegalArgumentException.class, actions::homeAll);
        command(paused, OnOffType.ON);
        state(print, "paused");
        assertThrows(IllegalArgumentException.class, () -> actions.moveAxis("x", 5, 10));
        command(paused, OnOffType.OFF);
        state(print, "printing");
        command(control, new StringType("CANCEL"));
        state(print, "cancelled");
        assertTrue(fake.requests().stream().anyMatch(request -> "/printer/print/cancel".equals(request.path())));
    }

    @Test
    public void usesLowercaseSettingsForAMixedCaseHeater() throws Exception {
        var fake = start(Authentication.TRUSTED, Map.of(), server -> {
            server.printer().remove("heater_generic chamber");
            server.updateWithoutNotification(
                    FakePrinter.json("{\"heater_generic Chamber\":{\"temperature\":25,\"target\":0,\"power\":0}}"));
        });
        online(fake);
        var heater = link(numberItem("Number:Temperature", "ChamberTarget"), "heater-Chamber#targetTemperature");
        command(heater, new QuantityType<>("40 °C"));

        waitForAssert(() -> assertTrue(scripts(fake).contains("SET_HEATER_TEMPERATURE HEATER=Chamber TARGET=40")));
    }

    @Test
    public void ordersCommandsAndRejectsOverflowAtConfiguredLimit() throws Exception {
        var fake = start(Authentication.TRUSTED, Map.of("maxPendingCommands", BigDecimal.valueOf(2)));
        online(fake);
        var actions = actions();
        var handler = Objects.requireNonNull(thing().getHandler());
        var speed = new ChannelUID(UID, "print-speed");
        var blocked = fake.delayNextCommand();
        handler.handleCommand(speed, new DecimalType(115));
        try {
            assertTrue(blocked.captured().await(5, TimeUnit.SECONDS));
            handler.handleCommand(speed, new DecimalType(105));
            handler.handleCommand(speed, new DecimalType(100));
            var failure = assertTimeoutPreemptively(Duration.ofSeconds(5),
                    () -> assertThrows(IllegalStateException.class, () -> actions.setSpeedFactor(90)));
            assertEquals("Moonraker command queue is full", failure.getMessage());
            assertEquals(List.of("M220 S115"), scripts(fake));
        } finally {
            blocked.release().countDown();
        }
        waitForAssert(() -> assertEquals(List.of("M220 S115", "M220 S105", "M220 S100"), scripts(fake)));
        actions.setSpeedFactor(95);
        assertEquals(List.of("M220 S115", "M220 S105", "M220 S100", "M220 S95"), scripts(fake));
    }

    @Test
    public void publishesTemperatureDifferenceAsFixedDegreesCelsius() throws Exception {
        var fake = start(Authentication.TRUSTED, Map.of());
        online(fake);
        var difference = link(numberItem("Number", "NozzleTemperatureDifference"), "extruder#temperatureDifference");
        fake.publish(FakePrinter.json("{\"extruder\":{\"temperature\":199,\"target\":200}}"));
        waitForAssert(() -> assertEquals(1, assertInstanceOf(DecimalType.class, difference.getState()).intValue()));
    }

    private static List<String> scripts(FakeMoonrakerServer fake) {
        return fake.requests().stream().filter(request -> "/printer/gcode/script".equals(request.path()))
                .map(request -> FakePrinter.json(request.body()).get("script").getAsString()).toList();
    }
}

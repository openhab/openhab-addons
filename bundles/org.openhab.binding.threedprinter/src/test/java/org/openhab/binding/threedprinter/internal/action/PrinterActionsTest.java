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
package org.openhab.binding.threedprinter.internal.action;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.text.MessageFormat;
import java.util.Locale;
import java.util.ResourceBundle;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.openhab.binding.threedprinter.internal.api.MoonrakerApi;
import org.openhab.binding.threedprinter.internal.handler.KlipperHandler;
import org.openhab.binding.threedprinter.internal.handler.PrinterCommands;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * @author Martin Grześlowski - Initial contribution
 */
class PrinterActionsTest {
    private final MoonrakerApi api = mock(MoonrakerApi.class);
    private final PrinterCommands commands = new PrinterCommands(api);

    @Test
    void actionsDelegateToTheSharedHandler() {
        var handler = mock(KlipperHandler.class);
        var actions = new PrinterActions();
        actions.setThingHandler(handler);
        when(handler.refresh()).thenReturn(true);
        var messages = ResourceBundle.getBundle("OH-INF.i18n.threedprinter", Locale.ROOT);
        when(handler.formatActionResult(anyString(), any(Object[].class))).thenAnswer(call -> {
            String key = "action." + call.getArgument(0, String.class) + ".result";
            Object[] arguments = (Object[]) call.getRawArguments()[1];
            return new MessageFormat(messages.getString(key), Locale.ROOT).format(arguments);
        });
        assertEquals("Start print request accepted for cube.gcode.", PrinterActions.startPrint(actions, "cube.gcode"));
        assertEquals("Print cancellation accepted.", PrinterActions.cancelPrint(actions));
        assertEquals("Print pause accepted.", PrinterActions.pausePrint(actions));
        assertEquals("Print resume accepted.", PrinterActions.resumePrint(actions));
        assertEquals("Homing command accepted for all axes.", PrinterActions.homeAll(actions));
        assertEquals("Homing command accepted for axis Y.", PrinterActions.homeAxis(actions, "y"));
        assertEquals("Relative move accepted for axis X by -5 mm at 10 mm/s.",
                PrinterActions.moveAxis(actions, "x", -5, 10));
        assertEquals("Absolute move accepted for axis Y to 20 mm at 10 mm/s.",
                PrinterActions.moveAxisTo(actions, "y", 20, 10));
        assertEquals("Extruder 1 temperature target accepted at 200 °C.",
                PrinterActions.setExtruderTemperature(actions, 1, 200));
        assertEquals("Bed temperature target accepted at 50 °C.", PrinterActions.setBedTemperature(actions, 50));
        assertEquals("Heater shutdown command accepted.", PrinterActions.turnOffHeaters(actions));
        assertEquals("Part cooling fan speed accepted at 25%.", PrinterActions.setFanSpeed(actions, 25));
        assertEquals("Print speed factor accepted at 110%.", PrinterActions.setSpeedFactor(actions, 110));
        assertEquals("Extrusion factor accepted at 95%.", PrinterActions.setExtrusionFactor(actions, 95));
        assertEquals("Printer synchronization requested.", PrinterActions.refresh(actions));
        verify(handler).startPrint("cube.gcode");
        verify(handler).printControl("CANCEL");
        verify(handler).printControl("PAUSE");
        verify(handler).printControl("RESUME");
        verify(handler).home(null);
        verify(handler).home("y");
        verify(handler).move("x", -5, 10, true);
        verify(handler).move("y", 20, 10, false);
        verify(handler).setHeater("extruder1", 200);
        verify(handler).setHeater("heater_bed", 50);
        verify(handler).turnOffHeaters();
        verify(handler).setFan("fan", 25);
        verify(handler).setSpeedFactor(110);
        verify(handler).setExtrusionFactor(95);
        verify(handler).refresh();
    }

    @Test
    void propagatesFailuresInsteadOfReturningSuccess() {
        var handler = mock(KlipperHandler.class);
        var actions = new PrinterActions();
        actions.setThingHandler(handler);
        var rejected = new IllegalArgumentException("Manual motion requires an idle printer");
        doThrow(rejected).when(handler).home(null);

        assertSame(rejected, assertThrows(IllegalArgumentException.class, () -> PrinterActions.homeAll(actions)));
        assertThrows(IllegalStateException.class, actions::refresh);
    }

    @Test
    void mapsMotionWithCurrentCoordinatesAndRejectsUnsafeRequests() {
        when(api.query(anyMap())).thenReturn(motion("standby", "xyz", true), motion("standby", "xyz", false),
                motion("paused", "xyz", true), motion("standby", "xy", true), motion("standby", "xyz", true),
                motion("standby", "xyz", true));
        commands.move("x", 5, 10, true, new JsonObject());
        commands.move("Y", 30, 20, false, new JsonObject());
        assertThrows(IllegalArgumentException.class, () -> commands.home("x"));
        assertThrows(IllegalArgumentException.class, () -> commands.move("z", 10, 10, false, new JsonObject()));
        assertThrows(IllegalArgumentException.class, () -> commands.move("x", 400, 10, true, new JsonObject()));
        assertThrows(IllegalArgumentException.class, () -> commands.move("x", 5, 251, true, new JsonObject()));
        assertThrows(IllegalArgumentException.class, () -> commands.move("e", 1, 10, true, new JsonObject()));
        assertThrows(IllegalArgumentException.class, () -> commands.move("y", Double.NaN, 10, true, new JsonObject()));
        verify(api).gcode("OPENHAB_MOTION MODE=RELATIVE AXIS=X VALUE=5 SPEED=10");
        verify(api).gcode("OPENHAB_MOTION MODE=ABSOLUTE AXIS=Y VALUE=30 SPEED=20");
        verify(api, times(2)).gcode(anyString());
    }

    @Test
    void explainsMissingMotionPrerequisites() {
        var query = motion("standby", "xyz", true);
        when(api.query(anyMap())).thenReturn(query);
        var status = query.getAsJsonObject("status");
        status.remove("pause_resume");
        assertTrue(assertThrows(IllegalArgumentException.class, () -> commands.home(null)).getMessage()
                .contains("[pause_resume]"));
        status.add("pause_resume", json("{\"is_paused\":false}"));
        status.getAsJsonObject("gcode_macro OPENHAB_MOTION").addProperty("guard_version", 2);
        assertTrue(assertThrows(IllegalArgumentException.class, () -> commands.home(null)).getMessage()
                .contains("OPENHAB_MOTION"));
        verify(api, never()).gcode(anyString());
    }

    @Test
    void validatesLimitsAndMapsAllOtherCommands() {
        when(api.query(anyMap())).thenReturn(motion("standby", "xyz", true));
        var printer = json("""
                {"extruder1":{"min_temp":0,"max_temp":260},"heater_bed":{"min_temp":0,"max_temp":110}}
                """);
        commands.home(null);
        commands.home("z");
        commands.startPrint("folder/cube.gcode");
        commands.printControl("cancel");
        commands.printControl("PAUSE");
        commands.printControl("RESUME");
        commands.setHeater("extruder1", 215, printer);
        commands.setHeater("heater_bed", 60, printer);
        commands.turnOffHeaters();
        commands.setFan("fan", 50);
        commands.setFan("fan_generic filter", 25);
        commands.setSpeedFactor(120);
        commands.setExtrusionFactor(90);
        assertThrows(IllegalArgumentException.class, () -> commands.startPrint("../bad.gcode"));
        assertThrows(IllegalArgumentException.class, () -> commands.printControl("restart"));
        assertThrows(IllegalArgumentException.class, () -> commands.setHeater("extruder1", 270, printer));
        assertThrows(IllegalArgumentException.class, () -> commands.setHeater("heater_bed", -1, printer));
        assertThrows(IllegalArgumentException.class, () -> commands.setFan("heater_fan hotend", 50));
        assertThrows(IllegalArgumentException.class, () -> commands.setFan("fan", 101));
        assertThrows(IllegalArgumentException.class, () -> commands.setSpeedFactor(0));
        assertThrows(IllegalArgumentException.class, () -> commands.setExtrusionFactor(Double.POSITIVE_INFINITY));
        verify(api).start("folder/cube.gcode");
        for (String action : new String[] { "cancel", "pause", "resume" }) {
            verify(api).printControl(action);
        }
        for (String script : new String[] { "OPENHAB_MOTION MODE=HOME", "OPENHAB_MOTION MODE=HOME AXIS=Z",
                "SET_HEATER_TEMPERATURE HEATER=extruder1 TARGET=215",
                "SET_HEATER_TEMPERATURE HEATER=heater_bed TARGET=60", "TURN_OFF_HEATERS", "M106 S128",
                "SET_FAN_SPEED FAN=filter SPEED=0.25", "M220 S120", "M221 S90" }) {
            verify(api).gcode(script);
        }
        verify(api, times(9)).gcode(anyString());
    }

    @ParameterizedTest
    @ValueSource(strings = { "{\"idle_timeout\":{\"state\":\"Ready\"},\"pause_resume\":{\"is_paused\":true}}",
            "{\"idle_timeout\":{\"state\":\"Printing\"},\"pause_resume\":{\"is_paused\":false}}",
            "{\"idle_timeout\":{\"state\":\"unrecognized\"},\"pause_resume\":{\"is_paused\":false}}",
            "{\"idle_timeout\":{\"state\":\"Idle\"},\"pause_resume\":{\"is_paused\":false},\"print_stats\":{\"state\":\"unknown\"}}",
            "{\"idle_timeout\":{\"state\":\"Ready\"},\"pause_resume\":{\"is_paused\":false}}",
            "{\"idle_timeout\":{\"state\":\"Ready\"}}", "{}" })
    void rejectsMotionWhenIdleStateIsNotEstablished(String status) {
        var query = new JsonObject();
        query.add("status", json(status));
        when(api.query(argThat(objects -> objects.containsKey("pause_resume")))).thenReturn(query);

        assertThrows(IllegalArgumentException.class, () -> commands.home(null));
        assertThrows(IllegalArgumentException.class, () -> commands.move("x", 5, 10, true, new JsonObject()));
        verify(api, never()).gcode(anyString());
    }

    private static JsonObject motion(String state, String homed, boolean absolute) {
        return json(
                """
                        {"status":{"print_stats":{"state":"%s"},"idle_timeout":{"state":"Idle"},"pause_resume":{"is_paused":false},
                        "gcode_macro OPENHAB_MOTION":{"guard_version":1},
                        "toolhead":{"homed_axes":"%s","axis_minimum":[0,0,0],"axis_maximum":[200,200,200],"max_velocity":250},
                        "gcode_move":{"position":[20,20,20],"gcode_position":[20,20,20],"absolute_coordinates":%s,"speed_factor":1}}}
                        """
                        .formatted(state, homed, absolute));
    }

    private static JsonObject json(String value) {
        return JsonParser.parseString(value).getAsJsonObject();
    }
}

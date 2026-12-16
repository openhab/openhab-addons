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
package org.openhab.binding.moonraker.internal.action;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.time.Instant;

import org.junit.jupiter.api.Test;
import org.openhab.binding.moonraker.internal.api.MoonrakerApi;
import org.openhab.binding.moonraker.internal.channel.PrinterState;
import org.openhab.binding.moonraker.internal.handler.PrinterCommands;
import org.openhab.binding.moonraker.internal.handler.PrinterHandler;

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
        var handler = mock(PrinterHandler.class);
        var actions = new PrinterActions();
        actions.setThingHandler(handler);
        PrinterActions.startPrint(actions, "cube.gcode");
        actions.cancelPrint();
        actions.pausePrint();
        actions.resumePrint();
        actions.homeAll();
        actions.homeAxis("y");
        actions.moveAxis("x", -5, 10);
        actions.moveAxisTo("y", 20, 10);
        actions.setExtruderTemperature(1, 200);
        actions.setBedTemperature(50);
        actions.turnOffHeaters();
        actions.setFanSpeed(25);
        actions.setSpeedFactor(110);
        actions.setExtrusionFactor(95);
        actions.refresh();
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
    void mapsMotionWithCurrentCoordinatesAndRejectsUnsafeRequests() {
        when(api.query(anyMap())).thenReturn(motion("standby", "xyz", true), motion("standby", "xyz", false),
                motion("paused", "xyz", true), motion("standby", "xy", true), motion("standby", "xyz", true),
                motion("standby", "xyz", true));
        commands.move("x", 5, 10, true);
        commands.move("Y", 30, 20, false);
        assertThrows(IllegalArgumentException.class, () -> commands.home("x"));
        assertThrows(IllegalArgumentException.class, () -> commands.move("z", 10, 10, false));
        assertThrows(IllegalArgumentException.class, () -> commands.move("x", 400, 10, true));
        assertThrows(IllegalArgumentException.class, () -> commands.move("x", 5, 251, true));
        assertThrows(IllegalArgumentException.class, () -> commands.move("e", 1, 10, true));
        assertThrows(IllegalArgumentException.class, () -> commands.move("y", Double.NaN, 10, true));
        verify(api).gcode(
                "SAVE_GCODE_STATE NAME=openhab_moonraker\nG1 X25 F600\nRESTORE_GCODE_STATE NAME=openhab_moonraker");
        verify(api).gcode(
                "SAVE_GCODE_STATE NAME=openhab_moonraker\nG1 Y10 F1200\nRESTORE_GCODE_STATE NAME=openhab_moonraker");
        verify(api, times(2)).gcode(anyString());
    }

    @Test
    void validatesLimitsAndMapsAllOtherCommands() {
        when(api.query(anyMap())).thenReturn(motion("standby", "xyz", true));
        var printer = new PrinterState().merge(
                json("""
                        {"configfile":{"settings":{"extruder1":{"min_temp":0,"max_temp":260},"heater_bed":{"min_temp":0,"max_temp":110}}}}
                        """),
                1, Instant.EPOCH);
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
        for (String script : new String[] { "G28", "G28 Z", "SET_HEATER_TEMPERATURE HEATER=extruder1 TARGET=215",
                "SET_HEATER_TEMPERATURE HEATER=heater_bed TARGET=60", "TURN_OFF_HEATERS", "M106 S128",
                "SET_FAN_SPEED FAN=filter SPEED=0.25", "M220 S120", "M221 S90" }) {
            verify(api).gcode(script);
        }
        verify(api, times(9)).gcode(anyString());
    }

    private static JsonObject motion(String state, String homed, boolean absolute) {
        return json(
                """
                        {"status":{"print_stats":{"state":"%s"},"idle_timeout":{"state":"Idle"},
                        "toolhead":{"homed_axes":"%s","axis_minimum":[0,0,0],"axis_maximum":[200,200,200],"max_velocity":250},
                        "gcode_move":{"position":[20,20,20],"gcode_position":[20,20,20],"absolute_coordinates":%s,"speed_factor":1}}}
                        """
                        .formatted(state, homed, absolute));
    }

    private static JsonObject json(String value) {
        return JsonParser.parseString(value).getAsJsonObject();
    }
}

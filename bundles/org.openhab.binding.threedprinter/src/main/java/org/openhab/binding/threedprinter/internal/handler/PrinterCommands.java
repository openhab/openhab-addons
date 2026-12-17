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
package org.openhab.binding.threedprinter.internal.handler;

import static org.openhab.binding.threedprinter.internal.api.dto.MoonrakerJson.*;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.threedprinter.internal.api.MoonrakerApi;

import com.google.gson.JsonObject;

/**
 * Validates requested commands and maps them to Moonraker REST operations.
 *
 * @author Martin Grześlowski - Initial contribution
 */
@NonNullByDefault
public final class PrinterCommands {
    private static final String AXES = "xyz";
    private static final Set<String> IDLE_PRINT_STATES = Set.of("standby", "complete", "cancelled", "error");
    private static final Map<String, @Nullable String> MOTION = Map.of("print_stats", "state", "idle_timeout", "state",
            "toolhead", "position,homed_axes,axis_minimum,axis_maximum,max_velocity", "gcode_move",
            "position,gcode_position,absolute_coordinates,speed_factor", "pause_resume", "is_paused",
            "gcode_macro OPENHAB_MOTION", "guard_version");

    private final MoonrakerApi api;

    public PrinterCommands(MoonrakerApi api) {
        this.api = api;
    }

    public void startPrint(String filename) {
        if (filename.isBlank() || filename.startsWith("/") || filename.contains("\\")
                || filename.codePoints().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("Expected a relative G-code filename");
        }
        if (Arrays.stream(filename.split("/", -1)) //
                .anyMatch(part -> part.isEmpty() || ".".equals(part) || "..".equals(part))) {
            throw new IllegalArgumentException("Expected a relative G-code filename");
        }
        api.start(filename);
    }

    public void printControl(String command) {
        String operation = switch (command.toUpperCase(Locale.ROOT)) {
            case "PAUSE" -> "pause";
            case "RESUME" -> "resume";
            case "CANCEL" -> "cancel";
            default -> throw new IllegalArgumentException("Expected PAUSE, RESUME, or CANCEL");
        };
        api.printControl(operation);
    }

    public void home(@Nullable String requestedAxis) {
        String axis = requestedAxis == null ? "" : " AXIS=" + axis(requestedAxis).toUpperCase(Locale.ROOT);
        idleMotionStatus();
        api.gcode("OPENHAB_MOTION MODE=HOME" + axis);
    }

    public void move(String requestedAxis, double distance, double speed, boolean relative, JsonObject settings) {
        String axis = axis(requestedAxis);
        int index = AXES.indexOf(axis);
        if (!Double.isFinite(distance) || !Double.isFinite(speed) || speed <= 0) {
            throw new IllegalArgumentException("Movement requires a finite position and positive finite speed");
        }
        JsonObject status = idleMotionStatus();
        JsonObject toolhead = object(status.get("toolhead"));
        JsonObject gcodeMove = object(status.get("gcode_move"));
        String homed = string(toolhead, "homed_axes");
        if (homed == null || !homed.contains(axis)) {
            throw new IllegalArgumentException("Home the requested axis before moving");
        }

        double machine = require(coordinate(gcodeMove, "position", index), "machine position");
        double position = require(coordinate(gcodeMove, "gcode_position", index), "G-code position");
        double lower = require(coordinate(toolhead, "axis_minimum", index), "axis minimum");
        double upper = require(coordinate(toolhead, "axis_maximum", index), "axis maximum");
        double limit = require(number(toolhead, "max_velocity"), "max velocity");
        if (index == 2) {
            if (!(settings.get("printer") instanceof JsonObject)) {
                throw new IllegalArgumentException("Printer Z-axis limits are unavailable");
            }
            Double zLimit = number(settings, "printer", "max_z_velocity");
            if (zLimit != null) {
                limit = Math.min(limit, zLimit);
            }
        }
        double delta = relative ? distance : distance - position;
        double target = machine + delta;
        double factor = require(number(gcodeMove, "speed_factor"), "speed override");
        Boolean absolute = bool(gcodeMove, "absolute_coordinates");
        if (target < lower || target > upper || speed > limit || absolute == null || factor <= 0) {
            throw new IllegalArgumentException(
                    "Requested movement exceeds printer limits or coordinate mode is unknown");
        }

        // Klipper rechecks the job and resolves the coordinate mode when the macro executes.
        api.gcode("OPENHAB_MOTION MODE=" + (relative ? "RELATIVE" : "ABSOLUTE") + " AXIS="
                + axis.toUpperCase(Locale.ROOT) + " VALUE=" + decimal(distance) + " SPEED=" + decimal(speed));
    }

    public void setHeater(String objectName, double celsius, JsonObject settings) {
        if (!Double.isFinite(celsius) || celsius < 0) {
            throw new IllegalArgumentException("Invalid target temperature");
        }
        String heaterName = objectName.startsWith("heater_generic ") ? objectName.substring("heater_generic ".length())
                : objectName;
        requireIdentifier(heaterName);
        if (celsius > 0) {
            double maximum = require(number(settings, objectName, "max_temp"), "heater maximum temperature");
            double minimum = require(number(settings, objectName, "min_temp"), "heater minimum temperature");
            if (celsius > maximum || celsius < minimum) {
                throw new IllegalArgumentException("Target temperature exceeds configured heater limits");
            }
        }
        api.gcode("SET_HEATER_TEMPERATURE HEATER=" + heaterName + " TARGET=" + decimal(celsius));
    }

    public void turnOffHeaters() {
        api.gcode("TURN_OFF_HEATERS");
    }

    public void setFan(String objectName, double percentage) {
        range(percentage, 0, 100);
        if ("fan".equals(objectName)) {
            api.gcode("M106 S" + Math.round(percentage * 255 / 100));
        } else if (objectName.startsWith("fan_generic ")) {
            String name = objectName.substring("fan_generic ".length());
            requireIdentifier(name);
            api.gcode("SET_FAN_SPEED FAN=" + name + " SPEED=" + decimal(percentage / 100));
        } else {
            throw new IllegalArgumentException("The selected fan does not support manual speed control");
        }
    }

    public void setSpeedFactor(double percentage) {
        range(percentage, 1, 1000);
        api.gcode("M220 S" + decimal(percentage));
    }

    public void setExtrusionFactor(double percentage) {
        range(percentage, 1, 1000);
        api.gcode("M221 S" + decimal(percentage));
    }

    private JsonObject idleMotionStatus() {
        JsonObject status = object(api.query(MOTION).get("status"));
        String print = string(status, "print_stats", "state");
        String idle = string(status, "idle_timeout", "state");
        Boolean paused = bool(status, "pause_resume", "is_paused");
        if (paused == null) {
            throw new IllegalArgumentException("Manual motion requires Klipper [pause_resume]");
        }
        if (paused || !("Idle".equals(idle) || "Ready".equals(idle))
                || (status.has("print_stats") && (print == null || !IDLE_PRINT_STATES.contains(print)))) {
            throw new IllegalArgumentException("Manual motion requires an idle printer");
        }
        if (!Double.valueOf(1).equals(number(status, "gcode_macro OPENHAB_MOTION", "guard_version"))) {
            throw new IllegalArgumentException("Manual motion requires the OPENHAB_MOTION macro version 1");
        }
        return status;
    }

    private static String axis(String text) {
        String lower = text.toLowerCase(Locale.ROOT);
        if (lower.length() != 1 || !AXES.contains(lower)) {
            throw new IllegalArgumentException("Expected axis X, Y, or Z");
        }
        return lower;
    }

    private static void requireIdentifier(String name) {
        if (!name.matches("[A-Za-z0-9_.-]+")) {
            throw new IllegalArgumentException("Unsupported Klipper object name");
        }
    }

    private static double require(@Nullable Double value, String field) {
        if (value == null) {
            throw new IllegalArgumentException("Missing printer " + field);
        }
        return value;
    }

    private static void range(double value, double minimum, double maximum) {
        if (!Double.isFinite(value) || value < minimum || value > maximum) {
            throw new IllegalArgumentException("Percentage out of range");
        }
    }

    private static String decimal(double number) {
        if (!Double.isFinite(number)) {
            throw new IllegalArgumentException("Invalid command number");
        }
        return BigDecimal.valueOf(number).stripTrailingZeros().toPlainString();
    }
}

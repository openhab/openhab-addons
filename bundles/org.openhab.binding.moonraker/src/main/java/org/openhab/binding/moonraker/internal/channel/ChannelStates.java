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
package org.openhab.binding.moonraker.internal.channel;

import static org.openhab.binding.moonraker.internal.api.dto.MoonrakerJson.*;
import static org.openhab.core.library.unit.SIUnits.CELSIUS;
import static org.openhab.core.library.unit.SIUnits.GRAM;
import static org.openhab.core.library.unit.Units.*;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import javax.measure.MetricPrefix;
import javax.measure.Quantity;
import javax.measure.Unit;
import javax.measure.quantity.Length;
import javax.measure.quantity.Speed;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.moonraker.internal.channel.ChannelDiscovery.Component;
import org.openhab.binding.moonraker.internal.channel.ChannelDiscovery.Kind;
import org.openhab.binding.moonraker.internal.channel.DerivedChannelCalculator.PrintEstimate;
import org.openhab.core.library.types.DateTimeType;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.PercentType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.types.State;
import org.openhab.core.types.UnDefType;

import com.google.gson.JsonObject;

/**
 * Translates protocol values to openHAB channel IDs, Item types and units.
 *
 * @author Martin Grześlowski - Initial contribution
 */
@NonNullByDefault
public final class ChannelStates {
    private static final Unit<Length> MILLIMETRES = MetricPrefix.MILLI(org.openhab.core.library.unit.SIUnits.METRE);
    private static final Unit<Speed> MILLIMETRES_PER_SECOND = MetricPrefix.MILLI(METRE_PER_SECOND);

    public record DynamicChannel(String id, String type, String itemType) {
    }

    private ChannelStates() {
    }

    public static List<DynamicChannel> dynamicChannels(Component component) {
        List<DynamicChannel> channels = new ArrayList<>();
        switch (component.kind()) {
            case HEATER -> heaterChannels(channels, component);
            case SENSOR -> sensorChannels(channels, component);
            case FAN -> fanChannels(channels, component);
            case FILAMENT -> filamentChannels(channels, component);
            case TEMPERATURE_FAN -> {
                sensorChannels(channels, component);
                fanChannels(channels, component);
            }
        }
        return channels;
    }

    private static void heaterChannels(List<DynamicChannel> channels, Component component) {
        String group = component.group();
        channels.add(new DynamicChannel(group + "#temperature", "heater-temperature", "Number:Temperature"));
        channels.add(
                new DynamicChannel(group + "#targetTemperature", "heater-targetTemperature", "Number:Temperature"));
        channels.add(new DynamicChannel(group + "#power", "heater-power", "Number:Dimensionless"));
        channels.add(new DynamicChannel(group + "#temperatureDifference", "heater-temperatureDifference", "Number"));
        channels.add(new DynamicChannel(group + "#heating", "heater-heating", "Switch"));
        channels.add(new DynamicChannel(group + "#atTargetTemperature", "heater-atTargetTemperature", "Switch"));
    }

    private static void sensorChannels(List<DynamicChannel> channels, Component component) {
        String group = component.group();
        channels.add(new DynamicChannel(group + "#temperature", "sensor-temperature", "Number:Temperature"));
        channels.add(new DynamicChannel(group + "#measuredMinTemp", "sensor-measuredMinTemp", "Number:Temperature"));
        channels.add(new DynamicChannel(group + "#measuredMaxTemp", "sensor-measuredMaxTemp", "Number:Temperature"));
    }

    private static void fanChannels(List<DynamicChannel> channels, Component component) {
        String group = component.group();
        channels.add(new DynamicChannel(group + "#speed", component.controllable() ? "fan-speed" : "fan-speed-readonly",
                "Dimmer"));
        channels.add(new DynamicChannel(group + "#rpm", "fan-rpm", "Number:Frequency"));
        channels.add(new DynamicChannel(group + "#running", "fan-running", "Switch"));
    }

    private static void filamentChannels(List<DynamicChannel> channels, Component component) {
        String group = component.group();
        channels.add(new DynamicChannel(group + "#detected", "filament-detected", "Switch"));
        channels.add(new DynamicChannel(group + "#enabled", "filament-enabled", "Switch"));
    }

    public static Map<String, State> values(PrinterState state, PrintEstimate estimate,
            DerivedChannelCalculator calculator, List<Component> components, boolean webSocketConnected) {
        return values(state, estimate, calculator, components, webSocketConnected, null);
    }

    public static Map<String, State> values(PrinterState state, PrintEstimate estimate,
            DerivedChannelCalculator calculator, List<Component> components, boolean webSocketConnected,
            @Nullable Set<String> changedObjects) {
        Map<String, State> output = new LinkedHashMap<>();
        boolean full = changedObjects == null;
        Set<String> changed = changedObjects == null ? Set.of() : changedObjects;
        if (full || changed.contains("print_stats") || changed.contains("virtual_sdcard")
                || changed.contains("pause_resume")) {
            JsonObject print = state.componentView("print_stats");
            JsonObject sd = state.componentView("virtual_sdcard");
            Boolean pause = bool(state.componentView("pause_resume"), "is_paused");
            output.put("print#state", text(print, "state"));
            output.put("print#filename", text(print, "filename"));
            output.put("print#message", text(print, "message"));
            output.put("print#progress", fraction(number(sd, "progress")));
            output.put("print#duration", quantity(number(print, "print_duration"), SECOND));
            output.put("print#totalDuration", quantity(number(print, "total_duration"), SECOND));
            output.put("print#currentLayer", decimal(number(print, "info", "current_layer")));
            output.put("print#totalLayers", decimal(number(print, "info", "total_layer")));
            output.put("print#filamentUsed", quantity(number(print, "filament_used"), MILLIMETRES));
            output.put("print#paused",
                    switchState(pause == null && state.printStatus() != null
                            ? Boolean.valueOf("paused".equals(state.printStatus()))
                            : pause));
            output.put("print#printing", switchState(calculator.printing(state)));
            output.put("print#remainingTime", quantity(estimate.remaining(), SECOND));
            output.put("print#estimatedDuration", quantity(estimate.duration(), SECOND));
            output.put("print#startedAt", date(estimate.startedAt()));
            output.put("print#finishesAt", date(estimate.finishesAt()));
            output.put("print#remainingLayers", decimal(estimate.remainingLayers()));
            output.put("print#layerProgress", fraction(estimate.layerProgress()));
            output.put("print#filamentRemaining", quantity(estimate.filamentRemaining(), MILLIMETRES));
            output.put("print#averageLayerTime", quantity(estimate.averageLayerTime(), SECOND));
        }
        if (full || changed.contains("print_stats")) {
            JsonObject file = state.metadataView();
            output.put("file#size", quantity(number(file, "size"), BYTE));
            output.put("file#slicer", text(file, "slicer"));
            output.put("file#slicerVersion", text(file, "slicer_version"));
            output.put("file#estimatedTime", quantity(number(file, "estimated_time"), SECOND));
            output.put("file#filamentTotal", quantity(number(file, "filament_total"), MILLIMETRES));
            output.put("file#filamentWeight", quantity(number(file, "filament_weight_total"), GRAM));
            output.put("file#filamentType", text(file, "filament_type"));
            output.put("file#layerHeight", quantity(number(file, "layer_height"), MILLIMETRES));
            output.put("file#firstLayerHeight", quantity(number(file, "first_layer_height"), MILLIMETRES));
            output.put("file#objectHeight", quantity(number(file, "object_height"), MILLIMETRES));
            output.put("file#nozzleDiameter", quantity(number(file, "nozzle_diameter"), MILLIMETRES));
            output.put("printer#error", switchState(calculator.error(state)));
        }
        if (full || changed.contains("toolhead") || changed.contains("gcode_move")
                || changed.contains("motion_report")) {
            JsonObject toolhead = state.componentView("toolhead");
            JsonObject move = state.componentView("gcode_move");
            output.put("toolhead#positionX", quantity(coordinate(toolhead, "position", 0), MILLIMETRES));
            output.put("toolhead#positionY", quantity(coordinate(toolhead, "position", 1), MILLIMETRES));
            output.put("toolhead#positionZ", quantity(coordinate(toolhead, "position", 2), MILLIMETRES));
            output.put("toolhead#homedAxes", text(toolhead, "homed_axes"));
            output.put("toolhead#activeExtruder", text(toolhead, "extruder"));
            output.put("toolhead#speed",
                    quantity(number(state.componentView("motion_report"), "live_velocity"), MILLIMETRES_PER_SECOND));
            output.put("toolhead#speedFactor", fraction(number(move, "speed_factor")));
            output.put("toolhead#extrusionFactor", fraction(number(move, "extrude_factor")));
            output.put("toolhead#homedX", switchState(calculator.homed(toolhead, "x")));
            output.put("toolhead#homedY", switchState(calculator.homed(toolhead, "y")));
            output.put("toolhead#homedZ", switchState(calculator.homed(toolhead, "z")));
            output.put("toolhead#allHomed", switchState(calculator.homed(toolhead, "xyz")));
        }
        if (full || changed.contains("idle_timeout")) {
            output.put("printer#idleState", text(state.componentView("idle_timeout"), "state"));
        }
        if (full || changed.contains("display_status")) {
            output.put("printer#displayMessage", text(state.componentView("display_status"), "message"));
        }
        if (full || components.stream()
                .anyMatch(component -> component.kind() == Kind.HEATER && changed.contains(component.object()))) {
            List<String> heaters = components.stream().filter(component -> component.kind() == Kind.HEATER)
                    .map(Component::object).toList();
            output.put("printer#heatersActive", switchState(calculator.heatersActive(state, heaters)));
        }
        if (full) {
            output.put("printer#ready", switchState(calculator.ready(state)));
            JsonObject server = state.server();
            JsonObject system = state.system();
            JsonObject disk = state.disk();
            output.put("server#klippyConnected", switchState(bool(server, "klippy_connected")));
            output.put("server#klippyState", text(server, "klippy_state"));
            output.put("server#stateMessage", text(state.printer(), "state_message"));
            output.put("server#moonrakerVersion", text(server, "moonraker_version"));
            output.put("server#klipperVersion", text(state.printer(), "software_version"));
            output.put("server#cpuTemperature", quantity(number(system, "cpu_temp"), CELSIUS));
            output.put("server#cpuUsage", quantity(number(system, "system_cpu_usage", "cpu"), PERCENT));
            output.put("server#memoryUsage", fraction(
                    divide(number(system, "system_memory", "used"), number(system, "system_memory", "total"))));
            output.put("server#uptime", quantity(number(system, "system_uptime"), SECOND));
            output.put("server#diskFree", quantity(number(disk, "free"), BYTE));
            output.put("server#diskTotal", quantity(number(disk, "total"), BYTE));
            output.put("server#diskUsage", fraction(calculator.diskUsage(state)));
            output.put("server#webSocketConnected", switchState(webSocketConnected));
        }
        output.put("server#lastUpdate", date(state.lastUpdate()));
        for (Component component : components) {
            if (full || changed.contains(component.object())) {
                dynamicValues(output, calculator, component, state.componentView(component.object()));
            }
        }
        return output;
    }

    private static void dynamicValues(Map<String, State> output, DerivedChannelCalculator calculator,
            Component component, JsonObject json) {
        String group = component.group();
        if (component.kind() == Kind.HEATER) {
            var heater = calculator.heater(json);
            output.put(group + "#temperature", quantity(number(json, "temperature"), CELSIUS));
            output.put(group + "#targetTemperature", quantity(number(json, "target"), CELSIUS));
            output.put(group + "#power", fraction(number(json, "power")));
            output.put(group + "#temperatureDifference", decimal(heater.difference()));
            output.put(group + "#heating", switchState(heater.heating()));
            output.put(group + "#atTargetTemperature", switchState(heater.atTarget()));
        }
        if (component.kind() == Kind.SENSOR || component.kind() == Kind.TEMPERATURE_FAN) {
            output.put(group + "#temperature", quantity(number(json, "temperature"), CELSIUS));
            output.put(group + "#measuredMinTemp", quantity(number(json, "measured_min_temp"), CELSIUS));
            output.put(group + "#measuredMaxTemp", quantity(number(json, "measured_max_temp"), CELSIUS));
        }
        if (component.kind() == Kind.FAN || component.kind() == Kind.TEMPERATURE_FAN) {
            output.put(group + "#speed", dimmer(number(json, "speed")));
            output.put(group + "#rpm", quantity(number(json, "rpm"), RPM));
            output.put(group + "#running", switchState(calculator.fanRunning(json)));
        }
        if (component.kind() == Kind.FILAMENT) {
            output.put(group + "#detected", switchState(bool(json, "filament_detected")));
            output.put(group + "#enabled", switchState(bool(json, "enabled")));
        }
    }

    private static State text(JsonObject source, String field) {
        String value = string(source, field);
        return value == null ? UnDefType.UNDEF : new StringType(value);
    }

    private static State switchState(@Nullable Boolean value) {
        return value == null ? UnDefType.UNDEF : OnOffType.from(value);
    }

    private static State date(@Nullable Instant instant) {
        return instant == null ? UnDefType.UNDEF : new DateTimeType(instant.atZone(java.time.ZoneOffset.UTC));
    }

    private static State decimal(@Nullable Double value) {
        return value == null || !Double.isFinite(value) ? UnDefType.UNDEF : new DecimalType(value);
    }

    private static State fraction(@Nullable Double fraction) {
        return fraction == null ? UnDefType.UNDEF : quantity(fraction * 100, PERCENT);
    }

    private static State dimmer(@Nullable Double fraction) {
        return fraction == null || fraction < 0 || fraction > 1 ? UnDefType.UNDEF
                : new PercentType(java.math.BigDecimal.valueOf(fraction * 100));
    }

    private static <T extends Quantity<T>> State quantity(@Nullable Double value, Unit<T> unit) {
        return value == null || !Double.isFinite(value) ? UnDefType.UNDEF : new QuantityType<>(value, unit);
    }

    private static @Nullable Double divide(@Nullable Double numerator, @Nullable Double denominator) {
        return numerator == null || denominator == null || numerator < 0 || denominator <= 0 || numerator > denominator
                ? null
                : numerator / denominator;
    }
}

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

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

import com.google.gson.JsonObject;

/**
 * Maps Klipper printer objects to stable openHAB channel group IDs and subscriptions.
 *
 * @author Martin Grześlowski - Initial contribution
 */
@NonNullByDefault
public final class ChannelDiscovery {
    private static final Map<String, String> STATIC_OBJECTS = Map.of("print_stats",
            "filename,total_duration,print_duration,filament_used,state,message,info", "virtual_sdcard", "progress",
            "toolhead", "position,homed_axes,extruder,axis_minimum,axis_maximum,max_velocity", "gcode_move",
            "position,gcode_position,absolute_coordinates,speed,speed_factor,extrude_factor", "motion_report",
            "live_velocity", "idle_timeout", "state", "display_status", "message,progress", "pause_resume",
            "is_paused");

    public enum Kind {
        HEATER,
        SENSOR,
        FAN,
        TEMPERATURE_FAN,
        FILAMENT
    }

    public record Component(String object, String group, Kind kind, boolean controllable) {
    }

    public record Discovery(List<Component> components, Map<String, @Nullable String> objects,
            Set<String> microcontrollers, boolean hasSettings) {
        public JsonObject subscription() {
            JsonObject subscription = new JsonObject();
            objects.forEach((name, fields) -> {
                if (fields == null) {
                    subscription.add(name, com.google.gson.JsonNull.INSTANCE);
                } else {
                    var attributes = new com.google.gson.JsonArray();
                    Arrays.stream(fields.split(",")) //
                            .forEachOrdered(attributes::add);
                    subscription.add(name, attributes);
                }
            });
            return subscription;
        }
    }

    public Discovery discover(Set<String> names) {
        Map<String, @Nullable String> objects = new TreeMap<>();
        List<Component> components = new ArrayList<>();
        Set<String> microcontrollers = new java.util.TreeSet<>();
        names.stream() //
                .sorted() //
                .forEachOrdered(name -> {
                    String fields = STATIC_OBJECTS.get(name);
                    if (fields != null) {
                        objects.put(name, fields);
                    }
                    if (name.equals("mcu") || name.startsWith("mcu ")) {
                        microcontrollers.add(name);
                        objects.put(name, "mcu_version,mcu_build_versions");
                    }
                    Component component = component(name);
                    if (component != null) {
                        components.add(component);
                        objects.put(name, null);
                    }
                });
        return new Discovery(List.copyOf(components), Collections.unmodifiableMap(objects),
                Set.copyOf(microcontrollers), names.contains("configfile"));
    }

    private @Nullable Component component(String name) {
        if (name.matches("extruder[0-9]*")) {
            return new Component(name, name, Kind.HEATER, true);
        }
        if ("heater_bed".equals(name)) {
            return new Component(name, "bed", Kind.HEATER, true);
        }
        if ("fan".equals(name)) {
            return new Component(name, "fan", Kind.FAN, true);
        }
        int separator = name.indexOf(' ');
        if (separator <= 0 || separator == name.length() - 1) {
            return null;
        }
        String id = encode(name.substring(separator + 1));
        return switch (name.substring(0, separator)) {
            case "heater_generic" -> new Component(name, "heater-" + id, Kind.HEATER, true);
            case "temperature_sensor" -> new Component(name, "temperature-" + id, Kind.SENSOR, false);
            case "fan_generic" -> new Component(name, "fan-" + id, Kind.FAN, true);
            case "heater_fan" -> new Component(name, "heater-fan_" + id, Kind.FAN, false);
            case "controller_fan" -> new Component(name, "controller-fan-" + id, Kind.FAN, false);
            case "temperature_fan" -> new Component(name, "temperature-fan_" + id, Kind.TEMPERATURE_FAN, false);
            case "filament_switch_sensor" -> new Component(name, "filament-" + id, Kind.FILAMENT, false);
            case "filament_motion_sensor" -> new Component(name, "filament-motion_" + id, Kind.FILAMENT, false);
            default -> null;
        };
    }

    private static String encode(String name) {
        StringBuilder encoded = new StringBuilder();
        name.codePoints().forEach(character -> {
            if ((character >= 'a' && character <= 'z') || (character >= 'A' && character <= 'Z')
                    || (character >= '0' && character <= '9') || character == '-') {
                encoded.appendCodePoint(character);
            } else {
                encoded.append('_').append(Integer.toHexString(character)).append('_');
            }
        });
        return encoded.toString();
    }
}

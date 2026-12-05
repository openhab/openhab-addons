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
package org.openhab.binding.worxlandroid.internal.protocol;

import java.util.Collection;
import java.util.EnumSet;
import java.util.Set;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.worxlandroid.internal.model.DeviceCapability;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * Detects {@link DeviceCapability} flags from Positec REST API capability strings
 * and live {@code cfg}/{@code dat} MQTT payload structures.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
public final class CapabilityDetector {
    private CapabilityDetector() {
    }

    public static Set<DeviceCapability> detect(@Nullable Collection<String> apiCapabilities, @Nullable JsonObject cfg,
            @Nullable JsonObject dat, int protocol, boolean hasAutoSchedule) {
        EnumSet<DeviceCapability> caps = EnumSet.noneOf(DeviceCapability.class);

        if (apiCapabilities != null) {
            for (String cap : apiCapabilities) {
                switch (cap) {
                    case "lock" -> caps.add(DeviceCapability.LOCK);
                    case "rain_delay" -> caps.add(DeviceCapability.RAIN_DELAY);
                    case "rain_delay_start" -> caps.add(DeviceCapability.RAIN_SENSOR);
                    case "multi_zone" -> {
                        if (protocol == 0) {
                            caps.add(DeviceCapability.MULTI_ZONE);
                        }
                    }
                    case "scheduler_two_slots" -> caps.add(DeviceCapability.TWO_SLOT_SCHEDULE);
                    case "one_time_scheduler" -> {
                        caps.add(DeviceCapability.ONE_TIME_SCHEDULE);
                        caps.add(DeviceCapability.EDGE_CUT);
                    }
                    case "border_cut" -> {
                        caps.add(DeviceCapability.EDGE_CUT);
                        caps.add(DeviceCapability.ONE_TIME_SCHEDULE);
                    }
                    default -> {
                        // Other REST capability strings are ignored
                    }
                }
            }
        }

        if (hasAutoSchedule) {
            caps.add(DeviceCapability.AUTO_SCHEDULE);
        }

        if (cfg != null) {
            if (cfg.has("rd")) {
                caps.add(DeviceCapability.RAIN_DELAY);
            }
            if (cfg.has("tq")) {
                caps.add(DeviceCapability.TORQUE);
            }
            if (protocol == 0 && cfg.has("mz")) {
                caps.add(DeviceCapability.MULTI_ZONE);
            }
            JsonObject sc = getObjectOrNull(cfg, "sc");
            if (sc != null) {
                if (sc.has("ots") || sc.has("once")) {
                    caps.add(DeviceCapability.ONE_TIME_SCHEDULE);
                    caps.add(DeviceCapability.EDGE_CUT);
                }
                if (sc.has("distm") || sc.has("m") || sc.has("enabled")) {
                    caps.add(DeviceCapability.PARTY_MODE);
                }
                if (sc.has("dd") || sc.has("slots")) {
                    caps.add(DeviceCapability.TWO_SLOT_SCHEDULE);
                }
            }
            detectModules(getObjectOrNull(cfg, "modules"), caps);
        }

        if (dat != null) {
            if (dat.has("lk")) {
                caps.add(DeviceCapability.LOCK);
            }
            if (dat.has("rain")) {
                caps.add(DeviceCapability.RAIN_SENSOR);
            }
            JsonObject datSc = getObjectOrNull(dat, "sc");
            if (datSc != null && (datSc.has("ots") || datSc.has("once"))) {
                caps.add(DeviceCapability.ONE_TIME_SCHEDULE);
                caps.add(DeviceCapability.EDGE_CUT);
            }
            JsonObject datModules = getObjectOrNull(dat, "modules");
            detectModules(datModules, caps);
            if (datModules != null && hasObject(datModules, "4G")) {
                JsonObject fourG = getObject(datModules, "4G");
                if (hasObject(fourG, "gps") && getObject(fourG, "gps").has("coo")) {
                    caps.add(DeviceCapability.GPS);
                }
            }
            if (hasObject(dat, "rtk") && getObject(dat, "rtk").has("pos")) {
                caps.add(DeviceCapability.GPS);
            }
        }

        if (protocol != 0 && caps.contains(DeviceCapability.ONE_TIME_SCHEDULE)) {
            caps.add(DeviceCapability.BORDER_CUT_SETTINGS);
        }

        return caps;
    }

    private static void detectModules(@Nullable JsonObject modules, EnumSet<DeviceCapability> caps) {
        if (modules == null) {
            return;
        }
        if (modules.has("DF")) {
            caps.add(DeviceCapability.OFF_LIMITS);
        }
        if (modules.has("EA")) {
            caps.add(DeviceCapability.CUTTING_HEIGHT);
        }
        if (modules.has("US")) {
            caps.add(DeviceCapability.ACS);
        }
        if (modules.has("PL")) {
            caps.add(DeviceCapability.POSITION_LIGHT);
        }
    }

    private static boolean hasObject(JsonObject obj, String key) {
        JsonElement el = obj.get(key);
        return el != null && el.isJsonObject();
    }

    private static JsonObject getObject(JsonObject obj, String key) {
        return obj.getAsJsonObject(key);
    }

    private static @Nullable JsonObject getObjectOrNull(JsonObject obj, String key) {
        JsonElement el = obj.get(key);
        return el != null && el.isJsonObject() ? el.getAsJsonObject() : null;
    }
}

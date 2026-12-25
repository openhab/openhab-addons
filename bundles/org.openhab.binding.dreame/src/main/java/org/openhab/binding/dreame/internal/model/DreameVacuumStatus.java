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
package org.openhab.binding.dreame.internal.model;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.library.unit.SIUnits;
import org.openhab.core.library.unit.Units;
import org.openhab.core.types.State;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * Maps common Dreame vacuum properties independently of mower status codes.
 *
 * @author Ronny Grun - Initial contribution
 */
@NonNullByDefault
public final class DreameVacuumStatus {
    public static final Set<String> CHANNELS = Set.of("battery-level", "state", "operating-status", "charging-status",
            "error-code", "cleaning-time", "cleaned-area", "suction-level", "water-volume", "task-status",
            "cleaning-mode", "base-status", "drying-time", "clean-genius", "cleaning-route", "main-brush-left",
            "main-brush-time-left", "side-brush-left", "side-brush-time-left", "filter-left", "filter-time-left",
            "sensor-dirty-left", "sensor-dirty-time-left", "mop-pad-left", "mop-pad-time-left", "detergent-left",
            "detergent-time-left", "total-cleaning-time", "cleaning-count", "total-cleaned-area", "relocation-status",
            "low-water-warning", "task-type", "drainage-status", "cleaning-progress", "drying-progress",
            "tank-filter-left", "tank-filter-time-left", "silver-ion-left", "silver-ion-time-left", "squeegee-left",
            "squeegee-time-left", "dirty-water-channel-left", "dirty-water-channel-time-left",
            "onboard-dirty-water-tank-left", "onboard-dirty-water-tank-time-left", "clean-water-tank-status",
            "dirty-water-tank-status", "dust-bag-status", "detergent-status", "station-drainage-status",
            "hot-water-status", "dust-bag-drying-status", "roller-cover-status", "washboard-cleaning-status",
            "deodorizer-left", "deodorizer-time-left", "wheel-dirty-left", "wheel-dirty-time-left", "water-tank-status",
            "scale-inhibitor-left", "scale-inhibitor-time-left", "fluffing-roller-left", "fluffing-roller-time-left",
            "roller-mop-filter-left", "roller-mop-filter-time-left", "water-outlet-filter-left",
            "water-outlet-filter-time-left", "washboard-cleaning-left", "washboard-cleaning-time-left",
            "filter-cleaning-left", "filter-cleaning-time-left");

    private DreameVacuumStatus() {
    }

    public static Map<String, State> channelUpdates(Map<String, Integer> properties) {
        return channelUpdates(properties, true, true);
    }

    public static Map<String, State> channelUpdates(Map<String, Integer> properties, boolean newStateSchema) {
        return channelUpdates(properties, newStateSchema, true);
    }

    public static Map<String, State> channelUpdates(Map<String, Integer> properties, boolean newStateSchema,
            boolean reversedCleaningMode) {
        Map<String, State> updates = new LinkedHashMap<>();
        properties.forEach((address, value) -> {
            switch (address) {
                case "3/1" -> updates.put("battery-level", new DecimalType(value));
                case "2/2" -> updates.put("error-code", new DecimalType(value));
                case "4/2" -> updates.put("cleaning-time", new QuantityType<>(value, Units.MINUTE));
                case "4/3" -> updates.put("cleaned-area", new QuantityType<>(value, SIUnits.SQUARE_METRE));
                case "4/4" -> updates.put("suction-level", named(value, "QUIET", "STANDARD", "STRONG", "TURBO"));
                case "4/5" -> updates.put("water-volume", switch (value) {
                    case 1 -> new StringType("LOW");
                    case 2 -> new StringType("MEDIUM");
                    case 3 -> new StringType("HIGH");
                    default -> unknown(value);
                });
                case "4/7" -> updates.put("task-status", switch (value) {
                    case 0 -> new StringType("COMPLETED");
                    case 1 -> new StringType("AUTO_CLEANING");
                    case 2 -> new StringType("ZONE_CLEANING");
                    case 3 -> new StringType("ROOM_CLEANING");
                    case 4 -> new StringType("SPOT_CLEANING");
                    case 5 -> new StringType("FAST_MAPPING");
                    case 6 -> new StringType("AUTO_CLEANING_PAUSED");
                    case 7 -> new StringType("ZONE_CLEANING_PAUSED");
                    case 8 -> new StringType("ROOM_CLEANING_PAUSED");
                    case 9 -> new StringType("SPOT_CLEANING_PAUSED");
                    case 10 -> new StringType("MAP_CLEANING_PAUSED");
                    case 11 -> new StringType("DOCKING_PAUSED");
                    case 12 -> new StringType("MOPPING_PAUSED");
                    case 13 -> new StringType("ROOM_MOPPING_PAUSED");
                    case 14 -> new StringType("ZONE_MOPPING_PAUSED");
                    case 15 -> new StringType("AUTO_MOPPING_PAUSED");
                    case 16 -> new StringType("AUTO_DOCKING_PAUSED");
                    case 17 -> new StringType("ROOM_DOCKING_PAUSED");
                    case 18 -> new StringType("ZONE_DOCKING_PAUSED");
                    case 20 -> new StringType("CRUISING_PATH");
                    case 21 -> new StringType("CRUISING_PATH_PAUSED");
                    case 22 -> new StringType("CRUISING_POINT");
                    case 23 -> new StringType("CRUISING_POINT_PAUSED");
                    case 24 -> new StringType("SUMMON_CLEAN_PAUSED");
                    case 25 -> new StringType("RETURNING_INSTALL_MOP");
                    case 26 -> new StringType("RETURNING_REMOVE_MOP");
                    case 27 -> new StringType("STATION_CLEANING");
                    case 30 -> new StringType("PET_FINDING");
                    case 31 -> new StringType("AUTO_CLEANING_WASHING_PAUSED");
                    case 32 -> new StringType("AREA_CLEANING_WASHING_PAUSED");
                    case 33 -> new StringType("CUSTOM_CLEANING_WASHING_PAUSED");
                    case 34 -> new StringType("PICKING_UP_ITEM");
                    case 35 -> new StringType("PICKING_UP_ITEM_PAUSED");
                    case 36 -> new StringType("PICKING_UP_ITEM_SUCCESS");
                    case 37 -> new StringType("REMOTE_PICKUP_INITIALIZING");
                    case 38 -> new StringType("REMOTE_PICKUP_IDENTIFYING");
                    case 39 -> new StringType("MANUAL_REMOTE_PICKUP");
                    case 40 -> new StringType("AUTOMATIC_REMOTE_PICKUP");
                    case 41 -> new StringType("REMOTE_PICKUP_IN_PROGRESS");
                    case 42 -> new StringType("REMOTE_PICKUP_PAUSED");
                    case 43 -> new StringType("PLACING_ITEM");
                    case 44 -> new StringType("PLACING_ITEM_PAUSED");
                    default -> unknown(value);
                });
                case "4/23" -> updates.put("cleaning-mode", switch (value & 0x03) {
                    case 0 -> new StringType(reversedCleaningMode ? "SWEEPING_AND_MOPPING" : "SWEEPING");
                    case 1 -> new StringType("MOPPING");
                    case 2 -> new StringType(reversedCleaningMode ? "SWEEPING" : "SWEEPING_AND_MOPPING");
                    case 3 -> new StringType("MOPPING_AFTER_SWEEPING");
                    default -> unknown(value);
                });
                case "4/25" -> updates.put("base-status", switch (value) {
                    case 0 -> new StringType("IDLE");
                    case 1 -> new StringType("WASHING");
                    case 2 -> new StringType("DRYING");
                    case 3 -> new StringType("RETURNING");
                    case 4 -> new StringType("PAUSED");
                    case 5 -> new StringType("CLEAN_ADD_WATER");
                    case 6 -> new StringType("ADDING_WATER");
                    case 7 -> new StringType("RETURNING_FOR_DRY_MOP");
                    default -> unknown(value);
                });
                case "4/40" -> updates.put("drying-time", switch (value) {
                    case 2 -> new StringType("2H");
                    case 3 -> new StringType("3H");
                    case 4 -> new StringType("4H");
                    default -> unknown(value);
                });
                case "9/1" -> updates.put("main-brush-time-left", new QuantityType<>(value, Units.HOUR));
                case "9/2" -> updates.put("main-brush-left", new QuantityType<>(value, Units.PERCENT));
                case "10/1" -> updates.put("side-brush-time-left", new QuantityType<>(value, Units.HOUR));
                case "10/2" -> updates.put("side-brush-left", new QuantityType<>(value, Units.PERCENT));
                case "11/1" -> updates.put("filter-left", new QuantityType<>(value, Units.PERCENT));
                case "11/2" -> updates.put("filter-time-left", new QuantityType<>(value, Units.HOUR));
                case "12/2" -> updates.put("total-cleaning-time", new QuantityType<>(value, Units.MINUTE));
                case "12/3" -> updates.put("cleaning-count", new DecimalType(value));
                case "12/4" -> updates.put("total-cleaned-area", new QuantityType<>(value, SIUnits.SQUARE_METRE));
                case "16/1" -> updates.put("sensor-dirty-left", new QuantityType<>(value, Units.PERCENT));
                case "16/2" -> updates.put("sensor-dirty-time-left", new QuantityType<>(value, Units.HOUR));
                case "18/1" -> updates.put("mop-pad-left", new QuantityType<>(value, Units.PERCENT));
                case "18/2" -> updates.put("mop-pad-time-left", new QuantityType<>(value, Units.HOUR));
                case "20/1" -> updates.put("detergent-left", new QuantityType<>(value, Units.PERCENT));
                case "20/2" -> updates.put("detergent-time-left", new QuantityType<>(value, Units.DAY));
                case "4/20" -> updates.put("relocation-status", new StringType(switch (value) {
                    case 0 -> "LOCATED";
                    case 1 -> "LOCATING";
                    case 10 -> "FAILED";
                    case 11 -> "SUCCESS";
                    default -> "UNKNOWN_" + value;
                }));
                case "4/41" -> updates.put("low-water-warning", new StringType(switch (value) {
                    case 0 -> "NO_WARNING";
                    case 1 -> "NO_WATER_LEFT_DISMISS";
                    case 2 -> "NO_WATER_LEFT";
                    case 3 -> "NO_WATER_LEFT_AFTER_CLEAN";
                    case 4 -> "NO_WATER_FOR_CLEAN";
                    case 5 -> "LOW_WATER";
                    case 6 -> "TANK_NOT_INSTALLED";
                    default -> "UNKNOWN_" + value;
                }));
                case "4/58" -> updates.put("task-type", new StringType(taskType(value)));
                case "4/60" -> updates.put("drainage-status", new StringType(switch (value) {
                    case 0 -> "IDLE";
                    case 1 -> "DRAINING";
                    case 2 -> "DRAINING_SUCCESS";
                    case 3 -> "DRAINING_FAILED";
                    default -> "UNKNOWN_" + value;
                }));
                case "4/63" -> updates.put("cleaning-progress", new QuantityType<>(value, Units.PERCENT));
                case "4/64" -> updates.put("drying-progress", new QuantityType<>(value, Units.PERCENT));
                case "17/1" -> updates.put("tank-filter-left", new QuantityType<>(value, Units.PERCENT));
                case "17/2" -> updates.put("tank-filter-time-left", new QuantityType<>(value, Units.HOUR));
                case "19/1" -> updates.put("silver-ion-time-left", new QuantityType<>(value, Units.DAY));
                case "19/2" -> updates.put("silver-ion-left", new QuantityType<>(value, Units.PERCENT));
                case "24/1" -> updates.put("squeegee-time-left", new QuantityType<>(value, Units.HOUR));
                case "24/2" -> updates.put("squeegee-left", new QuantityType<>(value, Units.PERCENT));
                case "25/1" -> updates.put("dirty-water-channel-time-left", new QuantityType<>(value, Units.HOUR));
                case "25/2" -> updates.put("dirty-water-channel-left", new QuantityType<>(value, Units.PERCENT));
                case "26/1" -> updates.put("onboard-dirty-water-tank-time-left", new QuantityType<>(value, Units.HOUR));
                case "26/2" -> updates.put("onboard-dirty-water-tank-left", new QuantityType<>(value, Units.PERCENT));
                case "27/1" -> updates.put("clean-water-tank-status", new StringType(switch (value) {
                    case 0 -> "INSTALLED";
                    case 1 -> "NOT_INSTALLED";
                    case 2 -> "LOW_WATER";
                    case 3 -> "CHECKING";
                    default -> "UNKNOWN_" + value;
                }));
                case "27/2" -> updates.put("dirty-water-tank-status", new StringType(switch (value) {
                    case 0 -> "INSTALLED";
                    case 1 -> "NOT_INSTALLED_OR_FULL";
                    default -> "UNKNOWN_" + value;
                }));
                case "27/3" -> updates.put("dust-bag-status", new StringType(switch (value) {
                    case 0 -> "INSTALLED";
                    case 1 -> "NOT_INSTALLED";
                    case 2 -> "CHECK";
                    default -> "UNKNOWN_" + value;
                }));
                case "27/4" -> updates.put("detergent-status", new StringType(switch (value) {
                    case 0 -> "INSTALLED";
                    case 1 -> "DISABLED";
                    case 2 -> "LOW_DETERGENT";
                    default -> "UNKNOWN_" + value;
                }));
                case "27/5" -> updates.put("station-drainage-status", new StringType(switch (value) {
                    case 0 -> "IDLE";
                    case 1 -> "DRAINING";
                    default -> "UNKNOWN_" + value;
                }));
                case "27/9" -> updates.put("water-tank-status", new DecimalType(value));
                case "27/15" -> updates.put("hot-water-status", new StringType(switch (value) {
                    case 0 -> "DISABLED";
                    case 1 -> "ENABLED";
                    default -> "UNKNOWN_" + value;
                }));
                case "27/18" -> updates.put("dust-bag-drying-status", new StringType(switch (value) {
                    case 0 -> "IDLE";
                    case 1 -> "DRYING";
                    case 2 -> "PAUSED";
                    default -> "UNKNOWN_" + value;
                }));
                case "27/26" -> updates.put("roller-cover-status", new DecimalType(value));
                case "27/27" -> updates.put("washboard-cleaning-status", new DecimalType(value));
                case "29/1" -> updates.put("deodorizer-time-left", new QuantityType<>(value, Units.DAY));
                case "29/2" -> updates.put("deodorizer-left", new QuantityType<>(value, Units.PERCENT));
                case "30/1" -> updates.put("wheel-dirty-time-left", new QuantityType<>(value, Units.HOUR));
                case "30/2" -> updates.put("wheel-dirty-left", new QuantityType<>(value, Units.PERCENT));
                case "31/1" -> updates.put("scale-inhibitor-time-left", new QuantityType<>(value, Units.DAY));
                case "31/2" -> updates.put("scale-inhibitor-left", new QuantityType<>(value, Units.PERCENT));
                case "32/1" -> updates.put("fluffing-roller-time-left", new QuantityType<>(value, Units.HOUR));
                case "32/2" -> updates.put("fluffing-roller-left", new QuantityType<>(value, Units.PERCENT));
                case "33/1" -> updates.put("roller-mop-filter-time-left", new QuantityType<>(value, Units.HOUR));
                case "33/2" -> updates.put("roller-mop-filter-left", new QuantityType<>(value, Units.PERCENT));
                case "35/1" -> updates.put("water-outlet-filter-time-left", new QuantityType<>(value, Units.HOUR));
                case "35/2" -> updates.put("water-outlet-filter-left", new QuantityType<>(value, Units.PERCENT));
                case "37/1" -> updates.put("washboard-cleaning-time-left", new QuantityType<>(value, Units.DAY));
                case "37/2" -> updates.put("washboard-cleaning-left", new QuantityType<>(value, Units.PERCENT));
                case "38/1" -> updates.put("filter-cleaning-time-left", new QuantityType<>(value, Units.HOUR));
                case "38/2" -> updates.put("filter-cleaning-left", new QuantityType<>(value, Units.PERCENT));
                case "2/1" -> updates.put("state", new StringType(state(value, newStateSchema)));
                case "4/1" -> updates.put("operating-status", new StringType(switch (value) {
                    case 0 -> "IDLE";
                    case 1 -> "PAUSED";
                    case 2 -> "CLEANING";
                    case 3 -> "RETURNING";
                    case 4 -> "PARTIAL_CLEANING";
                    case 5 -> "FOLLOW_WALL";
                    case 6 -> "CHARGING";
                    case 7 -> "OTA";
                    case 8 -> "FCT";
                    case 9 -> "WIFI_SETUP";
                    case 10 -> "POWER_OFF";
                    case 11 -> "FACTORY";
                    case 12 -> "ERROR";
                    case 13 -> "REMOTE_CONTROL";
                    case 14 -> "SLEEPING";
                    case 15 -> "SELF_REPAIR";
                    case 16 -> "FACTORY_FUNCTION_TEST";
                    case 17 -> "STANDBY";
                    case 18 -> "ROOM_CLEANING";
                    case 19 -> "ZONE_CLEANING";
                    case 20 -> "SPOT_CLEANING";
                    case 21 -> "FAST_MAPPING";
                    case 22 -> "CRUISING_PATH";
                    case 23 -> "CRUISING_POINT";
                    case 24 -> "SUMMON_CLEAN";
                    case 25 -> "SHORTCUT";
                    case 26 -> "PERSON_FOLLOW";
                    case 27 -> "PET_GUARDING";
                    case 28 -> "AUTO_ARRANGEMENT";
                    case 29 -> "SMART_ARRANGEMENT";
                    case 30 -> "ZONED_ARRANGEMENT";
                    case 1501 -> "WATER_CHECK";
                    default -> "UNKNOWN_" + value;
                }));
                case "3/2" -> updates.put("charging-status", new StringType(switch (value) {
                    case 1 -> "CHARGING";
                    case 2 -> "NOT_CHARGING";
                    case 3 -> "CHARGING_COMPLETED";
                    case 5 -> "RETURNING";
                    default -> "UNKNOWN_" + value;
                }));
                default -> {
                    // Unconfirmed properties, including task status, remain diagnostic only.
                }
            }
        });
        return updates;
    }

    private static String state(int value, boolean newStateSchema) {
        return switch (value) {
            case 1 -> "CLEANING";
            case 2 -> "IDLE";
            case 3 -> "PAUSED";
            case 4 -> "ERROR";
            case 5 -> "RETURNING";
            case 6 -> "CHARGING";
            case 7 -> "MOPPING";
            case 8 -> "DRYING";
            case 9 -> "WASHING";
            case 10 -> "RETURNING_TO_WASHING";
            case 11 -> "BUILDING";
            case 12 -> "SWEEPING_AND_MOPPING";
            case 13 -> "CHARGING_COMPLETED";
            case 14 -> "UPGRADING";
            case 15 -> "CLEAN_SUMMON";
            case 16 -> "STATION_RESET";
            case 17 -> "RETURNING_INSTALL_MOP";
            case 18 -> "RETURNING_REMOVE_MOP";
            default -> newStateSchema ? newState(value) : oldState(value);
        };
    }

    private static String taskType(int value) {
        return switch (value) {
            case 0 -> "IDLE";
            case 1 -> "STANDARD";
            case 2 -> "STANDARD_PAUSED";
            case 3 -> "CUSTOM";
            case 4 -> "CUSTOM_PAUSED";
            case 5 -> "SHORTCUT";
            case 6 -> "SHORTCUT_PAUSED";
            case 7 -> "SCHEDULED";
            case 8 -> "SCHEDULED_PAUSED";
            case 9 -> "SMART";
            case 10 -> "SMART_PAUSED";
            case 11 -> "PARTIAL";
            case 12 -> "PARTIAL_PAUSED";
            case 13 -> "SUMMON";
            case 14 -> "SUMMON_PAUSED";
            case 15 -> "WATER_STAIN";
            case 16 -> "WATER_STAIN_PAUSED";
            case 17 -> "BOOSTED_EDGE_CLEANING";
            case 18 -> "HAIR_COMPRESSING";
            case 19 -> "LARGE_PARTICLE_CLEANING";
            case 20 -> "INTENSIVE_STAIN_CLEANING";
            case 21 -> "STAIN_CLEANING";
            case 22 -> "INITIAL_DEEP_CLEANING";
            case 23 -> "INITIAL_DEEP_CLEANING_PAUSED";
            case 24 -> "MOP_PAD_HEATING";
            case 25 -> "CLEANING_AFTER_MAPPING";
            case 26 -> "SMALL_PARTICLE_CLEANING";
            case 30 -> "CHANGING_MOP";
            case 31 -> "CHANGING_MOP_PAUSED";
            case 32 -> "FLOOR_MAINTAINING";
            case 33 -> "FLOOR_MAINTAINING_PAUSED";
            case 34 -> "ARRANGING_ITEMS";
            case 35 -> "ARRANGING_ITEMS_PAUSED";
            case 36 -> "INTENSIVE_HAIR_CLEANING";
            case 37 -> "ACCESSORY_HANDLING";
            case 38 -> "INCREASED_DRUM_SPEED_CLEANING";
            case 39 -> "PRESSURIZED_CLEANING";
            case 40 -> "STEAM_CLEANING";
            case 41 -> "STEAM_CLEANING_PAUSED";
            default -> "UNKNOWN_" + value;
        };
    }

    private static String newState(int value) {
        return switch (value) {
            case 19 -> "WATER_CHECK";
            case 20 -> "CLEAN_ADD_WATER";
            case 21 -> "WASHING_PAUSED";
            case 22 -> "AUTO_EMPTYING";
            case 23 -> "REMOTE_CONTROL";
            case 24 -> "SMART_CHARGING";
            case 25 -> "SECOND_CLEANING";
            case 26 -> "HUMAN_FOLLOWING";
            case 27 -> "SPOT_CLEANING";
            case 28 -> "RETURNING_AUTO_EMPTY";
            case 29 -> "WAITING_FOR_TASK";
            case 30 -> "STATION_CLEANING";
            case 31 -> "RETURNING_TO_DRAIN";
            case 32 -> "DRAINING";
            case 33 -> "AUTO_WATER_DRAINING";
            case 34 -> "EMPTYING";
            case 35 -> "DUST_BAG_DRYING";
            case 36 -> "DUST_BAG_DRYING_PAUSED";
            case 37 -> "HEADING_TO_EXTRA_CLEANING";
            case 38 -> "EXTRA_CLEANING";
            case 95 -> "FINDING_PET_PAUSED";
            case 96 -> "FINDING_PET";
            case 97 -> "SHORTCUT";
            case 98 -> "MONITORING";
            case 99 -> "MONITORING_PAUSED";
            case 101 -> "INITIAL_DEEP_CLEANING";
            case 102 -> "INITIAL_DEEP_CLEANING_PAUSED";
            case 103 -> "SANITIZING";
            case 104 -> "SANITIZING_WITH_DRY";
            case 105 -> "CHANGING_MOP";
            case 106 -> "CHANGING_MOP_PAUSED";
            case 107 -> "FLOOR_MAINTAINING";
            case 108 -> "FLOOR_MAINTAINING_PAUSED";
            case 109 -> "REMOTE_PICKUP";
            case 113 -> "ARRANGING_ITEMS";
            case 114 -> "PET_GUARDING";
            case 115 -> "PET_GUARDING_PAUSED";
            case 116 -> "INSTALLING_MOP";
            case 117 -> "UNINSTALLING_MOP";
            case 118 -> "INTELLIGENT_RECHARGING";
            case 120 -> "ASSISTED_CLEANING";
            case 121 -> "ENTERING_DOCK";
            case 122 -> "LEAVING_DOCK";
            case 140 -> "NAVIGATING_TO_CLIMBER";
            case 141 -> "DOCKING_TO_CLIMBER";
            case 142 -> "CLIMBER_DOCKED";
            case 143 -> "CLIMBER_NAVIGATING";
            case 144 -> "CLIMBING_STAIRS";
            case 145 -> "CLIMBING_STAIRS_COMPLETED";
            case 146 -> "CLIMBER_AT_DOCK";
            case 147 -> "CLIMBER_LEAVING_DOCK";
            default -> "UNKNOWN_" + value;
        };
    }

    private static String oldState(int value) {
        return switch (value) {
            case 19 -> "REMOTE_CONTROL";
            case 20 -> "CLEAN_ADD_WATER";
            case 21 -> "MONITORING";
            case 23 -> "WASHING_PAUSED";
            case 24 -> "AUTO_EMPTYING";
            case 25 -> "WATER_CHECK";
            case 26 -> "SMART_CHARGING";
            default -> "UNKNOWN_" + value;
        };
    }

    public static Map<String, State> channelUpdates(DreameVacuumProperties properties) {
        return channelUpdates(properties, true);
    }

    public static Map<String, State> channelUpdates(DreameVacuumProperties properties, boolean newStateSchema) {
        return channelUpdates(properties, newStateSchema, true);
    }

    public static Map<String, State> channelUpdates(DreameVacuumProperties properties, boolean newStateSchema,
            boolean reversedCleaningMode) {
        Map<String, State> updates = new LinkedHashMap<>(
                channelUpdates(properties.numeric(), newStateSchema, reversedCleaningMode));
        String autoSwitch = properties.text().get("4/50");
        if (autoSwitch == null) {
            return updates;
        }
        try {
            JsonElement root = JsonParser.parseString(autoSwitch);
            JsonArray entries = root.isJsonArray() ? root.getAsJsonArray() : singleEntry(root);
            for (JsonElement entry : entries) {
                if (!entry.isJsonObject()) {
                    continue;
                }
                JsonObject object = entry.getAsJsonObject();
                JsonElement key = object.get("k");
                JsonElement value = object.get("v");
                if (key == null || value == null || !key.isJsonPrimitive() || !value.isJsonPrimitive()) {
                    continue;
                }
                switch (key.getAsString()) {
                    case "SmartHost" -> updates.put("clean-genius", switch (value.getAsInt()) {
                        case 0 -> new StringType("OFF");
                        case 1 -> new StringType("ROUTINE");
                        case 2 -> new StringType("DEEP");
                        default -> unknown(value.getAsInt());
                    });
                    case "CleanRoute" -> updates.put("cleaning-route", switch (value.getAsInt()) {
                        case 1 -> new StringType("STANDARD");
                        case 2 -> new StringType("INTENSIVE");
                        case 3 -> new StringType("DEEP");
                        case 4 -> new StringType("QUICK");
                        default -> unknown(value.getAsInt());
                    });
                    default -> {
                    }
                }
            }
        } catch (RuntimeException e) {
            // Optional firmware-specific settings must not discard the remaining status update.
        }
        return updates;
    }

    private static JsonArray singleEntry(JsonElement element) {
        JsonArray result = new JsonArray();
        result.add(element);
        return result;
    }

    private static StringType named(int value, String... names) {
        return value >= 0 && value < names.length ? new StringType(names[value]) : unknown(value);
    }

    private static StringType unknown(int value) {
        return new StringType("UNKNOWN_" + value);
    }
}

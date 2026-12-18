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
package org.openhab.binding.fineoffsetweatherstation.internal.service;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.fineoffsetweatherstation.internal.domain.HttpBinding;
import org.openhab.binding.fineoffsetweatherstation.internal.domain.HttpGroup;
import org.openhab.binding.fineoffsetweatherstation.internal.domain.MeasurandRegistry;
import org.openhab.binding.fineoffsetweatherstation.internal.domain.Sensor;
import org.openhab.binding.fineoffsetweatherstation.internal.domain.SensorGatewayBinding;
import org.openhab.binding.fineoffsetweatherstation.internal.domain.response.BatteryStatus;
import org.openhab.binding.fineoffsetweatherstation.internal.domain.response.MeasuredValue;
import org.openhab.binding.fineoffsetweatherstation.internal.domain.response.SensorDevice;
import org.openhab.binding.fineoffsetweatherstation.internal.domain.response.SystemInfo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonSyntaxException;

/**
 * Parses the JSON responses of the Ecowitt HTTP API into the same domain objects the TCP parser produces.
 * <p>
 * The measurand/unit knowledge lives in
 * {@link org.openhab.binding.fineoffsetweatherstation.internal.domain.Measurand} and
 * {@link org.openhab.binding.fineoffsetweatherstation.internal.domain.MeasureType}; this class only walks the JSON
 * structure and dispatches each value to the matching measurand.
 *
 * @author Andreas Berger - Initial contribution
 * @author Christopher Smith - Robust parsing of malformed and incomplete responses
 */
@NonNullByDefault
public class EcowittDataParser {

    private static final String DISABLED_SENSOR = "FFFFFFFE";
    private static final String REGISTERING_SENSOR = "FFFFFFFF";
    private static final int DEFAULT_SENSOR_PAGES = 2;
    private static final int NO_BATTERY_DATA = 9;
    private static final List<String> WH46_ONLY_FIELDS = List.of("PM1", "PM1_24H", "PM4", "PM4_24H");
    private static final Pattern MAC_PATTERN = Pattern.compile("([0-9A-F]{2}:){5}[0-9A-F]{2}");

    private final Logger logger = LoggerFactory.getLogger(EcowittDataParser.class);
    private final MeasurandRegistry registry = MeasurandRegistry.standard();

    /**
     * Parses a {@code get_livedata_info} response into the measured values.
     *
     * @return the measured values, or {@code null} if the response is not a JSON object
     */
    public @Nullable List<MeasuredValue> parseLiveData(String json) {
        JsonObject root = parseObject(json);
        if (root == null) {
            return null;
        }
        List<MeasuredValue> result = new ArrayList<>();
        for (HttpGroup group : HttpGroup.values()) {
            JsonElement element = root.get(group.getJsonKey());
            if (element == null) {
                continue;
            }
            switch (group.getKeying()) {
                case CODE:
                    if (element.isJsonArray()) {
                        forEachObject(element, entry -> parseCodeEntry(group, entry, result));
                    }
                    break;
                case FIELD:
                    forEachObject(element, obj -> parseFields(group, obj, null, result));
                    break;
                case CHANNEL:
                    forEachObject(element, obj -> {
                        Integer channel = obj.has("channel") ? parseIntOrNull(asString(obj, "channel")) : null;
                        parseFields(group, obj, channel, result);
                    });
                    break;
            }
        }
        return result;
    }

    private void parseCodeEntry(HttpGroup group, JsonObject entry, List<MeasuredValue> result) {
        String id = asString(entry, "id");
        String val = asString(entry, "val");
        if (id.isEmpty() || val.isEmpty()) {
            return;
        }
        @Nullable
        String unit = asStringOrNull(entry, "unit");
        @Nullable
        HttpBinding binding = registry.http(group, id);
        if (binding == null) {
            logger.debug("no measurand for id '{}' in group '{}'", id, group.getJsonKey());
            return;
        }
        addMeasuredValue(binding, val, unit, null, result, group, id);
    }

    private void parseFields(HttpGroup group, JsonObject obj, @Nullable Integer channel, List<MeasuredValue> result) {
        if (group == HttpGroup.CO2 && WH46_ONLY_FIELDS.stream().noneMatch(obj::has)) {
            // Both CO2 sensors are reported in this group; only the WH46 measures PM1 (and PM4). A WH45's values
            // belong to its sensor Thing, and its battery is reported with the paired sensors, not as the WH46's.
            List<MeasuredValue> values = new ArrayList<>();
            JsonObject withoutBattery = obj.deepCopy();
            withoutBattery.remove("battery");
            parseGroupFields(group, withoutBattery, channel, values);
            values.forEach(value -> result.add(value.withSensor(Sensor.WH45)));
            return;
        }
        parseGroupFields(group, obj, channel, result);
    }

    private void parseGroupFields(HttpGroup group, JsonObject obj, @Nullable Integer channel,
            List<MeasuredValue> result) {
        @Nullable
        String unit = asStringOrNull(obj, "unit");
        for (Map.Entry<String, JsonElement> field : obj.entrySet()) {
            @Nullable
            HttpBinding binding = registry.http(group, field.getKey());
            if (binding == null) {
                // structural fields like "channel", "name", "unit", "battery" simply have no measurand
                continue;
            }
            JsonElement value = field.getValue();
            if (!value.isJsonPrimitive()) {
                continue;
            }
            addMeasuredValue(binding, value.getAsString(), unit, channel, result, group, field.getKey());
        }
    }

    private void addMeasuredValue(HttpBinding binding, String val, @Nullable String unit, @Nullable Integer channel,
            List<MeasuredValue> result, HttpGroup group, String key) {
        @Nullable
        MeasuredValue measuredValue = binding.parse(val, unit, channel, null);
        if (measuredValue == null) {
            logger.debug("could not parse value '{}' (unit '{}') for '{}' in group '{}'", val, unit, key,
                    group.getJsonKey());
            return;
        }
        result.add(measuredValue);
    }

    /**
     * Parses the {@code get_sensors_info} pages into the registered sensors.
     *
     * @param pages the JSON of each requested page
     * @param useWh24 whether the gateway uses a WH24 (vs. WH65) for the sensor sharing index 0
     * @return the paired sensors, or {@code null} if a page is not a JSON array or holds an entry that cannot be read,
     *         as its sensors would otherwise look unpaired
     */
    public @Nullable Map<SensorGatewayBinding, SensorDevice> parseSensors(List<String> pages,
            @Nullable Boolean useWh24) {
        Map<SensorGatewayBinding, SensorDevice> result = new LinkedHashMap<>();
        for (String page : pages) {
            JsonArray array;
            try {
                array = JsonParser.parseString(page).getAsJsonArray();
            } catch (RuntimeException e) {
                logger.debug("failed to parse get_sensors_info page", e);
                return null;
            }
            for (JsonElement element : array) {
                if (!element.isJsonObject() || !parseSensor(element.getAsJsonObject(), useWh24, result)) {
                    logger.debug("incomplete get_sensors_info page, keeping the last known sensors: {}", element);
                    return null;
                }
            }
        }
        return result;
    }

    /**
     * @return {@code false} if the entry cannot be read (no numeric type or hex id) or the sensor cannot be identified
     *         because {@code useWh24} is unknown; an entry of an unknown sensor type is skipped
     */
    private boolean parseSensor(JsonObject obj, @Nullable Boolean useWh24,
            Map<SensorGatewayBinding, SensorDevice> result) {
        String idString = asString(obj, "id");
        // the API lists unpaired slots with the id "0"
        if ("0".equals(idString) || DISABLED_SENSOR.equalsIgnoreCase(idString)
                || REGISTERING_SENSOR.equalsIgnoreCase(idString) || "0".equals(asString(obj, "idst"))) {
            return true;
        }
        Integer type = parseIntOrNull(asString(obj, "type"));
        if (type == null) {
            return false;
        }
        List<SensorGatewayBinding> candidates = SensorGatewayBinding.forIndex((byte) (int) type);
        if (candidates == null || candidates.isEmpty()) {
            logger.debug("unknown sensor type {}", type);
            return true;
        }
        SensorGatewayBinding sensorGatewayBinding;
        if (candidates.size() == 1) {
            sensorGatewayBinding = candidates.getFirst();
        } else if (candidates.size() == 2 && type == 0) {
            if (useWh24 == null) {
                // without knowing whether index 0 is a WH24 or a WH65, the list would misreport that sensor
                return false;
            }
            sensorGatewayBinding = useWh24 ? SensorGatewayBinding.WH24 : SensorGatewayBinding.WH65;
        } else {
            logger.debug("ambiguous sensor type {}: {}", type, candidates);
            return true;
        }
        int id;
        try {
            id = (int) Long.parseLong(idString, 16);
        } catch (NumberFormatException e) {
            return false;
        }
        // "9" (or a missing or non-numeric value) means the gateway has no battery data for the sensor
        Integer batt = parseIntOrNull(asString(obj, "batt"));
        BatteryStatus batteryStatus = batt == null || batt == NO_BATTERY_DATA ? BatteryStatus.unknown()
                : sensorGatewayBinding.getHttpBatteryStatus((byte) (int) batt);
        int signal = parseInt(asString(obj, "signal"));
        result.put(sensorGatewayBinding, new SensorDevice(id, sensorGatewayBinding, batteryStatus, signal));
        return true;
    }

    /**
     * Parses the {@code get_device_info} response into the system information.
     */
    public @Nullable SystemInfo parseSystemInfo(String json) {
        JsonObject root = parseObject(json);
        if (root == null) {
            return null;
        }
        Integer frequency = switch (asString(root, "rf_freq")) {
            case "0" -> 433;
            case "1" -> 868;
            case "2" -> 915;
            case "3" -> 920;
            default -> null;
        };
        boolean useWh24 = "0".equals(asString(root, "sensorType"));
        boolean dst = "1".equals(asString(root, "dst_stat"));
        LocalDateTime dateTime = LocalDateTime.now();
        String date = asString(root, "date");
        if (!date.isEmpty()) {
            try {
                dateTime = LocalDateTime.parse(date, DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm"));
            } catch (RuntimeException e) {
                logger.debug("could not parse device date '{}'", date);
            }
        }
        return new SystemInfo(frequency, dateTime, dst, useWh24);
    }

    /**
     * Extracts the firmware version from a {@code get_version} response, normalized to the same format the TCP
     * protocol reports (e.g. {@code "GW1200A_V1.4.7"}).
     */
    public @Nullable String parseFirmwareVersion(String json) {
        JsonObject root = parseObject(json);
        if (root == null) {
            return null;
        }
        String version = asString(root, "version");
        if (version.isEmpty()) {
            return null;
        }
        // strip a leading "Version: " prefix
        int colon = version.indexOf(':');
        return colon >= 0 ? version.substring(colon + 1).trim() : version.trim();
    }

    /**
     * @return the number of {@code get_sensors_info} pages advertised by a {@code get_version} response, or 2
     */
    public int parseSensorPageCount(String json) {
        // the API specification does not document "sensorid_page"; without it, request the two pages the
        // specification describes
        Integer pages = parseAdvertisedSensorPageCount(json);
        return pages == null ? DEFAULT_SENSOR_PAGES : pages;
    }

    /**
     * @return the number of {@code get_sensors_info} pages a {@code get_version} response advertises, or {@code null}
     *         if it does not
     */
    public @Nullable Integer parseAdvertisedSensorPageCount(String json) {
        JsonObject root = parseObject(json);
        if (root == null) {
            return null;
        }
        Integer pages = parseIntOrNull(asString(root, "sensorid_page"));
        return pages == null || pages < 1 ? null : pages;
    }

    /**
     * @return {@code true} if the response is a {@code get_sensors_info} page, i.e. a JSON array
     */
    public boolean isSensorPage(String json) {
        try {
            return JsonParser.parseString(json).isJsonArray();
        } catch (JsonSyntaxException e) {
            return false;
        }
    }

    /**
     * @return the names the user gave the sensors on the gateway, from a {@code get_livedata_info} response; sensors
     *         without a name are left out
     */
    public Map<SensorGatewayBinding, String> parseSensorNames(String json) {
        Map<SensorGatewayBinding, String> names = new HashMap<>();
        JsonObject root = parseObject(json);
        if (root == null) {
            return names;
        }
        for (HttpGroup group : HttpGroup.values()) {
            Sensor sensor = group.getSensor();
            JsonElement element = root.get(group.getJsonKey());
            if (sensor == null || element == null) {
                continue;
            }
            forEachObject(element, obj -> {
                String name = asString(obj, "name").trim();
                Integer channel = parseIntOrNull(asString(obj, "channel"));
                SensorGatewayBinding binding = SensorGatewayBinding.forSensorAndChannel(sensor, channel);
                if (!name.isEmpty() && binding != null) {
                    names.put(binding, name);
                }
            });
        }
        return names;
    }

    /**
     * @return the MAC address from a {@code get_network_info} response, as {@code AA:BB:CC:DD:EE:FF}, or {@code null}
     */
    public @Nullable String parseMacAddress(String json) {
        JsonObject root = parseObject(json);
        if (root == null) {
            return null;
        }
        String mac = asString(root, "mac").trim().toUpperCase(Locale.ROOT);
        return MAC_PATTERN.matcher(mac).matches() ? mac : null;
    }

    /**
     * @return whether a {@code get_version} response identifies an Ecowitt HTTP API capable gateway
     */
    public boolean isEcowittPlatform(String json) {
        JsonObject root = parseObject(json);
        return root != null && "ecowitt".equalsIgnoreCase(asString(root, "platform"));
    }

    private @Nullable JsonObject parseObject(String json) {
        try {
            return JsonParser.parseString(json).getAsJsonObject();
        } catch (JsonSyntaxException | IllegalStateException e) {
            logger.debug("failed to parse JSON response", e);
            return null;
        }
    }

    private void forEachObject(JsonElement element, java.util.function.Consumer<JsonObject> consumer) {
        if (element.isJsonArray()) {
            for (JsonElement entry : element.getAsJsonArray()) {
                if (entry.isJsonObject()) {
                    consumer.accept(entry.getAsJsonObject());
                }
            }
        } else if (element.isJsonObject()) {
            consumer.accept(element.getAsJsonObject());
        }
    }

    private static String asString(JsonObject obj, String key) {
        JsonElement element = obj.get(key);
        return element != null && element.isJsonPrimitive() ? element.getAsString() : "";
    }

    private static @Nullable String asStringOrNull(JsonObject obj, String key) {
        String value = asString(obj, key);
        return value.isEmpty() ? null : value;
    }

    private static int parseInt(String value) {
        Integer parsed = parseIntOrNull(value);
        return parsed == null ? 0 : parsed;
    }

    private static @Nullable Integer parseIntOrNull(String value) {
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}

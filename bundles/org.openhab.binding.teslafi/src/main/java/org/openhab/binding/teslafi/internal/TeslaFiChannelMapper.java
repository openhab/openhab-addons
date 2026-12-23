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
package org.openhab.binding.teslafi.internal;

import static org.openhab.binding.teslafi.internal.TeslaFiBindingConstants.*;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

import javax.measure.Quantity;
import javax.measure.Unit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.core.library.types.DateTimeType;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.OpenClosedType;
import org.openhab.core.library.types.PointType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.library.unit.ImperialUnits;
import org.openhab.core.library.unit.MetricPrefix;
import org.openhab.core.library.unit.SIUnits;
import org.openhab.core.library.unit.Units;
import org.openhab.core.types.State;
import org.openhab.core.types.UnDefType;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * Turns an answer of the TeslaFi feed into channel states.
 *
 * TeslaFi sends nearly every value as a string. A field that is absent from the answer gives no entry, so the channel
 * keeps its state; a field that is null or empty gives {@link UnDefType#UNDEF}. Odometer, ranges, speed and charge
 * rate are always miles and miles per hour, whatever the {@code measure} field says (checked against the display of a
 * car
 * that reports {@code metric}); pressures follow the {@code pressure} field, temperatures are Celsius. The
 * {@code Date} field is a local time without a zone.
 *
 * @author Hakan Tandogan - Initial contribution
 */
@NonNullByDefault
public final class TeslaFiChannelMapper {

    private static final String DEFAULT_PRESSURE_UNIT = "psi";
    private static final DateTimeFormatter DATE_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private TeslaFiChannelMapper() {
    }

    public static Map<String, State> map(JsonObject a) {
        return map(a, ZoneId.systemDefault());
    }

    /**
     * @param zone the zone of the {@code Date} field of the answer, which TeslaFi gives without one
     */
    public static Map<String, State> map(JsonObject a, ZoneId zone) {
        Map<String, State> r = new LinkedHashMap<>();
        Unit<javax.measure.quantity.Length> distance = ImperialUnits.MILE;
        Unit<javax.measure.quantity.Speed> speed = ImperialUnits.MILES_PER_HOUR;

        text(r, a, "vin", CHANNEL_VIN);
        text(r, a, "display_name", CHANNEL_VEHICLE_NAME);
        text(r, a, "carState", CHANNEL_VEHICLE_STATE);
        lastUpdate(r, a, zone);
        quantity(r, a, "odometer", CHANNEL_ODOMETER, distance);
        quantity(r, a, "speed", CHANNEL_SPEED, speed);
        text(r, a, "shift_state", CHANNEL_SHIFT_STATE);
        quantity(r, a, "heading", CHANNEL_HEADING, Units.DEGREE_ANGLE);
        location(r, a);
        onOff(r, a, "homelink_nearby", CHANNEL_HOMELINK);
        onOff(r, a, "is_user_present", CHANNEL_USER_PRESENT);
        onOff(r, a, "locked", CHANNEL_DOOR_LOCK);

        openClosed(r, a, "df", CHANNEL_DRIVER_FRONT_DOOR);
        openClosed(r, a, "dr", CHANNEL_DRIVER_REAR_DOOR);
        openClosed(r, a, "pf", CHANNEL_PASSENGER_FRONT_DOOR);
        openClosed(r, a, "pr", CHANNEL_PASSENGER_REAR_DOOR);
        onOff(r, a, "ft", CHANNEL_FRONT_TRUNK);
        onOff(r, a, "rt", CHANNEL_REAR_TRUNK);
        openClosed(r, a, "fd_window", CHANNEL_FRONT_DRIVER_WINDOW);
        openClosed(r, a, "fp_window", CHANNEL_FRONT_PASSENGER_WINDOW);
        openClosed(r, a, "rd_window", CHANNEL_REAR_DRIVER_WINDOW);
        openClosed(r, a, "rp_window", CHANNEL_REAR_PASSENGER_WINDOW);

        quantity(r, a, "battery_level", CHANNEL_BATTERY_LEVEL, Units.PERCENT);
        quantity(r, a, "usable_battery_level", CHANNEL_USABLE_BATTERY_LEVEL, Units.PERCENT);
        quantity(r, a, "battery_range", CHANNEL_BATTERY_RANGE, distance);
        text(r, a, "charging_state", CHANNEL_CHARGING_STATE);
        quantity(r, a, "charge_limit_soc", CHANNEL_CHARGE_LIMIT_SOC, Units.PERCENT);
        quantity(r, a, "charge_energy_added", CHANNEL_CHARGE_ENERGY_ADDED, Units.KILOWATT_HOUR);
        quantity(r, a, "charger_power", CHANNEL_CHARGER_POWER, MetricPrefix.KILO(Units.WATT));
        quantity(r, a, "charger_actual_current", CHANNEL_CHARGE_AMPS, Units.AMPERE);
        quantity(r, a, "charger_voltage", CHANNEL_CHARGER_VOLTAGE, Units.VOLT);
        quantity(r, a, "time_to_full_charge", CHANNEL_TIME_TO_FULL_CHARGE, Units.HOUR);
        quantity(r, a, "charge_rate", CHANNEL_CHARGE_RATE, speed);

        quantity(r, a, "inside_temp", CHANNEL_INSIDE_TEMP, SIUnits.CELSIUS);
        quantity(r, a, "outside_temp", CHANNEL_OUTSIDE_TEMP, SIUnits.CELSIUS);
        quantity(r, a, "driver_temp_setting", CHANNEL_DRIVER_TEMP, SIUnits.CELSIUS);
        quantity(r, a, "passenger_temp_setting", CHANNEL_PASSENGER_TEMP, SIUnits.CELSIUS);
        // The climate field is 2 while the climate control runs, other fields use 1.
        if (a.has("is_climate_on")) {
            String value = raw(a, "is_climate_on");
            r.put(CHANNEL_CLIMATE,
                    value == null || value.isEmpty() ? UnDefType.UNDEF : OnOffType.from("2".equals(value)));
        }
        onOff(r, a, "is_auto_conditioning_on", CHANNEL_AUTO_CONDITIONING);
        onOff(r, a, "is_preconditioning", CHANNEL_PRECONDITIONING);
        onOffAnyNonZero(r, a, "sentry_mode", CHANNEL_SENTRY_MODE);
        onOffAnyNonZero(r, a, "valet_mode", CHANNEL_VALET_MODE);

        Unit<javax.measure.quantity.Pressure> pressure = pressureUnit(raw(a, "pressure"));
        quantity(r, a, "tpms_front_left", CHANNEL_TPMS_PRESSURE_FL, pressure);
        quantity(r, a, "tpms_front_right", CHANNEL_TPMS_PRESSURE_FR, pressure);
        quantity(r, a, "tpms_rear_left", CHANNEL_TPMS_PRESSURE_RL, pressure);
        quantity(r, a, "tpms_rear_right", CHANNEL_TPMS_PRESSURE_RR, pressure);

        text(r, a, "destination_name", CHANNEL_DESTINATION);
        quantity(r, a, "minutes_to_arrival", CHANNEL_MINUTES_TO_ARRIVAL, Units.MINUTE);

        software(r, a);

        JsonElement counter = a.get("tesla_request_counter");
        if (counter != null && counter.isJsonObject()) {
            String source = raw(counter.getAsJsonObject(), "data_source");
            r.put(CHANNEL_DATA_SOURCE, source == null || source.isEmpty() ? UnDefType.UNDEF : new StringType(source));
        }
        return r;
    }

    /**
     * The part of an answer that decides the polling rate.
     */
    public static TeslaFiPollSchedule.Observation observe(JsonObject a) {
        String state = raw(a, "carState");
        String shift = raw(a, "shift_state");
        String destination = raw(a, "destination_name");
        return new TeslaFiPollSchedule.Observation(state == null ? "" : state, shift == null ? "" : shift,
                "1".equals(raw(a, "is_user_present")), destination == null ? "" : destination);
    }

    /**
     * The first word of a version field; TeslaFi may append a suffix after a space, and an empty field holds a blank.
     */
    static @Nullable String firstWord(@Nullable String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        int space = trimmed.indexOf(' ');
        return space < 0 ? trimmed : trimmed.substring(0, space);
    }

    private static void software(Map<String, State> r, JsonObject a) {
        String installed = a.has("car_version") ? firstWord(raw(a, "car_version")) : null;
        if (a.has("car_version")) {
            r.put(CHANNEL_CAR_VERSION, installed == null ? UnDefType.UNDEF : new StringType(installed));
        }
        if (a.has("newVersion")) {
            String offered = firstWord(raw(a, "newVersion"));
            r.put(CHANNEL_SOFTWARE_UPDATE_VERSION, offered == null ? UnDefType.UNDEF : new StringType(offered));
            r.put(CHANNEL_SOFTWARE_UPDATE_AVAILABLE, OnOffType.from(offered != null && !offered.equals(installed)));
        }
        if (a.has("newVersionStatus")) {
            String status = raw(a, "newVersionStatus");
            r.put(CHANNEL_SOFTWARE_UPDATE_STATUS,
                    status == null || status.isBlank() ? UnDefType.UNDEF : new StringType(status.trim()));
        }
    }

    private static void location(Map<String, State> r, JsonObject a) {
        if (!a.has("latitude") || !a.has("longitude")) {
            return;
        }
        Double latitude = parse(raw(a, "latitude"));
        Double longitude = parse(raw(a, "longitude"));
        if (latitude == null || longitude == null || Math.abs(latitude) > 90 || Math.abs(longitude) > 180) {
            r.put(CHANNEL_LOCATION, UnDefType.UNDEF);
        } else {
            r.put(CHANNEL_LOCATION, new PointType(new DecimalType(latitude), new DecimalType(longitude)));
        }
    }

    private static Unit<javax.measure.quantity.Pressure> pressureUnit(@Nullable String field) {
        String unit = field == null || field.isEmpty() ? DEFAULT_PRESSURE_UNIT : field.toLowerCase(Locale.ROOT);
        return switch (unit) {
            case "bar" -> Units.BAR;
            case "kpa" -> MetricPrefix.KILO(SIUnits.PASCAL);
            case "mmhg" -> Units.MILLIMETRE_OF_MERCURY;
            default -> ImperialUnits.POUND_FORCE_SQUARE_INCH;
        };
    }

    private static @Nullable String raw(JsonObject a, String key) {
        JsonElement element = a.get(key);
        if (element == null || !element.isJsonPrimitive()) {
            return null;
        }
        return element.getAsString().trim();
    }

    private static @Nullable Double parse(@Nullable String value) {
        if (value == null || value.isEmpty()) {
            return null;
        }
        try {
            double d = Double.parseDouble(value);
            return Double.isFinite(d) ? d : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static void text(Map<String, State> r, JsonObject a, String key, String channel) {
        if (a.has(key)) {
            String value = raw(a, key);
            r.put(channel,
                    value == null || value.isEmpty() || "None".equals(value) ? UnDefType.UNDEF : new StringType(value));
        }
    }

    private static <Q extends Quantity<Q>> void quantity(Map<String, State> r, JsonObject a, String key, String channel,
            Unit<Q> unit) {
        if (a.has(key)) {
            Double d = parse(raw(a, key));
            r.put(channel, d == null ? UnDefType.UNDEF : new QuantityType<>(d, unit));
        }
    }

    private static void onOff(Map<String, State> r, JsonObject a, String key, String channel) {
        if (a.has(key)) {
            String value = raw(a, key);
            r.put(channel, value == null || value.isEmpty() ? UnDefType.UNDEF
                    : OnOffType.from("1".equals(value) || "true".equalsIgnoreCase(value)));
        }
    }

    /**
     * The age of the data in an answer, as the channels {@code data-age} (minutes) and {@code data-stale}. TeslaFi
     * keeps serving the last data it has while the car sleeps or has no network, so the age is the only sign.
     */
    public static Map<String, State> staleness(@Nullable State lastUpdate, Instant now, Duration staleAfter) {
        Map<String, State> r = new LinkedHashMap<>();
        if (lastUpdate instanceof DateTimeType dateTime) {
            Duration age = Duration.between(dateTime.getInstant(), now);
            if (age.isNegative()) {
                age = Duration.ZERO;
            }
            r.put(CHANNEL_DATA_AGE, new QuantityType<>(Math.round(age.toSeconds() / 6.0) / 10.0, Units.MINUTE));
            r.put(CHANNEL_DATA_STALE, OnOffType.from(age.compareTo(staleAfter) > 0));
        } else {
            r.put(CHANNEL_DATA_AGE, UnDefType.UNDEF);
            r.put(CHANNEL_DATA_STALE, UnDefType.UNDEF);
        }
        return r;
    }

    /** TeslaFi reports 3 while sentry mode is on, so every value but 0 means on. */
    private static void onOffAnyNonZero(Map<String, State> r, JsonObject a, String key, String channel) {
        if (a.has(key)) {
            String value = raw(a, key);
            r.put(channel, value == null || value.isEmpty() ? UnDefType.UNDEF
                    : OnOffType.from(!"0".equals(value) && !"false".equalsIgnoreCase(value)));
        }
    }

    private static void lastUpdate(Map<String, State> r, JsonObject a, ZoneId zone) {
        if (a.has("Date")) {
            String value = raw(a, "Date");
            State state = UnDefType.UNDEF;
            if (value != null && !value.isEmpty()) {
                try {
                    state = new DateTimeType(LocalDateTime.parse(value, DATE_FORMAT).atZone(zone));
                } catch (DateTimeParseException e) {
                    // not a date: UNDEF
                }
            }
            r.put(CHANNEL_LAST_UPDATE, state);
        }
    }

    private static void openClosed(Map<String, State> r, JsonObject a, String key, String channel) {
        if (a.has(key)) {
            String value = raw(a, key);
            if (value == null || value.isEmpty()) {
                r.put(channel, UnDefType.UNDEF);
            } else {
                r.put(channel, "0".equals(value) || "false".equalsIgnoreCase(value) ? OpenClosedType.CLOSED
                        : OpenClosedType.OPEN);
            }
        }
    }
}

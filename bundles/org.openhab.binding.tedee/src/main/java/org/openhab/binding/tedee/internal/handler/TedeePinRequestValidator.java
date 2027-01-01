/*
 * Copyright (c) 2010-2027 Contributors to the openHAB project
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
package org.openhab.binding.tedee.internal.handler;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.temporal.TemporalAccessor;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * Checks a PIN creation request against the rules of the Tedee API that will receive it and converts its access
 * window into the format of that API, so that an invalid request is reported with a clear reason instead of being
 * rejected by the API.
 *
 * <p>
 * The access window is given in one format for both APIs: {@code startDate} and {@code endDate} are ISO-8601
 * date-times, either with an offset or zone, or without one, in which case the openHAB time zone applies.
 * {@code dayStartTime} and {@code dayEndTime} are times of day such as {@code 08:00}; they are applied by the lock in
 * its own time zone and are therefore not converted. An omitted, {@code null} or empty value means unbounded.
 *
 * <p>
 * The two APIs use different formats for the access window:
 * <ul>
 * <li>Cloud API v37: dates and daily times are ISO-8601 date-time strings; for daily times only the time of day is
 * used. The alias must not be empty, and the PIN must contain at least three different digits and must not be a
 * strictly ascending or descending sequence.</li>
 * <li>Local Bridge API 1.19: dates are Unix timestamps in seconds, daily times are seconds from midnight
 * (0-86399), and the alias may be empty but is limited to 32 bytes UTF-8.</li>
 * </ul>
 *
 * <p>
 * The messages of {@link InvalidPinRequestException} are shown on the {@code pin-result} channel and therefore never
 * contain request values.
 *
 * @author Alexander Goll - Initial contribution
 */
@NonNullByDefault
final class TedeePinRequestValidator {

    private static final String PIN = "pin";
    private static final String ALIAS = "alias";
    private static final String START_DATE = "startDate";
    private static final String END_DATE = "endDate";
    private static final String DAY_START_TIME = "dayStartTime";
    private static final String DAY_END_TIME = "dayEndTime";

    private static final int LOCAL_ALIAS_MAX_BYTES = 32;
    private static final long LOCAL_MAX_TIMESTAMP = Integer.MAX_VALUE;

    private static final DateTimeFormatter CLOUD_DATE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssXXX");
    // The Cloud API expects a date-time for daily times but ignores its date.
    private static final LocalDate CLOUD_DAY_TIME_DATE = LocalDate.of(2000, 1, 1);

    private TedeePinRequestValidator() {
    }

    /**
     * Checks a request that will be sent to the Tedee Cloud API and converts its access window.
     *
     * @param request the PIN creation request
     * @param zone the time zone of dates given without offset
     * @return the request in the format of the Cloud API
     * @throws InvalidPinRequestException if the request does not meet the Cloud API rules
     */
    static JsonObject toCloudRequest(JsonObject request, ZoneId zone) {
        String pin = checkPin(request);
        if (pin.chars().distinct().count() < 3) {
            throw new InvalidPinRequestException("the PIN must contain at least 3 different digits");
        }
        if (isSequence(pin, 1) || isSequence(pin, -1)) {
            throw new InvalidPinRequestException("the PIN must not be an ascending or descending sequence");
        }
        if (checkAlias(request).isEmpty()) {
            throw new InvalidPinRequestException("an alias is required by the Tedee Cloud API");
        }

        ZonedDateTime startDate = dateTime(request, START_DATE, zone);
        ZonedDateTime endDate = dateTime(request, END_DATE, zone);
        checkDateOrder(startDate, endDate);
        LocalTime dayStartTime = timeOfDay(request, DAY_START_TIME);
        LocalTime dayEndTime = timeOfDay(request, DAY_END_TIME);

        JsonObject converted = request.deepCopy();
        set(converted, START_DATE, startDate == null ? null : CLOUD_DATE_TIME.format(startDate));
        set(converted, END_DATE, endDate == null ? null : CLOUD_DATE_TIME.format(endDate));
        set(converted, DAY_START_TIME, cloudDayTime(dayStartTime));
        set(converted, DAY_END_TIME, cloudDayTime(dayEndTime));
        return converted;
    }

    /**
     * Checks a request that will be sent to the local Tedee Bridge API and converts its access window.
     *
     * @param request the PIN creation request
     * @param zone the time zone of dates given without offset
     * @return the request in the format of the Bridge API
     * @throws InvalidPinRequestException if the request does not meet the Bridge API rules
     */
    static JsonObject toLocalRequest(JsonObject request, ZoneId zone) {
        checkPin(request);
        if (checkAlias(request).getBytes(StandardCharsets.UTF_8).length > LOCAL_ALIAS_MAX_BYTES) {
            throw new InvalidPinRequestException("the alias must not be longer than 32 bytes");
        }

        ZonedDateTime startDate = dateTime(request, START_DATE, zone);
        ZonedDateTime endDate = dateTime(request, END_DATE, zone);
        checkDateOrder(startDate, endDate);
        LocalTime dayStartTime = timeOfDay(request, DAY_START_TIME);
        LocalTime dayEndTime = timeOfDay(request, DAY_END_TIME);
        // The Bridge API treats 0 (midnight) as unbounded.
        if (LocalTime.MIDNIGHT.equals(dayStartTime) || LocalTime.MIDNIGHT.equals(dayEndTime)) {
            throw new InvalidPinRequestException("the local Tedee Bridge API cannot set a daily limit at midnight");
        }
        if (dayStartTime != null && dayEndTime != null && dayEndTime.isBefore(dayStartTime)) {
            throw new InvalidPinRequestException("dayEndTime must not be before dayStartTime");
        }

        JsonObject converted = request.deepCopy();
        set(converted, START_DATE, localTimestamp(startDate, START_DATE));
        set(converted, END_DATE, localTimestamp(endDate, END_DATE));
        set(converted, DAY_START_TIME, dayStartTime == null ? null : dayStartTime.toSecondOfDay());
        set(converted, DAY_END_TIME, dayEndTime == null ? null : dayEndTime.toSecondOfDay());
        return converted;
    }

    private static String checkPin(JsonObject request) {
        JsonElement value = request.get(PIN);
        if (value == null || !value.isJsonPrimitive() || !value.getAsString().matches("[0-9]{5,8}")) {
            throw new InvalidPinRequestException("the PIN must contain 5 to 8 digits");
        }
        return value.getAsString();
    }

    private static String checkAlias(JsonObject request) {
        JsonElement value = request.get(ALIAS);
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) {
            throw new InvalidPinRequestException("the alias must be text");
        }
        return value.getAsString();
    }

    private static boolean isSequence(String pin, int step) {
        for (int i = 1; i < pin.length(); i++) {
            if (pin.charAt(i) - pin.charAt(i - 1) != step) {
                return false;
            }
        }
        return true;
    }

    private static @Nullable String text(JsonObject request, String field, String expected) {
        JsonElement value = request.get(field);
        if (value == null || value.isJsonNull()) {
            return null;
        }
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) {
            throw new InvalidPinRequestException(field + " must be " + expected);
        }
        String text = value.getAsString().trim();
        return text.isEmpty() ? null : text;
    }

    private static @Nullable ZonedDateTime dateTime(JsonObject request, String field, ZoneId zone) {
        String expected = "an ISO-8601 date-time such as 2026-01-01T08:00";
        String text = text(request, field, expected);
        if (text == null) {
            return null;
        }
        try {
            TemporalAccessor parsed = DateTimeFormatter.ISO_DATE_TIME.parseBest(text, ZonedDateTime::from,
                    LocalDateTime::from);
            return parsed instanceof ZonedDateTime dateTime ? dateTime : ((LocalDateTime) parsed).atZone(zone);
        } catch (DateTimeParseException e) {
            throw new InvalidPinRequestException(field + " must be " + expected);
        }
    }

    private static @Nullable LocalTime timeOfDay(JsonObject request, String field) {
        String expected = "a time of day such as 08:00";
        String text = text(request, field, expected);
        if (text == null) {
            return null;
        }
        try {
            return LocalTime.parse(text, DateTimeFormatter.ISO_LOCAL_TIME).withNano(0);
        } catch (DateTimeParseException e) {
            throw new InvalidPinRequestException(field + " must be " + expected);
        }
    }

    private static void checkDateOrder(@Nullable ZonedDateTime startDate, @Nullable ZonedDateTime endDate) {
        if (startDate != null && endDate != null && !endDate.isAfter(startDate)) {
            throw new InvalidPinRequestException("endDate must be after startDate");
        }
    }

    private static @Nullable String cloudDayTime(@Nullable LocalTime time) {
        return time == null ? null : CLOUD_DATE_TIME.format(time.atDate(CLOUD_DAY_TIME_DATE).atOffset(ZoneOffset.UTC));
    }

    private static @Nullable Long localTimestamp(@Nullable ZonedDateTime dateTime, String field) {
        if (dateTime == null) {
            return null;
        }
        long timestamp = dateTime.toEpochSecond();
        // 0 means unbounded to the Bridge API, and its timestamps are 32-bit.
        if (timestamp <= 0 || timestamp > LOCAL_MAX_TIMESTAMP) {
            throw new InvalidPinRequestException(field + " must be between 1970 and 2038 for the Tedee Bridge API");
        }
        return timestamp;
    }

    private static void set(JsonObject request, String field, @Nullable String value) {
        if (value == null) {
            request.remove(field);
        } else {
            request.addProperty(field, value);
        }
    }

    private static void set(JsonObject request, String field, @Nullable Number value) {
        if (value == null) {
            request.remove(field);
        } else {
            request.addProperty(field, value);
        }
    }

    /**
     * Signals a PIN request that does not meet the rules of the receiving API. The message is safe to show to the
     * user.
     */
    static final class InvalidPinRequestException extends IllegalArgumentException {
        private static final long serialVersionUID = 1L;

        InvalidPinRequestException(String message) {
            super(message);
        }
    }
}

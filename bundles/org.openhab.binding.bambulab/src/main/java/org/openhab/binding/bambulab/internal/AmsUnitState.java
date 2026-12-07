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
package org.openhab.binding.bambulab.internal;

import static org.openhab.core.library.unit.Units.HOUR;
import static org.openhab.core.library.unit.Units.MINUTE;
import static org.openhab.core.types.UnDefType.UNDEF;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import javax.measure.Unit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.types.State;

/**
 * The channels of the AMS unit itself (group {@code ams-unit}), as opposed to its trays: humidity and temperature
 * inside the AMS, and the drying an AMS 2 Pro / AMS HT can do.
 * <p>
 * Keys as an AMS reports them, e.g. {@code "humidity": "5", "humidity_raw": "13", "temp": "29.7", "dry_time": 0,
 * "dry_setting": {"dry_filament": "", "dry_temperature": -1, "dry_duration": -1}} when not drying, and
 * {@code "dry_time": 672, "dry_setting": {"dry_filament": "PETG", "dry_temperature": 65, "dry_duration": 12}} while
 * drying. A key the report does not carry leaves the channel as it is; the -1 / empty values of an AMS that is not
 * drying become UNDEF.
 *
 * @author Nanna Agesen - Initial contribution
 */
@NonNullByDefault
public final class AmsUnitState {
    public static final String GROUP_AMS_UNIT = "ams-unit";
    public static final String CHANNEL_HUMIDITY = "ams-humidity";
    public static final String CHANNEL_HUMIDITY_INDEX = "ams-humidity-index";
    public static final String CHANNEL_TEMPERATURE = "ams-temperature";
    public static final String CHANNEL_DRY_FILAMENT = "ams-dry-filament";
    public static final String CHANNEL_DRY_TEMPERATURE = "ams-dry-temperature";
    public static final String CHANNEL_DRY_DURATION = "ams-dry-duration";
    public static final String CHANNEL_DRY_REMAINING = "ams-dry-remaining";
    public static final List<String> CHANNELS = List.of(CHANNEL_HUMIDITY, CHANNEL_HUMIDITY_INDEX, CHANNEL_TEMPERATURE,
            CHANNEL_DRY_FILAMENT, CHANNEL_DRY_TEMPERATURE, CHANNEL_DRY_DURATION, CHANNEL_DRY_REMAINING);

    private AmsUnitState() {
    }

    /**
     * @param channelId the channel's id within the {@code ams-unit} group
     * @param ams one entry of the report's AMS list
     * @return the channel's state, or empty when the report does not carry it
     */
    public static Optional<State> state(String channelId, Map<String, Object> ams) {
        return switch (channelId) {
            case CHANNEL_HUMIDITY -> text(ams.get("humidity_raw")).flatMap(StateParserHelper::parsePercentType);
            case CHANNEL_HUMIDITY_INDEX -> text(ams.get("humidity")).flatMap(StateParserHelper::parseDecimalType);
            case CHANNEL_TEMPERATURE -> text(ams.get("temp")).flatMap(StateParserHelper::parseTemperatureType);
            case CHANNEL_DRY_FILAMENT -> text(drySetting(ams, "dry_filament"))
                    .map(f -> f.isBlank() ? UNDEF : StateParserHelper.parseStringType(f).orElse(UNDEF));
            case CHANNEL_DRY_TEMPERATURE -> number(drySetting(ams, "dry_temperature"))
                    .map(t -> t < 0 ? UNDEF : StateParserHelper.parseTemperatureType(t).orElse(UNDEF));
            case CHANNEL_DRY_DURATION -> number(drySetting(ams, "dry_duration")).map(h -> quantity(h, HOUR));
            case CHANNEL_DRY_REMAINING -> number(ams.get("dry_time")).map(m -> quantity(m, MINUTE));
            default -> Optional.empty();
        };
    }

    private static @Nullable Object drySetting(Map<String, Object> ams, String key) {
        return ams.get("dry_setting") instanceof Map<?, ?> setting ? setting.get(key) : null;
    }

    private static Optional<String> text(@Nullable Object value) {
        return Optional.ofNullable(value).map(Object::toString);
    }

    private static Optional<Double> number(@Nullable Object value) {
        if (value instanceof Number n) {
            return Optional.of(n.doubleValue());
        }
        try {
            return text(value).map(Double::parseDouble);
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
    }

    private static State quantity(double value, Unit<?> unit) {
        return value < 0 ? UNDEF : new QuantityType<>(value, unit);
    }
}

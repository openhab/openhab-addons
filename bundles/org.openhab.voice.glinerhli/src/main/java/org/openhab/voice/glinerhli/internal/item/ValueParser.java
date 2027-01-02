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
package org.openhab.voice.glinerhli.internal.item;

import java.math.BigDecimal;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.core.library.types.QuantityType;

/**
 * Parses the number and unit of a spoken value, after it has been normalized by
 * {@link org.openhab.voice.glinerhli.internal.language.LanguageSupport#normalizeValue(String)}.
 *
 * @author Florian Hotze - Initial contribution
 */
@NonNullByDefault
public final class ValueParser {

    // Linear time RegEx
    private static final Pattern NUMBER_AND_UNIT_PATTERN = Pattern.compile("(-?\\d+(?:[.,]\\d+)?)\\s*(.*)");

    /**
     * The first number of a value and the text following it.
     *
     * @param number the number as written, possibly with a decimal comma
     * @param unit the trimmed text following the number, e.g. "°C" in "21 °C", or empty
     */
    public record NumberWithUnit(String number, String unit) {

        /**
         * @return the number, or {@code null} if it is not a plain decimal number, e.g. with a decimal comma
         */
        public @Nullable BigDecimal decimal() {
            try {
                return new BigDecimal(number);
            } catch (NumberFormatException e) {
                return null;
            }
        }
    }

    private ValueParser() {
    }

    /**
     * @return the first number of the value and the text following it, or {@code null} if the value has no number
     */
    public static @Nullable NumberWithUnit parseNumber(String normalizedValue) {
        Matcher matcher = NUMBER_AND_UNIT_PATTERN.matcher(normalizedValue);
        if (!matcher.find()) {
            return null;
        }
        return new NumberWithUnit(matcher.group(1), matcher.group(2).trim());
    }

    /**
     * @return the trimmed text before the first number of the value, e.g. "below" in "below 18", or empty
     */
    public static String textBeforeNumber(String normalizedValue) {
        Matcher matcher = NUMBER_AND_UNIT_PATTERN.matcher(normalizedValue);
        return matcher.find() ? normalizedValue.substring(0, matcher.start()).trim() : "";
    }

    /**
     * @return the first number of the value, or {@code null} if it has none, or it is not a plain decimal number
     */
    public static @Nullable BigDecimal extractNumber(String normalizedValue) {
        NumberWithUnit parsed = parseNumber(normalizedValue);
        return parsed != null ? parsed.decimal() : null;
    }

    /**
     * Parses a value with a unit, e.g. "21 °C" or "50 %", into the quantity it would be commanded as.
     *
     * @return the quantity, or {@code null} if the value has no number, no unit, or the unit is unknown
     */
    public static @Nullable QuantityType<?> parseQuantity(String normalizedValue) {
        NumberWithUnit parsed = parseNumber(normalizedValue);
        if (parsed == null || parsed.unit().isEmpty()) {
            return null;
        }
        try {
            return QuantityType.valueOf(parsed.number() + " " + parsed.unit());
        } catch (IllegalArgumentException e) {
            // Trailing words are not a recognized UoM unit
            return null;
        }
    }
}

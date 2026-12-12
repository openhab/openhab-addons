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
package org.openhab.binding.tibber.internal.history;

import java.math.BigDecimal;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.core.library.types.QuantityType;

/**
 * Parses and converts the values of the history series.
 * <p>
 * A value is stored as {@code "<number> <unit>"} or as {@code "<number>"} if no unit is known, for example for the
 * cost when the currency is unknown.
 *
 * @author Bernd Weymann - Initial contribution
 */
@NonNullByDefault
final class TibberQuantity {

    private TibberQuantity() {
    }

    /**
     * A parsed value: the numeric part and the unit if the value has one.
     */
    @NonNullByDefault
    record Parsed(BigDecimal value, @Nullable String unit) {
    }

    /**
     * Parses a stored value.
     *
     * @param raw stored value, for example {@code "12.345 kWh"} or {@code "3.21"}
     * @return the parsed value or {@code null} if the numeric part cannot be parsed
     */
    static @Nullable Parsed parse(String raw) {
        int lastSpace = raw.lastIndexOf(' ');
        String valuePart;
        @Nullable
        String unitPart;
        if (lastSpace >= 0) {
            valuePart = raw.substring(0, lastSpace);
            String candidate = raw.substring(lastSpace + 1).trim();
            unitPart = candidate.isEmpty() ? null : candidate;
        } else {
            valuePart = raw;
            unitPart = null;
        }
        try {
            return new Parsed(new BigDecimal(valuePart.trim()), unitPart);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * Converts a value from one unit to another, for example Wh to kWh.
     *
     * @param value value in {@code fromUnit}
     * @param fromUnit unit of the value
     * @param toUnit target unit
     * @return the converted numeric value or {@code null} if the value cannot be converted, for example because
     *         the units are not compatible
     */
    static @Nullable BigDecimal convert(BigDecimal value, String fromUnit, String toUnit) {
        try {
            @Nullable
            QuantityType<?> converted = QuantityType.valueOf(value.toPlainString() + " " + fromUnit)
                    .toUnit(QuantityType.valueOf("1 " + toUnit).getUnit());
            return converted == null ? null : converted.toBigDecimal();
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}

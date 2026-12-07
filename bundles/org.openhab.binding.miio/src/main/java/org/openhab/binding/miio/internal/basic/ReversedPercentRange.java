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
package org.openhab.binding.miio.internal.basic;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

/**
 * Device range of a percentage that runs the other way round: {@code min} is 100 %, {@code max} is 0 %, as the
 * color temperature of lights that are warm at the low end (openHAB uses 0 for cold, 100 for warm).
 * <p>
 * A device range smaller than 0 to 100 cannot hold every percentage. Writing rounds down and reading rounds up, so
 * both ends match and every device value reads as a percentage that is written as the same device value again.
 *
 * @author Marcel Verpaalen - Initial contribution
 */
@NonNullByDefault
record ReversedPercentRange(int min, int max) {
    static final ReversedPercentRange DEFAULT = new ReversedPercentRange(0, 100);

    ReversedPercentRange {
        if (min >= max) {
            throw new IllegalArgumentException("Range minimum " + min + " is not below maximum " + max);
        }
    }

    /**
     * @param limits minimum and maximum as text, or no limits for 0 to 100
     * @return the range, or null when the limits are not two integers with the minimum below the maximum
     */
    static @Nullable ReversedPercentRange parse(List<String> limits) {
        if (limits.isEmpty()) {
            return DEFAULT;
        }
        try {
            if (limits.size() == 2) {
                return new ReversedPercentRange(Integer.parseInt(limits.get(0).trim()),
                        Integer.parseInt(limits.get(1).trim()));
            }
        } catch (IllegalArgumentException e) {
            // invalid number or range
        }
        return null;
    }

    int toDevice(BigDecimal percent) {
        return (int) (max - clampAndRound(percent, 0, 100) * span() / 100);
    }

    int toPercent(BigDecimal deviceValue) {
        return (int) Math.ceilDiv(((long) max - clampAndRound(deviceValue, min, max)) * 100, span());
    }

    private long span() {
        return (long) max - min;
    }

    private static int clampAndRound(BigDecimal value, int lower, int upper) {
        return value.max(BigDecimal.valueOf(lower)).min(BigDecimal.valueOf(upper)).setScale(0, RoundingMode.HALF_UP)
                .intValue();
    }
}

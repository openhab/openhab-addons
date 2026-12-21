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
package org.openhab.binding.onkyo.internal.handler;

import static org.junit.jupiter.api.Assertions.*;

import java.math.BigDecimal;
import java.util.Objects;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.onkyo.internal.handler.OnkyoHandler.VolumeRange;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.unit.Units;

/**
 * @author Cody Cutrer - Initial contribution
 */
@NonNullByDefault
class OnkyoVolumeRangeTest {
    @Test
    void wholeStepVolume() {
        VolumeRange range = Objects.requireNonNull(VolumeRange.parse("82", "1"));
        assertEquals(new DecimalType(82), range.encode(new DecimalType(0), 100));
        assertEquals(new QuantityType<>(-23, Units.DECIBEL), range.decode(new DecimalType(59)));
        assertEquals(BigDecimal.valueOf(18), range.limitedMaximum(100));
        assertEquals(new DecimalType(100), range.encode(new DecimalType(18), 100));
        assertNull(range.encode(new DecimalType(19), 100));
    }

    @Test
    void halfStepVolume() {
        VolumeRange range = Objects.requireNonNull(VolumeRange.parse("82", "0"));
        assertEquals(new DecimalType(85), range.encode(new DecimalType("-39.5"), 100));
        assertEquals(new QuantityType<>(new BigDecimal("-39.5"), Units.DECIBEL), range.decode(new DecimalType(85)));
        assertEquals(new DecimalType(164), range.encode(new DecimalType(0), 100));
        assertEquals(new DecimalType(195), range.encode(new DecimalType("15.5"), 100));
        assertEquals(new QuantityType<>(new BigDecimal("15.5"), Units.DECIBEL), range.decode(new DecimalType(195)));
        assertEquals(new DecimalType(200), range.encode(new DecimalType(18), 100));
        assertNull(range.encode(new DecimalType("18.5"), 100));
    }

    @Test
    void limitRespectsWholeSteps() {
        VolumeRange range = Objects.requireNonNull(VolumeRange.parse("80", "1"));
        assertEquals(BigDecimal.valueOf(-56), range.limitedMaximum(33));
        assertEquals(new DecimalType(26), range.encode(new DecimalType(-56), 33));
        assertNull(range.encode(new DecimalType(-55), 33));
        assertEquals(BigDecimal.valueOf(-2), range.limitedMaximum(100));
        assertNull(range.encode(new DecimalType(-1), 100));
        assertNull(range.encode(new DecimalType(-83), 100));
        assertNull(range.encode(new DecimalType(-81), 0));
    }

    @Test
    void unavailableRange() {
        assertNull(VolumeRange.parse("", ""));
        assertNull(VolumeRange.parse("0", "1"));
        assertNull(VolumeRange.parse("82", ""));
        assertNull(VolumeRange.parse("0", "0"));
        assertNull(VolumeRange.parse("82", "2"));
        assertNull(VolumeRange.parse("invalid", "1"));
        assertNull(VolumeRange.parse("201", "1"));
    }
}

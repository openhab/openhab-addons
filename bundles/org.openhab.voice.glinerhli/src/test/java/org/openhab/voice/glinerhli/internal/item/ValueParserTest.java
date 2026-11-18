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

import static org.junit.jupiter.api.Assertions.*;

import java.math.BigDecimal;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.core.library.types.QuantityType;
import org.openhab.voice.glinerhli.internal.item.ValueParser.NumberWithUnit;

/**
 * Tests for {@link ValueParser}.
 *
 * @author Florian Hotze - Initial contribution
 */
@NonNullByDefault
class ValueParserTest {

    @Test
    void splitsTheFirstNumberFromTheFollowingText() {
        assertEquals(new NumberWithUnit("21.5", "°C"), ValueParser.parseNumber("set to 21.5 °C"));
        assertEquals(new NumberWithUnit("-3", ""), ValueParser.parseNumber("-3"));
        assertNull(ValueParser.parseNumber("a bit"));
    }

    @Test
    void extractsOnlyPlainDecimalNumbers() {
        assertEquals(new BigDecimal("40"), ValueParser.extractNumber("40 %"));
        assertNull(ValueParser.extractNumber("1,5"));
        assertNull(ValueParser.extractNumber("warm"));
    }

    @Test
    void parsesQuantitiesOnlyWithKnownUnits() {
        assertEquals(QuantityType.valueOf("21 °C"), ValueParser.parseQuantity("21 °C"));
        assertEquals(QuantityType.valueOf("50 %"), ValueParser.parseQuantity("50%"));
        assertNull(ValueParser.parseQuantity("21"));
        assertNull(ValueParser.parseQuantity("5 bananas"));
    }
}

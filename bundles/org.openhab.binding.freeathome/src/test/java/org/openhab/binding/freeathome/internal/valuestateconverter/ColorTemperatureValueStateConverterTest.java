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
package org.openhab.binding.freeathome.internal.valuestateconverter;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.PercentType;
import org.openhab.core.types.UnDefType;

/**
 * Tests the conversion between the color temperature scales of the SysAP and of openHAB.
 *
 * @author Martin Littkovsky - Initial contribution
 */
@NonNullByDefault
public class ColorTemperatureValueStateConverterTest {

    private final ColorTemperatureValueStateConverter converter = new ColorTemperatureValueStateConverter();

    @ParameterizedTest
    @CsvSource({ "0, 100", "13, 87", "100, 0" })
    public void warmAndColdSwapEnds(String sysApValue, int percent) {
        assertEquals(new PercentType(percent), converter.convertToState(sysApValue));
        assertEquals(sysApValue, converter.convertToValueString(new PercentType(percent)));
    }

    @Test
    public void onIsWarmAndOffIsCold() {
        assertEquals("0", converter.convertToValueString(OnOffType.ON));
        assertEquals("100", converter.convertToValueString(OnOffType.OFF));
    }

    @Test
    public void emptyValueIsUndefined() {
        assertEquals(UnDefType.UNDEF, converter.convertToState(""));
    }
}

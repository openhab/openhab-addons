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
package org.openhab.binding.worxlandroid.internal.handler;

import static org.junit.jupiter.api.Assertions.*;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.library.unit.SIUnits;
import org.openhab.core.library.unit.Units;

/**
 * Unit tests for {@link WorxLandroidMowerHandler} helpers.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
class WorxLandroidMowerHandlerTest {

    @Test
    void convertsQuantityAndDecimalCommandsWithoutNumberFormatException() {
        assertEquals(30, WorxLandroidMowerHandler.commandToInt(new QuantityType<>("30 min"), Units.MINUTE));
        assertEquals(120, WorxLandroidMowerHandler.commandToInt(new QuantityType<>("2 h"), Units.MINUTE));
        assertEquals(15, WorxLandroidMowerHandler.commandToInt(new QuantityType<>("15 m"), SIUnits.METRE));
        assertEquals(10, WorxLandroidMowerHandler.commandToInt(new QuantityType<>("10 %"), Units.PERCENT));
        assertEquals(-50, WorxLandroidMowerHandler.commandToInt(new DecimalType(-50), Units.PERCENT));
        assertEquals(45, WorxLandroidMowerHandler.commandToInt(new StringType("45"), Units.MINUTE));
    }
}

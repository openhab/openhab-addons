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
package org.openhab.binding.mhiwfrac.internal.protocol;

import static org.junit.jupiter.api.Assertions.*;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;

/**
 * Tests of {@link Changes}.
 *
 * @author Thomas May - Initial contribution
 */
@NonNullByDefault
class ChangesTest {

    @Test
    void hvacModeOffSwitchesOff() {
        Changes c = new Changes();
        c.hvacMode("off");
        assertEquals(Boolean.FALSE, c.power);
    }

    @Test
    void hvacModeSetsPowerAndMode() {
        Changes c = new Changes();
        c.hvacMode("cool");
        assertEquals(Boolean.TRUE, c.power);
        assertEquals("cool", c.mode);
    }

    @Test
    void hvacModeRejectsUnknownMode() {
        assertThrows(IllegalArgumentException.class, () -> new Changes().hvacMode("boost"));
    }
}

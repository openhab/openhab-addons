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
package org.openhab.binding.teslafi.internal;

import static org.junit.jupiter.api.Assertions.*;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.core.library.types.StringType;
import org.openhab.core.types.UnDefType;

/**
 * @author Hakan Tandogan - Initial contribution
 */
@NonNullByDefault
class TeslaFiNullFilterTest {

    private final StringType home = new StringType("Home");

    @Test
    void singleMissingValueIsSkipped() {
        TeslaFiNullFilter filter = new TeslaFiNullFilter();
        assertFalse(filter.accept("destination", UnDefType.UNDEF, home));
    }

    @Test
    void secondMissingValueInARowIsPublished() {
        TeslaFiNullFilter filter = new TeslaFiNullFilter();
        assertFalse(filter.accept("destination", UnDefType.UNDEF, home));
        assertTrue(filter.accept("destination", UnDefType.UNDEF, home));
    }

    @Test
    void realValueBetweenResetsTheCount() {
        TeslaFiNullFilter filter = new TeslaFiNullFilter();
        assertFalse(filter.accept("destination", UnDefType.UNDEF, home));
        assertTrue(filter.accept("destination", home, home));
        assertFalse(filter.accept("destination", UnDefType.UNDEF, home));
    }

    @Test
    void missingValueWithoutPreviousValueIsPublished() {
        TeslaFiNullFilter filter = new TeslaFiNullFilter();
        assertTrue(filter.accept("destination", UnDefType.UNDEF, null));
        assertTrue(filter.accept("destination", UnDefType.UNDEF, UnDefType.UNDEF));
    }

    @Test
    void channelsAreIndependent() {
        TeslaFiNullFilter filter = new TeslaFiNullFilter();
        assertFalse(filter.accept("destination", UnDefType.UNDEF, home));
        assertFalse(filter.accept("minutes-to-arrival", UnDefType.UNDEF, home));
    }
}

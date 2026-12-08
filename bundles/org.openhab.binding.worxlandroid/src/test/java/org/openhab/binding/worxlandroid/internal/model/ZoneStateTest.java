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
package org.openhab.binding.worxlandroid.internal.model;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for {@link ZoneState}.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
class ZoneStateTest {

    @Test
    void handlesOutOfBoundsLastZoneSafely() {
        ZoneState state = new ZoneState(List.of(10, 20, 0, 0), List.of(0, 1, 0, 1, 0, 1, 0, 1, 0, 1), -1, List.of(),
                null);
        assertTrue(state.getCurrentZone().isEmpty());
        assertTrue(state.isMultiZoneEnabled());
    }

    @Test
    void rotatesAllocationsSoTargetZoneIsNext() {
        ZoneState state = new ZoneState(List.of(10, 25, 0, 0), List.of(0, 0, 0, 1, 0, 0, 1, 0, 0, 0), 0, List.of(),
                null);
        List<Integer> rotated = state.rotateAllocationsForZone(1).orElseThrow();
        assertEquals(10, rotated.size());
        assertEquals(1, rotated.get(0));
    }

    @Test
    void rejectsRotationForUndefinedZone() {
        ZoneState state = new ZoneState(List.of(10, 0, 0, 0), List.of(0, 0, 0, 0, 0, 0, 0, 0, 0, 0), 0, List.of(),
                null);
        assertTrue(state.rotateAllocationsForZone(1).isEmpty());
    }
}

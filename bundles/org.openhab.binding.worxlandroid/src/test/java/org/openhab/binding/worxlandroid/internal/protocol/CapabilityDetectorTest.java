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
package org.openhab.binding.worxlandroid.internal.protocol;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Set;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.worxlandroid.internal.model.DeviceCapability;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * Unit tests for {@link CapabilityDetector}.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
class CapabilityDetectorTest {

    @Test
    void detectsCapabilitiesFromRestAndLiveModules() {
        JsonObject cfg = JsonParser.parseString(
                "{\"rd\":120,\"tq\":10,\"mz\":[10,20,0,0],\"sc\":{\"m\":1,\"distm\":0,\"ots\":{\"bc\":0,\"wtm\":0},\"dd\":[]},"
                        + "\"modules\":{\"DF\":{\"cut\":1},\"US\":{\"enabled\":1},\"PL\":{\"enabled\":0}}}")
                .getAsJsonObject();
        JsonObject dat = JsonParser.parseString(
                "{\"lk\":0,\"rain\":{\"s\":0,\"cnt\":0},\"modules\":{\"EA\":{\"h\":40},\"4G\":{\"gps\":{\"coo\":[60.1,24.9]}}}}")
                .getAsJsonObject();

        Set<DeviceCapability> caps = CapabilityDetector.detect(List.of("lock", "rain_delay", "multi_zone"), cfg, dat, 0,
                true);

        assertTrue(caps.contains(DeviceCapability.LOCK));
        assertTrue(caps.contains(DeviceCapability.RAIN_DELAY));
        assertTrue(caps.contains(DeviceCapability.RAIN_SENSOR));
        assertTrue(caps.contains(DeviceCapability.MULTI_ZONE));
        assertTrue(caps.contains(DeviceCapability.TWO_SLOT_SCHEDULE));
        assertTrue(caps.contains(DeviceCapability.ONE_TIME_SCHEDULE));
        assertTrue(caps.contains(DeviceCapability.EDGE_CUT));
        assertTrue(caps.contains(DeviceCapability.PARTY_MODE));
        assertTrue(caps.contains(DeviceCapability.TORQUE));
        assertTrue(caps.contains(DeviceCapability.OFF_LIMITS));
        assertTrue(caps.contains(DeviceCapability.ACS));
        assertTrue(caps.contains(DeviceCapability.CUTTING_HEIGHT));
        assertTrue(caps.contains(DeviceCapability.POSITION_LIGHT));
        assertTrue(caps.contains(DeviceCapability.GPS));
        assertTrue(caps.contains(DeviceCapability.AUTO_SCHEDULE));
        assertFalse(caps.contains(DeviceCapability.BORDER_CUT_SETTINGS));
    }

    @Test
    void detectsProtocol1BorderCutAndRtkGpsWithoutLegacyMultiZone() {
        JsonObject cfg = JsonParser
                .parseString("{\"sc\":{\"enabled\":1,\"once\":{}},\"mz\":{\"s\":[]},\"rtk\":{\"zs\":[{\"id\":1}]}}")
                .getAsJsonObject();
        JsonObject dat = JsonParser.parseString("{\"rtk\":{\"pos\":[60.2,24.8]}}").getAsJsonObject();

        Set<DeviceCapability> caps = CapabilityDetector.detect(List.of("border_cut", "multi_zone"), cfg, dat, 1, false);

        assertTrue(caps.contains(DeviceCapability.BORDER_CUT_SETTINGS));
        assertFalse(caps.contains(DeviceCapability.MULTI_ZONE));
        assertTrue(caps.contains(DeviceCapability.GPS));
    }
}

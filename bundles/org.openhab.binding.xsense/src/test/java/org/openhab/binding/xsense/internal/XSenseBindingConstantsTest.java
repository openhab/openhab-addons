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
package org.openhab.binding.xsense.internal;

import static org.junit.jupiter.api.Assertions.*;
import static org.openhab.binding.xsense.internal.XSenseBindingConstants.*;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;

/**
 * Tests for {@link XSenseBindingConstants}.
 *
 * @author Markus Michels - Initial contribution
 */
@NonNullByDefault
public class XSenseBindingConstantsTest {

    @Test
    public void knownDeviceTypesMapToThingTypes() {
        assertEquals(THING_TYPE_SMOKE, thingTypeForDeviceType("XS01-M"));
        assertEquals(THING_TYPE_SMOKE, thingTypeForDeviceType("XS0B-MR"));
        assertEquals(THING_TYPE_WATER, thingTypeForDeviceType("SWS51"));
        assertEquals(THING_TYPE_WATER, thingTypeForDeviceType("SWS54"));
    }

    @Test
    public void unsupportedDeviceTypeReturnsNull() {
        assertNull(thingTypeForDeviceType(STATION_TYPE_SBS50));
        assertNull(thingTypeForDeviceType("XS01"));
        assertNull(thingTypeForDeviceType(""));
    }

    @Test
    public void deviceTypesPlannedForFollowUpReleaseAreNotYetSupported() {
        assertNull(thingTypeForDeviceType("XC01-M"));
        assertNull(thingTypeForDeviceType("SC07-MR"));
        assertNull(thingTypeForDeviceType("XH02-M"));
        assertNull(thingTypeForDeviceType("STH51"));
    }

    @Test
    public void supportedThingTypesContainAllSensorAndBridgeTypes() {
        assertTrue(SUPPORTED_THING_TYPES.containsAll(SENSOR_THING_TYPES));
        assertTrue(SUPPORTED_THING_TYPES.contains(THING_TYPE_ACCOUNT));
        assertTrue(SUPPORTED_THING_TYPES.contains(THING_TYPE_HOME));
        assertTrue(SUPPORTED_THING_TYPES.contains(THING_TYPE_STATION));
        assertEquals(SENSOR_THING_TYPES.size() + 3, SUPPORTED_THING_TYPES.size());
    }
}

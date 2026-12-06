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
package org.openhab.binding.worxlandroid.internal.cloud;

import static org.junit.jupiter.api.Assertions.*;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for {@link CloudType}.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
class CloudTypeTest {

    @Test
    void defaultsToWorxWhenNullOrBlank() {
        assertEquals(CloudType.WORX, CloudType.fromId(null));
        assertEquals(CloudType.WORX, CloudType.fromId(""));
        assertEquals(CloudType.WORX, CloudType.fromId("   "));
    }

    @Test
    void resolvesAllSupportedBrandsCaseInsensitively() {
        assertEquals(CloudType.WORX, CloudType.fromId("WORX"));
        assertEquals(CloudType.KRESS, CloudType.fromId("kress"));
        assertEquals(CloudType.LANDXCAPE, CloudType.fromId(" Landxcape "));
    }

    @Test
    void rejectsUnknownCloud() {
        assertThrows(IllegalArgumentException.class, () -> CloudType.fromId("unknown"));
    }

    @Test
    void exposesExpectedEndpointsAndPrefixes() {
        assertEquals("WX", CloudType.WORX.getBrandPrefix());
        assertEquals("https://id.worx.com/oauth/token", CloudType.WORX.getTokenUrl());
        assertEquals("https://api.worxlandroid.com/api/v2", CloudType.WORX.getApiBaseUrl());

        assertEquals("KR", CloudType.KRESS.getBrandPrefix());
        assertEquals("https://id.kress.com/oauth/token", CloudType.KRESS.getTokenUrl());
        assertEquals("https://api.kress-robotik.com/api/v2", CloudType.KRESS.getApiBaseUrl());

        assertEquals("LX", CloudType.LANDXCAPE.getBrandPrefix());
        assertEquals("https://id.landxcape-services.com/oauth/token", CloudType.LANDXCAPE.getTokenUrl());
        assertEquals("https://api.landxcape-services.com/api/v2", CloudType.LANDXCAPE.getApiBaseUrl());
    }

    @Test
    void allowsOnlyLoopbackUrlOverrides() {
        String key = "worxlandroid.test.overrideUrl";
        String fallback = "https://api.worxlandroid.com/api/v2";
        try {
            System.setProperty(key, "http://127.0.0.1:8088/api/v2");
            assertEquals("http://127.0.0.1:8088/api/v2", CloudType.resolveLoopbackOverride(key, fallback));

            System.setProperty(key, "ws://localhost:9001/mqtt");
            assertEquals("ws://localhost:9001/mqtt", CloudType.resolveLoopbackOverride(key, fallback));

            System.setProperty(key, "http://evil.example.com/api/v2");
            assertEquals(fallback, CloudType.resolveLoopbackOverride(key, fallback));

            System.setProperty(key, "   ");
            assertEquals(fallback, CloudType.resolveLoopbackOverride(key, fallback));
        } finally {
            System.clearProperty(key);
        }
    }
}

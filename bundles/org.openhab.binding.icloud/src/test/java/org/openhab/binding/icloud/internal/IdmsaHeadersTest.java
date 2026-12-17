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
package org.openhab.binding.icloud.internal;

import static org.junit.jupiter.api.Assertions.*;

import java.time.Instant;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.icloud.internal.utilities.JsonUtils;
import org.openhab.binding.icloud.internal.utilities.Pair;

/**
 * Tests {@link IdmsaHeaders}.
 *
 * @author Simon Spielmann - Initial contribution
 */
@NonNullByDefault
@SuppressWarnings("null")
class IdmsaHeadersTest {

    private static Map<String, String> asMap(List<Pair<String, String>> headers) {
        Map<String, String> map = new HashMap<>();
        headers.forEach(h -> map.put(h.getKey(), h.getValue()));
        return map;
    }

    @Test
    void whenFirstSignInRequestThenIdentityHeadersPresent() {
        Map<String, String> h = asMap(IdmsaHeaders.build("client-1", "app-1", "scnt-1", "sid-1", "attrs-1",
                ZoneId.of("Europe/Berlin"), Instant.parse("2026-01-15T12:00:00Z")));

        assertEquals("client-1", h.get("X-Apple-OAuth-State"));
        assertEquals("client-1", h.get("X-Apple-Frame-Id"));
        assertEquals("app-1", h.get("X-Apple-App-Id"));
        assertEquals("scnt-1", h.get("scnt"));
        assertEquals("sid-1", h.get("X-Apple-ID-Session-Id"));
        assertEquals("attrs-1", h.get("X-Apple-Auth-Attributes"));
        assertEquals(IdmsaHeaders.WIDGET_KEY, h.get("X-Apple-Widget-Key"));
        assertEquals("XMLHttpRequest", h.get("X-Requested-With"));
        assertEquals("https://idmsa.apple.com/", h.get("Referer"));
        assertEquals("https://idmsa.apple.com", h.get("Origin"));
        assertTrue(h.get("User-Agent").startsWith("Mozilla/5.0"));
        Map<String, Object> info = JsonUtils.toMap(h.get("X-Apple-I-FD-Client-Info"));
        assertNotNull(info);
        assertEquals("GMT+01:00", info.get("Z"));
        assertEquals("1.1", info.get("V"));
        assertEquals(h.get("User-Agent"), info.get("U"));
        assertFalse(info.containsKey("F"));
    }

    @Test
    void whenValuesUnknownThenHeadersOmitted() {
        Map<String, String> h = asMap(
                IdmsaHeaders.build("client-1", null, null, "", null, ZoneId.of("UTC"), Instant.EPOCH));

        assertFalse(h.containsKey("X-Apple-App-Id"));
        assertFalse(h.containsKey("scnt"));
        assertFalse(h.containsKey("X-Apple-ID-Session-Id"));
        assertFalse(h.containsKey("X-Apple-Auth-Attributes"));
    }

    @Test
    void whenNegativeOffsetThenSignIsMinus() {
        Map<String, String> h = asMap(IdmsaHeaders.build("c", null, null, null, null, ZoneId.of("America/New_York"),
                Instant.parse("2026-01-15T12:00:00Z")));

        assertEquals("GMT-05:00", JsonUtils.toMap(h.get("X-Apple-I-FD-Client-Info")).get("Z"));
    }
}

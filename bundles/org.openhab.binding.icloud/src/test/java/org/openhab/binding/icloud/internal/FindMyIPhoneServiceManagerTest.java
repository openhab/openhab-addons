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

import java.time.Duration;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.icloud.internal.testing.FakeResponse;
import org.openhab.binding.icloud.internal.testing.ScriptedTransport;
import org.openhab.core.test.storage.VolatileStorage;

/**
 * Tests {@link FindMyIPhoneServiceManager}: client initialization and the handling of HTTP 450.
 *
 * @author Simon Spielmann - Initial contribution
 */
@NonNullByDefault
@SuppressWarnings("null")
class FindMyIPhoneServiceManagerTest {

    private static final String ROOT = "https://p12-fmipweb.icloud.com:443";

    private final ScriptedTransport transport = new ScriptedTransport();
    private final ICloudSession session = new ICloudSession(new VolatileStorage<>(), transport, Duration.ofSeconds(5));

    @Test
    void whenFirstRefreshThenInitClientComesFirstAndCookieIsStored() throws Exception {
        transport.on("POST", "/initClient", FakeResponse.of(200, "{}").header("Set-Cookie",
                "X-APPLE-WEBAUTH-FMIP=\"fmip\"; Domain=icloud.com; Path=/"));
        transport.on("POST", "/refreshClient", FakeResponse.of(200, "refreshed"));
        FindMyIPhoneServiceManager manager = new FindMyIPhoneServiceManager(session, ROOT);

        assertEquals("refreshed", manager.refreshClient());
        manager.refreshClient();

        assertEquals(1, transport.requests("POST", "/initClient").size());
        assertEquals(3, transport.requests().size());
        assertTrue(transport.requests().get(0).uri().contains("/initClient"));
        assertTrue(transport.requests().get(1).header("Cookie").contains("X-APPLE-WEBAUTH-FMIP=\"fmip\""));
    }

    @Test
    void whenRefreshAnswers450ThenInitClientAndOneRetry() throws Exception {
        transport.on("POST", "/initClient", FakeResponse.of(200, "{}"));
        transport.on("POST", "/refreshClient", FakeResponse.of(200, "ok"), FakeResponse.of(450),
                FakeResponse.of(200, "again"));
        FindMyIPhoneServiceManager manager = new FindMyIPhoneServiceManager(session, ROOT);
        manager.refreshClient();

        // refreshClient answers 450 now, then 200
        assertEquals("again", manager.refreshClient());

        assertEquals(2, transport.requests("POST", "/initClient").size());
    }

    @Test
    void whenSecondRefreshAlsoAnswers450ThenItPropagates() throws Exception {
        transport.on("POST", "/initClient", FakeResponse.of(200, "{}"));
        transport.on("POST", "/refreshClient", FakeResponse.of(450));
        FindMyIPhoneServiceManager manager = new FindMyIPhoneServiceManager(session, ROOT);

        ICloudApiAuthenticationException e = assertThrows(ICloudApiAuthenticationException.class,
                manager::refreshClient);

        assertEquals(450, e.getStatusCode());
        assertEquals(2, transport.requests("POST", "/initClient").size(), "initial and one retry only");
        assertEquals(2, transport.requests("POST", "/refreshClient").size());
    }
}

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
package org.openhab.binding.threedprinter.test;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Map;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.threedprinter.test.server.FakeMoonrakerServer;
import org.openhab.binding.threedprinter.test.server.FakeMoonrakerServer.Authentication;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;

/**
 * @author Martin Grześlowski - Initial contribution
 */
@NonNullByDefault
public class MoonrakerAuthenticationOSGiTest extends MoonrakerOSGiSupport {
    @Test
    public void usesApiKeyForHttpAndWebSocket() throws Exception {
        var fake = start(Authentication.API_KEY, Map.of("apiKey", "printer-key"));
        online(fake);
        assertTrue(fake.requests().stream().allMatch(request -> "printer-key".equals(request.apiKey())));
    }

    @Test
    public void doesNotFollowWebSocketUpgradeRedirects() throws Exception {
        try (var destination = new FakeMoonrakerServer(Authentication.TRUSTED)) {
            var fake = start(Authentication.API_KEY, Map.of("apiKey", "printer-key"));
            online(fake);
            fake.redirectUpgrade(destination.url().resolve("/proxy/websocket"));
            fake.disconnectWebSockets();
            waitForAssert(() -> assertTrue(
                    fake.requests().stream().filter(request -> "/websocket".equals(request.path())).count() >= 3),
                    15000, 50);
            assertTrue(destination.requests().isEmpty());
        }
    }

    @Test
    public void refreshesAnExpiredJwtAndAuthenticatesReconnection() throws Exception {
        var fake = start(Authentication.JWT, Map.of("jwt", "access-1", "refreshToken", "refresh-token"));
        online(fake);
        fake.expireToken(true);
        fake.disconnectWebSockets();
        actions().refresh();
        waitForAssert(() -> {
            assertTrue(fake.requests().stream().anyMatch(request -> "/access/refresh_jwt".equals(request.path())));
            assertTrue(fake.requests().stream().anyMatch(
                    request -> "/websocket".equals(request.path()) && "Bearer access-2".equals(request.bearer())));
            assertTrue(fake.subscriptionCount() >= 2);
        }, 15000, 50);
    }

    @Test
    public void logsInAgainAfterRefreshTokenIsRejected() throws Exception {
        var fake = start(Authentication.CREDENTIALS,
                Map.of("username", "printer-user", "password", "printer-password"));
        online(fake);
        fake.expireToken(false);
        actions().refresh();
        waitForAssert(
                () -> assertEquals(2,
                        fake.requests().stream().filter(request -> "/access/login".equals(request.path())).count()),
                10000, 50);
        waitForAssert(() -> assertTrue(fake.requests().stream().anyMatch(
                request -> "/server/info".equals(request.path()) && "Bearer access-2".equals(request.bearer()))), 10000,
                50);
        assertEquals(ThingStatus.ONLINE, thing().getStatus());
    }

    @Test
    public void reportsInvalidCredentials() throws Exception {
        start(Authentication.CREDENTIALS, Map.of("username", "printer-user", "password", "invalid"));
        waitForAssert(() -> {
            assertEquals(ThingStatus.OFFLINE, thing().getStatus());
            assertEquals(ThingStatusDetail.CONFIGURATION_ERROR, thing().getStatusInfo().getStatusDetail());
            assertEquals("@text/offline.authentication", thing().getStatusInfo().getDescription());
        }, 10000, 50);
    }
}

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
package org.openhab.binding.homeconnectdirect.internal.service.websocket;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.util.Base64;
import java.util.Objects;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jetty.websocket.client.WebSocketClient;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.openhab.binding.homeconnectdirect.internal.service.websocket.exception.WebSocketClientServiceException;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingUID;

/**
 * Tests the web socket client lifecycle of {@link WebSocketAesClientService}.
 *
 * @author Holger Friedrich - Initial contribution
 */
@NonNullByDefault
class WebSocketAesClientServiceTest {

    private static final String KEY = Base64.getUrlEncoder().withoutPadding().encodeToString(new byte[32]);
    private static final String IV = Base64.getUrlEncoder().withoutPadding().encodeToString(new byte[16]);

    @Test
    @Timeout(value = 30, unit = TimeUnit.SECONDS)
    void failedConnectStopsWebSocketClient() throws Exception {
        Thing thing = mock(Thing.class);
        when(thing.getUID()).thenReturn(new ThingUID("homeconnectdirect", "generic", "test"));
        URI uri = URI.create("ws://127.0.0.1:" + unusedLocalPort() + "/homeconnect");

        var service = new WebSocketAesClientService(thing, uri, KEY, IV, mock(WebSocketHandler.class),
                mock(ScheduledExecutorService.class));
        WebSocketClient webSocketClient = Objects.requireNonNull(service.getWebSocketClient());

        assertThrows(WebSocketClientServiceException.class, service::connect);

        assertTrue(webSocketClient.isStopped());
        assertTrue(webSocketClient.getHttpClient().isStopped());
    }

    private static int unusedLocalPort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            return socket.getLocalPort();
        }
    }
}

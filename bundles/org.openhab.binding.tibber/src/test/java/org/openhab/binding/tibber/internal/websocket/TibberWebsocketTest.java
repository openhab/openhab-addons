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
package org.openhab.binding.tibber.internal.websocket;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.websocket.api.Session;
import org.junit.jupiter.api.Test;
import org.openhab.binding.tibber.internal.config.TibberConfiguration;
import org.openhab.binding.tibber.internal.handler.TibberHandler;

/**
 * Tests the cloud WebSocket status notifications.
 *
 * @author Leo Siepel - Initial contribution
 */
@NonNullByDefault
class TibberWebsocketTest {

    @Test
    void reportsUnexpectedCloseAndAuthenticatedReconnect() {
        TibberHandler handler = mock(TibberHandler.class);
        TibberWebsocket socket = new TibberWebsocket(handler, new TibberConfiguration(), mock(HttpClient.class));
        Session original = mock(Session.class);
        socket.onConnect(original);
        socket.onClose(original, 1011, "Closed by server");
        assertTrue(socket.hasConnectionLoss());

        Session replacement = mock(Session.class);
        socket.onConnect(replacement);
        socket.onMessage(replacement, """
                {"type":"connection_ack"}
                """);
        socket.onClose(original, 1011, "Late close");
        assertFalse(socket.hasConnectionLoss());
        verify(handler, times(2)).liveConnectionStatusChanged(socket);
    }

    @Test
    void ignoresCloseAfterIntentionalStop() {
        TibberHandler handler = mock(TibberHandler.class);
        TibberWebsocket socket = new TibberWebsocket(handler, new TibberConfiguration(), mock(HttpClient.class));
        Session session = mock(Session.class);
        socket.onConnect(session);

        socket.stop();
        socket.onClose(session, 1000, "Closed locally");

        assertFalse(socket.hasConnectionLoss());
        verifyNoInteractions(handler);
    }
}

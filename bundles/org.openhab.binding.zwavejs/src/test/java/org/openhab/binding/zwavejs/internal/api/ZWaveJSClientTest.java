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
package org.openhab.binding.zwavejs.internal.api;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jetty.websocket.api.StatusCode;
import org.eclipse.jetty.websocket.client.WebSocketClient;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.openhab.binding.zwavejs.internal.handler.ZwaveEventListener;

@NonNullByDefault
public class ZWaveJSClientTest {

    private final WebSocketClient webSocketClient = mock(WebSocketClient.class);
    private final ZWaveJSClient client = new ZWaveJSClient(webSocketClient);
    private static final String RESULT_MESSAGE = "{\"type\":\"result\",\"messageId\":\"1\",\"success\":true}";

    private final ZwaveEventListener listener = mock(ZwaveEventListener.class);

    @AfterEach
    public void tearDown() {
        client.stop();
    }

    @ParameterizedTest
    @ValueSource(strings = { "not-json", "{\"type\":\"future-message\"}", "{}", "null" })
    public void invalidMessageDoesNotReportConnectionError(String message) {
        client.addEventListener(listener);

        client.onWebSocketText(message);

        verifyNoInteractions(listener);
    }

    @Test
    public void messageIsPassedOnToTheListeners() {
        client.addEventListener(listener);

        client.onWebSocketText(RESULT_MESSAGE);

        verify(listener).onEvent(any());
    }

    @Test
    public void messageAfterStopIsNotPassedOnToTheListeners() {
        client.addEventListener(listener);

        client.stop();
        client.onWebSocketText(RESULT_MESSAGE);

        verifyNoInteractions(listener);
    }

    @Test
    public void closeAfterStopDoesNotReportConnectionError() {
        client.addEventListener(listener);

        client.stop();
        client.onWebSocketClose(StatusCode.NORMAL, "Binding shutdown");

        verifyNoInteractions(listener);
    }

    @Test
    public void errorAfterStopDoesNotReportConnectionError() {
        client.addEventListener(listener);

        client.stop();
        client.onWebSocketError(new IllegalStateException("closed"));

        verifyNoInteractions(listener);
    }

    @Test
    public void closeByTheServerReportsConnectionError() {
        client.addEventListener(listener);

        client.onWebSocketClose(StatusCode.SHUTDOWN, "Server shutdown");

        verify(listener).onConnectionError("Connection closed: 1001, Server shutdown");
    }

    @Test
    public void errorReportsConnectionError() {
        client.addEventListener(listener);

        client.onWebSocketError(new IllegalStateException("connection reset"));

        verify(listener).onConnectionError(anyString());
    }
}

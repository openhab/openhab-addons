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
package org.openhab.binding.unifi.internal.api;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.Objects;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jetty.client.ContentResponse;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.Request;
import org.eclipse.jetty.http.HttpFields;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Tests response handling when the console creates an API key.
 *
 * @author Leo Siepel - Initial contribution
 */
@NonNullByDefault
class UniFiApiKeyManagerImplTest {

    private static final String PLACEHOLDER_KEY = "test-key-value";
    private final HttpClient httpClient = mock(HttpClient.class);
    private final UniFiSession session = mock(UniFiSession.class);
    private final UniFiApiKeyManagerImpl manager = new UniFiApiKeyManagerImpl(httpClient, session);

    @Test
    void readsApiKeyFromDataObject() throws Exception {
        respondWith(201, """
                {"data":{"id":"created-id","full_api_key":"%s"}}
                """.formatted(PLACEHOLDER_KEY));

        UniFiApiKey key = manager.createApiKey("user-id", "openHAB-nvr");

        assertEquals("created-id", key.id);
        assertEquals(PLACEHOLDER_KEY, key.fullApiKey);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            {"code":-17,"error":"test-key-value"}        | API code=-17
            {"full_api_key":"test-key-value"}           | full_api_key at root=true
            {"data":[{"full_api_key":"test-key-value"}]} | data=JsonArray
            [{"full_api_key":"test-key-value"}]          | root=JsonArray
            {"data":{"full_api_key":{}}}                | invalid API key JSON
            {"full_api_key":"test-key-value"            | invalid API key JSON
            """)
    void reportsUnexpectedResponseWithoutIncludingBody(String body, String diagnostic) throws Exception {
        respondWith(200, body);

        UniFiException error = assertThrows(UniFiException.class, () -> manager.createApiKey("user-id", "openHAB-nvr"));

        String message = Objects.requireNonNull(error.getMessage());
        assertTrue(message.contains("HTTP 200"));
        assertTrue(message.contains(diagnostic), message);
        assertFalse(message.contains(PLACEHOLDER_KEY));
        assertNull(error.getCause());
    }

    private void respondWith(int status, String body) throws Exception {
        Request request = mock(Request.class, RETURNS_SELF);
        ContentResponse response = mock(ContentResponse.class);
        when(session.getBaseUrl()).thenReturn("http://console.test");
        when(httpClient.newRequest("http://console.test/proxy/users/api/v2/user/user-id/keys")).thenReturn(request);
        when(request.send()).thenReturn(response);
        when(response.getStatus()).thenReturn(status);
        when(response.getHeaders()).thenReturn(HttpFields.EMPTY);
        when(response.getContentAsString()).thenReturn(body);
    }
}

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

package org.openhab.binding.tedee.internal.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.RETURNS_SELF;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.eclipse.jetty.client.ContentResponse;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.Request;
import org.eclipse.jetty.http.HttpMethod;
import org.junit.jupiter.api.Test;

import com.google.gson.JsonObject;

/**
 * Tests the Tedee Cloud API client.
 *
 * @author Alex Goll - Initial contribution
 */
class TedeeCloudApiTest {

    private static final int DEVICE_ID = 12345;
    private static final int REQUEST_TIMEOUT_SECONDS = 10;

    private final HttpClient client = mock(HttpClient.class);
    private final Request request = mock(Request.class, RETURNS_SELF);
    private final ContentResponse response = mock(ContentResponse.class);
    private final TedeeCloudApi api = new TedeeCloudApi(client, "personal-key");

    @Test
    void getLockUsesRequestTimeoutAndParsesResponse()
            throws TedeeApiException, InterruptedException, ExecutionException, TimeoutException {
        when(client.newRequest(anyString())).thenReturn(request);
        when(request.send()).thenReturn(response);
        when(response.getStatus()).thenReturn(200);
        when(response.getContentAsString()).thenReturn("""
                {
                  "result": {
                    "id": 12345,
                    "name": "Front door",
                    "serialNumber": "ABC123",
                    "deviceState": {
                      "state": 2,
                      "batteryLevel": 87
                    }
                  }
                }
                """);

        TedeeLock lock = api.getLock(DEVICE_ID);

        assertEquals(DEVICE_ID, lock.id);
        assertEquals("Front door", lock.name);
        assertEquals(87, lock.batteryLevel);
        verify(client).newRequest("https://api.tedee.com/api/v37/my/lock/12345");
        verify(request).timeout(REQUEST_TIMEOUT_SECONDS, TimeUnit.SECONDS);
    }

    @Test
    void unlockUsesRequestTimeoutAndSendsCommand()
            throws TedeeApiException, InterruptedException, ExecutionException, TimeoutException {
        when(client.newRequest(anyString())).thenReturn(request);
        when(request.send()).thenReturn(response);
        when(response.getStatus()).thenReturn(204);

        api.unlock(DEVICE_ID);

        verify(client).newRequest("https://api.tedee.com/api/v37/my/lock/12345/operation/unlock");
        verify(request).timeout(REQUEST_TIMEOUT_SECONDS, TimeUnit.SECONDS);
    }

    @Test
    void getKeypadsKeepsUnknownConnectionStateAndBatteryLevel()
            throws TedeeApiException, InterruptedException, ExecutionException, TimeoutException {
        when(client.newRequest(anyString())).thenReturn(request);
        when(request.send()).thenReturn(response);
        when(response.getStatus()).thenReturn(200);
        when(response.getContentAsString()).thenReturn(
                "{\"result\":[{\"id\":456,\"connectedToLockId\":123,\"deviceState\":{\"batteryLevel\":null}}]}");

        List<TedeeKeypad> keypads = api.getKeypads();

        assertEquals(1, keypads.size());
        assertEquals(456, keypads.get(0).id);
        assertNull(keypads.get(0).isConnected);
        assertNull(keypads.get(0).batteryLevel);
        assertEquals(123, keypads.get(0).connectedToLockId);
    }

    @Test
    void getKeypadsReportsMalformedKeypadDataAsApiException()
            throws InterruptedException, ExecutionException, TimeoutException {
        when(client.newRequest(anyString())).thenReturn(request);
        when(request.send()).thenReturn(response);
        when(response.getStatus()).thenReturn(200);
        when(response.getContentAsString()).thenReturn("{\"result\":[{\"id\":456,\"isConnected\":{}}]}");

        assertThrows(TedeeApiException.class, api::getKeypads);
    }

    @Test
    void getKeypadsRejectsListWithInvalidEntry() throws InterruptedException, ExecutionException, TimeoutException {
        when(client.newRequest(anyString())).thenReturn(request);
        when(request.send()).thenReturn(response);
        when(response.getStatus()).thenReturn(200);

        for (String entry : List.of("null", "\"keypad\"", "[]", "{\"name\":\"Keypad\"}", "{\"id\":null}", "{\"id\":0}",
                "{\"id\":-1}")) {
            when(response.getContentAsString()).thenReturn("{\"result\":[{\"id\":456}," + entry + "]}");

            assertThrows(TedeeApiException.class, api::getKeypads, entry);
        }
    }

    @Test
    void getKeypadsAcceptsEmptyList()
            throws TedeeApiException, InterruptedException, ExecutionException, TimeoutException {
        when(client.newRequest(anyString())).thenReturn(request);
        when(request.send()).thenReturn(response);
        when(response.getStatus()).thenReturn(200);
        when(response.getContentAsString()).thenReturn("{\"result\":[]}");

        assertEquals(List.of(), api.getKeypads());
    }

    @Test
    void listsAndDeletesPins() throws TedeeApiException, InterruptedException, ExecutionException, TimeoutException {
        when(client.newRequest(anyString())).thenReturn(request);
        when(request.send()).thenReturn(response);
        when(response.getStatus()).thenReturn(200);
        when(response.getContentAsString()).thenReturn(
                "{\"result\":{\"listVersion\":3,\"pins\":[{\"id\":1,\"alias\":\"Cleaner\"},{\"id\":2,\"alias\":null}]}}");

        assertEquals(List.of(new TedeePin(1, "Cleaner"), new TedeePin(2, "")), api.getPins(DEVICE_ID));

        verify(client).newRequest("https://api.tedee.com/api/v37/my/lock/12345/pin");
        verify(request).method(HttpMethod.GET);

        when(response.getStatus()).thenReturn(204);

        api.deletePin(DEVICE_ID, 7);

        verify(client).newRequest("https://api.tedee.com/api/v37/my/lock/12345/pin/7");
        verify(request).method(HttpMethod.DELETE);

        when(response.getStatus()).thenReturn(404);
        TedeeApiException failure = assertThrows(TedeeApiException.class, () -> api.deletePin(DEVICE_ID, 7));
        assertEquals(404, failure.getStatus());
    }

    @Test
    void createPinUsesCloudPinEndpoint()
            throws TedeeApiException, InterruptedException, ExecutionException, TimeoutException {
        when(client.newRequest(anyString())).thenReturn(request);
        when(request.send()).thenReturn(response);
        when(response.getStatus()).thenReturn(201);
        when(response.getContentAsString()).thenReturn("{\"result\":{\"id\":3}}");

        JsonObject pin = new JsonObject();
        pin.addProperty("pin", "827364");
        api.createPin(DEVICE_ID, pin);

        verify(client).newRequest("https://api.tedee.com/api/v37/my/lock/12345/pin");

        when(response.getContentAsString()).thenReturn("{\"result\":null}");
        assertThrows(TedeeApiException.class, () -> api.createPin(DEVICE_ID, pin));

        when(response.getStatus()).thenReturn(428);
        when(response.getReason()).thenReturn("Precondition Required");
        TedeeApiException failure = assertThrows(TedeeApiException.class, () -> api.createPin(DEVICE_ID, pin));
        assertEquals("Tedee Cloud HTTP 428 Precondition Required: the lock is disconnected or not set up for PINs; "
                + "check that a keypad is paired with the lock", failure.getMessage());
    }
}

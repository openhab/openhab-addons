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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.RETURNS_SELF;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.EOFException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;

import org.eclipse.jetty.client.ContentResponse;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.Request;
import org.eclipse.jetty.http.HttpFields;
import org.eclipse.jetty.http.HttpMethod;
import org.eclipse.jetty.io.Content;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.openhab.binding.tedee.internal.TedeeBindingConstants;

import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * Tests the local Tedee API client.
 *
 * @author Alex Goll - Initial contribution
 */
class TedeeApiTest {

    private static final int DEVICE_ID = 12345;
    private static final int REQUEST_TIMEOUT_SECONDS = 10;

    private final HttpClient client = mock(HttpClient.class);
    private final Request request = mock(Request.class, RETURNS_SELF);
    private final ContentResponse response = mock(ContentResponse.class);
    private final TedeeApi api = new TedeeApi(client, "192.0.2.10", 80, "token");

    @Test
    void getLockUsesRequestTimeoutAndParsesResponse()
            throws TedeeApiException, InterruptedException, ExecutionException, TimeoutException {
        when(client.newRequest(anyString())).thenReturn(request);
        when(request.send()).thenReturn(response);
        when(response.getStatus()).thenReturn(200);
        when(response.getContentAsString()).thenReturn("{\"id\":12345,\"name\":\"Front door\"}");

        TedeeLock lock = api.getLock(DEVICE_ID);

        assertEquals(DEVICE_ID, lock.id);
        assertEquals("Front door", lock.name);
        verify(client).newRequest("http://192.0.2.10:80/v1.0/lock/12345");
        verify(request).timeout(REQUEST_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        assertEquals("application/json", sentHeaders().get("Accept"));
    }

    @Test
    void getLockRetriesTransportFailure()
            throws TedeeApiException, InterruptedException, ExecutionException, TimeoutException {
        when(client.newRequest(anyString())).thenReturn(request);
        when(request.send()).thenThrow(new ExecutionException(new EOFException("closed"))).thenReturn(response);
        when(response.getStatus()).thenReturn(200);
        when(response.getContentAsString()).thenReturn("{\"id\":12345}");

        TedeeLock lock = api.getLock(DEVICE_ID);

        assertEquals(DEVICE_ID, lock.id);
        verify(client, times(2)).newRequest("http://192.0.2.10:80/v1.0/lock/12345");
    }

    @Test
    void lockUsesRequestTimeoutAndSendsCommand()
            throws TedeeApiException, InterruptedException, ExecutionException, TimeoutException {
        when(client.newRequest(anyString())).thenReturn(request);
        when(request.send()).thenReturn(response);
        when(response.getStatus()).thenReturn(204);

        api.lock(DEVICE_ID);

        verify(client).newRequest("http://192.0.2.10:80/v1.0/lock/12345/lock");
        verify(request).timeout(REQUEST_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        assertEquals("0", sentHeaders().get("Content-Length"));
    }

    @Test
    @SuppressWarnings("null")
    void createPinUsesLocalPinEndpointAndFormat()
            throws TedeeApiException, InterruptedException, ExecutionException, TimeoutException, IOException {
        when(client.newRequest(anyString())).thenReturn(request);
        when(request.send()).thenReturn(response);
        when(response.getStatus()).thenReturn(200);
        when(response.getContentAsString()).thenReturn("{\"id\":3}");

        JsonObject pin = new JsonObject();
        pin.addProperty("pin", "827364");
        pin.addProperty("alias", "");
        pin.add("startDate", JsonNull.INSTANCE);
        pin.addProperty("weekDays", 127);
        api.createPin(DEVICE_ID, pin);

        verify(client).newRequest("http://192.0.2.10:80/v1.0/lock/12345/pin");
        ArgumentCaptor<Request.Content> contentCaptor = ArgumentCaptor.forClass(Request.Content.class);
        verify(request).body(contentCaptor.capture());
        JsonObject body = JsonParser
                .parseString(Content.Source.asString(contentCaptor.getValue(), StandardCharsets.UTF_8))
                .getAsJsonObject();
        JsonObject expected = new JsonObject();
        expected.addProperty("pin", "827364");
        expected.addProperty("alias", "");
        expected.addProperty("weekdays", 127);
        assertEquals(expected, body);

        for (String content : List.of("", "{}", "{\"id\":null}")) {
            when(response.getContentAsString()).thenReturn(content);
            assertThrows(TedeeApiException.class, () -> api.createPin(DEVICE_ID, pin), content);
        }
    }

    @Test
    void listsAndDeletesPins() throws TedeeApiException, InterruptedException, ExecutionException, TimeoutException {
        when(client.newRequest(anyString())).thenReturn(request);
        when(request.send()).thenReturn(response);
        when(response.getStatus()).thenReturn(200);
        when(response.getContentAsString()).thenReturn(
                "{\"listVersion\":3,\"pins\":[{\"id\":1,\"alias\":\"Cleaner\"},{\"id\":2,\"alias\":null}]}");

        assertEquals(List.of(new TedeePin(1, "Cleaner"), new TedeePin(2, "")), api.getPins(DEVICE_ID));

        verify(client).newRequest("http://192.0.2.10:80/v1.0/lock/12345/pin");
        verify(request).method(HttpMethod.GET);
        verify(request).timeout(60, TimeUnit.SECONDS);

        when(response.getStatus()).thenReturn(204);

        api.deletePin(DEVICE_ID, 7);

        verify(client).newRequest("http://192.0.2.10:80/v1.0/lock/12345/pin/7");
        verify(request).method(HttpMethod.DELETE);

        when(response.getStatus()).thenReturn(404);
        TedeeApiException failure = assertThrows(TedeeApiException.class, () -> api.deletePin(DEVICE_ID, 7));
        assertEquals(404, failure.getStatus());
    }

    @Test
    void reportsWhyTheLockRefusedARequest() throws InterruptedException, ExecutionException, TimeoutException {
        when(client.newRequest(anyString())).thenReturn(request);
        when(request.send()).thenReturn(response);
        when(response.getStatus()).thenReturn(406);
        when(response.getReason()).thenReturn("Not Acceptable");

        Map.of("{\"error-code\":7,\"error-description\":\"BLE API error\"}", "the lock reported NO_PERMISSION (code 7)",
                "{\"error-code\":8}",
                "the lock reported NOT_CONFIGURED (code 8); check that a keypad is paired with the lock",
                "{\"error-code\":99}", "the lock reported unknown error (code 99)",
                "{\"error-description\":\"Invalid BLE response\"}", "the lock gave no reason", //
                "", "the lock gave no reason").forEach((content, reason) -> {
                    when(response.getContentAsString()).thenReturn(content);
                    TedeeApiException failure = assertThrows(TedeeApiException.class, () -> api.getPins(DEVICE_ID));
                    assertEquals("Tedee HTTP 406 Not Acceptable: " + reason, failure.getMessage());
                });

        // For a lock operation, the same code means that the pull spring is disabled.
        when(response.getContentAsString()).thenReturn("{\"error-code\":8}");
        TedeeApiException failure = assertThrows(TedeeApiException.class, () -> api.pull(DEVICE_ID));
        assertEquals("Tedee HTTP 406 Not Acceptable: the lock reported NOT_CONFIGURED (code 8)", failure.getMessage());
    }

    @Test
    void getPinsRejectsMalformedList() throws InterruptedException, ExecutionException, TimeoutException {
        when(client.newRequest(anyString())).thenReturn(request);
        when(request.send()).thenReturn(response);
        when(response.getStatus()).thenReturn(200);

        for (String content : List.of("", "[]", "<html>", "{}", "{\"pins\":null}",
                "{\"pins\":[{\"id\":1},{\"alias\":\"Guest\"}]}", "{\"pins\":[null]}")) {
            when(response.getContentAsString()).thenReturn(content);

            assertThrows(TedeeApiException.class, () -> api.getPins(DEVICE_ID), content);
        }
    }

    @Test
    @SuppressWarnings("null")
    void addCallbackIncludesWebhookSecretHeader()
            throws TedeeApiException, InterruptedException, ExecutionException, TimeoutException, IOException {
        when(client.newRequest(anyString())).thenReturn(request);
        when(request.send()).thenReturn(response);
        when(response.getStatus()).thenReturn(200);
        when(response.getContentAsString()).thenReturn("{\"id\":1}");

        api.addCallback("http://192.0.2.20:8080/tedee/webhook", "secret");

        ArgumentCaptor<Request.Content> contentCaptor = ArgumentCaptor.forClass(Request.Content.class);
        verify(request).body(contentCaptor.capture());
        Request.Content content = contentCaptor.getValue();
        JsonObject callback = JsonParser.parseString(Content.Source.asString(content, StandardCharsets.UTF_8))
                .getAsJsonObject();
        JsonObject header = callback.getAsJsonArray("headers").get(0).getAsJsonObject();

        assertEquals(expectedSecretHeader(), header);
        assertTrue(callback.get("headers").isJsonArray());
        verify(request).timeout(REQUEST_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        assertTrue(String.valueOf(content.getContentType()).startsWith("application/json"));
    }

    @Test
    @SuppressWarnings("null")
    void updateCallbackUsesPutAndIncludesWebhookSecretHeader()
            throws TedeeApiException, InterruptedException, ExecutionException, TimeoutException, IOException {
        when(client.newRequest(anyString())).thenReturn(request);
        when(request.send()).thenReturn(response);
        when(response.getStatus()).thenReturn(204);

        api.updateCallback("1", "http://192.0.2.20:8080/tedee/webhook", "secret");

        verify(client).newRequest("http://192.0.2.10:80/v1.0/callback/1");
        verify(request).method(HttpMethod.PUT);
        verify(request).timeout(REQUEST_TIMEOUT_SECONDS, TimeUnit.SECONDS);

        ArgumentCaptor<Request.Content> contentCaptor = ArgumentCaptor.forClass(Request.Content.class);
        verify(request).body(contentCaptor.capture());
        JsonObject callback = JsonParser
                .parseString(Content.Source.asString(contentCaptor.getValue(), StandardCharsets.UTF_8))
                .getAsJsonObject();
        assertEquals("http://192.0.2.20:8080/tedee/webhook", callback.get("url").getAsString());
        assertEquals("POST", callback.get("method").getAsString());
        assertEquals(1, callback.getAsJsonArray("headers").size());
        assertEquals(expectedSecretHeader(), callback.getAsJsonArray("headers").get(0));
    }

    private static JsonObject expectedSecretHeader() {
        JsonObject header = new JsonObject();
        header.addProperty(TedeeBindingConstants.WEBHOOK_SECRET_HEADER, "secret");
        return header;
    }

    @SuppressWarnings("unchecked")
    private HttpFields sentHeaders() {
        ArgumentCaptor<Consumer<HttpFields.Mutable>> captor = ArgumentCaptor.forClass(Consumer.class);
        verify(request, atLeastOnce()).headers(captor.capture());
        HttpFields.Mutable fields = HttpFields.build();
        captor.getAllValues().forEach(consumer -> consumer.accept(fields));
        return fields;
    }
}

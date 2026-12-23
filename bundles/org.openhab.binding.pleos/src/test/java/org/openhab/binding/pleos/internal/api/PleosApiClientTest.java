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
package org.openhab.binding.pleos.internal.api;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jetty.client.ContentResponse;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.Request;
import org.eclipse.jetty.http.HttpHeader;
import org.eclipse.jetty.http.HttpMethod;
import org.eclipse.jetty.http.HttpStatus;
import org.junit.jupiter.api.Test;
import org.openhab.binding.pleos.internal.model.Brand;

/**
 * Unit tests for {@link PleosApiClient} error handling and parsing.
 *
 * @author Stephan Sandmann - Initial contribution
 */
@NonNullByDefault
public class PleosApiClientTest {

    private final PleosApiClient client = new PleosApiClient(new HttpClient(), "dummyClientId", "dummySecret",
            Brand.HYUNDAI);

    @Test
    public void testBuildExceptionFromStructuredError() {
        String jsonError = """
                {
                    "error": {
                        "code": "40003",
                        "message": "Token expired"
                    }
                }
                """;

        PleosApiException ex = client.buildExceptionFromErrorResponse(400, jsonError, false);
        assertEquals("40003", ex.getErrorCode());
        String msg = ex.getMessage();
        assertNotNull(msg);
        assertTrue(ex.isTokenExpiredOrInvalid());
        assertTrue(msg.contains("Token expired"));
        assertFalse(ex.isAuthError());
    }

    @Test
    public void testBuildExceptionWithDetails() {
        String jsonError = """
                {
                    "error": {
                        "code": "40001",
                        "message": "Invalid Parameter",
                        "details": [
                            { "field": "vin", "issue": "Must be 17 characters" }
                        ]
                    }
                }
                """;

        PleosApiException ex = client.buildExceptionFromErrorResponse(400, jsonError, false);
        assertEquals("40001", ex.getErrorCode());
        String msg = ex.getMessage();
        assertNotNull(msg);
        assertTrue(msg.contains("vin: Must be 17 characters"));
        assertFalse(ex.isAuthError());
        assertTrue(ex.isInvalidParameter()); // 40001 is a invalid parameter code
    }

    @Test
    public void testBuildExceptionFallbackForNonJson() {
        String rawError = "Internal Server Error";
        PleosApiException ex = client.buildExceptionFromErrorResponse(500, rawError, false);

        assertEquals("500", ex.getErrorCode());
        String msg = ex.getMessage();
        assertNotNull(msg);
        assertTrue(msg.contains("HTTP Error 500: Internal Server Error"));
        assertFalse(ex.isAuthError());
    }

    @Test
    public void testBuildExceptionLoginCallNonTemporaryErrorIsAlwaysAuthFatal() {
        String jsonError = """
                {
                    "error": {
                        "code": "40404",
                        "message": "Something went wrong"
                    }
                }
                """;

        PleosApiException ex = client.buildExceptionFromErrorResponse(400, jsonError, true);
        assertTrue(ex.isAuthError());
    }

    @Test
    public void testBuildExceptionLoginTemporaryServerErrorIsNotAuthFatal() {
        String jsonError = """
                {
                    "error": {
                        "code": "50001",
                        "message": "Internal server error",
                        "requestId": "req-12345"
                    }
                }
                """;

        PleosApiException ex = client.buildExceptionFromErrorResponse(500, jsonError, true);
        assertEquals("50001", ex.getErrorCode());
        assertFalse(ex.isAuthError());
        assertTrue(ex.isTemporaryError());
        String msg = ex.getMessage();
        assertNotNull(msg);
        assertTrue(msg.contains("req-12345"));
    }

    @Test
    public void testBuildExceptionLoginHttp502FallbackIsNotAuthFatal() {
        PleosApiException ex = client.buildExceptionFromErrorResponse(502, "Bad Gateway", true);
        assertEquals("502", ex.getErrorCode());
        assertFalse(ex.isAuthError());
    }

    @Test
    public void testBuildExceptionVehicleDataSpecificCodes() {
        String noDataJson = """
                { "error": { "code": "4045", "message": "No Data" } }
                """;
        PleosApiException noDataEx = client.buildExceptionFromErrorResponse(404, noDataJson, false);
        assertTrue(noDataEx.isNoDataAvailable());
        assertFalse(noDataEx.isAuthError());

        String unregisteredJson = """
                { "error": { "code": "4101", "message": "Unregistered Vehicle" } }
                """;
        PleosApiException unregisteredEx = client.buildExceptionFromErrorResponse(410, unregisteredJson, false);
        assertTrue(unregisteredEx.isUnregisteredVehicle());
        assertFalse(unregisteredEx.isAuthError());

        String noPermissionJson = """
                { "error": { "code": "5006", "message": "No Permission Error" } }
                """;
        PleosApiException noPermEx = client.buildExceptionFromErrorResponse(400, noPermissionJson, false);
        assertTrue(noPermEx.isPermissionDenied());
        assertFalse(noPermEx.isAuthError());

        String invalidParamJson = """
                { "error": { "code": "4002", "message": "Invalid Request Parameters" } }
                """;
        PleosApiException invalidParamEx = client.buildExceptionFromErrorResponse(400, invalidParamJson, false);
        assertTrue(invalidParamEx.isInvalidParameter());
    }

    @Test
    public void testBuildExceptionLoginInvalidParametersAndHttp429() {
        String invalidParamsLoginJson = """
                {
                    "error": {
                        "code": "40001",
                        "message": "Invalid parameters"
                    }
                }
                """;
        PleosApiException invalidLoginEx = client.buildExceptionFromErrorResponse(400, invalidParamsLoginJson, true);
        assertTrue(invalidLoginEx.isAuthError());
        assertTrue(invalidLoginEx.isInvalidParameter());

        String rateLimitJson = """
                {
                    "error": {
                        "code": "42901",
                        "message": "Too Many Requests"
                    }
                }
                """;
        PleosApiException rateLimitJsonEx = client.buildExceptionFromErrorResponse(429, rateLimitJson, true);
        assertFalse(rateLimitJsonEx.isAuthError());

        PleosApiException rateLimitFallbackEx = client.buildExceptionFromErrorResponse(429, "Too Many Requests", true);
        assertEquals("429", rateLimitFallbackEx.getErrorCode());
        assertFalse(rateLimitFallbackEx.isAuthError());
        assertTrue(rateLimitFallbackEx.isTemporaryError());
    }

    @Test
    public void testBuildExceptionVehicleAuthAndServerCodes() {
        String unauthorizedJson = """
                { "error": { "code": "401", "message": "Unauthorized" } }
                """;
        PleosApiException unauthorizedEx = client.buildExceptionFromErrorResponse(400, unauthorizedJson, false);
        assertTrue(unauthorizedEx.isAuthError());
        assertFalse(unauthorizedEx.isPermissionDenied());

        String forbiddenJson = """
                { "error": { "code": "403", "message": "Forbidden" } }
                """;
        PleosApiException forbiddenEx = client.buildExceptionFromErrorResponse(400, forbiddenJson, false);
        assertFalse(forbiddenEx.isAuthError());
        assertTrue(forbiddenEx.isPermissionDenied());

        String expiredAuthCodeJson = """
                { "error": { "code": "4009", "message": "Invalid or Expired Authorization Code" } }
                """;
        PleosApiException expiredAuthCodeEx = client.buildExceptionFromErrorResponse(400, expiredAuthCodeJson, false);
        assertTrue(expiredAuthCodeEx.isAuthError());
        assertFalse(expiredAuthCodeEx.isPermissionDenied());

        String notFoundJson = """
                { "error": { "code": "404", "message": "NotFound" } }
                """;
        PleosApiException notFoundEx = client.buildExceptionFromErrorResponse(400, notFoundJson, false);
        assertFalse(notFoundEx.isAuthError());

        String serverErrorJson = """
                { "error": { "code": "5001", "message": "Internal Server Error" } }
                """;
        PleosApiException serverErrorEx = client.buildExceptionFromErrorResponse(500, serverErrorJson, false);
        assertFalse(serverErrorEx.isAuthError());
        assertTrue(serverErrorEx.isTemporaryError());
    }

    @Test
    public void testPermissionDeniedDoesNotTriggerTokenRenewal() throws Exception {
        HttpClient httpClient = mock(HttpClient.class);
        AtomicInteger tokenRequests = new AtomicInteger();

        when(httpClient.newRequest(anyString())).thenAnswer(invocation -> {
            String url = invocation.getArgument(0);
            Request request = mock(Request.class);
            when(request.method(any(HttpMethod.class))).thenReturn(request);
            when(request.timeout(anyLong(), any(TimeUnit.class))).thenReturn(request);
            when(request.headers(any())).thenReturn(request);
            when(request.body(any())).thenReturn(request);

            ContentResponse response = mock(ContentResponse.class);
            if (url.contains("personal-token")) {
                tokenRequests.incrementAndGet();
                when(response.getStatus()).thenReturn(HttpStatus.OK_200);
                when(response.getContentAsString())
                        .thenReturn("{\"data\":{\"accessToken\":\"initial-tok\",\"expiresIn\":3600}}");
            } else {
                when(response.getStatus()).thenReturn(HttpStatus.BAD_REQUEST_400);
                when(response.getContentAsString())
                        .thenReturn("{\"error\":{\"code\":\"403\",\"message\":\"Forbidden\"}}");
            }
            when(request.send()).thenReturn(response);
            return request;
        });

        PleosApiClient testClient = new PleosApiClient(httpClient, "dummyClientId", "dummySecret", Brand.HYUNDAI);

        PleosApiException ex = assertThrows(PleosApiException.class,
                () -> testClient.sendGetRequest("/v1/vehicles/TESTVIN/freezer", String.class));
        assertTrue(ex.isPermissionDenied());
        assertEquals("403", ex.getErrorCode());
        // Only the initial authentication call should happen; 403 must NOT trigger token renewal
        assertEquals(1, tokenRequests.get());
    }

    @Test
    public void testTokenExpiredTriggersSingleTokenRenewalAndRetry() throws Exception {
        HttpClient httpClient = mock(HttpClient.class);
        AtomicInteger tokenRequests = new AtomicInteger();
        AtomicInteger dataRequests = new AtomicInteger();

        when(httpClient.newRequest(anyString())).thenAnswer(invocation -> {
            String url = invocation.getArgument(0);
            Request request = mock(Request.class);
            when(request.method(any(HttpMethod.class))).thenReturn(request);
            when(request.timeout(anyLong(), any(TimeUnit.class))).thenReturn(request);
            when(request.headers(any())).thenReturn(request);
            when(request.body(any())).thenReturn(request);

            ContentResponse response = mock(ContentResponse.class);
            if (url.contains("personal-token")) {
                int count = tokenRequests.incrementAndGet();
                when(response.getStatus()).thenReturn(HttpStatus.OK_200);
                when(response.getContentAsString())
                        .thenReturn("{\"data\":{\"accessToken\":\"tok-" + count + "\",\"expiresIn\":3600}}");
            } else {
                int attempt = dataRequests.incrementAndGet();
                if (attempt == 1) {
                    when(response.getStatus()).thenReturn(HttpStatus.BAD_REQUEST_400);
                    when(response.getContentAsString())
                            .thenReturn("{\"error\":{\"code\":\"40003\",\"message\":\"Token expired\"}}");
                } else {
                    when(response.getStatus()).thenReturn(HttpStatus.OK_200);
                    when(response.getContentAsString()).thenReturn("\"ok\"");
                }
            }
            when(request.send()).thenReturn(response);
            return request;
        });

        PleosApiClient testClient = new PleosApiClient(httpClient, "dummyClientId", "dummySecret", Brand.HYUNDAI);

        String result = testClient.sendGetRequest("/v1/vehicles/TESTVIN/driving", String.class);
        assertEquals("ok", result);
        assertEquals(2, tokenRequests.get());
        assertEquals(2, dataRequests.get());
    }

    @Test
    public void testConcurrentRequestsCoalesceInitialAndRejectedTokenRenewals() throws Exception {
        HttpClient httpClient = mock(HttpClient.class);
        AtomicInteger tokenRequests = new AtomicInteger();
        CountDownLatch bothInitialRequestsRejected = new CountDownLatch(2);

        when(httpClient.newRequest(anyString())).thenAnswer(invocation -> {
            String url = invocation.getArgument(0);
            Request request = mock(Request.class);
            Map<String, String> capturedHeaders = new java.util.concurrent.ConcurrentHashMap<>();

            when(request.method(any(HttpMethod.class))).thenReturn(request);
            when(request.timeout(anyLong(), any(TimeUnit.class))).thenReturn(request);
            when(request.headers(any())).thenAnswer(hdrInv -> {
                java.util.function.Consumer<org.eclipse.jetty.http.HttpFields.Mutable> consumer = hdrInv.getArgument(0);
                org.eclipse.jetty.http.HttpFields.Mutable fields = org.eclipse.jetty.http.HttpFields.build();
                consumer.accept(fields);
                fields.forEach(f -> capturedHeaders.put(f.getName(), f.getValue()));
                return request;
            });
            when(request.body(any())).thenReturn(request);

            when(request.send()).thenAnswer(sendInv -> {
                ContentResponse response = mock(ContentResponse.class);
                if (url.contains("personal-token")) {
                    int tokNum = tokenRequests.incrementAndGet();
                    // Slow down token endpoint slightly so concurrent callers contend on the lock
                    Thread.sleep(50);
                    when(response.getStatus()).thenReturn(HttpStatus.OK_200);
                    when(response.getContentAsString())
                            .thenReturn("{\"data\":{\"accessToken\":\"tok-" + tokNum + "\",\"expiresIn\":3600}}");
                    return response;
                }

                String auth = capturedHeaders.get(HttpHeader.AUTHORIZATION.asString());
                if ("Bearer tok-1".equals(auth)) {
                    bothInitialRequestsRejected.countDown();
                    bothInitialRequestsRejected.await(5, TimeUnit.SECONDS);
                    when(response.getStatus()).thenReturn(HttpStatus.BAD_REQUEST_400);
                    when(response.getContentAsString())
                            .thenReturn("{\"error\":{\"code\":\"40003\",\"message\":\"Token expired\"}}");
                } else {
                    when(response.getStatus()).thenReturn(HttpStatus.OK_200);
                    when(response.getContentAsString()).thenReturn("\"ok\"");
                }
                return response;
            });
            return request;
        });

        PleosApiClient testClient = new PleosApiClient(httpClient, "dummyClientId", "dummySecret", Brand.HYUNDAI);

        java.util.concurrent.ExecutorService executor = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            java.util.concurrent.Future<String> f1 = executor
                    .submit(() -> testClient.sendGetRequest("/v1/vehicles/VIN1/driving", String.class));
            java.util.concurrent.Future<String> f2 = executor
                    .submit(() -> testClient.sendGetRequest("/v1/vehicles/VIN2/driving", String.class));

            assertEquals("ok", f1.get(5, TimeUnit.SECONDS));
            assertEquals("ok", f2.get(5, TimeUnit.SECONDS));

            // 1 initial token fetch + 1 coalesced renewal after tok-1 was rejected = 2 total token requests
            assertEquals(2, tokenRequests.get());
        } finally {
            executor.shutdownNow();
        }
    }
}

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

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jetty.client.HttpClient;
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
}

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
package org.openhab.binding.worxlandroid.internal.cloud;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.util.List;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jetty.client.ContentResponse;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.Request;
import org.eclipse.jetty.http.HttpMethod;
import org.eclipse.jetty.http.HttpStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openhab.binding.worxlandroid.internal.api.WebApiException;
import org.openhab.binding.worxlandroid.internal.api.WorxApiDeserializer;
import org.openhab.binding.worxlandroid.internal.api.dto.ProductItemStatus;

import com.google.gson.JsonObject;

/**
 * Unit tests for {@link PositecApiClient}.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
class PositecApiClientTest {
    private HttpClient httpClient = mock(HttpClient.class);
    private PositecAuthService authService = mock(PositecAuthService.class);
    private PositecApiClient apiClient = new PositecApiClient(httpClient, authService, new WorxApiDeserializer());

    @BeforeEach
    void setUp() throws Exception {
        httpClient = mock(HttpClient.class);
        authService = mock(PositecAuthService.class);
        when(authService.getCloudType()).thenReturn(CloudType.WORX);
        when(authService.getValidAccessToken()).thenReturn("token-1");
        apiClient = new PositecApiClient(httpClient, authService, new WorxApiDeserializer());
    }

    private Request stubRequest(int status, String body) throws Exception {
        Request request = mock(Request.class);
        ContentResponse response = mock(ContentResponse.class);
        when(request.method(any(HttpMethod.class))).thenReturn(request);
        when(request.timeout(anyLong(), any(TimeUnit.class))).thenReturn(request);
        when(request.headers(any())).thenReturn(request);
        when(request.body(any())).thenReturn(request);
        when(request.send()).thenReturn(response);
        when(response.getStatus()).thenReturn(status);
        when(response.getContentAsString()).thenReturn(body);
        return request;
    }

    @Test
    void retriesOnceAfter401WithForceRefreshedToken() throws Exception {
        Request unauthorized = stubRequest(HttpStatus.UNAUTHORIZED_401, "{\"message\":\"Unauthorized\"}");
        Request ok = stubRequest(HttpStatus.OK_200, "[{\"id\":\"1\",\"serial_number\":\"SN1\",\"online\":true}]");
        when(httpClient.newRequest(anyString())).thenReturn(unauthorized, ok);
        when(authService.forceRefresh()).thenReturn("token-2");

        List<ProductItemStatus> items = apiClient.getProductItems();
        assertEquals(1, items.size());
        assertEquals("SN1", items.get(0).serialNumber);
        verify(authService, times(1)).forceRefresh();
    }

    @Test
    void returnsNullWhenFirmwareUpgradeEndpointReturns404() throws Exception {
        Request notFound = stubRequest(HttpStatus.NOT_FOUND_404, "{}");
        when(httpClient.newRequest(anyString())).thenReturn(notFound);

        assertNull(apiClient.getFirmwareUpgradeInfo("SN1"));
    }

    @Test
    void parsesFirmwareUpgradeInfoOn200() throws Exception {
        Request ok = stubRequest(HttpStatus.OK_200, "{\"has_ota_upgrade\":true,\"product\":{\"version\":\"3.36.0\"}}");
        when(httpClient.newRequest(anyString())).thenReturn(ok);

        JsonObject info = apiClient.getFirmwareUpgradeInfo("SN1");
        assertNotNull(info);
        assertTrue(info.get("has_ota_upgrade").getAsBoolean());
    }

    @Test
    void preservesExceptionCauseInWebApiException() {
        IllegalStateException cause = new IllegalStateException("root");
        PositecApiException ex = new PositecApiException("wrapper", cause);
        assertSame(cause, ex.getCause());
        assertInstanceOf(WebApiException.class, ex);
    }
}

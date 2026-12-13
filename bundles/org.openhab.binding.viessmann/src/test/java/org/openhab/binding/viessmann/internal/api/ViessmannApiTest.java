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
package org.openhab.binding.viessmann.internal.api;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.io.IOException;
import java.util.Properties;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jetty.client.AuthenticationStore;
import org.eclipse.jetty.client.ContentResponse;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.HttpResponseException;
import org.eclipse.jetty.client.Request;
import org.eclipse.jetty.client.Response;
import org.eclipse.jetty.http.HttpCookieStore;
import org.eclipse.jetty.http.HttpStatus;
import org.junit.jupiter.api.Test;
import org.openhab.binding.viessmann.internal.dto.oauth.TokenResponseDTO;
import org.openhab.binding.viessmann.internal.interfaces.ApiInterface;
import org.openhab.core.io.net.http.HttpUtil;

/**
 * Tests the recovery from a rejected Viessmann access token.
 *
 * @author Ronny Grun - Initial contribution
 */
@NonNullByDefault
class ViessmannApiTest {

    @Test
    void refreshesRejectedTokenBeforeItsLocalExpiry() throws Exception {
        HttpClient client = mock(HttpClient.class);
        Request refreshRequest = mock(Request.class, RETURNS_SELF);
        ContentResponse refreshResponse = mock(ContentResponse.class);
        when(client.newRequest(contains("grant_type=refresh_token"))).thenReturn(refreshRequest);
        when(refreshRequest.send()).thenReturn(refreshResponse);
        when(refreshResponse.getStatus()).thenReturn(HttpStatus.OK_200);
        when(refreshResponse.getContentAsString()).thenReturn("""
                {"access_token":"new-access-token","expires_in":3600}
                """);

        ApiInterface handler = mock(ApiInterface.class);
        ViessmannApi api = new ViessmannApi("client", client, "user", "password", "installation", "gateway", null);
        api.createOAuthClientService(handler);
        TokenResponseDTO token = new TokenResponseDTO();
        token.accessToken = "rejected-access-token";
        token.refreshToken = "refresh-token";
        api.setTokenResponseDTO(token);
        api.setTokenExpiryDate(TimeUnit.HOURS.toMillis(1));
        api.setRefreshTokenExpiryDate(TimeUnit.HOURS.toMillis(1));

        Response unauthorized = mock(Response.class);
        when(unauthorized.getStatus()).thenReturn(HttpStatus.UNAUTHORIZED_401);
        IOException failure = new IOException(
                new ExecutionException(new HttpResponseException("challenge", unauthorized)));

        try (var http = mockStatic(HttpUtil.class)) {
            http.when(() -> HttpUtil.executeUrl(eq("POST"), anyString(), any(), any(), anyString(), anyInt()))
                    .thenThrow(failure);

            assertThrows(ViessmannCommunicationException.class,
                    () -> api.setData(handler, "https://api.viessmann.com/test", "{}"));
            api.checkExpiringToken();

            Properties refreshedHeaders = new Properties();
            refreshedHeaders.putAll(api.httpHeaders);
            refreshedHeaders.setProperty("Authorization", "Bearer new-access-token");
            http.when(() -> HttpUtil.executeUrl(eq("GET"), anyString(), eq(refreshedHeaders), isNull(), isNull(),
                    anyInt())).thenReturn("{\"data\":[]}");
            assertNotNull(api.getAllFeatures(handler, "device"));

            verify(refreshRequest).send();
            http.verify(() -> HttpUtil.executeUrl(eq("POST"), anyString(), any(), any(), anyString(), anyInt()));
            TokenResponseDTO refreshed = api.getTokenResponseDTO();
            assertNotNull(refreshed);
            assertEquals("new-access-token", refreshed.accessToken);
            assertEquals("refresh-token", refreshed.refreshToken);
        }
    }

    @Test
    void keepsReplacementTokenWhenAnOlderRequestReturnsUnauthorized() throws Exception {
        ApiInterface handler = mock(ApiInterface.class);
        ViessmannApi api = new ViessmannApi("client", mock(HttpClient.class), "user", "password", "installation",
                "gateway", null);
        api.createOAuthClientService(handler);
        TokenResponseDTO oldToken = new TokenResponseDTO();
        oldToken.accessToken = "old-access-token";
        api.setTokenResponseDTO(oldToken);
        api.setTokenExpiryDate(TimeUnit.HOURS.toMillis(1));

        TokenResponseDTO replacement = new TokenResponseDTO();
        replacement.accessToken = "replacement-access-token";
        Response unauthorized = mock(Response.class);
        when(unauthorized.getStatus()).thenReturn(HttpStatus.UNAUTHORIZED_401);
        IOException failure = new IOException(new HttpResponseException("unauthorized", unauthorized));

        try (var http = mockStatic(HttpUtil.class)) {
            http.when(() -> HttpUtil.executeUrl(eq("POST"), anyString(), any(), any(), anyString(), anyInt()))
                    .thenAnswer(call -> {
                        Properties headers = call.getArgument(2);
                        assertEquals("Bearer old-access-token", headers.getProperty("Authorization"));
                        api.setTokenResponseDTO(replacement);
                        api.setTokenExpiryDate(TimeUnit.HOURS.toMillis(1));
                        throw failure;
                    });

            assertThrows(ViessmannCommunicationException.class,
                    () -> api.setData(handler, "https://api.viessmann.com/test", "{}"));

            assertSame(replacement, api.getTokenResponseDTO());
            assertTrue(api.getTokenExpiryDate() > System.currentTimeMillis());
        }
    }

    @Test
    void startsFreshAuthorizationAfterRefreshTokenIsRejected() throws Exception {
        HttpClient client = mock(HttpClient.class);
        AuthenticationStore authenticationStore = mock(AuthenticationStore.class);
        when(client.getAuthenticationStore()).thenReturn(authenticationStore);
        HttpCookieStore cookieStore = mock(HttpCookieStore.class);
        when(client.getHttpCookieStore()).thenReturn(cookieStore);
        stubRequest(client, "grant_type=refresh_token", HttpStatus.BAD_REQUEST_400, """
                {"error":"invalid_grant"}
                """);
        stubRequest(client, "response_type=code", HttpStatus.OK_200, """
                {"code":"new-code"}
                """);
        stubRequest(client, "grant_type=authorization_code", HttpStatus.OK_200, """
                {"access_token":"new-access-token","refresh_token":"new-refresh-token","expires_in":3600}
                """);

        ApiInterface handler = mock(ApiInterface.class);
        ViessmannApi api = new ViessmannApi("client", client, "user", "password", "installation", "gateway",
                "http://localhost:8080");
        api.createOAuthClientService(handler);
        TokenResponseDTO token = new TokenResponseDTO();
        token.accessToken = "expired-access-token";
        token.refreshToken = "rejected-refresh-token";
        api.setTokenResponseDTO(token);
        api.setTokenExpiryDate(0);
        api.setRefreshTokenExpiryDate(TimeUnit.HOURS.toMillis(1));

        api.checkExpiringToken();
        assertNull(api.getTokenResponseDTO());

        assertTrue(api.doAuthorize());
        TokenResponseDTO replacement = api.getTokenResponseDTO();
        assertNotNull(replacement);
        assertEquals("new-access-token", replacement.accessToken);
        assertEquals("new-refresh-token", replacement.refreshToken);
        verify(client).newRequest(contains("refresh_token=rejected-refresh-token"));
        verify(client).newRequest(contains("response_type=code"));
        verify(client).newRequest(endsWith("&code=new-code"));
    }

    private void stubRequest(HttpClient client, String query, int status, String body) throws Exception {
        Request request = mock(Request.class, RETURNS_SELF);
        ContentResponse response = mock(ContentResponse.class);
        when(response.getStatus()).thenReturn(status);
        when(response.getContentAsString()).thenReturn(body);
        when(request.send()).thenReturn(response);
        when(client.newRequest(contains(query))).thenReturn(request);
    }

    @Test
    void doesNotClassifyNetworkAndProxyErrorsAsTokenRejections() {
        Response proxyChallenge = mock(Response.class);
        when(proxyChallenge.getStatus()).thenReturn(HttpStatus.PROXY_AUTHENTICATION_REQUIRED_407);
        assertFalse(ViessmannApi.isUnauthorized(
                new IOException(new ExecutionException(new HttpResponseException("proxy challenge", proxyChallenge)))));
        assertFalse(ViessmannApi.isUnauthorized(new IOException("Connection reset")));
    }
}

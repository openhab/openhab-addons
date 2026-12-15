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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jetty.client.AuthenticationStore;
import org.eclipse.jetty.client.ContentResponse;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.Request;
import org.eclipse.jetty.http.HttpCookieStore;
import org.eclipse.jetty.http.HttpStatus;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.openhab.binding.viessmann.internal.dto.oauth.TokenResponseDTO;
import org.openhab.binding.viessmann.internal.interfaces.ApiInterface;

import com.google.gson.Gson;

/**
 * Tests recovery from a failed OAuth authorization-code exchange.
 *
 * @author Ronny Grun - Initial contribution
 */
@NonNullByDefault
class ViessmannAuthTest {
    @ParameterizedTest
    @ValueSource(strings = { "{", "{\"error\":\"invalid_grant\"}" })
    void startsFreshAuthorizationAfterUnusableTokenResponse(String failedResponse) throws Exception {
        ViessmannApi api = mock(ViessmannApi.class);
        when(api.getGson()).thenReturn(new Gson());
        HttpClient client = mock(HttpClient.class);
        AuthenticationStore authenticationStore = mock(AuthenticationStore.class);
        when(client.getAuthenticationStore()).thenReturn(authenticationStore);
        HttpCookieStore cookieStore = mock(HttpCookieStore.class);
        when(client.getHttpCookieStore()).thenReturn(cookieStore);

        Request authorizeRequest = mock(Request.class, RETURNS_SELF);
        Request tokenRequest = mock(Request.class, RETURNS_SELF);
        when(client.newRequest(contains("response_type=code"))).thenReturn(authorizeRequest);
        when(client.newRequest(contains("grant_type=authorization_code"))).thenReturn(tokenRequest);
        ContentResponse firstCode = response(HttpStatus.OK_200, "{\"code\":\"first-code\"}");
        ContentResponse secondCode = response(HttpStatus.OK_200, "{\"code\":\"second-code\"}");
        ContentResponse failedToken = response(HttpStatus.OK_200, failedResponse);
        ContentResponse validToken = response(HttpStatus.OK_200,
                "{\"access_token\":\"access\",\"refresh_token\":\"refresh\",\"expires_in\":3600}");
        when(authorizeRequest.send()).thenReturn(firstCode, secondCode);
        when(tokenRequest.send()).thenReturn(failedToken, validToken);

        ViessmannAuth auth = new ViessmannAuth(api, mock(ApiInterface.class), "client", client, "user", "password",
                "http://localhost:8080");

        assertEquals(ViessmannAuthState.NEED_AUTH, auth.doAuthorization());
        verify(api, never()).setTokenResponseDTO(any(TokenResponseDTO.class));

        assertEquals(ViessmannAuthState.COMPLETE, auth.doAuthorization());
        verify(client, times(2)).newRequest(contains("response_type=code"));
        verify(client).newRequest(endsWith("&code=first-code"));
        verify(client).newRequest(endsWith("&code=second-code"));
        verify(api).setTokenExpiryDate(3_600_000L);
    }

    private ContentResponse response(int status, String body) {
        ContentResponse response = mock(ContentResponse.class);
        when(response.getStatus()).thenReturn(status);
        when(response.getContentAsString()).thenReturn(body);
        return response;
    }
}

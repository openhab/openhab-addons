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
package org.openhab.binding.xsense.internal.api;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.concurrent.TimeoutException;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jetty.client.ContentResponse;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.Request;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

@NonNullByDefault
public class XSenseApiClientTest {

    private static final byte[] SECRET = "secret".getBytes(StandardCharsets.UTF_8);
    private static final String CLIENT_INFO_OK = """
            {"reCode":200,"reData":{"clientId":"cid","clientSecret":"AAECA215c2VjcmV0/w==",
             "cgtRegion":"us-east-1","userPoolId":"us-east-1_pool"}}
            """;

    private final HttpClient httpClient = mock(HttpClient.class);
    private final Request request = mock(Request.class, RETURNS_SELF);
    private final XSenseApiClient client = new XSenseApiClient(httpClient);

    @BeforeEach
    public void setUp() {
        when(httpClient.newRequest(anyString())).thenReturn(request);
    }

    private static ContentResponse response(int status, String content) {
        ContentResponse response = mock(ContentResponse.class);
        when(response.getStatus()).thenReturn(status);
        when(response.getContentAsString()).thenReturn(content);
        return response;
    }

    private XSenseApiException loginFailure() {
        return assertThrows(XSenseApiException.class, () -> client.login("user@example.com", "pw"));
    }

    @Test
    public void loginWithRejectedCredentialsIsAuthenticationFailure() throws Exception {
        ContentResponse cognitoError = response(400,
                "{\"__type\":\"NotAuthorizedException\",\"message\":\"Incorrect username or password.\"}");
        ContentResponse clientInfo = response(200, CLIENT_INFO_OK);
        when(request.send()).thenReturn(clientInfo, cognitoError);

        XSenseApiException e = loginFailure();
        assertTrue(e.isAuthenticationFailure());
        assertFalse(client.isLoggedIn());
    }

    @Test
    public void loginWithOtherCognitoErrorIsNoAuthenticationFailure() throws Exception {
        ContentResponse cognitoError = response(400,
                "{\"__type\":\"TooManyRequestsException\",\"message\":\"Rate exceeded\"}");
        ContentResponse clientInfo = response(200, CLIENT_INFO_OK);
        when(request.send()).thenReturn(clientInfo, cognitoError);

        assertFalse(loginFailure().isAuthenticationFailure());
    }

    @Test
    public void sessionExpiredErrorCodeIsAuthenticationFailure() throws Exception {
        ContentResponse response = response(200, "{\"reCode\":500,\"errCode\":\"10000020\",\"reMsg\":\"x\"}");
        when(request.send()).thenReturn(response);

        assertTrue(loginFailure().isAuthenticationFailure());
    }

    @Test
    public void otherApiErrorIsNoAuthenticationFailure() throws Exception {
        ContentResponse response = response(200, "{\"reCode\":500,\"errCode\":\"99999999\",\"reMsg\":\"x\"}");
        when(request.send()).thenReturn(response);

        assertFalse(loginFailure().isAuthenticationFailure());
    }

    @Test
    public void httpErrorWithoutCognitoBodyIsNoAuthenticationFailure() throws Exception {
        ContentResponse response = response(503, "<html>Service Unavailable</html>");
        when(request.send()).thenReturn(response);

        XSenseApiException e = loginFailure();
        assertFalse(e.isAuthenticationFailure());
        assertTrue(String.valueOf(e.getMessage()).contains("503"));
    }

    @Test
    public void timeoutIsNoAuthenticationFailure() throws Exception {
        when(request.send()).thenThrow(new TimeoutException());

        assertFalse(loginFailure().isAuthenticationFailure());
    }

    @Test
    public void incompleteClientInfoFailsLogin() throws Exception {
        ContentResponse response = response(200, "{\"reCode\":200,\"reData\":{\"clientId\":\"cid\"}}");
        when(request.send()).thenReturn(response);

        assertFalse(loginFailure().isAuthenticationFailure());
    }

    @Test
    public void unparsableResponseFailsLogin() throws Exception {
        ContentResponse response = response(200, "not json");
        when(request.send()).thenReturn(response);

        assertFalse(loginFailure().isAuthenticationFailure());
    }

    @Test
    public void apiCallWithoutLoginIsAuthenticationFailureWithoutRequest() throws Exception {
        XSenseApiException e = assertThrows(XSenseApiException.class, client::getHouses);
        assertTrue(e.isAuthenticationFailure());
        verify(request, never()).send();
    }

    @Test
    public void calculateMacHashesParameterValuesInOrderWithSecret() throws Exception {
        LinkedHashMap<String, String> params = new LinkedHashMap<>();
        params.put("a", "1");
        params.put("b", "2");
        // MD5("12" + "secret")
        assertEquals("f71fdbb0a8d84142eb57a95ed0474f9f", XSenseApiClient.calculateMac(params, SECRET));
    }

    @Test
    public void calculateMacOfEmptyParamsHashesSecretOnly() throws Exception {
        String mac = XSenseApiClient.calculateMac(new LinkedHashMap<>(), SECRET);
        assertEquals(32, mac.length());
        assertNotEquals(XSenseApiClient.calculateMac(new LinkedHashMap<>(), "other".getBytes(StandardCharsets.UTF_8)),
                mac);
    }

    @Test
    public void decodeClientSecretStripsGarbageBytes() throws Exception {
        // 4 leading garbage bytes + "mysecret" + 1 trailing garbage byte
        byte[] secret = XSenseApiClient.decodeClientSecret("AAECA215c2VjcmV0/w==");
        assertEquals("mysecret", new String(secret, StandardCharsets.UTF_8));
    }

    @Test
    public void decodeClientSecretTooShortThrows() {
        String encoded = Base64.getEncoder().encodeToString(new byte[5]);
        assertThrows(XSenseApiException.class, () -> XSenseApiClient.decodeClientSecret(encoded));
    }

    @Test
    public void decodeClientSecretInvalidBase64Throws() {
        assertThrows(XSenseApiException.class, () -> XSenseApiClient.decodeClientSecret("not-base64!!"));
    }
}

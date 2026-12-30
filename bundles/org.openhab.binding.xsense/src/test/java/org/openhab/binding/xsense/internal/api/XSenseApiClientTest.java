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
import static org.openhab.binding.xsense.internal.api.CloudResponses.*;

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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Tests for {@link XSenseApiClient}.
 *
 * @author Markus Michels - Initial contribution
 */
@NonNullByDefault
public class XSenseApiClientTest {

    private static final byte[] SECRET = "secret".getBytes(StandardCharsets.UTF_8);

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

    private void loginAndReceive(String apiResponse) throws Exception {
        ContentResponse clientInfo = response(200, CLIENT_INFO_OK);
        ContentResponse challenge = response(200, CHALLENGE_OK);
        ContentResponse tokens = response(200, authenticationResult("token", "refresh", "3600"));
        ContentResponse inventory = response(200, apiResponse);
        when(request.send()).thenReturn(clientInfo, challenge, tokens, inventory);
        client.login("user@example.com", "pw");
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

    /**
     * Malformed authentication results must fail with a controlled error instead of an unchecked
     * exception, and must not be reported as wrong credentials.
     */
    @ParameterizedTest
    @ValueSource(strings = { //
            "{\"ExpiresIn\":3600}", //
            "{\"AccessToken\":null,\"ExpiresIn\":3600}", //
            "{\"AccessToken\":\"\",\"ExpiresIn\":3600}", //
            "{\"AccessToken\":\"token\",\"ExpiresIn\":\"soon\"}", //
            "{\"AccessToken\":\"token\",\"ExpiresIn\":true}", //
            "{\"AccessToken\":\"token\",\"ExpiresIn\":0}", //
            "{\"AccessToken\":\"token\",\"ExpiresIn\":-1}" })
    public void malformedAuthenticationResultFailsLogin(String authenticationResult) throws Exception {
        ContentResponse clientInfo = response(200, CLIENT_INFO_OK);
        ContentResponse challenge = response(200, CHALLENGE_OK);
        ContentResponse result = response(200, "{\"AuthenticationResult\":" + authenticationResult + "}");
        when(request.send()).thenReturn(clientInfo, challenge, result);

        assertFalse(loginFailure().isAuthenticationFailure());
        assertFalse(client.isLoggedIn());
    }

    @Test
    public void tooLargeTokenValidityIsLimitedAndLoginSucceeds() throws Exception {
        ContentResponse clientInfo = response(200, CLIENT_INFO_OK);
        ContentResponse challenge = response(200, CHALLENGE_OK);
        ContentResponse tokens = response(200, authenticationResult("token", "refresh", "9223372036854775807"));
        ContentResponse houses = response(200, apiResponse("[]"));
        when(request.send()).thenReturn(clientInfo, challenge, tokens, houses);

        client.login("user@example.com", "pw");

        assertTrue(client.isLoggedIn());
        assertTrue(client.getHouses().isEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings = { //
            "{\"__type\":null,\"message\":\"x\"}", //
            "{\"__type\":{},\"message\":\"x\"}", //
            "{\"__type\":[],\"message\":\"x\"}", //
            "{\"__type\":\"TooManyRequestsException\",\"message\":null}", //
            "{\"__type\":\"TooManyRequestsException\",\"message\":{}}" })
    public void malformedCognitoErrorIsNoAuthenticationFailure(String error) throws Exception {
        ContentResponse clientInfo = response(200, CLIENT_INFO_OK);
        ContentResponse cognitoError = response(400, error);
        when(request.send()).thenReturn(clientInfo, cognitoError);

        assertFalse(loginFailure().isAuthenticationFailure());
    }

    @Test
    public void rejectedCredentialsWithoutMessageAreAuthenticationFailure() throws Exception {
        ContentResponse clientInfo = response(200, CLIENT_INFO_OK);
        ContentResponse cognitoError = response(400, "{\"__type\":\"NotAuthorizedException\",\"message\":null}");
        when(request.send()).thenReturn(clientInfo, cognitoError);

        assertTrue(loginFailure().isAuthenticationFailure());
    }

    @ParameterizedTest
    @ValueSource(strings = { "", "-1", "us east-1", "evil.example/" })
    public void invalidRegionFailsLoginBeforeCognitoIsContacted(String region) throws Exception {
        ContentResponse clientInfo = response(200, CLIENT_INFO_OK.replace("\"us-east-1\"", "\"" + region + "\""));
        when(request.send()).thenReturn(clientInfo);

        assertFalse(loginFailure().isAuthenticationFailure());
        verify(request, times(1)).send();
    }

    @Test
    public void missingHouseListIsRejected() throws Exception {
        loginAndReceive(apiResponse("null"));

        assertFalse(assertThrows(XSenseApiException.class, client::getHouses).isAuthenticationFailure());
    }

    @Test
    public void nullHouseIsRejected() throws Exception {
        loginAndReceive(apiResponse("[{\"houseId\":\"h1\"},null]"));

        assertFalse(assertThrows(XSenseApiException.class, client::getHouses).isAuthenticationFailure());
    }

    @ParameterizedTest
    @ValueSource(strings = { //
            "{\"stations\":[null]}", //
            "{\"stations\":[{\"stationSn\":\"s1\"},null]}", //
            "{\"stations\":[{\"stationSn\":\"s1\",\"devices\":[{\"deviceSn\":\"d1\"},null]}]}" })
    public void nullStationOrDeviceIsRejected(String stations) throws Exception {
        loginAndReceive(apiResponse(stations));

        assertFalse(assertThrows(XSenseApiException.class, () -> client.getStations("h1")).isAuthenticationFailure());
    }

    @Test
    public void stationWithoutDevicesIsAccepted() throws Exception {
        loginAndReceive(apiResponse("{\"stations\":[{\"stationSn\":\"s1\"}]}"));

        assertNotNull(client.getStations("h1").stations);
    }

    @Test
    public void failedTokenRefreshKeepsSessionAndNextCallRecovers() throws Exception {
        ContentResponse clientInfo = response(200, CLIENT_INFO_OK);
        ContentResponse challenge = response(200, CHALLENGE_OK);
        // Within the expiry margin right away, so the next API call has to refresh the token
        ContentResponse expiringToken = response(200, authenticationResult("token-1", "refresh-1", "60"));
        ContentResponse invalidRefresh = response(200, authenticationResult("token-2", "refresh-2", "\"soon\""));
        ContentResponse validRefresh = response(200, authenticationResult("token-3", "refresh-3", "3600"));
        ContentResponse houses = response(200, apiResponse("[{\"houseId\":\"h1\"}]"));
        when(request.send()).thenReturn(clientInfo, challenge, expiringToken, //
                invalidRefresh, challenge, invalidRefresh, // refresh and the fallback login both fail
                validRefresh, houses);
        client.login("user@example.com", "pw");

        XSenseApiException e = assertThrows(XSenseApiException.class, client::getHouses);
        assertFalse(e.isAuthenticationFailure());
        assertTrue(client.isLoggedIn());

        assertEquals(1, client.getHouses().size());
        // 3 requests for the login, 3 for the failed refresh, 2 for the successful refresh and the API call
        verify(request, times(8)).send();
    }

    @Test
    public void redirectIsAnErrorAndNotFollowed() throws Exception {
        ContentResponse redirect = response(302, "");
        when(request.send()).thenReturn(redirect);

        assertFalse(loginFailure().isAuthenticationFailure());
        verify(request).followRedirects(false);
        verify(request, times(1)).send();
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

    @Test
    public void failedLoginDropsThePreviousSession() throws Exception {
        ContentResponse clientInfo = response(200, CLIENT_INFO_OK);
        ContentResponse challenge = response(200, CHALLENGE_OK);
        ContentResponse tokens = response(200, authenticationResult("token", "refresh", "3600"));
        ContentResponse unavailable = response(503, "");
        when(request.send()).thenReturn(clientInfo, challenge, tokens, unavailable);
        client.login("user@example.com", "pw");
        assertTrue(client.isLoggedIn());

        loginFailure();

        assertFalse(client.isLoggedIn());
    }
}

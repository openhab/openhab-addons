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

import java.io.EOFException;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Pattern;

import javax.net.ssl.SSLException;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.ContentResponse;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.StringRequestContent;
import org.eclipse.jetty.http.HttpHeader;
import org.eclipse.jetty.http.HttpMethod;
import org.openhab.binding.xsense.internal.api.dto.XSenseApiDto.ApiResponse;
import org.openhab.binding.xsense.internal.api.dto.XSenseApiDto.ClientInfo;
import org.openhab.binding.xsense.internal.api.dto.XSenseApiDto.House;
import org.openhab.binding.xsense.internal.api.dto.XSenseApiDto.Station;
import org.openhab.binding.xsense.internal.api.dto.XSenseApiDto.StationList;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.gson.JsonSyntaxException;
import com.google.gson.reflect.TypeToken;

/**
 * The {@link XSenseApiClient} implements the X-Sense cloud API: Cognito SRP login, token refresh
 * and the bizCode based application REST API.
 *
 * The protocol has been decoded by the python-xsense and Home Assistant X-Sense projects, see
 * https://github.com/theosnel/python-xsense and https://github.com/Jarnsen/ha-xsense-component_test.
 *
 * @author Markus Michels - Initial contribution
 */
@NonNullByDefault
public class XSenseApiClient {
    private static final String API_URL = "https://api.x-sense-iot.com/app";
    private static final String COGNITO_URL_FORMAT = "https://cognito-idp.%s.amazonaws.com/";
    private static final String COGNITO_TARGET_PREFIX = "AWSCognitoIdentityProviderService.";
    private static final String COGNITO_CONTENT_TYPE = "application/x-amz-json-1.1";

    // The region becomes part of the host name the login is sent to
    private static final Pattern REGION_PATTERN = Pattern.compile("[a-z0-9]+(-[a-z0-9]+)*");

    private static final String CLIENT_TYPE_ANDROID = "2";
    private static final String APP_VERSION = "v1.36.0_20260130";
    private static final String APP_CODE = "1360";
    // Fixed integrity hash accepted for unauthenticated requests
    private static final String UNAUTH_MAC = "abcdefg";

    private static final String BIZCODE_CLIENT_INFO = "101001";
    private static final String BIZCODE_QUERY_HOUSES = "102007";
    private static final String BIZCODE_QUERY_STATIONS = "103007";

    // errCode values indicating an expired/invalid session
    private static final Set<String> SESSION_EXPIRED_ERRORS = Set.of("10000008", "10000020");

    private static final int REQUEST_TIMEOUT_SEC = 15;
    private static final long TOKEN_EXPIRY_MARGIN_SEC = 60;
    private static final long TOKEN_VALIDITY_DEFAULT_SEC = 3600;
    // Cognito limits the validity of access tokens to one day
    private static final long TOKEN_VALIDITY_MAX_SEC = 86400;

    private final Logger logger = LoggerFactory.getLogger(XSenseApiClient.class);
    private final HttpClient httpClient;
    private final Gson gson = new Gson();
    private final Object sessionLock = new Object();

    // Cognito app client information (bizCode 101001)
    private @Nullable String cognitoClientId;
    private @Nullable String cognitoRegion;
    private @Nullable String userPoolId;
    private byte[] clientSecret = new byte[0];

    // Session state, guarded by sessionLock; accessToken is additionally volatile so that
    // isLoggedIn() never blocks on a login/refresh in progress
    private String email = "";
    private String password = "";
    // Internal Cognito user name (USER_ID_FOR_SRP), required for the refresh token SECRET_HASH
    private @Nullable String cognitoUsername;
    private volatile @Nullable String accessToken;
    private @Nullable String refreshToken;
    private Instant accessTokenExpiry = Instant.MIN;

    public XSenseApiClient(HttpClient httpClient) {
        this.httpClient = httpClient;
    }

    /**
     * Performs a full login: fetch the Cognito client information and run the SRP authentication flow.
     * A previous session is dropped first, so it cannot be used any longer when the login fails.
     */
    public void login(String email, String password) throws XSenseApiException {
        synchronized (sessionLock) {
            clearSession();
            this.email = email;
            this.password = password;
            fetchClientInfo();
            srpLogin();
        }
    }

    /**
     * Drops the session after it has been rejected by the cloud, a new {@link #login} is required.
     */
    public void logout() {
        synchronized (sessionLock) {
            clearSession();
        }
    }

    private void clearSession() {
        accessToken = null;
        refreshToken = null;
        cognitoUsername = null;
        accessTokenExpiry = Instant.MIN;
    }

    public boolean isLoggedIn() {
        return accessToken != null;
    }

    /**
     * Returns all houses of the account.
     */
    public List<House> getHouses() throws XSenseApiException {
        JsonElement data = apiCall(BIZCODE_QUERY_HOUSES, orderedParams("utctimestamp", "0"));
        List<House> houses = fromJson(data, TypeToken.getParameterized(List.class, House.class).getType());
        if (houses == null) {
            // An account without houses reports an empty list, so this is no proof that all houses have been removed
            throw new XSenseApiException("API response contains no house list");
        }
        requireNoNullEntries(houses, "house");
        return houses;
    }

    /**
     * Returns the base stations of a house including their attached devices.
     */
    public StationList getStations(String houseId) throws XSenseApiException {
        JsonElement data = apiCall(BIZCODE_QUERY_STATIONS, orderedParams("houseId", houseId, "utctimestamp", "0"));
        StationList stations = fromJson(data, StationList.class);
        if (stations == null) {
            return new StationList();
        }
        List<Station> stationList = stations.stations;
        requireNoNullEntries(stationList, "station");
        if (stationList != null) {
            for (Station station : stationList) {
                requireNoNullEntries(station.devices, "device");
            }
        }
        return stations;
    }

    /**
     * Gson accepts null as a list entry, which callers iterating over the inventory don't expect.
     */
    private static void requireNoNullEntries(@Nullable List<?> list, String name) throws XSenseApiException {
        if (list != null && list.stream().anyMatch(Objects::isNull)) {
            throw new XSenseApiException("API response contains an empty " + name + " entry");
        }
    }

    private void fetchClientInfo() throws XSenseApiException {
        JsonElement data = unauthenticatedApiCall(BIZCODE_CLIENT_INFO, new LinkedHashMap<>());
        ClientInfo info = fromJson(data, ClientInfo.class);
        String clientId = info != null ? info.clientId : null;
        String encodedSecret = info != null ? info.clientSecret : null;
        String region = info != null ? info.cgtRegion : null;
        String poolId = info != null ? info.userPoolId : null;
        if (info == null || clientId == null || encodedSecret == null || region == null || poolId == null) {
            throw new XSenseApiException("Incomplete client info response (bizCode 101001)");
        }
        if (!REGION_PATTERN.matcher(region).matches()) {
            throw new XSenseApiException("Client info response contains an invalid region");
        }
        cognitoClientId = clientId;
        clientSecret = decodeClientSecret(encodedSecret);
        cognitoRegion = region;
        userPoolId = poolId;
    }

    private JsonElement apiCall(String bizCode, LinkedHashMap<String, String> params) throws XSenseApiException {
        String token;
        String mac;
        synchronized (sessionLock) {
            ensureFreshToken();
            token = accessToken;
            mac = calculateMac(params, clientSecret);
        }
        if (token == null) {
            throw new XSenseApiException("Not logged in", true);
        }
        return executeApiCall(bizCode, params, mac, token);
    }

    private JsonElement unauthenticatedApiCall(String bizCode, LinkedHashMap<String, String> params)
            throws XSenseApiException {
        return executeApiCall(bizCode, params, UNAUTH_MAC, null);
    }

    private JsonElement executeApiCall(String bizCode, LinkedHashMap<String, String> params, String mac,
            @Nullable String authToken) throws XSenseApiException {
        JsonObject body = new JsonObject();
        params.forEach(body::addProperty);
        body.addProperty("clientType", CLIENT_TYPE_ANDROID);
        body.addProperty("mac", mac);
        body.addProperty("appVersion", APP_VERSION);
        body.addProperty("bizCode", bizCode);
        body.addProperty("appCode", APP_CODE);

        String responseBody = httpPost(API_URL, body.toString(), "application/json", authToken, Map.of());

        ApiResponse response = fromJson(responseBody, ApiResponse.class);
        Integer reCode = response != null ? response.reCode : null;
        if (response == null || reCode == null) {
            throw new XSenseApiException("Unparsable API response for bizCode " + bizCode);
        }
        if (reCode != 200) {
            String errCode = response.errCode;
            boolean expired = errCode != null && SESSION_EXPIRED_ERRORS.contains(errCode);
            throw new XSenseApiException(
                    "API error for bizCode " + bizCode + ": " + reCode + "/" + errCode + " " + response.reMsg, expired);
        }
        JsonElement reData = response.reData;
        return reData != null ? reData : new JsonObject();
    }

    /**
     * Calculates the request integrity hash: MD5 over the concatenated parameter values
     * (in request order) followed by the client secret.
     */
    static String calculateMac(LinkedHashMap<String, String> params, byte[] clientSecret) throws XSenseApiException {
        try {
            MessageDigest md5 = MessageDigest.getInstance("MD5");
            md5.update(String.join("", params.values()).getBytes(StandardCharsets.UTF_8));
            md5.update(clientSecret);
            return HexFormat.of().formatHex(md5.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new XSenseApiException("MD5 not available", e);
        }
    }

    /**
     * The client secret is delivered base64 encoded with 4 leading and 1 trailing garbage byte.
     */
    static byte[] decodeClientSecret(String encoded) throws XSenseApiException {
        byte[] decoded;
        try {
            decoded = Base64.getDecoder().decode(encoded);
        } catch (IllegalArgumentException e) {
            throw new XSenseApiException("Unable to decode client secret", e);
        }
        if (decoded.length <= 5) {
            throw new XSenseApiException("Unexpected client secret length: " + decoded.length);
        }
        return Arrays.copyOfRange(decoded, 4, decoded.length - 1);
    }

    private void srpLogin() throws XSenseApiException {
        String clientId = cognitoClientId;
        String poolId = userPoolId;
        if (clientId == null || poolId == null) {
            throw new XSenseApiException("Cognito client info not initialized");
        }

        XSenseCognitoSrp srp = new XSenseCognitoSrp(poolId, clientId, clientSecret);

        JsonObject initRequest = new JsonObject();
        initRequest.addProperty("AuthFlow", "USER_SRP_AUTH");
        initRequest.addProperty("ClientId", clientId);
        initRequest.add("AuthParameters", gson.toJsonTree(srp.getAuthParameters(email)));
        JsonObject initResponse = cognitoCall("InitiateAuth", initRequest);

        JsonObject challengeParameters = getAsJsonObject(initResponse, "ChallengeParameters");
        Map<String, String> challenge = new HashMap<>();
        for (String key : challengeParameters.keySet()) {
            JsonElement value = challengeParameters.get(key);
            if (value != null && value.isJsonPrimitive()) {
                challenge.put(key, value.getAsString());
            }
        }
        String userIdForSrp = challenge.get(XSenseCognitoSrp.PARAM_USER_ID_FOR_SRP);
        if (userIdForSrp != null) {
            cognitoUsername = userIdForSrp;
        }

        JsonObject challengeRequest = new JsonObject();
        challengeRequest.addProperty("ChallengeName", "PASSWORD_VERIFIER");
        challengeRequest.addProperty("ClientId", clientId);
        challengeRequest.add("ChallengeResponses", gson.toJsonTree(srp.processChallenge(challenge, password)));
        JsonObject challengeResponse = cognitoCall("RespondToAuthChallenge", challengeRequest);

        parseAuthenticationResult(getAsJsonObject(challengeResponse, "AuthenticationResult"));
        logger.debug("X-Sense login successful for {}", XSenseDtoUtil.maskEmail(email));
    }

    /**
     * Refreshes the access token when it is about to expire; falls back to a full re-login when
     * the refresh token has been invalidated. Must be called while holding sessionLock.
     */
    private void ensureFreshToken() throws XSenseApiException {
        if (accessToken == null) {
            throw new XSenseApiException("Not logged in", true);
        }
        if (Instant.now().isBefore(accessTokenExpiry.minusSeconds(TOKEN_EXPIRY_MARGIN_SEC))) {
            return;
        }
        String clientId = cognitoClientId;
        String refresh = refreshToken;
        if (clientId == null || refresh == null) {
            srpLogin();
            return;
        }
        try {
            String userName = cognitoUsername;
            JsonObject authParameters = new JsonObject();
            authParameters.addProperty("REFRESH_TOKEN", refresh);
            authParameters.addProperty("SECRET_HASH",
                    XSenseCognitoSrp.secretHash(clientSecret, userName != null ? userName : email, clientId));
            JsonObject request = new JsonObject();
            request.addProperty("AuthFlow", "REFRESH_TOKEN_AUTH");
            request.addProperty("ClientId", clientId);
            request.add("AuthParameters", authParameters);
            request.add("UserContextData", new JsonObject());
            JsonObject response = cognitoCall("InitiateAuth", request);
            parseAuthenticationResult(getAsJsonObject(response, "AuthenticationResult"));
            logger.debug("X-Sense access token refreshed");
        } catch (XSenseApiException e) {
            logger.debug("Token refresh failed ({}), performing full login", e.getMessage());
            srpLogin();
        }
    }

    /**
     * Takes over a new session. The result is validated completely before the first field is
     * assigned, so a malformed response leaves the previous session untouched. It is not reported as
     * authentication failure: the credentials were accepted, so a later retry can succeed.
     */
    private void parseAuthenticationResult(JsonObject result) throws XSenseApiException {
        JsonElement token = result.get("AccessToken");
        if (token == null || !token.isJsonPrimitive() || token.getAsString().isBlank()) {
            throw new XSenseApiException("Cognito response misses AccessToken");
        }
        long validity = tokenValidity(result.get("ExpiresIn"));
        accessToken = token.getAsString();
        JsonElement refresh = result.get("RefreshToken");
        if (refresh != null && refresh.isJsonPrimitive()) {
            refreshToken = refresh.getAsString();
        }
        accessTokenExpiry = Instant.now().plusSeconds(validity);
    }

    private static long tokenValidity(@Nullable JsonElement expiresIn) throws XSenseApiException {
        if (expiresIn == null || !expiresIn.isJsonPrimitive()) {
            return TOKEN_VALIDITY_DEFAULT_SEC;
        }
        long seconds;
        try {
            seconds = expiresIn.getAsLong();
        } catch (NumberFormatException e) {
            throw new XSenseApiException("Cognito response contains an invalid ExpiresIn", e);
        }
        if (seconds <= 0) {
            throw new XSenseApiException("Cognito response contains an ExpiresIn out of range: " + seconds);
        }
        return Math.min(seconds, TOKEN_VALIDITY_MAX_SEC);
    }

    private JsonObject cognitoCall(String target, JsonObject request) throws XSenseApiException {
        String region = cognitoRegion;
        if (region == null) {
            throw new XSenseApiException("Cognito client info not initialized");
        }
        String url = String.format(COGNITO_URL_FORMAT, region);
        String responseBody = httpPost(url, request.toString(), COGNITO_CONTENT_TYPE, null,
                Map.of("X-Amz-Target", COGNITO_TARGET_PREFIX + target));
        JsonObject response = fromJson(responseBody, JsonObject.class);
        if (response == null) {
            throw new XSenseApiException("Unparsable Cognito response for " + target);
        }
        JsonElement type = response.get("__type");
        if (type != null) {
            if (!type.isJsonPrimitive()) {
                throw new XSenseApiException("Cognito error without a valid type for " + target);
            }
            // The message is informational only, the type alone decides about the authentication failure
            JsonElement messageElement = response.get("message");
            String message = messageElement != null && messageElement.isJsonPrimitive() ? messageElement.getAsString()
                    : "";
            boolean authFailure = type.getAsString().contains("NotAuthorized")
                    || type.getAsString().contains("UserNotFound");
            throw new XSenseApiException("Cognito error " + type.getAsString() + ": " + message, authFailure);
        }
        return response;
    }

    private String httpPost(String url, String body, String contentType, @Nullable String authToken,
            Map<String, String> additionalHeaders) throws XSenseApiException {
        try {
            var request = httpClient.newRequest(url).method(HttpMethod.POST)
                    .body(new StringRequestContent(contentType, body, StandardCharsets.UTF_8))
                    .timeout(REQUEST_TIMEOUT_SEC, TimeUnit.SECONDS)
                    // The requests carry credentials, which must not be forwarded to another location
                    .followRedirects(false);
            if (authToken != null) {
                request.headers(h -> h.put(HttpHeader.AUTHORIZATION, authToken));
            }
            for (Map.Entry<String, String> header : additionalHeaders.entrySet()) {
                request.headers(h -> h.put(header.getKey(), header.getValue()));
            }
            ContentResponse response = request.send();
            String content = response.getContentAsString();
            if (response.getStatus() >= 300 && !isCognitoError(content)) {
                throw new XSenseApiException("HTTP " + response.getStatus() + " from " + url);
            }
            return content;
        } catch (ExecutionException | TimeoutException e) {
            logger.debug("Request to {} failed: {}", url, e.toString());
            throw new XSenseApiException("Request to " + url + " failed: " + failureReason(e), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new XSenseApiException("Request to " + url + " interrupted", e);
        }
    }

    /**
     * Returns a short reason for the thing status, because the messages of the HTTP client contain internal details.
     */
    private static String failureReason(Exception e) {
        Throwable cause = e instanceof ExecutionException ? e.getCause() : e;
        if (cause instanceof TimeoutException) {
            return "no response in time";
        } else if (cause instanceof UnknownHostException) {
            return "host not found";
        } else if (cause instanceof SSLException) {
            return "secure connection failed";
        } else if (cause instanceof EOFException) {
            return "connection closed by the server";
        }
        return "connection failed";
    }

    /**
     * Cognito reports errors with HTTP 400 and a JSON body carrying "__type", which
     * {@link #cognitoCall} maps to a typed exception.
     */
    private static boolean isCognitoError(String content) {
        try {
            JsonElement json = JsonParser.parseString(content);
            return json.isJsonObject() && json.getAsJsonObject().has("__type");
        } catch (JsonParseException e) {
            return false;
        }
    }

    private <T> @Nullable T fromJson(String json, Class<T> clazz) throws XSenseApiException {
        try {
            return gson.fromJson(json, clazz);
        } catch (JsonSyntaxException e) {
            throw new XSenseApiException("Invalid JSON response", e);
        }
    }

    private <T> @Nullable T fromJson(JsonElement json, java.lang.reflect.Type type) throws XSenseApiException {
        try {
            return gson.fromJson(json, type);
        } catch (JsonSyntaxException e) {
            throw new XSenseApiException("Invalid JSON response", e);
        }
    }

    private static JsonObject getAsJsonObject(JsonObject parent, String name) throws XSenseApiException {
        JsonElement element = parent.get(name);
        if (element == null || !element.isJsonObject()) {
            throw new XSenseApiException("Cognito response misses object: " + name);
        }
        return element.getAsJsonObject();
    }

    private static LinkedHashMap<String, String> orderedParams(String... keyValues) {
        LinkedHashMap<String, String> params = new LinkedHashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) {
            params.put(keyValues[i], keyValues[i + 1]);
        }
        return params;
    }
}

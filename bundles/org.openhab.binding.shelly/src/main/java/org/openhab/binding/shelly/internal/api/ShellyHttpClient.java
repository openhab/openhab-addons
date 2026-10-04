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
package org.openhab.binding.shelly.internal.api;

import static org.openhab.binding.shelly.internal.ShellyBindingConstants.SHELLY_API_TIMEOUT_MS;
import static org.openhab.binding.shelly.internal.ShellyDevices.THING_TYPE_SHELLYUNKNOWN;
import static org.openhab.binding.shelly.internal.api1.Shelly1ApiJsonDTO.*;
import static org.openhab.binding.shelly.internal.api2.Shelly2ApiJsonDTO.*;
import static org.openhab.binding.shelly.internal.util.ShellyUtils.*;

import java.nio.charset.StandardCharsets;
import java.text.MessageFormat;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.ContentResponse;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.Request;
import org.eclipse.jetty.client.StringRequestContent;
import org.eclipse.jetty.http.HttpFields;
import org.eclipse.jetty.http.HttpHeader;
import org.eclipse.jetty.http.HttpMethod;
import org.eclipse.jetty.http.HttpStatus;
import org.openhab.binding.shelly.internal.api.ShellyApiResult.ShellyApiResultBuilder;
import org.openhab.binding.shelly.internal.api2.Shelly2ApiJsonDTO.Shelly2AuthChallenge;
import org.openhab.binding.shelly.internal.api2.Shelly2ApiJsonDTO.Shelly2AuthRsp;
import org.openhab.binding.shelly.internal.api2.Shelly2ApiJsonDTO.Shelly2RpcBaseMessage;
import org.openhab.binding.shelly.internal.config.ShellyApiConfiguration;
import org.openhab.binding.shelly.internal.handler.ShellyThingInterface;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.Gson;

import jakarta.ws.rs.core.HttpHeaders;

/**
 * {@link ShellyHttpClient} implements basic HTTP access
 *
 * @author Markus Michels - Initial contribution
 */
@NonNullByDefault
public class ShellyHttpClient {
    private final Logger logger = LoggerFactory.getLogger(ShellyHttpClient.class);

    public static final String HTTP_HEADER_AUTH = HttpHeaders.AUTHORIZATION;
    public static final String HTTP_AUTH_TYPE_BASIC = "Basic";
    public static final String HTTP_AUTH_TYPE_DIGEST = "Digest";
    public static final String CONTENT_TYPE_JSON = "application/json; charset=UTF-8";
    public static final String CONTENT_TYPE_FORM_URLENC = "application/x-www-form-urlencoded";

    protected final HttpClient httpClient;
    protected final Gson gson = new Gson();
    protected volatile String thingName;
    protected AtomicInteger timeoutErrors = new AtomicInteger(0);
    protected AtomicInteger timeoutsRecovered = new AtomicInteger(0);
    protected volatile boolean basicAuth = false;

    private static final int NC_MAX_NONCES = 4;

    // per-nonce counters: an in-flight request for an older nonce must not reset the counter of the current one
    private final Map<String, Long> ncCounters = new LinkedHashMap<>(NC_MAX_NONCES + 1, 0.75f, true) {
        private static final long serialVersionUID = 1L;

        @Override
        protected boolean removeEldestEntry(Map.@Nullable Entry<String, Long> eldest) {
            return size() > NC_MAX_NONCES;
        }
    };

    protected final ShellyApiConfiguration config;

    protected final ShellyDeviceProfile profile;

    public ShellyHttpClient(String thingName, ShellyApiConfiguration config, ShellyThingInterface thing) {
        this.thingName = thingName;
        this.config = config;
        this.httpClient = thing.getHttpClient();
        this.profile = thing.getProfile();
    }

    public ShellyHttpClient(String thingName, ShellyApiConfiguration config, HttpClient httpClient) {
        this.thingName = thingName;
        this.config = config;
        this.httpClient = httpClient;
        this.profile = new ShellyDeviceProfile(THING_TYPE_SHELLYUNKNOWN);
    }

    /**
     * Submit GET request and return response, check for invalid responses
     *
     * @param uri: URI (e.g. "/settings")
     */
    public <T> T callApi(String uri, Class<T> classOfT) throws ShellyApiException {
        String json = httpRequest(uri);
        return fromJson(gson, json, classOfT);
    }

    public <T> T postApi(String uri, String data, Class<T> classOfT) throws ShellyApiException {
        String json = httpPost(uri, data);
        return fromJson(gson, json, classOfT);
    }

    protected String httpRequest(String uri) throws ShellyApiException {
        ShellyApiResult apiResult;
        int retries = 3;
        boolean timeout = false;
        while (retries > 0) {
            try {
                apiResult = innerRequest(HttpMethod.GET, uri, null, "");

                // If call doesn't throw an exception the device is reachable == no timeout
                if (timeout) {
                    if (logger.isDebugEnabled()) {
                        logger.debug("{}: API timeout #{}/{} recovered ({})", thingName, timeoutErrors.get(),
                                timeoutsRecovered.get(), apiResult.getUrl());
                    }
                    timeoutsRecovered.incrementAndGet();
                }
                return apiResult.response; // successful
            } catch (ShellyApiException e) {
                if (e.isHttpAccessUnauthorized() && !profile.isGen2 && !basicAuth && !config.getPassword().isBlank()) {
                    logger.debug("{}: Access is unauthorized, auto-activate basic auth", thingName);
                    basicAuth = true;
                    apiResult = innerRequest(HttpMethod.GET, uri, null, "");
                } else {
                    apiResult = ShellyApiResult.builder().build();
                }

                if (e.isConnectionError()
                        || (!e.isTimeout() && !apiResult.isHttpServerError()) && !apiResult.isNotFound()
                        || profile.hasBattery || (retries == 0)) {
                    // Sensor in sleep mode or API exception for non-battery device or retry counter expired
                    throw e; // non-timeout exception
                }

                timeout = true;
                timeoutErrors.incrementAndGet(); // count the retries
                retries--;
                if (profile.alwaysOn && logger.isDebugEnabled()) {
                    logger.debug("{}: API Timeout, retry #{} ({})", thingName, timeoutErrors.get(), e.toString());
                }
            }
        }
        throw new ShellyApiException("API Timeout or inconsistent result"); // successful
    }

    public String httpPost(String uri, String data) throws ShellyApiException {
        return innerRequest(HttpMethod.POST, uri, null, data).response;
    }

    public String httpPost(@Nullable Shelly2AuthChallenge auth, String data) throws ShellyApiException {
        return innerRequest(HttpMethod.POST, SHELLYRPC_ENDPOINT, auth, data).response;
    }

    private ShellyApiResult innerRequest(HttpMethod method, String uri, @Nullable Shelly2AuthChallenge auth,
            String data) throws ShellyApiException {
        Request request = null;
        String url = config.getDeviceApiUrl() + uri;
        ShellyApiResultBuilder builder = ShellyApiResult.builder(method.toString(), url);

        try {
            request = httpClient.newRequest(url).method(method.toString()).timeout(SHELLY_API_TIMEOUT_MS,
                    TimeUnit.MILLISECONDS);

            String password = config.getPassword();
            if (!uri.equals(SHELLY_URL_DEVINFO) && !password.isBlank()) { // not for /shelly or no password
                                                                          // configured
                // Add Auth info
                // Gen 1: Basic Auth
                // Gen 2: Digest Auth
                String authHeader = "";
                if (auth != null) { // only if we received an Auth challenge
                    authHeader = formatAuthResponse(uri, buildAuthResponse(uri, auth, SHELLY2_AUTHDEF_USER, password));
                } else {
                    if (basicAuth) {
                        String bearer = config.getBearer();
                        authHeader = HTTP_AUTH_TYPE_BASIC + " "
                                + Base64.getEncoder().encodeToString(bearer.getBytes(StandardCharsets.UTF_8));
                    }
                }
                if (!authHeader.isEmpty()) {
                    final String finalAuthHeader = authHeader;
                    request.headers(h -> h.add(HTTP_HEADER_AUTH, finalAuthHeader));
                }
            }
            fillPostData(request, data);
            if (logger.isTraceEnabled()) {
                logger.trace("{}: HTTP {} {}\n{}\n{}", thingName, method, url, request.getHeaders(), data);
            }

            // Do request and get response
            ContentResponse contentResponse = request.send();
            builder = ShellyApiResult.builder(contentResponse);
            String response = contentResponse.getContentAsString().replace("\t", "").replace("\r\n", "").trim();
            if (logger.isTraceEnabled()) {
                logger.trace("{}: HTTP Response {}: {}\n{}", thingName, contentResponse.getStatus(), response,
                        contentResponse.getHeaders());
            }

            if (response.contains("\"error\":{")) { // Gen2
                Shelly2RpcBaseMessage message = null;
                try {
                    message = fromJson(gson, response, Shelly2RpcBaseMessage.class, false);
                } catch (ShellyApiException e) {
                    // keep the HTTP status and auth header handling below instead of failing on the body
                    logger.debug("{}: Unable to parse error response: {}", thingName, e.getMessage());
                }
                var error = message != null ? message.error : null;
                if (error != null) {
                    Integer code = error.code;
                    if (code != null) {
                        builder.httpCode(code);
                    }
                    builder.response(error.message);
                    if (getInteger(error.code) == HttpStatus.UNAUTHORIZED_401) {
                        builder.authChallenge(getString(error.message).replaceAll("\\\"", "\""));
                    }
                }
            }
            HttpFields headers = contentResponse.getHeaders();
            String authChallenge = headers.get(HttpHeader.WWW_AUTHENTICATE);
            if (!getString(authChallenge).isEmpty()) {
                builder.authChallenge(authChallenge);
            }

            // validate response, API errors are reported as Json
            if (builder.httpCode() != HttpStatus.OK_200) {
                throw new ShellyApiException(builder.build());
            }

            if (response.isEmpty() || !response.startsWith("{") && !response.startsWith("[") && !url.contains("/debug/")
                    && !url.contains("/sta_cache_reset")) {
                throw new ShellyApiException("Unexpected response: " + response);
            }
        } catch (ExecutionException | InterruptedException | TimeoutException | IllegalArgumentException e) {
            ShellyApiException ex = new ShellyApiException(builder.build(), e);
            if (!ex.isConnectionError() && !ex.isTimeout() && logger.isTraceEnabled()) {
                logger.trace("{}: API call returned exception", thingName, ex);
            }
            throw ex; // will be handled by the caller
        }
        return builder.build();
    }

    protected @Nullable Shelly2AuthRsp buildAuthResponse(String uri, @Nullable Shelly2AuthChallenge challenge,
            String user, String password) throws ShellyApiException {
        return buildAuthResponse(HttpMethod.POST, uri, challenge, user, password);
    }

    protected @Nullable Shelly2AuthRsp buildAuthResponse(HttpMethod method, String uri,
            @Nullable Shelly2AuthChallenge challenge, String user, String password) throws ShellyApiException {
        return buildAuthResponse(challenge, user, password, sha256(method + ":" + uri));
    }

    // a WebSocket request has no HTTP method/URI, the RPC spec defines HA2 = SHA256("dummy_method:dummy_uri")
    protected @Nullable Shelly2AuthRsp buildChannelAuthResponse(@Nullable Shelly2AuthChallenge challenge, String user,
            String password) throws ShellyApiException {
        return buildAuthResponse(challenge, user, password, SHELLY2_AUTH_NOISE);
    }

    private @Nullable Shelly2AuthRsp buildAuthResponse(@Nullable Shelly2AuthChallenge challenge, String user,
            String password, String ha2) throws ShellyApiException {
        if (challenge == null) {
            return null; // not required
        }
        if (!SHELLY2_AUTHTTYPE_DIGEST.equalsIgnoreCase(challenge.authType)
                || !SHELLY2_AUTHALG_SHA256.equalsIgnoreCase(challenge.algorithm)) {
            throw new IllegalArgumentException(
                    String.format(Locale.ROOT, "Unsupported Auth type (%s) or algorithm (%s) requested by device",
                            challenge.authType, challenge.algorithm));
        }
        Shelly2AuthRsp response = new Shelly2AuthRsp();
        response.username = user;
        response.realm = challenge.realm;
        response.nonce = challenge.nonce;
        response.cnonce = Long.toHexString((long) Math.floor(Math.random() * 10e8));
        long nc;
        synchronized (ncCounters) {
            // a cached nonce is reused, a repeated nc looks like a replay and drives the device into 429 throttling
            String nonce = getString(challenge.nonce);
            Long previous = ncCounters.get(nonce);
            nc = previous != null ? previous + 1 : 1;
            ncCounters.put(nonce, nc);
        }
        response.nc = String.format(Locale.ROOT, "%08x", nc);
        response.authType = challenge.authType;
        response.algorithm = challenge.algorithm;
        String ha1 = sha256(response.username + ":" + response.realm + ":" + password);
        response.response = sha256(
                ha1 + ":" + response.nonce + ":" + response.nc + ":" + response.cnonce + ":" + "auth" + ":" + ha2);
        return response;
    }

    protected String formatAuthResponse(String uri, @Nullable Shelly2AuthRsp rsp) {
        return rsp != null ? MessageFormat.format(HTTP_AUTH_TYPE_DIGEST
                + " username=\"{0}\", realm=\"{1}\", uri=\"{2}\", nonce=\"{3}\", cnonce=\"{4}\", nc=\"{5}\", qop=\"auth\",response=\"{6}\", algorithm=\"{7}\", ",
                rsp.username, rsp.realm, uri, rsp.nonce, rsp.cnonce, rsp.nc, rsp.response, rsp.algorithm) : "";
    }

    protected String buildAuthHeader(HttpMethod method, String uri, Shelly2AuthChallenge challenge)
            throws ShellyApiException {
        return formatAuthResponse(uri,
                buildAuthResponse(challenge, SHELLY2_AUTHDEF_USER, config.getPassword(), sha256(method + ":" + uri)));
    }

    /**
     * Fill in POST data, set http headers
     *
     * @param request HTTP request structure
     * @param data POST data, might be empty
     */
    private void fillPostData(Request request, String data) {
        boolean json = data.startsWith("{") || data.contains("\": {");
        String type = json ? CONTENT_TYPE_JSON : CONTENT_TYPE_FORM_URLENC;
        request.headers(h -> h.add(HttpHeader.CONTENT_TYPE, type));
        if (!data.isEmpty()) {
            request.body(new StringRequestContent(type, data));
        }
    }

    /**
     * Format POST body depending on content type (JSON or form encoded)
     *
     * @param dataMap Field list
     * @param json true=JSON format, false=form encoded
     * @return formatted body
     */
    public static String buildPostData(Map<String, String> dataMap, boolean json) {
        String data = "";
        for (Map.Entry<String, String> e : dataMap.entrySet()) {
            data = data + (data.isEmpty() ? "" : json ? ", " : "&");
            if (!json) {
                data = data + e.getKey() + "=" + e.getValue();
            } else {
                data = data + "\"" + e.getKey() + "\" : \"" + e.getValue() + "\"";
            }
        }
        return json ? "{ " + data + " }" : data;
    }

    public String getControlUriPrefix(Integer id) {
        String uri = "";
        if (profile.isLight || profile.isDimmer) {
            if (profile.isDuo || profile.isDimmer) {
                // Duo + Dimmer
                uri = SHELLY_URL_CONTROL_LIGHT;
            } else {
                // Bulb + RGBW2
                uri = "/" + (profile.inColor ? SHELLY_MODE_COLOR : SHELLY_MODE_WHITE);
            }
        } else {
            // Roller, Relay
            uri = SHELLY_URL_CONTROL_RELEAY;
        }
        uri = uri + "/" + id;
        return uri;
    }

    public int getTimeoutErrors() {
        return timeoutErrors.get();
    }

    public int getTimeoutsRecovered() {
        return timeoutsRecovered.get();
    }

    public void resetTimeoutCounters() {
        timeoutErrors.set(0);
        timeoutsRecovered.set(0);
    }

    public void postEvent(String device, String index, String event, Map<String, String> parms)
            throws ShellyApiException {
    }
}

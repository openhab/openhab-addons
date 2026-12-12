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
package org.openhab.binding.verisure.internal.api;

import static org.openhab.binding.verisure.internal.VerisureBindingConstants.*;

import java.io.EOFException;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.BufferingResponseListener;
import org.eclipse.jetty.client.BytesRequestContent;
import org.eclipse.jetty.client.ContentResponse;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.HttpResponseException;
import org.eclipse.jetty.client.Request;
import org.eclipse.jetty.client.Result;
import org.eclipse.jetty.http.HttpHeader;
import org.eclipse.jetty.http.HttpMethod;
import org.eclipse.jetty.http.HttpStatus;
import org.openhab.binding.verisure.internal.api.VerisureGraphQL.GraphQLOperation;
import org.openhab.binding.verisure.internal.api.exception.VerisureApiException;
import org.openhab.binding.verisure.internal.api.exception.VerisureAuthException;
import org.openhab.binding.verisure.internal.api.exception.VerisureRateLimitException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonSyntaxException;

/**
 * Low-level HTTP/GraphQL client for the Verisure automation API ({@code automation01/02.verisure.com}).
 * <p>
 * Manages explicit {@code Cookie} headers and {@code Set-Cookie} parsing via {@link VerisureCookieStore},
 * automatic server failover on 5xx / {@code SYS_00004} / transport errors, and rate-limit detection.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
public class VerisureApiClient {

    private static final int REQUEST_TIMEOUT_MS = 15_000;
    private static final int MAX_IMAGE_BYTES = 10 * 1024 * 1024;
    private static final int MAX_IMAGE_REDIRECTS = 3;
    private static final long DEFAULT_RATE_LIMIT_SECONDS = 60L;
    private static final String ERROR_CODE_SYS_MAINTENANCE = "SYS_00004";
    private static final Set<String> RATE_LIMIT_ERROR_CODES = Set.of("AUT_00021", "ACC_00002");
    private static final Set<String> AUTH_ERROR_CODES = Set.of("AUT_00001", "AUT_00002", "AUT_00003", "AUT_00004");
    private static final Set<String> LOOPBACK_HOSTS = Set.of("localhost", "127.0.0.1", "::1", "[::1]");
    private static final Set<String> SENSITIVE_JSON_KEYS = Set.of("code", "pin", "pincode", "token", "stepuptoken",
            "password", "authorization");
    private static final String REDACTED_VALUE = "***";

    private final Logger logger = LoggerFactory.getLogger(VerisureApiClient.class);
    private final HttpClient httpClient;
    private final VerisureCookieStore cookieStore;
    private final List<String> servers;
    private final AtomicInteger activeServerIndex = new AtomicInteger(0);

    public VerisureApiClient(HttpClient httpClient, VerisureCookieStore cookieStore) {
        this(httpClient, cookieStore, resolveServers());
    }

    VerisureApiClient(HttpClient httpClient, VerisureCookieStore cookieStore, List<String> servers) {
        this.httpClient = httpClient;
        this.cookieStore = cookieStore;
        this.servers = servers.isEmpty() ? List.of(API_SERVER_01, API_SERVER_02) : List.copyOf(servers);
    }

    public String getActiveServer() {
        return servers.get(Math.floorMod(activeServerIndex.get(), servers.size()));
    }

    /**
     * Result of a {@code POST /auth/login} call.
     */
    public record AuthLoginResult(boolean authenticated, boolean stepUpRequired, @Nullable String stepUpToken) {
        @Override
        public String toString() {
            return "AuthLoginResult[authenticated=" + authenticated + ", stepUpRequired=" + stepUpRequired
                    + ", stepUpToken=" + (stepUpToken != null ? "***" : "null") + "]";
        }
    }

    /**
     * Result of a single GraphQL operation within a batch or single request.
     */
    public record GraphQLResult(String operationName, @Nullable JsonObject data, @Nullable String errorCode,
            @Nullable String errorMessage) {

        public boolean hasError() {
            return errorCode != null || errorMessage != null;
        }
    }

    /**
     * Downloaded camera image bytes and MIME content type.
     */
    public record ImagePayload(byte[] data, String contentType) {
    }

    /**
     * Performs {@code POST /auth/login} using HTTP Basic authentication and any persisted {@code vs-trust*} cookies.
     */
    public AuthLoginResult postAuthLogin(String username, String password) throws VerisureApiException {
        String credentials = Base64.getEncoder()
                .encodeToString((username + ":" + password).getBytes(StandardCharsets.UTF_8));
        Map<String, String> headers = Map.of(HttpHeader.AUTHORIZATION.asString(), "Basic " + credentials);
        Set<String> allowedCookies = Set.of(VerisureCookieStore.COOKIE_VS_TRUST_PREFIX, VerisureCookieStore.COOKIE_VID);

        ContentResponse response = sendWithFailover(HttpMethod.POST, AUTH_LOGIN_PATH, headers, "",
                APPLICATION_ID_DEFAULT, allowedCookies, false);

        int status = response.getStatus();
        String body = response.getContentAsString();
        checkForRateLimit(status, response, body);

        if (status == HttpStatus.UNAUTHORIZED_401 || status == HttpStatus.FORBIDDEN_403) {
            String errorCode = extractErrorCode(body);
            logger.debug("POST /auth/login rejected with HTTP {} (errorCode={})", status, errorCode);
            throw new VerisureAuthException("Verisure login failed (HTTP " + status + ")", status, errorCode);
        }
        if (status < 200 || status >= 300) {
            String errorCode = extractErrorCode(body);
            logger.debug("POST /auth/login failed with HTTP {} (errorCode={})", status, errorCode);
            throw new VerisureApiException("Verisure login failed with HTTP " + status, status, errorCode);
        }

        String stepUpToken = extractJsonString(body, "stepUpToken");
        if (stepUpToken == null || stepUpToken.isBlank()) {
            stepUpToken = cookieStore.getCookie(VerisureCookieStore.COOKIE_VS_STEPUP);
        }

        // Check MFA step-up before access token so a stale in-memory vs-access never masks an MFA challenge
        if (stepUpToken != null && !stepUpToken.isBlank()) {
            logger.debug("POST /auth/login requires MFA step-up verification");
            return new AuthLoginResult(false, true, stepUpToken);
        }
        if (cookieStore.hasAccessToken()) {
            logger.debug("POST /auth/login succeeded (access token received, trusted={})",
                    cookieStore.hasTrustCookie());
            return new AuthLoginResult(true, false, null);
        }
        logger.debug("POST /auth/login returned HTTP {} without access token or MFA step-up token", status);
        throw new VerisureAuthException("Verisure login succeeded without access token or MFA step-up token", status,
                null);
    }

    /**
     * Refreshes the access token using {@code GET /auth/token} with {@code vid} and {@code vs-refresh} cookies.
     */
    public boolean getAuthToken() throws VerisureApiException {
        Set<String> allowedCookies = Set.of(VerisureCookieStore.COOKIE_VID, VerisureCookieStore.COOKIE_VS_REFRESH,
                VerisureCookieStore.COOKIE_VS_TRUST_PREFIX);
        ContentResponse response = sendWithFailover(HttpMethod.GET, AUTH_TOKEN_PATH, Map.of(), null,
                APPLICATION_ID_DEFAULT, allowedCookies, false);

        int status = response.getStatus();
        String body = response.getContentAsString();
        checkForRateLimit(status, response, body);

        if (status == HttpStatus.UNAUTHORIZED_401 || status == HttpStatus.FORBIDDEN_403) {
            logger.debug("GET /auth/token rejected with HTTP {} (refresh token expired or revoked)", status);
            return false;
        }
        if (status < 200 || status >= 300) {
            String errorCode = extractErrorCode(body);
            logger.debug("GET /auth/token failed with HTTP {} (errorCode={})", status, errorCode);
            throw new VerisureApiException("Token refresh failed with HTTP " + status, status, errorCode);
        }
        boolean hasAccess = cookieStore.hasAccessToken();
        logger.debug("GET /auth/token completed (accessTokenReceived={})", hasAccess);
        return hasAccess;
    }

    /**
     * Requests a multi-factor verification code via {@code POST /auth/mfa?type=phone|email}.
     */
    public void postRequestMfa(String method, String stepUpToken) throws VerisureApiException {
        String normalizedMethod = "email".equalsIgnoreCase(method) ? "email" : "phone";
        String path = AUTH_MFA_PATH + "?type=" + normalizedMethod;
        Map<String, String> headers = Map.of(HttpHeader.COOKIE.asString(), buildStepUpCookieHeader(stepUpToken));

        ContentResponse response = sendWithFailover(HttpMethod.POST, path, headers, "", APPLICATION_ID_DEFAULT, null,
                true);

        int status = response.getStatus();
        String body = response.getContentAsString();
        checkForRateLimit(status, response, body);

        if (status == HttpStatus.UNAUTHORIZED_401 || status == HttpStatus.FORBIDDEN_403) {
            String errorCode = extractErrorCode(body);
            logger.debug("POST {} rejected with HTTP {} (errorCode={})", path, status, errorCode);
            throw new VerisureAuthException("MFA request rejected (HTTP " + status + ")", status, errorCode);
        }
        if (status < 200 || status >= 300) {
            String errorCode = extractErrorCode(body);
            logger.debug("POST {} failed with HTTP {} (errorCode={})", path, status, errorCode);
            throw new VerisureApiException("MFA request failed with HTTP " + status, status, errorCode);
        }
        logger.debug("POST {} succeeded (HTTP {})", path, status);
    }

    /**
     * Validates the user-supplied MFA OTP via {@code POST /auth/mfa/validate}.
     */
    public void postValidateMfa(String otpCode, String stepUpToken) throws VerisureApiException {
        JsonObject payload = new JsonObject();
        payload.addProperty("token", otpCode);
        Map<String, String> headers = Map.of(HttpHeader.COOKIE.asString(), buildStepUpCookieHeader(stepUpToken));

        ContentResponse response = sendWithFailover(HttpMethod.POST, AUTH_MFA_VALIDATE_PATH, headers,
                payload.toString(), APPLICATION_ID_DEFAULT, null, true);

        int status = response.getStatus();
        String body = response.getContentAsString();
        checkForRateLimit(status, response, body);

        if (status == HttpStatus.UNAUTHORIZED_401 || status == HttpStatus.FORBIDDEN_403
                || status == HttpStatus.BAD_REQUEST_400) {
            String errorCode = extractErrorCode(body);
            logger.debug("POST /auth/mfa/validate rejected with HTTP {} (errorCode={})", status, errorCode);
            throw new VerisureAuthException("MFA code validation failed (HTTP " + status + ")", status, errorCode);
        }
        if (status < 200 || status >= 300) {
            String errorCode = extractErrorCode(body);
            logger.debug("POST /auth/mfa/validate failed with HTTP {} (errorCode={})", status, errorCode);
            throw new VerisureApiException("MFA code validation failed with HTTP " + status, status, errorCode);
        }
        logger.debug("POST /auth/mfa/validate succeeded (HTTP {}, accessTokenReceived={})", status,
                cookieStore.hasAccessToken());
    }

    /**
     * Marks the current device/session as trusted via {@code POST /auth/trust} to obtain a long-lived
     * {@code vs-trust*} cookie.
     */
    public void postTrustDevice() throws VerisureApiException {
        ContentResponse response = sendWithFailover(HttpMethod.POST, AUTH_TRUST_PATH, Map.of(), "",
                APPLICATION_ID_DEFAULT, null, false);

        int status = response.getStatus();
        String body = response.getContentAsString();
        checkForRateLimit(status, response, body);

        if (status < 200 || status >= 300) {
            String errorCode = extractErrorCode(body);
            logger.debug("POST /auth/trust failed with HTTP {} (errorCode={})", status, errorCode);
            throw new VerisureApiException("Trust device call failed with HTTP " + status, status, errorCode);
        }
        logger.debug("POST /auth/trust succeeded (HTTP {}, trustCookieReceived={})", status,
                cookieStore.hasTrustCookie());
    }

    /**
     * Best-effort server-side session logout via {@code DELETE /auth/logout}.
     */
    public void deleteAuthLogout() {
        try {
            sendWithFailover(HttpMethod.DELETE, AUTH_LOGOUT_PATH, Map.of(), null, APPLICATION_ID_DEFAULT, null, false);
        } catch (VerisureApiException e) {
            logger.debug("Logout call failed (ignored): {}", e.getMessage());
        }
    }

    /**
     * Executes one or more GraphQL operations as a batched JSON array against {@code /graphql}.
     */
    public List<GraphQLResult> executeGraphQL(List<GraphQLOperation> operations) throws VerisureApiException {
        if (operations.isEmpty()) {
            return List.of();
        }
        JsonArray payload = new JsonArray();
        List<String> opNames = new ArrayList<>(operations.size());
        for (GraphQLOperation op : operations) {
            payload.add(op.toJsonObject());
            opNames.add(op.operationName());
        }
        String payloadJson = payload.toString();
        logger.debug("Executing GraphQL batch ({} op(s)): {}", opNames.size(), opNames);
        if (logger.isTraceEnabled()) {
            logger.trace("GraphQL request payload (redacted): {}", redactSensitiveJson(payloadJson));
        }

        ContentResponse response = sendWithFailover(HttpMethod.POST, GRAPHQL_PATH, Map.of(), payloadJson,
                APPLICATION_ID_DEFAULT, null, false);

        int status = response.getStatus();
        String body = response.getContentAsString();
        if (logger.isTraceEnabled()) {
            logger.trace("GraphQL response payload (HTTP {}, redacted): {}", status, redactSensitiveJson(body));
        }
        checkForRateLimit(status, response, body);

        if (status == HttpStatus.UNAUTHORIZED_401 || status == HttpStatus.FORBIDDEN_403) {
            String errorCode = extractErrorCode(body);
            logger.debug("GraphQL request unauthorized (HTTP {}, errorCode={}, ops={})", status, errorCode, opNames);
            throw new VerisureAuthException("GraphQL request unauthorized (HTTP " + status + ")", status, errorCode);
        }
        if (status < 200 || status >= 300) {
            String errorCode = extractErrorCode(body);
            logger.debug("GraphQL request failed (HTTP {}, errorCode={}, ops={})", status, errorCode, opNames);
            throw new VerisureApiException("GraphQL request failed with HTTP " + status, status, errorCode);
        }

        return parseBatchGraphQLResponse(operations, body);
    }

    /**
     * Executes a single GraphQL operation against {@code /graphql}.
     */
    public GraphQLResult executeGraphQLSingle(GraphQLOperation operation) throws VerisureApiException {
        List<GraphQLResult> results = executeGraphQL(List.of(operation));
        if (results.isEmpty()) {
            throw new VerisureApiException("Empty GraphQL response for " + operation.operationName());
        }
        return results.get(0);
    }

    /**
     * Executes a single GraphQL operation against {@code /graphql/mypages} using {@code APPLICATION_ID: MyPages_Login}.
     */
    public GraphQLResult executeMyPagesGraphQL(GraphQLOperation operation) throws VerisureApiException {
        String payloadJson = operation.toJsonObject().toString();
        logger.debug("Executing MyPages GraphQL operation: {}", operation.operationName());
        if (logger.isTraceEnabled()) {
            logger.trace("MyPages GraphQL request payload (redacted): {}", redactSensitiveJson(payloadJson));
        }
        ContentResponse response = sendWithFailover(HttpMethod.POST, GRAPHQL_MYPAGES_PATH, Map.of(), payloadJson,
                APPLICATION_ID_MYPAGES, null, false);

        int status = response.getStatus();
        String body = response.getContentAsString();
        if (logger.isTraceEnabled()) {
            logger.trace("MyPages GraphQL response payload (HTTP {}, redacted): {}", status, redactSensitiveJson(body));
        }
        checkForRateLimit(status, response, body);

        if (status == HttpStatus.UNAUTHORIZED_401 || status == HttpStatus.FORBIDDEN_403) {
            String errorCode = extractErrorCode(body);
            logger.debug("MyPages GraphQL {} unauthorized (HTTP {}, errorCode={})", operation.operationName(), status,
                    errorCode);
            throw new VerisureAuthException("MyPages GraphQL request unauthorized (HTTP " + status + ")", status,
                    errorCode);
        }
        if (status < 200 || status >= 300) {
            String errorCode = extractErrorCode(body);
            logger.debug("MyPages GraphQL {} failed (HTTP {}, errorCode={})", operation.operationName(), status,
                    errorCode);
            throw new VerisureApiException("MyPages GraphQL request failed with HTTP " + status, status, errorCode);
        }

        try {
            JsonElement parsed = JsonParser.parseString(body);
            JsonObject obj;
            if (parsed.isJsonArray() && !parsed.getAsJsonArray().isEmpty()
                    && parsed.getAsJsonArray().get(0).isJsonObject()) {
                obj = parsed.getAsJsonArray().get(0).getAsJsonObject();
            } else if (parsed.isJsonObject()) {
                obj = parsed.getAsJsonObject();
            } else {
                throw new VerisureApiException("Unexpected MyPages GraphQL JSON shape");
            }
            GraphQLResult result = parseSingleGraphQLObject(operation.operationName(), obj);
            checkGraphQLErrorResult(result, false);
            return result;
        } catch (JsonSyntaxException e) {
            throw new VerisureApiException("Malformed JSON in MyPages GraphQL response", e);
        }
    }

    /**
     * Downloads a camera image from {@code imageUrl}.
     * <p>
     * Session cookies are sent <strong>only</strong> to {@code https} URLs hosted on {@code verisure.com} or its
     * subdomains (e.g. {@code m-api02.verisure.com}), or loopback when loopback test servers are configured.
     * Pre-signed third-party URLs (e.g. S3) are always fetched without cookies, and redirects are followed manually so
     * cookies can never leak across hosts.
     */
    public ImagePayload downloadImage(String imageUrl) throws VerisureApiException {
        String currentUrl = imageUrl;
        boolean retriedEof = false;
        for (int redirect = 0; redirect <= MAX_IMAGE_REDIRECTS; redirect++) {
            boolean sendCookies = shouldSendCookiesForImageUrl(currentUrl);
            List<String> cookieNames = sendCookies ? cookieStore.getCookieNames(null) : List.of();
            String safeUrl = stripQueryString(currentUrl);
            logger.debug("Downloading camera image {} (sendCookies={}, cookies={})", safeUrl, sendCookies, cookieNames);
            long startNanos = System.nanoTime();
            try {
                Request request = httpClient.newRequest(currentUrl).method(HttpMethod.GET)
                        .timeout(REQUEST_TIMEOUT_MS, TimeUnit.MILLISECONDS).followRedirects(false);
                request.headers(h -> {
                    h.put(HttpHeader.ACCEPT, "image/*,*/*;q=0.8");
                    if (sendCookies) {
                        String cookieHeader = cookieStore.buildCookieHeader(null);
                        if (cookieHeader != null) {
                            h.put(HttpHeader.COOKIE, cookieHeader);
                        }
                    }
                });

                record BufferedImageResult(int status, @Nullable String location, @Nullable String contentType,
                        byte[] bytes) {
                }
                CompletableFuture<BufferedImageResult> future = new CompletableFuture<>();
                request.send(new BufferingResponseListener(MAX_IMAGE_BYTES) {
                    @Override
                    public void onComplete(@Nullable Result result) {
                        if (result == null) {
                            future.completeExceptionally(
                                    new VerisureApiException("Camera image request returned null"));
                            return;
                        }
                        if (result.isFailed()) {
                            Throwable failure = result.getFailure();
                            future.completeExceptionally(failure != null ? failure
                                    : new VerisureApiException("Camera image request failed"));
                            return;
                        }
                        var resp = result.getResponse();
                        future.complete(
                                new BufferedImageResult(resp.getStatus(), resp.getHeaders().get(HttpHeader.LOCATION),
                                        resp.getHeaders().get(HttpHeader.CONTENT_TYPE), getContent()));
                    }
                });

                BufferedImageResult response = future.get(REQUEST_TIMEOUT_MS + 2000L, TimeUnit.MILLISECONDS);
                int status = response.status();
                long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
                logger.debug("Camera image {} -> HTTP {} ({} ms, {} bytes)", safeUrl, status, elapsedMs,
                        response.bytes().length);

                if (status >= 300 && status < 400) {
                    String location = response.location();
                    if (location == null || location.isBlank()) {
                        throw new VerisureApiException("Camera image redirect missing Location header", status, null);
                    }
                    currentUrl = URI.create(currentUrl).resolve(location.trim()).toString();
                    continue;
                }
                if (status == HttpStatus.UNAUTHORIZED_401 || status == HttpStatus.FORBIDDEN_403) {
                    if (sendCookies) {
                        throw new VerisureAuthException("Camera image download unauthorized (HTTP " + status + ")",
                                status, null);
                    }
                    throw new VerisureApiException("Camera image download rejected (HTTP " + status + ")", status,
                            null);
                }
                if (status < 200 || status >= 300) {
                    throw new VerisureApiException("Camera image download failed with HTTP " + status, status, null);
                }
                byte[] bytes = response.bytes();
                if (bytes.length == 0) {
                    throw new VerisureApiException("Camera image download returned empty body", status, null);
                }
                String contentType = resolveImageContentType(response.contentType());
                return new ImagePayload(bytes, contentType);
            } catch (ExecutionException e) {
                if (e.getCause() instanceof EOFException && !retriedEof) {
                    retriedEof = true;
                    redirect--;
                    logger.debug("Camera image download hit closed pooled connection; retrying once");
                    continue;
                }
                if (e.getCause() instanceof HttpResponseException hre) {
                    int status = hre.getResponse().getStatus();
                    if (sendCookies && (status == HttpStatus.UNAUTHORIZED_401 || status == HttpStatus.FORBIDDEN_403)) {
                        throw new VerisureAuthException("Camera image download unauthorized (HTTP " + status + ")",
                                status, null);
                    }
                }
                throw new VerisureApiException("Camera image download failed: " + e.getMessage(), e);
            } catch (TimeoutException e) {
                throw new VerisureApiException("Camera image download timed out: " + e.getMessage(), e);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new VerisureApiException("Camera image download interrupted", e);
            } catch (IllegalArgumentException e) {
                throw new VerisureApiException("Invalid camera image URL: " + e.getMessage(), e);
            }
        }
        throw new VerisureApiException("Too many redirects while downloading camera image");
    }

    private boolean shouldSendCookiesForImageUrl(String url) {
        if (isVerisureImageUrl(url)) {
            return true;
        }
        return hasLoopbackServer() && isLoopbackUrl(url);
    }

    private boolean hasLoopbackServer() {
        for (String server : servers) {
            if (isLoopbackUrl(server)) {
                return true;
            }
        }
        return false;
    }

    static boolean isVerisureImageUrl(String url) {
        try {
            URI uri = new URI(url);
            String scheme = uri.getScheme();
            String host = uri.getHost();
            if (scheme == null || !"https".equalsIgnoreCase(scheme) || host == null) {
                return false;
            }
            String lowerHost = host.toLowerCase(Locale.ROOT);
            return "verisure.com".equals(lowerHost) || lowerHost.endsWith(".verisure.com");
        } catch (URISyntaxException e) {
            return false;
        }
    }

    private static boolean isLoopbackUrl(String url) {
        try {
            URI uri = new URI(url);
            String scheme = uri.getScheme();
            String host = uri.getHost();
            return scheme != null && ("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme))
                    && host != null && LOOPBACK_HOSTS.contains(host.toLowerCase(Locale.ROOT));
        } catch (URISyntaxException e) {
            return false;
        }
    }

    static String stripQueryString(String url) {
        int queryIdx = url.indexOf('?');
        int fragIdx = url.indexOf('#');
        int cut = queryIdx >= 0 && fragIdx >= 0 ? Math.min(queryIdx, fragIdx) : Math.max(queryIdx, fragIdx);
        return cut >= 0 ? url.substring(0, cut) + "?***" : url;
    }

    private static String resolveImageContentType(@Nullable String headerValue) {
        if (headerValue != null && !headerValue.isBlank()) {
            int semicolon = headerValue.indexOf(';');
            String mime = (semicolon >= 0 ? headerValue.substring(0, semicolon) : headerValue).trim()
                    .toLowerCase(Locale.ROOT);
            if (mime.startsWith("image/")) {
                return mime;
            }
        }
        return "image/jpeg";
    }

    private List<GraphQLResult> parseBatchGraphQLResponse(List<GraphQLOperation> operations, String body)
            throws VerisureApiException {
        try {
            JsonElement parsed = JsonParser.parseString(body);
            List<JsonObject> objects = new ArrayList<>();
            if (parsed.isJsonArray()) {
                for (JsonElement elem : parsed.getAsJsonArray()) {
                    if (elem.isJsonObject()) {
                        objects.add(elem.getAsJsonObject());
                    }
                }
            } else if (parsed.isJsonObject()) {
                objects.add(parsed.getAsJsonObject());
            } else {
                throw new VerisureApiException("Unexpected GraphQL response JSON");
            }

            boolean isBatch = operations.size() > 1;
            List<GraphQLResult> results = new ArrayList<>(objects.size());
            for (int i = 0; i < objects.size(); i++) {
                String opName = i < operations.size() ? operations.get(i).operationName() : "op" + i;
                GraphQLResult result = parseSingleGraphQLObject(opName, objects.get(i));
                checkGraphQLErrorResult(result, isBatch);
                results.add(result);
            }
            return results;
        } catch (JsonSyntaxException e) {
            throw new VerisureApiException("Malformed JSON in GraphQL response", e);
        }
    }

    private void checkGraphQLErrorResult(GraphQLResult result, boolean isBatch) throws VerisureApiException {
        String code = result.errorCode();
        String msg = result.errorMessage();
        if ((code != null && RATE_LIMIT_ERROR_CODES.contains(code)) || (msg != null && signalsRateLimitText(msg))) {
            logger.debug("GraphQL {} triggered rate-limit error (code={}, msg={})", result.operationName(), code, msg);
            throw new VerisureRateLimitException("Verisure API rate limit (" + code + "): " + msg,
                    HttpStatus.TOO_MANY_REQUESTS_429, code, DEFAULT_RATE_LIMIT_SECONDS);
        }
        // In multi-operation batches, only AUT_00001 (expired/invalid token) invalidates the whole session;
        // AUT_00002..AUT_00004 on an optional/unentitled query stay isolated to that single operation.
        boolean escalateAuth = code != null && (isBatch ? "AUT_00001".equals(code) : AUTH_ERROR_CODES.contains(code));
        if (escalateAuth) {
            logger.debug("GraphQL {} triggered auth error (code={}, msg={})", result.operationName(), code, msg);
            throw new VerisureAuthException("Verisure API authentication error (" + code + "): " + msg,
                    HttpStatus.UNAUTHORIZED_401, code);
        }
    }

    private GraphQLResult parseSingleGraphQLObject(String operationName, JsonObject obj) {
        JsonObject data = obj.has("data") && obj.get("data").isJsonObject() ? obj.getAsJsonObject("data") : null;
        String errorCode = null;
        String errorMessage = null;
        if (obj.has("errors") && obj.get("errors").isJsonArray()) {
            JsonArray errors = obj.getAsJsonArray("errors");
            if (!errors.isEmpty() && errors.get(0).isJsonObject()) {
                JsonObject firstErr = errors.get(0).getAsJsonObject();
                if (firstErr.has("message") && firstErr.get("message").isJsonPrimitive()) {
                    errorMessage = firstErr.get("message").getAsString();
                }
                if (firstErr.has("data") && firstErr.get("data").isJsonObject()) {
                    JsonObject errData = firstErr.getAsJsonObject("data");
                    if (errData.has("errorCode") && errData.get("errorCode").isJsonPrimitive()) {
                        errorCode = errData.get("errorCode").getAsString();
                    }
                }
                if (errorCode == null && firstErr.has("extensions") && firstErr.get("extensions").isJsonObject()) {
                    JsonObject ext = firstErr.getAsJsonObject("extensions");
                    if (ext.has("errorCode") && ext.get("errorCode").isJsonPrimitive()) {
                        errorCode = ext.get("errorCode").getAsString();
                    }
                }
            }
        }
        return new GraphQLResult(operationName, data, errorCode, errorMessage);
    }

    private ContentResponse sendWithFailover(HttpMethod method, String path, Map<String, String> extraHeaders,
            @Nullable String jsonBody, String applicationId, @Nullable Set<String> allowedCookies,
            boolean customCookieHeader) throws VerisureApiException {
        int maxAttempts = Math.min(2, servers.size());
        VerisureApiException lastException = null;

        for (int attempt = 0; attempt < maxAttempts; attempt++) {
            String baseUrl = getActiveServer();
            String url = baseUrl + path;
            try {
                ContentResponse response = executeHttp(method, url, extraHeaders, jsonBody, applicationId,
                        allowedCookies, customCookieHeader);
                int status = response.getStatus();
                String body = response.getContentAsString();
                boolean shouldFailover = status >= 500 || isMaintenanceError(body);
                if (shouldFailover && attempt + 1 < maxAttempts) {
                    logger.debug("Server {} returned status {} / maintenance; failing over to next server", baseUrl,
                            status);
                    advanceServer();
                    continue;
                }
                return response;
            } catch (ExecutionException e) {
                if (e.getCause() instanceof HttpResponseException hre) {
                    int status = hre.getResponse().getStatus();
                    if (status == HttpStatus.UNAUTHORIZED_401 || status == HttpStatus.FORBIDDEN_403) {
                        throw new VerisureAuthException("Verisure API authentication rejected (HTTP " + status + ")",
                                status, null);
                    }
                }
                lastException = new VerisureApiException(
                        "HTTP request to " + baseUrl + path + " failed: " + e.getMessage(), e);
                if (attempt + 1 < maxAttempts) {
                    logger.debug("Transport error against {} ({}); failing over to next server", baseUrl,
                            e.getMessage());
                    advanceServer();
                }
            } catch (TimeoutException e) {
                lastException = new VerisureApiException(
                        "HTTP request to " + baseUrl + path + " failed: " + e.getMessage(), e);
                if (attempt + 1 < maxAttempts) {
                    logger.debug("Timeout against {} ({}); failing over to next server", baseUrl, e.getMessage());
                    advanceServer();
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new VerisureApiException("HTTP request interrupted", e);
            }
        }
        if (lastException != null) {
            throw lastException;
        }
        throw new VerisureApiException("HTTP request failed for " + path);
    }

    private ContentResponse executeHttp(HttpMethod method, String url, Map<String, String> extraHeaders,
            @Nullable String jsonBody, String applicationId, @Nullable Set<String> allowedCookies,
            boolean customCookieHeader) throws InterruptedException, ExecutionException, TimeoutException {
        List<String> cookieNames = customCookieHeader ? List.of(VerisureCookieStore.COOKIE_VS_STEPUP)
                : cookieStore.getCookieNames(allowedCookies);
        logger.debug("Verisure API {} {} (appId={}, cookies={})", method, url, applicationId, cookieNames);
        long startNanos = System.nanoTime();
        Request request = httpClient.newRequest(url).method(method).timeout(REQUEST_TIMEOUT_MS, TimeUnit.MILLISECONDS);
        request.headers(h -> {
            h.put(HttpHeader.ACCEPT, "application/json");
            h.put(APPLICATION_ID_HEADER, applicationId);
            if (jsonBody != null) {
                h.put(HttpHeader.CONTENT_TYPE, "application/json");
            }
            if (!customCookieHeader) {
                String cookieHeader = cookieStore.buildCookieHeader(allowedCookies);
                if (cookieHeader != null) {
                    h.put(HttpHeader.COOKIE, cookieHeader);
                }
            }
            extraHeaders.forEach(h::put);
        });
        if (jsonBody != null) {
            request.body(new BytesRequestContent("application/json", jsonBody.getBytes(StandardCharsets.UTF_8)));
        }

        ContentResponse response = request.send();
        long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
        List<String> setCookies = response.getHeaders().getValuesList(HttpHeader.SET_COOKIE);
        if (!setCookies.isEmpty()) {
            cookieStore.updateFromSetCookieHeaders(setCookies);
        }
        logger.debug("Verisure API {} {} -> HTTP {} ({} ms, {} bytes)", method, url, response.getStatus(), elapsedMs,
                response.getContent().length);
        return response;
    }

    private void advanceServer() {
        activeServerIndex.updateAndGet(idx -> (idx + 1) % servers.size());
    }

    private String buildStepUpCookieHeader(String stepUpToken) {
        String existing = cookieStore
                .buildCookieHeader(Set.of(VerisureCookieStore.COOKIE_VID, VerisureCookieStore.COOKIE_VS_TRUST_PREFIX));
        String stepUp = VerisureCookieStore.COOKIE_VS_STEPUP + "=" + stepUpToken;
        return existing != null ? existing + "; " + stepUp : stepUp;
    }

    private void checkForRateLimit(int status, ContentResponse response, String body)
            throws VerisureRateLimitException {
        String errorCode = extractErrorCode(body);
        if (status == HttpStatus.TOO_MANY_REQUESTS_429
                || (errorCode != null && RATE_LIMIT_ERROR_CODES.contains(errorCode)) || signalsRateLimitText(body)) {
            long retryAfter = parseRetryAfterSeconds(response.getHeaders().get(HttpHeader.RETRY_AFTER));
            logger.debug("Rate limit detected (HTTP {}, errorCode={}, retryAfter={}s)", status, errorCode, retryAfter);
            throw new VerisureRateLimitException("Verisure API rate limit reached (HTTP " + status
                    + (errorCode != null ? ", " + errorCode : "") + ")", status, errorCode, retryAfter);
        }
    }

    private static boolean signalsRateLimitText(String text) {
        if (text.isBlank()) {
            return false;
        }
        String lower = text.toLowerCase(Locale.ROOT);
        return lower.contains("toomanystepuptokens") || lower.contains("too many step up tokens")
                || lower.contains("request limit") || lower.contains("rate limit")
                || lower.contains("too many requests");
    }

    private static long parseRetryAfterSeconds(@Nullable String retryAfterHeader) {
        if (retryAfterHeader != null && !retryAfterHeader.isBlank()) {
            try {
                long parsed = Long.parseLong(retryAfterHeader.trim());
                if (parsed > 0) {
                    return parsed;
                }
            } catch (NumberFormatException ignored) {
                // Fall back to default
            }
        }
        return DEFAULT_RATE_LIMIT_SECONDS;
    }

    private static boolean isMaintenanceError(String body) {
        return body.contains(ERROR_CODE_SYS_MAINTENANCE);
    }

    private static @Nullable String extractJsonString(String body, String field) {
        if (body.isBlank()) {
            return null;
        }
        try {
            JsonElement elem = JsonParser.parseString(body);
            if (elem.isJsonObject()) {
                JsonObject obj = elem.getAsJsonObject();
                if (obj.has(field) && obj.get(field).isJsonPrimitive()) {
                    return obj.get(field).getAsString();
                }
            }
        } catch (JsonSyntaxException ignored) {
            // Not JSON
        }
        return null;
    }

    private static @Nullable String extractErrorCode(String body) {
        if (body.isBlank()) {
            return null;
        }
        try {
            JsonElement elem = JsonParser.parseString(body);
            if (elem.isJsonObject()) {
                return extractErrorCodeFromObject(elem.getAsJsonObject());
            }
            if (elem.isJsonArray()) {
                for (JsonElement item : elem.getAsJsonArray()) {
                    if (item.isJsonObject()) {
                        String code = extractErrorCodeFromObject(item.getAsJsonObject());
                        if (code != null) {
                            return code;
                        }
                    }
                }
            }
        } catch (JsonSyntaxException ignored) {
            // Not JSON
        }
        return null;
    }

    private static @Nullable String extractErrorCodeFromObject(JsonObject obj) {
        if (obj.has("errorCode") && obj.get("errorCode").isJsonPrimitive()) {
            return obj.get("errorCode").getAsString();
        }
        if (obj.has("data") && obj.get("data").isJsonObject()) {
            JsonObject data = obj.getAsJsonObject("data");
            if (data.has("errorCode") && data.get("errorCode").isJsonPrimitive()) {
                return data.get("errorCode").getAsString();
            }
        }
        if (obj.has("extensions") && obj.get("extensions").isJsonObject()) {
            JsonObject ext = obj.getAsJsonObject("extensions");
            if (ext.has("errorCode") && ext.get("errorCode").isJsonPrimitive()) {
                return ext.get("errorCode").getAsString();
            }
        }
        if (obj.has("errors") && obj.get("errors").isJsonArray()) {
            for (JsonElement err : obj.getAsJsonArray("errors")) {
                if (err.isJsonObject()) {
                    String nested = extractErrorCodeFromObject(err.getAsJsonObject());
                    if (nested != null) {
                        return nested;
                    }
                }
            }
        }
        return null;
    }

    static String redactSensitiveJson(@Nullable String json) {
        if (json == null || json.isBlank()) {
            return "";
        }
        try {
            JsonElement parsed = JsonParser.parseString(json);
            redactElement(parsed);
            return parsed.toString();
        } catch (JsonSyntaxException e) {
            return "[non-JSON payload, " + json.length() + " chars]";
        }
    }

    private static void redactElement(JsonElement element) {
        if (element.isJsonObject()) {
            JsonObject obj = element.getAsJsonObject();
            for (String key : List.copyOf(obj.keySet())) {
                if (SENSITIVE_JSON_KEYS.contains(key.toLowerCase(Locale.ROOT))) {
                    obj.addProperty(key, REDACTED_VALUE);
                } else {
                    redactElement(obj.get(key));
                }
            }
        } else if (element.isJsonArray()) {
            for (JsonElement item : element.getAsJsonArray()) {
                redactElement(item);
            }
        }
    }

    static List<String> resolveServers() {
        String s1 = resolveLoopbackOverride(PROP_SERVER01_URL, API_SERVER_01);
        String s2 = resolveLoopbackOverride(PROP_SERVER02_URL, API_SERVER_02);
        return List.of(s1, s2);
    }

    static String resolveLoopbackOverride(String propertyName, String defaultUrl) {
        @Nullable
        String override = System.getProperty(propertyName);
        if (override == null || override.isBlank()) {
            return defaultUrl;
        }
        String trimmed = override.trim();
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        try {
            URI uri = new URI(trimmed);
            String scheme = uri.getScheme();
            String host = uri.getHost();
            if (scheme != null && ("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme)) && host != null
                    && LOOPBACK_HOSTS.contains(host.toLowerCase(Locale.ROOT))) {
                LoggerFactory.getLogger(VerisureApiClient.class).debug("Using loopback override {}={}", propertyName,
                        trimmed);
                return trimmed;
            }
            LoggerFactory.getLogger(VerisureApiClient.class)
                    .debug("Ignoring non-loopback override for {}; using default server", propertyName);
        } catch (URISyntaxException ignored) {
            LoggerFactory.getLogger(VerisureApiClient.class)
                    .debug("Ignoring malformed URI override for {}; using default server", propertyName);
        }
        return defaultUrl;
    }
}

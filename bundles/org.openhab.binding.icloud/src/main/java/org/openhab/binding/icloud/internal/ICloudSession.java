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
package org.openhab.binding.icloud.internal;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpClient.Redirect;
import java.net.http.HttpClient.Version;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpRequest.Builder;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.TreeSet;
import java.util.UUID;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.icloud.internal.utilities.CookieJar;
import org.openhab.binding.icloud.internal.utilities.JsonUtils;
import org.openhab.binding.icloud.internal.utilities.Pair;
import org.openhab.core.storage.Storage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Class to handle iCloud API session information for accessing the API. It is the only class that does HTTP: it owns
 * the cookies, keeps the session headers of every response and persists all of it after every response.
 *
 * The implementation of this class is inspired by https://github.com/picklepete/pyicloud.
 *
 * @author Simon Spielmann - Initial contribution
 * @author Simon Spielmann - Persistent cookies and session data, response exchange, request identity and timeout
 */
@NonNullByDefault
public class ICloudSession {

    /** Key of the persisted session data in the Thing's storage. */
    public static final String SESSION_DATA_KEY = "SESSION_DATA";

    /** Hashcash challenge Apple asks to solve for the next {@code signin/complete}. */
    public record Hashcash(int bits, String challenge) {
    }

    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(20);
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(90);
    private static final int MAX_REDIRECTS = 5;
    private static final String ICLOUD_DOMAIN_SUFFIX = ".icloud.com";
    private static final List<String> ALLOWED_REDIRECT_DOMAINS = List.of("apple.com", "icloud.com");
    private static final String SETUP_BUILD_NUMBER = "2642Build23";
    private static final String FMIP_BUILD_NUMBER = "2638Build19";

    private final Logger logger = LoggerFactory.getLogger(ICloudSession.class);

    private final HttpTransport transport;
    private final @Nullable HttpClient client;
    private final Duration requestTimeout;
    private final Storage<String> stateStorage;
    private final CookieJar cookieJar = new CookieJar();
    private final Object stateLock = new Object();
    private final Object persistLock = new Object();

    private List<Pair<String, String>> headers = new ArrayList<>();
    private ICloudSessionData data = new ICloudSessionData();

    // Values of the current sign-in, never persisted.
    private boolean trustEligible;
    private @Nullable String appId;
    private @Nullable Hashcash hashcash;
    private @Nullable String dsid;

    private volatile boolean closed;

    /**
     * The constructor.
     *
     * @param stateStorage Storage to persist session state.
     */
    public ICloudSession(Storage<String> stateStorage) {
        this(stateStorage, newClient());
    }

    private ICloudSession(Storage<String> stateStorage, HttpClient client) {
        this(stateStorage, request -> client.send(request, BodyHandlers.ofString()), REQUEST_TIMEOUT, client);
    }

    /**
     * Test hook: creates a session on a given transport.
     *
     * @param stateStorage Storage to persist session state.
     * @param transport transport that sends the requests
     * @param requestTimeout timeout set on every request
     */
    public ICloudSession(Storage<String> stateStorage, HttpTransport transport, Duration requestTimeout) {
        this(stateStorage, transport, requestTimeout, null);
    }

    private ICloudSession(Storage<String> stateStorage, HttpTransport transport, Duration requestTimeout,
            @Nullable HttpClient client) {
        this.stateStorage = stateStorage;
        this.transport = transport;
        this.requestTimeout = requestTimeout;
        this.client = client;
        String storedData = stateStorage.get(SESSION_DATA_KEY);
        if (storedData != null) {
            ICloudSessionData localSessionData = JsonUtils.fromJson(storedData, ICloudSessionData.class);
            if (localSessionData != null) {
                data = localSessionData;
            }
        }
        if (data.clientId == null) {
            data.clientId = UUID.randomUUID().toString();
        }
        cookieJar.load(data.cookieList());
    }

    private static HttpClient newClient() {
        // Redirects are followed by exchange(), because the cookies of every hop belong into the session's own jar.
        return HttpClient.newBuilder().version(Version.HTTP_1_1).followRedirects(Redirect.NEVER)
                .connectTimeout(CONNECT_TIMEOUT).build();
    }

    /**
     * Invoke an HTTP POST request to the given url and body.
     *
     * @param url URL to call.
     * @param body Body for the request
     * @param overrideHeaders If not null the given headers replace the corresponding standard headers (optional)
     * @return Result body as {@link String}.
     * @throws IOException if I/O error occurred
     * @throws InterruptedException if this blocking request was interrupted
     * @throws ICloudApiResponseException if the request failed (e.g. not OK HTTP return code)
     */
    public String post(String url, @Nullable String body, @Nullable List<Pair<String, String>> overrideHeaders)
            throws IOException, InterruptedException, ICloudApiResponseException {
        return request("POST", url, body, overrideHeaders);
    }

    /**
     * Invoke an HTTP GET request to the given url.
     *
     * @param url URL to call.
     * @param overrideHeaders If not null the given headers replace the corresponding standard headers
     * @return Result body as {@link String}.
     * @throws IOException if I/O error occurred
     * @throws InterruptedException if this blocking request was interrupted
     * @throws ICloudApiResponseException if the request failed (e.g. not OK HTTP return code)
     */
    public String get(String url, List<Pair<String, String>> overrideHeaders)
            throws IOException, InterruptedException, ICloudApiResponseException {
        return request("GET", url, null, overrideHeaders);
    }

    /**
     * Invoke an HTTP PUT request to the given url and body.
     *
     * @param url URL to call.
     * @param body Body for the request
     * @param overrideHeaders If not null the given headers replace the corresponding standard headers (optional)
     * @return Result body as {@link String}.
     * @throws IOException if I/O error occurred
     * @throws InterruptedException if this blocking request was interrupted
     * @throws ICloudApiResponseException if the request failed (e.g. not OK HTTP return code)
     */
    public String put(String url, @Nullable String body, @Nullable List<Pair<String, String>> overrideHeaders)
            throws IOException, InterruptedException, ICloudApiResponseException {
        return request("PUT", url, body, overrideHeaders);
    }

    private String request(String method, String url, @Nullable String body,
            @Nullable List<Pair<String, String>> overrideHeaders)
            throws IOException, InterruptedException, ICloudApiResponseException {
        SessionResponse response = exchange(method, url, body, overrideHeaders);
        if (response.statusCode() >= 300) {
            throw response.toException(url);
        }
        return response.body();
    }

    /**
     * Sends a request and returns status, headers and body. HTTP statuses are returned, not thrown. Redirects are
     * followed here. Cookies and session headers of every response are stored and persisted.
     *
     * @param method HTTP method
     * @param url URL to call
     * @param body request body or {@code null}
     * @param overrideHeaders headers that replace the standard and identity headers of the request
     * @return the final response
     * @throws IOException if an I/O error occurred or the request timed out
     * @throws InterruptedException if the request was interrupted
     */
    public SessionResponse exchange(String method, String url, @Nullable String body,
            @Nullable List<Pair<String, String>> overrideHeaders) throws IOException, InterruptedException {
        URI uri = URI.create(withClientParameters(url));
        String currentMethod = method;
        String currentBody = body;
        for (int hop = 0;; hop++) {
            HttpRequest request = buildRequest(currentMethod, uri, currentBody, overrideHeaders);
            logger.debug("iCloud request {} {}.", currentMethod, LogSafe.url(uri.toString()));
            HttpResponse<String> httpResponse = transport.send(request);
            String responseBody = httpResponse.body();
            SessionResponse response = new SessionResponse(httpResponse.statusCode(), httpResponse.headers(),
                    responseBody == null ? "" : responseBody);
            record(currentMethod, uri, response);

            URI next = hop < MAX_REDIRECTS ? redirectTarget(uri, response) : null;
            if (next == null) {
                return response;
            }
            if (response.statusCode() == 303 || (response.statusCode() != 307 && response.statusCode() != 308
                    && !"GET".equals(currentMethod) && !"HEAD".equals(currentMethod))) {
                currentMethod = "GET";
                currentBody = null;
            }
            uri = next;
        }
    }

    private HttpRequest buildRequest(String method, URI uri, @Nullable String body,
            @Nullable List<Pair<String, String>> overrideHeaders) {
        Builder builder = HttpRequest.newBuilder().uri(uri).timeout(requestTimeout);
        for (Pair<String, String> header : requestHeaders(uri, overrideHeaders)) {
            builder.header(header.getKey(), header.getValue());
        }
        String cookies = cookieJar.cookieHeader(uri);
        if (cookies != null) {
            builder.header("Cookie", cookies);
        }
        builder.method(method, body != null ? BodyPublishers.ofString(body) : BodyPublishers.noBody());
        return builder.build();
    }

    /** Standard headers, then the identity of the sign-in widget for idmsa, then the headers of the call. */
    private List<Pair<String, String>> requestHeaders(URI uri, @Nullable List<Pair<String, String>> overrideHeaders) {
        Map<String, Pair<String, String>> merged = new LinkedHashMap<>();
        List<Pair<String, String>> standard;
        synchronized (stateLock) {
            standard = new ArrayList<>(headers);
        }
        standard.forEach(h -> merged.put(h.getKey().toLowerCase(Locale.ROOT), h));
        if (IdmsaHeaders.IDMSA_HOST.equalsIgnoreCase(uri.getHost())) {
            List<Pair<String, String>> identity;
            synchronized (stateLock) {
                identity = IdmsaHeaders.build(Objects.requireNonNull(data.clientId), appId, data.scnt, data.sessionId,
                        data.authAttributes, ZoneId.systemDefault(), Instant.now());
            }
            identity.forEach(h -> merged.put(h.getKey().toLowerCase(Locale.ROOT), h));
        }
        if (overrideHeaders != null) {
            overrideHeaders.forEach(h -> merged.put(h.getKey().toLowerCase(Locale.ROOT), h));
        }
        return new ArrayList<>(merged.values());
    }

    /** Setup and Find My calls carry the client parameters that Apple expects. */
    private String withClientParameters(String url) {
        URI uri = URI.create(url);
        String host = uri.getHost();
        if (host == null || !host.toLowerCase(Locale.ROOT).endsWith(ICLOUD_DOMAIN_SUFFIX)) {
            return url;
        }
        String build = host.contains("fmipweb") ? FMIP_BUILD_NUMBER : SETUP_BUILD_NUMBER;
        String existing = uri.getRawQuery() == null ? "" : uri.getRawQuery();
        Map<String, String> parameters = new LinkedHashMap<>();
        parameters.put("clientBuildNumber", build);
        parameters.put("clientMasteringNumber", build);
        synchronized (stateLock) {
            parameters.put("clientId", Objects.requireNonNull(data.clientId));
            String localDsid = dsid;
            if (localDsid != null) {
                parameters.put("dsid", localDsid);
            }
        }
        StringBuilder result = new StringBuilder(url);
        char separator = existing.isEmpty() && !url.contains("?") ? '?' : '&';
        for (Map.Entry<String, String> parameter : parameters.entrySet()) {
            if (Arrays.stream(existing.split("&")).noneMatch(p -> p.startsWith(parameter.getKey() + "="))) {
                result.append(separator).append(parameter.getKey()).append('=')
                        .append(URLEncoder.encode(parameter.getValue(), StandardCharsets.UTF_8));
                separator = '&';
            }
        }
        return result.toString();
    }

    /**
     * @return the target of a redirect, {@code null} if the response is no redirect
     * @throws IOException if the target is not an https URL on an Apple or iCloud host, nothing is sent then
     */
    private @Nullable URI redirectTarget(URI current, SessionResponse response) throws IOException {
        int status = response.statusCode();
        if (status != 301 && status != 302 && status != 303 && status != 307 && status != 308) {
            return null;
        }
        String location = response.header("Location");
        if (location == null) {
            return null;
        }
        URI target;
        try {
            target = current.resolve(location);
        } catch (IllegalArgumentException e) {
            throw new IOException("Redirect target is not a valid URL");
        }
        if (!"https".equalsIgnoreCase(target.getScheme()) || !isAppleHost(target.getHost())) {
            throw new IOException("Redirect to a target that is not allowed");
        }
        return target;
    }

    /** Exact suffix match, so {@code apple.com.evil.example} is not accepted. */
    private static boolean isAppleHost(@Nullable String host) {
        if (host == null) {
            return false;
        }
        String lower = host.toLowerCase(Locale.ROOT);
        for (String domain : ALLOWED_REDIRECT_DOMAINS) {
            if (lower.equals(domain) || lower.endsWith("." + domain)) {
                return true;
            }
        }
        return false;
    }

    private void record(String method, URI uri, SessionResponse response) {
        cookieJar.ingest(uri, response.headers().allValues("Set-Cookie"));
        synchronized (stateLock) {
            captureHeaders(response);
        }
        persist();
        if (logger.isTraceEnabled()) {
            logger.trace("{} {} -> {}, headers {}, body length {}.", method, LogSafe.url(uri.toString()),
                    response.statusCode(), new TreeSet<>(response.headers().map().keySet()), response.body().length());
        }
    }

    private void captureHeaders(SessionResponse response) {
        String value = response.header("X-Apple-ID-Account-Country");
        if (value != null) {
            data.accountCountry = value;
        }
        value = response.header("X-Apple-ID-Session-Id");
        if (value != null) {
            data.sessionId = value;
        }
        value = response.header("X-Apple-Session-Token");
        if (value != null) {
            data.sessionToken = value;
        }
        value = response.header("X-Apple-TwoSV-Trust-Token");
        if (value != null) {
            data.trustToken = value;
        }
        value = response.header("scnt");
        if (value != null) {
            data.scnt = value;
        }
        value = response.header("X-Apple-Auth-Attributes");
        if (value != null) {
            data.authAttributes = value;
        }
        value = response.header("X-Apple-TwoSV-Trust-Eligible");
        if (value != null) {
            trustEligible = "true".equalsIgnoreCase(value.trim());
        }
        String challenge = response.header("X-Apple-HC-Challenge");
        String bits = response.header("X-APPLE-HC-BITS");
        if (challenge != null && bits != null) {
            try {
                hashcash = new Hashcash(Integer.parseInt(bits.trim()), challenge);
            } catch (NumberFormatException e) {
                logger.debug("Ignoring hashcash challenge with unreadable bits.");
            }
        }
    }

    /** Writes the session data. Nothing is written after {@link #close()}, so a removed Thing leaves no data. */
    private void persist() {
        synchronized (persistLock) {
            if (closed) {
                return;
            }
            String json;
            synchronized (stateLock) {
                data.cookies = cookieJar.snapshot();
                data.version = ICloudSessionData.CURRENT_VERSION;
                json = String.valueOf(JsonUtils.toJson(data));
            }
            stateStorage.put(SESSION_DATA_KEY, json);
        }
    }

    /**
     * Sets default HTTP headers, for HTTP requests.
     *
     * @param headers HTTP headers to use for requests
     */
    @SafeVarargs
    public final void setDefaultHeaders(Pair<String, String>... headers) {
        synchronized (stateLock) {
            this.headers = Arrays.asList(headers);
        }
    }

    /**
     * Binds the session to an account. Data of another account, cookies included, is discarded.
     *
     * @param accountHash hash of the Apple ID, see {@link #accountHash(String)}
     */
    public void bindAccount(String accountHash) {
        synchronized (stateLock) {
            String stored = data.accountHash;
            if (stored != null && !stored.equals(accountHash)) {
                resetAllLocked();
            }
            // Data of a version without the hash cannot be attributed and is adopted.
            data.accountHash = accountHash;
        }
        persist();
    }

    /**
     * @param appleId Apple ID
     * @return lower-case hex SHA-256 of the trimmed, lower-cased Apple ID
     */
    public static String accountHash(String appleId) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(appleId.trim().toLowerCase(Locale.ROOT).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }

    /**
     * Discards the values of the current sign-in. Trust token, client ID and cookies are kept.
     */
    public void resetTransient() {
        synchronized (stateLock) {
            resetTransientLocked();
        }
        persist();
    }

    /**
     * Discards only the trust token and the trust cookie. The values of the current sign-in stay, so a 2-FA can
     * continue on the same session.
     */
    public void discardTrust() {
        synchronized (stateLock) {
            data.trustToken = null;
            cookieJar.remove("X-APPLE-WEBAUTH-HSA-TRUST");
        }
        persist();
    }

    private void resetTransientLocked() {
        data.scnt = null;
        data.sessionId = null;
        data.authAttributes = null;
        data.sessionToken = null;
        trustEligible = false;
        appId = null;
        hashcash = null;
    }

    private void resetAllLocked() {
        resetTransientLocked();
        String hash = data.accountHash;
        data = new ICloudSessionData();
        data.accountHash = hash;
        data.clientId = UUID.randomUUID().toString();
        cookieJar.clear();
        dsid = null;
    }

    /**
     * Stops the session. The HTTP client is shut down and no data is persisted any more.
     */
    public void close() {
        closed = true;
        HttpClient localClient = client;
        if (localClient != null) {
            localClient.shutdownNow();
        }
    }

    /**
     * Deletes the stored session data. Holds the same lock as the writes, so a write that is running finishes
     * before and no write follows.
     */
    public void deleteData() {
        synchronized (persistLock) {
            closed = true;
            stateStorage.remove(SESSION_DATA_KEY);
        }
    }

    /**
     * @return sessionToken
     */
    public @Nullable String getSessionToken() {
        synchronized (stateLock) {
            return data.sessionToken;
        }
    }

    /**
     * @return trustToken
     */
    public @Nullable String getTrustToken() {
        synchronized (stateLock) {
            return data.trustToken;
        }
    }

    /**
     * @return client ID of the account
     */
    public String getClientId() {
        synchronized (stateLock) {
            return Objects.requireNonNull(data.clientId);
        }
    }

    /**
     * @return {@code true} if session token is not empty.
     */
    public boolean hasToken() {
        String sessionToken = getSessionToken();
        return sessionToken != null && !sessionToken.isEmpty();
    }

    /**
     * @return accountCountry
     */
    public @Nullable String getAccountCountry() {
        synchronized (stateLock) {
            return data.accountCountry;
        }
    }

    /**
     * @return {@code true} if Apple signalled that the browser can be trusted ({@code X-Apple-TwoSV-Trust-Eligible})
     */
    public boolean isTrustEligible() {
        synchronized (stateLock) {
            return trustEligible;
        }
    }

    /**
     * @return {@code appleOAuth.requestor.id} of the current sign-in, if known
     */
    public @Nullable String getAppId() {
        synchronized (stateLock) {
            return appId;
        }
    }

    /**
     * @param appId {@code appleOAuth.requestor.id} of the current sign-in
     */
    public void setAppId(@Nullable String appId) {
        synchronized (stateLock) {
            this.appId = appId;
        }
    }

    /**
     * @return the hashcash challenge of the current sign-in, if Apple sent one
     */
    public @Nullable Hashcash getHashcash() {
        synchronized (stateLock) {
            return hashcash;
        }
    }

    /**
     * @param hashcash the hashcash challenge of the current sign-in
     */
    public void setHashcash(@Nullable Hashcash hashcash) {
        synchronized (stateLock) {
            this.hashcash = hashcash;
        }
    }

    /**
     * @param dsid account ID that Apple expects in setup and Find My requests, once known
     */
    public void setDsid(@Nullable String dsid) {
        synchronized (stateLock) {
            this.dsid = dsid;
        }
    }
}

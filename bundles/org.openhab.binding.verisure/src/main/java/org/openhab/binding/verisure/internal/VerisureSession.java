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
package org.openhab.binding.verisure.internal;

import static org.openhab.binding.verisure.internal.VerisureBindingConstants.*;

import java.math.BigDecimal;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.BooleanSupplier;
import java.util.regex.Pattern;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.BytesRequestContent;
import org.eclipse.jetty.client.ContentResponse;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.HttpResponseException;
import org.eclipse.jetty.client.Request;
import org.eclipse.jetty.http.HttpCookie;
import org.eclipse.jetty.http.HttpCookieStore;
import org.eclipse.jetty.http.HttpHeader;
import org.eclipse.jetty.http.HttpMethod;
import org.eclipse.jetty.http.HttpStatus;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.openhab.binding.verisure.internal.dto.VerisureAlarmsDTO;
import org.openhab.binding.verisure.internal.dto.VerisureBaseThingDTO.Gui;
import org.openhab.binding.verisure.internal.dto.VerisureBatteryStatusDTO;
import org.openhab.binding.verisure.internal.dto.VerisureBatteryStatusDTO.Battery;
import org.openhab.binding.verisure.internal.dto.VerisureBroadbandConnectionsDTO;
import org.openhab.binding.verisure.internal.dto.VerisureClimatesDTO;
import org.openhab.binding.verisure.internal.dto.VerisureDoorWindowsDTO;
import org.openhab.binding.verisure.internal.dto.VerisureEventLogDTO;
import org.openhab.binding.verisure.internal.dto.VerisureGatewayDTO;
import org.openhab.binding.verisure.internal.dto.VerisureGatewayDTO.CommunicationState;
import org.openhab.binding.verisure.internal.dto.VerisureInstallationInfoDTO;
import org.openhab.binding.verisure.internal.dto.VerisureInstallationsDTO.Owainstallation;
import org.openhab.binding.verisure.internal.dto.VerisureMiceDetectionDTO;
import org.openhab.binding.verisure.internal.dto.VerisureSmartLockConfigurationDTO;
import org.openhab.binding.verisure.internal.dto.VerisureSmartLocksDTO;
import org.openhab.binding.verisure.internal.dto.VerisureSmartPlugsDTO;
import org.openhab.binding.verisure.internal.dto.VerisureSystemHealthDTO;
import org.openhab.binding.verisure.internal.dto.VerisureThingDTO;
import org.openhab.binding.verisure.internal.dto.VerisureUserPresencesDTO;
import org.openhab.binding.verisure.internal.handler.VerisureThingHandler;
import org.openhab.core.storage.Storage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import com.google.gson.JsonSyntaxException;

/**
 * This class performs the communication with Verisure My Pages.
 *
 * @author Jarle Hjortland - Initial contribution
 * @author Jan Gustafsson - Re-design and support for several sites and update to new Verisure API
 *
 */
@NonNullByDefault
public class VerisureSession {

    @NonNullByDefault({})
    private final Map<String, VerisureThingDTO> verisureThings = new ConcurrentHashMap<>();
    private final Map<String, VerisureThingHandler<?>> verisureHandlers = new ConcurrentHashMap<>();
    private final Logger logger = LoggerFactory.getLogger(VerisureSession.class);
    private final Gson gson = new Gson();
    private final Set<DeviceStatusListener<VerisureThingDTO>> deviceStatusListeners = ConcurrentHashMap.newKeySet();
    private final Map<BigDecimal, VerisureInstallation> verisureInstallations = new ConcurrentHashMap<>();
    private static final List<String> APISERVERLIST = Arrays.asList("https://mypages-api01.verisure.com",
            "https://mypages-api02.verisure.com");
    private long climateRefreshIntervalMs = 0;
    private final Map<BigDecimal, Long> lastClimateRefresh = new ConcurrentHashMap<>();
    private int apiServerInUseIndex = 0;
    private int numberOfEvents = 15;
    private static final int REQUEST_TIMEOUT_MS = 10_000;
    private static final Pattern PIN_CODE = Pattern.compile("(\"code\"\\s*:\\s*\")[^\"]*\"");
    private static final String USER_NAME = "username";
    private static final String VID = "vid";
    private static final String JSESSIONID = "JSESSIONID";
    private static final String VS_ACCESS = "vs-access";
    private static final String VS_RESFRESH = "vs-refresh";
    private static final String STEP_UP_TOKEN = "stepUpToken";
    private static final String TRUST_TOKEN_NAME = "trustTokenName";
    private static final String TRUST_TOKEN_VALUE = "trustTokenValue";
    private String apiServerInUse = APISERVERLIST.get(apiServerInUseIndex);
    private String authstring = "";
    private @Nullable String csrf;
    private @Nullable String pinCode;
    private HttpClient httpClient;
    private String userName = "";
    private String password = "";
    private String vid = "";
    private @Nullable String vsAccess = "";
    private String vsRefresh = "";
    private String jsessionId = "";
    private @Nullable String mfaCode;
    private boolean installationsLoaded;
    private volatile boolean disposed;
    private final Set<Request> requests = new HashSet<>();
    private final VerisureMfaState mfaState;
    private final Storage<String> storage;
    private final String trustTokenKey;

    /**
     * @param trustTokenKey the key the trust token of the bridge is stored with
     */
    public VerisureSession(HttpClient httpClient, VerisureMfaState mfaState, Storage<String> storage,
            String trustTokenKey) {
        this.httpClient = httpClient;
        this.mfaState = mfaState;
        this.storage = storage;
        this.trustTokenKey = trustTokenKey;
    }

    public boolean initialize(@Nullable String authstring, @Nullable String pinCode, String userName, String password,
            @Nullable String mfaCode) {
        if (authstring != null) {
            this.authstring = authstring;
            this.pinCode = pinCode;
            this.userName = userName;
            this.password = password;
            this.mfaCode = mfaCode;
            try {
                // The client is shared, so the cookies can belong to the session of another user
                if (!cookieStore().claim(this, userName, () -> disposed)) {
                    return false;
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
            // Forgets the trusted device of another user
            loadTrustToken(userName);
            if (!mfaState.isCodeRequested(userName) || !mfaState.isNewCode(mfaCode)) {
                // Saving the bridge configuration without a new code requests a new one
                mfaState.restart();
            }

            if (logIn()) {
                return getInstallations();
            } else {
                return false;
            }
        }
        return false;
    }

    public boolean refresh() {
        if (logIn()) {
            // The login can have failed when the bridge was initialized
            if ((installationsLoaded || getInstallations()) && updateStatus()) {
                return true;
            }
        }
        return false;
    }

    /**
     * Stops the session from logging in and from changing the cookies or the trust token, and aborts its requests.
     * The next session does not get the cookie store before these requests have ended.
     */
    public void dispose() {
        synchronized (storage) {
            disposed = true;
        }
        synchronized (requests) {
            Throwable cause = new CancellationException("The session is disposed");
            List.copyOf(requests).forEach(request -> request.abort(cause));
        }
    }

    /**
     * Sends a request that {@link #dispose()} aborts and that the next session waits for.
     */
    ContentResponse send(Request request) throws ExecutionException, InterruptedException, TimeoutException {
        synchronized (requests) {
            if (disposed || !cookieStore().begin(this)) {
                throw new ExecutionException(new CancellationException("The session is disposed"));
            }
            requests.add(request);
        }
        if (request.getTimeout() <= 0) {
            // The next session waits for the request
            request.timeout(REQUEST_TIMEOUT_MS, TimeUnit.MILLISECONDS);
        }
        // An interrupted send returns before the request has ended
        request.onComplete(result -> ended(request));
        try {
            return request.send();
        } catch (RuntimeException e) {
            // The request was never sent
            ended(request);
            throw e;
        }
    }

    private void ended(Request request) {
        synchronized (requests) {
            if (requests.remove(request)) {
                cookieStore().end();
            }
        }
    }

    /**
     * Ends the session at Verisure, the next login starts from scratch.
     */
    public void clearCookies() {
        cookieStore().release(this);
    }

    /**
     * @return the data without the PIN code of an alarm or lock command
     */
    static String hidePinCode(String data) {
        return PIN_CODE.matcher(data).replaceAll("$1***\"");
    }

    public int sendCommand(String url, String data, BigDecimal installationId) {
        logger.debug("Sending command with URL {}", url);
        try {
            int httpResultCode = setSessionCookieAuthLogin();
            if (httpResultCode == HttpStatus.OK_200) {
                configureInstallationInstance(installationId);
                return postVerisureAPI(url, data, GraphQLErrors.FAIL);
            } else {
                return httpResultCode;
            }
        } catch (ExecutionException | InterruptedException | TimeoutException e) {
            logger.debug("Failed to send command {}", e.getMessage());
        }
        return HttpStatus.BAD_REQUEST_400;
    }

    public boolean unregisterDeviceStatusListener(
            DeviceStatusListener<? extends VerisureThingDTO> deviceStatusListener) {
        return deviceStatusListeners.remove(deviceStatusListener);
    }

    @SuppressWarnings("unchecked")
    public boolean registerDeviceStatusListener(DeviceStatusListener<? extends VerisureThingDTO> deviceStatusListener) {
        return deviceStatusListeners.add((DeviceStatusListener<VerisureThingDTO>) deviceStatusListener);
    }

    @SuppressWarnings({ "unchecked" })
    /**
     * Sends a GraphQL operation and returns the answer, for operations where the caller needs more than the outcome.
     *
     * @return the response, or null if the request failed
     */
    public @Nullable JsonObject postGraphQL(String data, BigDecimal installationId) {
        try {
            if (setSessionCookieAuthLogin() != HttpStatus.OK_200) {
                return null;
            }
            configureInstallationInstance(installationId);
            JsonElement root = postJSONVerisureAPI(START_GRAPHQL, data, JsonElement.class);
            if (root instanceof JsonArray array && !array.isEmpty()) {
                root = array.get(0);
            }
            return root instanceof JsonObject object ? object : null;
        } catch (ExecutionException | InterruptedException | TimeoutException | JsonSyntaxException
                | PostToAPIException e) {
            logger.debug("Failed to send a POST to the API {}", e.getMessage());
            return null;
        }
    }

    public <T extends VerisureThingDTO> @Nullable T getVerisureThing(String deviceId, Class<T> thingType) {
        VerisureThingDTO thing = verisureThings.get(deviceId);
        if (thingType.isInstance(thing)) {
            return (T) thing;
        }
        return null;
    }

    public <T extends VerisureThingDTO> @Nullable T getVerisureThing(String deviceId) {
        VerisureThingDTO thing = verisureThings.get(deviceId);
        if (thing != null) {
            @SuppressWarnings("unchecked")
            T thing2 = (T) thing;
            return thing2;
        }
        return null;
    }

    public @Nullable VerisureThingHandler<?> getVerisureThinghandler(String deviceId) {
        VerisureThingHandler<?> thingHandler = verisureHandlers.get(deviceId);
        return thingHandler;
    }

    public void setVerisureThingHandler(VerisureThingHandler<?> vth, String deviceId) {
        verisureHandlers.put(deviceId, vth);
    }

    public void removeVerisureThingHandler(String deviceId) {
        verisureHandlers.remove(deviceId);
    }

    public Collection<VerisureThingDTO> getVerisureThings() {
        return verisureThings.values();
    }

    public @Nullable String getCsrf() {
        return csrf;
    }

    public @Nullable String getPinCode() {
        return pinCode;
    }

    public String getApiServerInUse() {
        return apiServerInUse;
    }

    public void setApiServerInUse(String apiServerInUse) {
        this.apiServerInUse = apiServerInUse;
    }

    public String getNextApiServer() {
        apiServerInUseIndex++;
        if (apiServerInUseIndex > (APISERVERLIST.size() - 1)) {
            apiServerInUseIndex = 0;
        }
        return APISERVERLIST.get(apiServerInUseIndex);
    }

    public void setNumberOfEvents(int numberOfEvents) {
        this.numberOfEvents = numberOfEvents;
    }

    public void configureInstallationInstance(BigDecimal installationId)
            throws ExecutionException, InterruptedException, TimeoutException {
        String url = SET_INSTALLATION + installationId;
        send(httpClient.newRequest(url));
    }

    public @Nullable String getCsrfToken() throws ExecutionException, InterruptedException, TimeoutException {
        String html = null;
        SwitchableCookieStore cookieStore = cookieStore();
        // The login page is fetched without the cookies of the session
        cookieStore.setTemporary(this, new HttpCookieStore.Empty());
        try {
            ContentResponse response = send(httpClient.newRequest(LOGIN).method(HttpMethod.GET));
            html = response.getContentAsString();
            logger.trace("url: {} html: {}", LOGIN, html);
        } finally {
            cookieStore.setTemporary(this, null);
        }

        Document htmlDocument = Jsoup.parse(html);
        Element nameInput = htmlDocument.select("input[name=_csrf]").first();
        if (nameInput != null) {
            return nameInput.attr("value");
        } else {
            return null;
        }
    }

    public @Nullable String getPinCode(BigDecimal installationId) {
        VerisureInstallation inst = verisureInstallations.get(installationId);
        if (inst != null) {
            return inst.getPinCode();
        } else {
            logger.debug("Installation is null!");
            return null;
        }
    }

    private void analyzeCookies() {
        HttpCookieStore c = cookies();
        List<HttpCookie> cookies = c.all();
        final List<HttpCookie> unmodifiableList = List.of(cookies.toArray(new HttpCookie[] {}));
        unmodifiableList.forEach(cookie -> {
            logger.trace("Response Cookie: {}", cookie.getName());
            if (VID.equals(cookie.getName())) {
                vid = cookie.getValue();
            } else if (VS_ACCESS.equals(cookie.getName())) {
                vsAccess = cookie.getValue();
            } else if (VS_RESFRESH.equals(cookie.getName())) {
                vsRefresh = cookie.getValue();
            } else if (JSESSIONID.equals(cookie.getName())) {
                jsessionId = cookie.getValue();
            }
        });
    }

    private boolean addRequiredCookies(HttpCookieStore from, HttpCookieStore to, URI authUri) {
        boolean hasAllRequired = true;
        String[] requiredCookies = { VID, USER_NAME, JSESSIONID };

        for (String cookieName : requiredCookies) {
            Optional<HttpCookie> cookie = from.all().stream().filter(c -> c.getName().equals(cookieName)).findFirst();
            if (cookie.isPresent()) {
                logger.debug("Adding cookie: {}", cookieName);
                to.add(authUri, cookie.get());
            } else {
                logger.debug("Missing required cookie: {}", cookieName);
                hasAllRequired = false;
            }
        }
        return hasAllRequired;
    }

    private void logTraceWithPattern(int responseStatus, String content) {
        if (logger.isTraceEnabled()) {
            String pattern = "(?m)^\\s*\\r?\\n|\\r?\\n\\s*(?!.*\\r?\\n)";
            String replacement = "";
            logger.trace("HTTP Response ({}) Body:{}", responseStatus, content.replaceAll(pattern, replacement));
        }
    }

    private boolean areWeLoggedIn() throws ExecutionException, InterruptedException, TimeoutException {
        logger.debug("Checking if session is valid");

        int statusCode = checkSessionStatus();
        if (statusCode == HttpStatus.OK_200) {
            logger.debug("Session is valid");
            return true;
        } else if (statusCode == HttpStatus.UNAUTHORIZED_401 && !vsRefresh.isEmpty()) {
            logger.debug("Session expired, attempting token refresh");
            if (refreshTokens()) {
                statusCode = checkSessionStatus();
                return statusCode == HttpStatus.OK_200;
            } else {
                logger.debug("Token refresh failed, will need to perform full login");
                vsRefresh = "";
                return false;
            }
        } else {
            logger.debug("Session invalid (status code: {}), need to login", statusCode);
            return false;
        }
    }

    private int checkSessionStatus() throws ExecutionException, InterruptedException, TimeoutException {
        String url = START_GRAPHQL;
        String queryQLAccountInstallations = """
                [{
                    "operationName": "AccountInstallations",
                    "variables": {
                        "email": "%s"
                    },
                    "query": "query AccountInstallations($email: String!) {\\n  account(email: $email) {\\n    owainstallations {\\n      giid\\n      alias\\n      type\\n      subsidiary\\n      dealerId\\n      __typename\\n    }\\n    __typename\\n  }\\n}\\n"
                }]
                """
                .formatted(userName);
        return postVerisureAPI(url, queryQLAccountInstallations);
    }

    private boolean refreshTokens() {
        HttpCookieStore originalCookieStore = cookieStore().getDelegate();

        if (vsRefresh.isEmpty()) {
            logger.debug("No refresh token available, need full login");
            return false;
        }

        try {
            HttpCookieStore tempCookieStore = new HttpCookieStore.Default();
            URI authUri = new URI(apiServerInUse);
            if (!addRequiredCookies(originalCookieStore, tempCookieStore, authUri)) {
                logger.debug("Missing required Incapsula cookies, might fail");
            }
            HttpCookie vsRefreshCookie = HttpCookie.build(VS_RESFRESH, vsRefresh).build();
            tempCookieStore.add(authUri, vsRefreshCookie);
            cookieStore().setDelegate(this, tempCookieStore);
        } catch (URISyntaxException e) {
            Throwable cause = e.getCause();
            logger.debug("Invalid URI: {}", cause != null ? cause.getMessage() : e.getMessage());
        }

        int httpStatusCode = postVerisureAPI(AUTH_TOKEN, "empty");
        switch (httpStatusCode) {
            case HttpStatus.OK_200:
                try {
                    analyzeCookies();
                    return true;
                } catch (Exception e) {
                    logger.warn("Failed to parse token response: {}", e.getMessage());
                    return false;
                }
            case HttpStatus.UNAUTHORIZED_401:
                logger.debug("Refresh token expired or invalid, need full login");
                vsRefresh = "";
                return false;
            default:
                logger.debug("Unexpected status code during token refresh: {}", httpStatusCode);
                return false;
        }
    }

    private ContentResponse postVerisureAPI(String url, String data, boolean isJSON)
            throws ExecutionException, InterruptedException, TimeoutException {
        logger.debug("postVerisureAPI URL: {} Data:{}", url, url.contains(AUTH_MFA) ? "<hidden>" : hidePinCode(data));

        Request request = httpClient.newRequest(url).method(HttpMethod.POST);
        request.timeout(REQUEST_TIMEOUT_MS, TimeUnit.MILLISECONDS);

        // 1. General Headers
        if (isJSON) {
            request.headers(h -> h.add(HttpHeader.CONTENT_TYPE, "application/json"));
        } else {
            if (csrf != null) {
                request.headers(h -> h.add("X-CSRF-TOKEN", csrf));
            }
        }

        // Mimic Browser - add Accept-Language and Accept-Encoding
        request.headers(h -> {
            h.add(HttpHeader.ACCEPT, "application/json");
            h.add(HttpHeader.ORIGIN, "https://mypages.verisure.com");
            h.add(HttpHeader.ACCEPT_LANGUAGE, "sv-SE,sv;q=0.9,en-US;q=0.8,en;q=0.7");
            h.add(HttpHeader.ACCEPT_ENCODING, "gzip, deflate, br, zstd");
        });

        // 2. Authentication Logic
        if (url.contains(AUTH_LOGIN) || url.contains(AUTH_TOKEN) || url.contains(AUTH_MFA)
                || url.contains(AUTH_TRUST)) {
            request.headers(h -> h.add("APPLICATION_ID", "MyPages_Login"));
            // Add Sec-Fetch headers for auth endpoints (same-site)
            request.headers(h -> {
                h.add("Sec-Fetch-Dest", "empty");
                h.add("Sec-Fetch-Mode", "cors");
                h.add("Sec-Fetch-Site", "same-site");
            });
            if (url.contains(AUTH_LOGIN)) {
                String basicAuthentication = Base64.getEncoder().encodeToString((userName + ":" + password).getBytes());
                request.headers(h -> h.add("authorization", "Basic " + basicAuthentication));
            }
        } else {
            // Add Bearer Token for GraphQL and other API calls
            if (vsAccess != null && !vsAccess.isEmpty()) {
                request.headers(h -> h.add(HttpHeader.AUTHORIZATION, "Bearer " + vsAccess));
            }

            // The schema served by this endpoint depends on the application id
            if (url.endsWith(START_GRAPHQL_MYPAGES)) {
                request.headers(h -> h.add("APPLICATION_ID", "MyPages_Login"));
            }

            // Handle Legacy Login Headers for j_spring_security_check
            if (url.contains(LOGON_SUF)) {
                // Note: Content-Type is set via request.content() below, don't set it here to avoid duplicates
                request.headers(h -> {
                    h.add(HttpHeader.REFERER, "https://mypages.verisure.com/login");
                    h.add("X-Vs-Refresh", vsRefresh);
                    h.add("X-Vs-Single-Sign-On", "false");
                });
                // Add Sec-Fetch headers for same-origin request
                request.headers(h -> {
                    h.add("Sec-Fetch-Dest", "empty");
                    h.add("Sec-Fetch-Mode", "cors");
                    h.add("Sec-Fetch-Site", "same-origin");
                });
            }
        }

        // 3. Body Content
        if (!"empty".equals(data)) {
            if (url.contains(LOGON_SUF)) {
                // URL encode the username (e.g. '@' -> '%40')
                // Note: the 'data' parameter is ignored for LOGON_SUF - we always use userName
                String encodedData = "j_username=" + java.net.URLEncoder.encode(userName, StandardCharsets.UTF_8);
                request.body(new BytesRequestContent("application/x-www-form-urlencoded; charset=UTF-8",
                        encodedData.getBytes(StandardCharsets.UTF_8)));
            } else if (isJSON) {
                // For JSON requests, use BytesRequestContent without content-type to avoid duplicate header
                // Content-Type is already set above via request.headers(h -> h.add())
                request.body(new BytesRequestContent(data.getBytes(StandardCharsets.UTF_8)));
            } else {
                request.body(new BytesRequestContent("application/x-www-form-urlencoded; charset=UTF-8",
                        data.getBytes(StandardCharsets.UTF_8)));
            }
        }

        logger.debug("HTTP POST Request {}.", request.toString());
        // Log cookies being sent for debugging
        if (url.contains(LOGON_SUF)) {
            HttpCookieStore cookieStore = cookies();
            try {
                URI requestUri = new URI(url);
                List<String> cookies = cookieStore.match(requestUri).stream().map(HttpCookie::getName).toList();
                logger.debug("Cookies being sent to {}: {}", url, cookies);
            } catch (URISyntaxException e) {
                logger.debug("Could not parse URI for cookie logging");
            }
        }
        return send(request);
    }

    private <T> T postJSONVerisureAPI(String url, String data, Class<T> jsonClass)
            throws ExecutionException, InterruptedException, TimeoutException, JsonSyntaxException, PostToAPIException {
        for (int cnt = 0; cnt < APISERVERLIST.size(); cnt++) {
            ContentResponse response = postVerisureAPI(apiServerInUse + url, data, Boolean.TRUE);
            logger.debug("HTTP Response ({})", response.getStatus());
            if (response.getStatus() == HttpStatus.OK_200) {
                String content = response.getContentAsString();
                if (content.contains("\"message\":\"Request Failed") && content.contains("503")) {
                    // Maybe Verisure has switched API server in use?
                    logger.debug("Changed API server! Response: {}", content);
                    setApiServerInUse(getNextApiServer());
                } else if (content.contains("\"message\":\"Request Failed")
                        && content.contains("Invalid session cookie")) {
                    throw new PostToAPIException("Invalid session cookie");
                } else {
                    String contentChomped = content.trim();
                    logger.trace("Response body: {}", content);
                    return gson.fromJson(contentChomped, jsonClass);
                }
            } else {
                String content = response.getContentAsString();
                logger.debug("Failed to send POST, Http status code: {}", response.getStatus());
                logger.debug("HTTP {} Response body: {}", response.getStatus(), content);
            }
        }
        throw new PostToAPIException("Failed to POST to API");
    }

    private enum GraphQLErrors {
        IGNORE,
        FAIL
    }

    private int postVerisureAPI(String urlString, String data) {
        return postVerisureAPI(urlString, data, GraphQLErrors.IGNORE);
    }

    private int postVerisureAPI(String urlString, String data, GraphQLErrors graphQLErrors) {
        return postVerisureAPIResponse(urlString, data, graphQLErrors).status();
    }

    private record ApiResponse(int status, String body) {
        ApiResponse(int status) {
            this(status, "");
        }
    }

    private ApiResponse postVerisureAPIResponse(String urlString, String data, GraphQLErrors graphQLErrors) {
        String url;
        if (urlString.contains("https://mypages.verisure.com")) {
            url = urlString;
        } else {
            url = apiServerInUse + urlString;
        }

        for (int cnt = 0; cnt < APISERVERLIST.size(); cnt++) {
            try {
                ContentResponse response = postVerisureAPI(url, data, Boolean.FALSE);
                logger.debug("HTTP Response ({})", response.getStatus());
                int httpStatus = response.getStatus();
                if (httpStatus == HttpStatus.OK_200) {
                    String content = response.getContentAsString();
                    if (content.contains("\"message\":\"Request Failed. Code 503 from")) {
                        if (url.contains("https://mypages.verisure.com")) {
                            // Not an API URL
                            return new ApiResponse(HttpStatus.SERVICE_UNAVAILABLE_503);
                        } else {
                            // Maybe Verisure has switched API server in use
                            setApiServerInUse(getNextApiServer());
                            url = apiServerInUse + urlString;
                        }
                    } else {
                        // The answers to the login requests hold tokens
                        if (!urlString.contains("/auth/")) {
                            logTraceWithPattern(httpStatus, content);
                        }
                        String error = graphQLErrors == GraphQLErrors.FAIL ? getGraphQLError(content) : null;
                        if (error != null) {
                            logger.warn("Command rejected by the API: {}", error);
                            return new ApiResponse(HttpStatus.BAD_REQUEST_400);
                        }
                        return new ApiResponse(httpStatus, content);
                    }
                } else if (httpStatus == HttpStatus.BAD_REQUEST_400) {
                    String content = response.getContentAsString();
                    logger.debug("HTTP 400 Response body: {}", content);
                    setApiServerInUse(getNextApiServer());
                    if (urlString.contains("https://mypages.verisure.com")) {
                        url = urlString;
                    } else {
                        url = apiServerInUse + urlString;
                    }
                } else {
                    logger.debug("Failed to send POST, Http status code: {}", response.getStatus());
                }
            } catch (ExecutionException | InterruptedException | TimeoutException e) {
                logger.debug("Failed to send a POST to the API {}", e.getMessage());
                return new ApiResponse(HttpStatus.UNAUTHORIZED_401);
            }
        }
        return new ApiResponse(HttpStatus.SERVICE_UNAVAILABLE_503);
    }

    /**
     * The API reports a failed GraphQL operation as HTTP 200 with an errors array.
     */
    private @Nullable String getGraphQLError(String content) {
        try {
            JsonElement root = JsonParser.parseString(content);
            if (root.isJsonArray() && !root.getAsJsonArray().isEmpty()) {
                root = root.getAsJsonArray().get(0);
            }
            if (!root.isJsonObject() || !(root.getAsJsonObject().get("errors") instanceof JsonArray errors)
                    || errors.isEmpty() || !errors.get(0).isJsonObject()) {
                return null;
            }
            JsonObject error = errors.get(0).getAsJsonObject();
            if (error.get("data") instanceof JsonObject data && data.get("errorMessage") instanceof JsonPrimitive msg) {
                return msg.getAsString();
            }
            return error.get("message") instanceof JsonPrimitive msg ? msg.getAsString() : error.toString();
        } catch (JsonSyntaxException e) {
            return null;
        }
    }

    private int setSessionCookieAuthLogin() throws ExecutionException, InterruptedException, TimeoutException {
        String url = AUTH_LOGIN;
        int httpStatusCode = postVerisureAPI(url, "empty");
        analyzeCookies();
        return httpStatusCode;
    }

    private boolean getInstallations() {
        String url = START_GRAPHQL;
        String queryQLAccountInstallations = """
                [{
                    "operationName": "AccountInstallations",
                    "variables": {
                        "email": "%s"
                    },
                    "query": "query AccountInstallations($email: String!) {\\n  account(email: $email) {\\n    owainstallations {\\n      giid\\n      alias\\n      type\\n      subsidiary\\n      dealerId\\n      __typename\\n    }\\n    __typename\\n  }\\n}\\n"
                }]
                """
                .formatted(userName);
        try {
            List<Owainstallation> owaInstList = getOwaInstallations(
                    postJSONVerisureAPI(url, queryQLAccountInstallations, JsonElement.class));
            if (owaInstList == null) {
                logger.debug("No installations in the response from the API");
                return false;
            }
            logger.debug("Installations: {}", owaInstList);
            boolean pinCodesMatchInstallations = true;
            List<String> pinCodes = null;
            String pinCode = this.pinCode;
            if (pinCode != null) {
                pinCodes = Arrays.asList(pinCode.split(","));
                if (owaInstList.size() != pinCodes.size()) {
                    logger.debug("Number of installations {} does not match number of pin codes configured {}",
                            owaInstList.size(), pinCodes.size());
                    pinCodesMatchInstallations = false;
                }
            } else {
                logger.debug("No pin-code defined for user {}", userName);
            }

            for (int i = 0; i < owaInstList.size(); i++) {
                VerisureInstallation vInst = new VerisureInstallation();
                Owainstallation owaInstallation = owaInstList.get(i);
                String installationId = owaInstallation.getGiid();
                if (owaInstallation.getAlias() != null && installationId != null) {
                    vInst.setInstallationId(new BigDecimal(installationId));
                    vInst.setInstallationName(owaInstallation.getAlias());
                    if (pinCode != null && pinCodes != null) {
                        int pinCodeIndex = pinCodesMatchInstallations ? i : 0;
                        vInst.setPinCode(pinCodes.get(pinCodeIndex));
                        logger.debug("Setting configured pincode index[{}] to installation ID {}", pinCodeIndex,
                                installationId);
                    }
                    verisureInstallations.put(new BigDecimal(installationId), vInst);
                } else {
                    logger.warn("Failed to get alias and/or giid");
                    return false;
                }
            }
            csrf = getCsrfToken();
            logger.debug("Got CSRF: {}", csrf != null);
        } catch (ExecutionException | InterruptedException | TimeoutException | JsonSyntaxException
                | PostToAPIException e) {
            logger.warn("Failed to send a POST to the API {}", e.getMessage());
            return false;
        }
        installationsLoaded = true;
        return true;
    }

    /**
     * @return the installations, or null if the API answered with an error instead of the account
     */
    static @Nullable List<Owainstallation> getOwaInstallations(@Nullable JsonElement response) {
        // An error response has no list, while the DTO would report an account without installations
        JsonElement first = response instanceof JsonArray array && !array.isEmpty() ? array.get(0) : response;
        if (first instanceof JsonObject root && root.get("data") instanceof JsonObject data
                && data.get("account") instanceof JsonObject account
                && account.get("owainstallations") instanceof JsonArray installations) {
            Owainstallation[] owaInstallations = new Gson().fromJson(installations, Owainstallation[].class);
            return owaInstallations == null ? null : Arrays.asList(owaInstallations);
        }
        return null;
    }

    private synchronized boolean logIn() {
        if (disposed) {
            return false;
        }
        try {
            if (!areWeLoggedIn()) {
                if (mfaState.isCodeRequested(userName)) {
                    // A new login would invalidate the requested code
                    return validateMfaCode() && completeLogin(cookies());
                }
                vid = "";
                vsAccess = "";
                logger.debug("Attempting to log in to {}, remove all cookies to ensure a fresh session", BASE_URL);
                URI authUri = new URI(BASE_URL);
                HttpCookieStore store = cookies();
                store.match(authUri).forEach(cookie -> {
                    store.remove(authUri, cookie);
                });

                // Step 1: GET the login page first to acquire WAF/Imperva cookies
                logger.debug("Fetching login page to acquire WAF cookies");
                Request loginPageRequest = httpClient.newRequest(LOGIN).method(HttpMethod.GET).headers(h -> {
                    h.add(HttpHeader.ACCEPT,
                            "text/html,application/xhtml+xml,application/xml;q=0.9,image/avif,image/webp,image/apng,*/*;q=0.8");
                    h.add(HttpHeader.ACCEPT_LANGUAGE, "sv-SE,sv;q=0.9,en-US;q=0.8,en;q=0.7");
                    h.add(HttpHeader.ACCEPT_ENCODING, "gzip, deflate, br, zstd");
                    h.add("Sec-Fetch-Dest", "document");
                    h.add("Sec-Fetch-Mode", "navigate");
                    h.add("Sec-Fetch-Site", "none");
                    h.add("Sec-Fetch-User", "?1");
                });
                loginPageRequest.timeout(REQUEST_TIMEOUT_MS, TimeUnit.MILLISECONDS);
                ContentResponse loginPageResponse = send(loginPageRequest);
                logger.debug("Login page response status: {}", loginPageResponse.getStatus());

                // Step 2: Call /auth/login to get tokens, a trusted device is not asked for a verification code
                addTrustCookie(store);
                String url = AUTH_LOGIN;
                ApiResponse loginResponse = postVerisureAPIResponse(url, "empty", GraphQLErrors.IGNORE);
                int httpStatusCode = loginResponse.status();
                if (httpStatusCode == HttpStatus.OK_200
                        && !getString(parseObject(loginResponse.body()), STEP_UP_TOKEN).isEmpty()) {
                    requestMfaCode();
                    return false;
                }
                analyzeCookies();
                String accessToken = vsAccess;
                if (httpStatusCode != HttpStatus.OK_200 || accessToken == null || accessToken.isEmpty()) {
                    logger.debug("Failed to login, /auth/login HTTP status code: {}", httpStatusCode);
                    return false;
                }
                mfaState.codeAccepted();
                return completeLogin(store);
            } else {
                return true;
            }
        } catch (ExecutionException | InterruptedException | TimeoutException | URISyntaxException
                | HttpResponseException e) {
            if (disposed) {
                logger.debug("The login is ended as the session is disposed");
            } else {
                logger.warn("Failed to login {}", e.getMessage());
            }
        }
        return false;
    }

    private boolean completeLogin(HttpCookieStore store)
            throws ExecutionException, InterruptedException, TimeoutException {
        // Step 3: Add the username cookie (required by j_spring_security_check)
        try {
            URI mypagesUri = new URI(BASE_URL);
            HttpCookie usernameCookie = HttpCookie.build(USERNAME, userName).domain("mypages.verisure.com").path("/")
                    .build();
            store.add(mypagesUri, usernameCookie);
            logger.debug("Added username cookie: {}", userName);
        } catch (URISyntaxException e) {
            logger.debug("Failed to add username cookie: {}", e.getMessage());
        }

        // Step 4: Legacy login, endpoint removed by Verisure (404); non-fatal since the
        // vs-access token suffices
        String url = LOGON_SUF;
        logger.debug("Login URL: {}", url);
        int httpStatusCode = postVerisureAPI(url, authstring);
        if (httpStatusCode != HttpStatus.OK_200) {
            logger.debug("Legacy login failed with HTTP status code: {}, continuing with token based session",
                    httpStatusCode);
            return true;
        }

        // Step 5: Verify login by accessing status page
        url = STATUS;
        Request request = httpClient.newRequest(url).method(HttpMethod.GET).headers(h -> {
            h.add(HttpHeader.ACCEPT,
                    "text/html,application/xhtml+xml,application/xml;q=0.9,image/avif,image/webp,image/apng,*/*;q=0.8,application/signed-exchange;v=b3;q=0.7");
            h.add(HttpHeader.ACCEPT_LANGUAGE, "sv-SE,sv;q=0.9,en-US;q=0.8,en;q=0.7");
            h.add(HttpHeader.REFERER, "https://mypages.verisure.com/login");
        }).followRedirects(false);

        ContentResponse response = send(request);
        String content = response.getContentAsString();
        logTraceWithPattern(response.getStatus(), content);
        return true;
    }

    private void requestMfaCode() throws ExecutionException, InterruptedException, TimeoutException {
        ContentResponse response = postVerisureAPI(apiServerInUse + AUTH_MFA, "empty", false);
        if (response.getStatus() != HttpStatus.OK_200) {
            logger.warn("Failed to request a verification code, HTTP status code: {}", response.getStatus());
            mfaState.requestFailed();
            return;
        }
        String destination = getMfaDestination(parseObject(response.getContentAsString()));
        if (destination.isEmpty()) {
            logger.warn("Failed to request a verification code, unexpected response from Verisure");
            mfaState.requestFailed();
            return;
        }
        logger.info("Verisure sent a verification code to {}, enter it in the bridge configuration", destination);
        mfaState.codeRequested(userName, mfaCode, destination);
    }

    static String getMfaDestination(JsonObject response) {
        for (String name : response.keySet()) {
            String value = getString(response, name);
            if (name.startsWith("scrambled") && !value.isEmpty()) {
                return value;
            }
        }
        return getString(response, "type");
    }

    private boolean validateMfaCode() throws ExecutionException, InterruptedException, TimeoutException {
        String code = mfaCode;
        if (code == null || !mfaState.isNewCode(code)) {
            logger.debug("Waiting for a verification code in the bridge configuration");
            return false;
        }
        code = code.trim();
        JsonObject data = new JsonObject();
        data.addProperty("token", code);
        // Only a new token proves that the code was accepted
        List<String> previousAccessTokens = cookies().all().stream()
                .filter(cookie -> VS_ACCESS.equals(cookie.getName())).map(HttpCookie::getValue).toList();
        ContentResponse response;
        try {
            response = postVerisureAPI(apiServerInUse + AUTH_MFA_VALIDATE, data.toString(), true);
        } catch (ExecutionException e) {
            // Jetty fails the 401 response of a wrong code, since it has no WWW-Authenticate header
            if (e.getCause() instanceof HttpResponseException responseException
                    && responseException.getResponse().getStatus() == HttpStatus.UNAUTHORIZED_401) {
                logger.warn("Verisure rejected the verification code, a new code will be requested");
                mfaState.codeRejected(code);
                return false;
            }
            throw e;
        }
        int status = response.getStatus();
        if (status != HttpStatus.OK_200) {
            if (status == HttpStatus.UNAUTHORIZED_401) {
                logger.warn("Verisure rejected the verification code, a new code will be requested");
                mfaState.codeRejected(code);
            } else {
                logger.debug("Failed to validate the verification code, HTTP status code: {}", status);
            }
            return false;
        }
        analyzeCookies();
        JsonObject tokens = parseObject(response.getContentAsString());
        String accessToken = getString(tokens, "accessToken");
        if (!accessToken.isEmpty()) {
            vsAccess = accessToken;
        }
        String refreshToken = getString(tokens, "refreshToken");
        if (!refreshToken.isEmpty()) {
            vsRefresh = refreshToken;
        }
        accessToken = vsAccess;
        if (accessToken == null || accessToken.isEmpty() || previousAccessTokens.contains(accessToken)) {
            logger.warn("No access token received after the verification code, a new code will be requested");
            mfaState.restart();
            return false;
        }
        mfaState.codeAccepted();
        try {
            trustDevice();
        } catch (ExecutionException | TimeoutException e) {
            // The login itself has succeeded
            logger.warn("Failed to trust this device, a verification code is required at the next login: {}",
                    e.getMessage());
        }
        return true;
    }

    private void trustDevice() throws ExecutionException, InterruptedException, TimeoutException {
        ContentResponse response = postVerisureAPI(apiServerInUse + AUTH_TRUST, "empty", true);
        JsonObject trustToken = response.getStatus() == HttpStatus.OK_200 ? parseObject(response.getContentAsString())
                : new JsonObject();
        if (getString(trustToken, TRUST_TOKEN_NAME).isEmpty() || getString(trustToken, TRUST_TOKEN_VALUE).isEmpty()) {
            logger.warn("Failed to trust this device, a verification code is required at the next login");
            return;
        }
        saveTrustToken(userName, getString(trustToken, TRUST_TOKEN_NAME), getString(trustToken, TRUST_TOKEN_VALUE));
    }

    void saveTrustToken(String userName, String name, String value) {
        JsonObject trustToken = new JsonObject();
        trustToken.addProperty(USER_NAME, userName);
        trustToken.addProperty(TRUST_TOKEN_NAME, name);
        trustToken.addProperty(TRUST_TOKEN_VALUE, value);
        synchronized (storage) {
            if (!disposed) {
                storage.put(trustTokenKey, trustToken.toString());
            }
        }
    }

    /**
     * @return the trust token of the user, a token of another user is removed
     */
    @Nullable
    JsonObject loadTrustToken(String userName) {
        synchronized (storage) {
            String stored = disposed ? null : storage.get(trustTokenKey);
            if (stored == null) {
                return null;
            }
            JsonObject trustToken = parseObject(stored);
            if (!userName.equals(getString(trustToken, USER_NAME))) {
                storage.remove(trustTokenKey);
                return null;
            }
            return trustToken;
        }
    }

    private void addTrustCookie(HttpCookieStore store) throws URISyntaxException {
        JsonObject trustToken = loadTrustToken(userName);
        if (trustToken == null) {
            return;
        }
        String name = getString(trustToken, TRUST_TOKEN_NAME);
        String value = getString(trustToken, TRUST_TOKEN_VALUE);
        if (name.isEmpty() || value.isEmpty()) {
            return;
        }
        for (String apiServer : APISERVERLIST) {
            // Replaces a cookie with an older value
            store.add(new URI(apiServer), HttpCookie.build(name, value).path("/").build());
        }
    }

    static JsonObject parseObject(String content) {
        try {
            JsonElement element = JsonParser.parseString(content);
            return element.isJsonObject() ? element.getAsJsonObject() : new JsonObject();
        } catch (JsonSyntaxException e) {
            return new JsonObject();
        }
    }

    static String getString(JsonObject object, String name) {
        JsonElement element = object.get(name);
        return element != null && element.isJsonPrimitive() ? element.getAsString() : "";
    }

    private <T extends VerisureThingDTO> void notifyListeners(T thing) {
        deviceStatusListeners.forEach(listener -> {
            if (listener.getVerisureThingClass().equals(thing.getClass())) {
                listener.onDeviceStateChanged(thing);
            }
        });
    }

    private void notifyListenersIfChanged(VerisureThingDTO thing, VerisureInstallation installation, String deviceId) {
        String normalizedDeviceId = VerisureThingConfiguration.normalizeDeviceId(deviceId);
        thing.setDeviceId(normalizedDeviceId);
        thing.setSiteId(installation.getInstallationId());
        thing.setSiteName(installation.getInstallationName());
        VerisureThingDTO oldObj = verisureThings.get(normalizedDeviceId);
        if (!thing.equals(oldObj)) {
            verisureThings.put(thing.getDeviceId(), thing);
            notifyListeners(thing);
        } else {
            logger.trace("No need to notify listeners for thing: {}", thing);
        }
    }

    private boolean updateStatus() {
        logger.debug("Update status");
        for (Map.Entry<BigDecimal, VerisureInstallation> verisureInstallations : verisureInstallations.entrySet()) {
            VerisureInstallation installation = verisureInstallations.getValue();
            try {
                configureInstallationInstance(installation.getInstallationId());
                VerisureInstallationInfoDTO installationInfo = getInstallationInfo(installation);
                updateAlarmStatus(installation, installationInfo);
                Map<String, Battery> batteryStatus = getBatteryStatus(installation);
                updateSmartLockStatus(installation, batteryStatus);
                updateMiceDetectionStatus(installation);
                refreshClimateSensors(installation);
                updateClimateStatus(installation, batteryStatus);
                updateDoorWindowStatus(installation, batteryStatus);
                updateUserPresenceStatus(installation);
                updateSmartPlugStatus(installation);
                updateBroadbandConnectionStatus(installation);
                updateEventLogStatus(installation);
                updateGatewayStatus(installation, installationInfo);
            } catch (ExecutionException | InterruptedException | TimeoutException | PostToAPIException e) {
                logger.debug("Failed to update status {}", e.getMessage());
                return false;
            }
        }
        return true;
    }

    private String createOperationJSON(String operation, VariablesDTO variables, String query) {
        OperationDTO operationJSON = new OperationDTO();
        operationJSON.setOperationName(operation);
        operationJSON.setVariables(variables);
        operationJSON.setQuery(query);
        return gson.toJson(Collections.singletonList(operationJSON));
    }

    private synchronized void updateAlarmStatus(VerisureInstallation installation,
            @Nullable VerisureInstallationInfoDTO installationInfo) throws PostToAPIException {
        BigDecimal installationId = installation.getInstallationId();
        String url = START_GRAPHQL;
        String operation = "ArmState";
        VariablesDTO variables = new VariablesDTO();
        variables.setGiid(installationId.toString());
        String query = "query " + operation
                + "($giid: String!) {\n  installation(giid: $giid) {\n armState {\n type\n statusType\n date\n name\n changedVia\n allowedForFirstLine\n allowed\n errorCodes {\n value\n message\n __typename\n}\n __typename\n}\n __typename\n}\n}\n";

        String queryQLAlarmStatus = createOperationJSON(operation, variables, query);
        logger.debug("Querying API for alarm status!");
        try {
            VerisureAlarmsDTO thing = postJSONVerisureAPI(url, queryQLAlarmStatus, VerisureAlarmsDTO.class);
            logger.debug("REST Response ({})", thing);
            VerisureSystemHealthDTO systemHealth = getSystemHealth(installation);
            if (systemHealth != null) {
                thing.setSystemHealth(systemHealth.getUrgency(), systemHealth.getAlertTypes());
            }
            if (installationInfo != null) {
                thing.setVacationMode(installationInfo.getVacationMode());
            }
            // Set unique deviceID
            String deviceId = "alarm" + installationId;
            thing.setDeviceId(deviceId);
            notifyListenersIfChanged(thing, installation, deviceId);
        } catch (ExecutionException | InterruptedException | TimeoutException | JsonSyntaxException e) {
            logger.warn("Failed to send a POST to the API {}", e.getMessage());
        }
    }

    private synchronized void updateSmartLockStatus(VerisureInstallation installation,
            Map<String, Battery> batteryStatus) {
        BigDecimal installationId = installation.getInstallationId();
        String url = START_GRAPHQL;
        String operation = "DoorLock";
        String query = "query " + operation
                + "($giid: String!) {\n  installation(giid: $giid) {\n doorlocks {\n device {\n deviceLabel\n area\n __typename\n}\n currentLockState\n eventTime\n secureModeActive\n motorJam\n userString\n method\n __typename\n}\n __typename\n}\n}\n";
        VariablesDTO variables = new VariablesDTO();
        variables.setGiid(installationId.toString());
        String queryQLSmartLock = createOperationJSON(operation, variables, query);
        logger.debug("Querying API for smart lock status");

        try {
            VerisureSmartLocksDTO thing = postJSONVerisureAPI(url, queryQLSmartLock, VerisureSmartLocksDTO.class);
            logger.debug("REST Response ({})", thing);
            List<VerisureSmartLocksDTO.Doorlock> doorLockList = thing.getData().getInstallation().getDoorlocks();
            if (doorLockList != null && !doorLockList.isEmpty()) {
                VerisureSmartLockConfigurationDTO configuration = getSmartLockConfiguration(installation);
                doorLockList.forEach(doorLock -> {
                    VerisureSmartLocksDTO slThing = new VerisureSmartLocksDTO();
                    VerisureSmartLocksDTO.Installation inst = new VerisureSmartLocksDTO.Installation();
                    inst.setDoorlocks(Collections.singletonList(doorLock));
                    VerisureSmartLocksDTO.Data data = new VerisureSmartLocksDTO.Data();
                    data.setInstallation(inst);
                    slThing.setData(data);
                    // Set unique deviceID
                    String deviceId = doorLock.getDevice().getDeviceLabel();
                    if (deviceId != null) {
                        // Set location
                        slThing.setLocation(doorLock.getDevice().getArea());
                        slThing.setDeviceId(deviceId);
                        if (configuration != null) {
                            slThing.setConfiguration(configuration.getConfiguration(deviceId));
                        }
                        slThing.setBattery(batteryStatus.get(VerisureThingConfiguration.normalizeDeviceId(deviceId)));
                        notifyListenersIfChanged(slThing, installation, deviceId);
                    }
                });
            }
        } catch (ExecutionException | InterruptedException | TimeoutException | JsonSyntaxException
                | PostToAPIException e) {
            logger.warn("Failed to send a POST to the API {}", e.getMessage());
        }
    }

    private synchronized void updateSmartPlugStatus(VerisureInstallation installation) {
        BigDecimal installationId = installation.getInstallationId();
        String url = START_GRAPHQL;
        String operation = "SmartPlug";
        VariablesDTO variables = new VariablesDTO();
        variables.setGiid(installationId.toString());
        String query = "query " + operation
                + "($giid: String!) {\n  installation(giid: $giid) {\n smartplugs {\n device {\n deviceLabel\n area\n gui {\n support\n label\n __typename\n}\n __typename\n}\n currentState\n icon\n isHazardous\n __typename\n}\n __typename\n}\n}\n";
        String queryQLSmartPlug = createOperationJSON(operation, variables, query);
        logger.debug("Querying API for smart plug status");

        try {
            VerisureSmartPlugsDTO thing = postJSONVerisureAPI(url, queryQLSmartPlug, VerisureSmartPlugsDTO.class);
            logger.debug("REST Response ({})", thing);
            List<VerisureSmartPlugsDTO.Smartplug> smartPlugList = thing.getData().getInstallation().getSmartplugs();
            if (smartPlugList != null) {
                smartPlugList.forEach(smartPlug -> {
                    VerisureSmartPlugsDTO spThing = new VerisureSmartPlugsDTO();
                    VerisureSmartPlugsDTO.Installation inst = new VerisureSmartPlugsDTO.Installation();
                    inst.setSmartplugs(Collections.singletonList(smartPlug));
                    VerisureSmartPlugsDTO.Data data = new VerisureSmartPlugsDTO.Data();
                    data.setInstallation(inst);
                    spThing.setData(data);
                    // Set unique deviceID
                    String deviceId = smartPlug.getDevice().getDeviceLabel();
                    if (deviceId != null) {
                        // Set location
                        spThing.setLocation(smartPlug.getDevice().getArea());
                        notifyListenersIfChanged(spThing, installation, deviceId);
                    }
                });
            }
        } catch (ExecutionException | InterruptedException | TimeoutException | JsonSyntaxException
                | PostToAPIException e) {
            logger.warn("Failed to send a POST to the API {}", e.getMessage());
        }
    }

    private @Nullable VerisureSmartLockConfigurationDTO getSmartLockConfiguration(VerisureInstallation installation) {
        String operation = "DoorLockConfiguration";
        String query = "query " + operation
                + "($giid: String!) {\n installation(giid: $giid) {\n smartLocks {\n device {\n deviceLabel\n __typename\n }\n configuration {\n ... on YaleLockConfiguration {\n autoLockEnabled\n voiceLevel\n volume\n __typename\n }\n __typename\n }\n __typename\n }\n __typename\n }\n}\n";
        VariablesDTO variables = new VariablesDTO();
        variables.setGiid(installation.getInstallationId().toString());
        logger.debug("Querying API for smart lock configuration");

        try {
            return postJSONVerisureAPI(START_GRAPHQL, createOperationJSON(operation, variables, query),
                    VerisureSmartLockConfigurationDTO.class);
        } catch (ExecutionException | InterruptedException | TimeoutException | JsonSyntaxException
                | PostToAPIException e) {
            logger.debug("Failed to query for smart lock configuration: {}", e.getMessage());
            return null;
        }
    }

    private @Nullable VerisureInstallationInfoDTO getInstallationInfo(VerisureInstallation installation) {
        String operation = "InstallationInfo";
        VariablesDTO variables = new VariablesDTO();
        variables.setGiid(installation.getInstallationId().toString());
        String query = "query " + operation
                + "($giid: String!) {\n installation(giid: $giid) {\n vacationMode {\n active\n fromDate\n toDate\n __typename\n }\n firmware {\n status {\n latestFirmware\n gateways {\n deviceLabel\n reportedRunningFirmware\n __typename\n }\n __typename\n }\n __typename\n }\n __typename\n }\n}\n";
        logger.debug("Querying API for vacation mode and firmware status");

        try {
            return postJSONVerisureAPI(START_GRAPHQL, createOperationJSON(operation, variables, query),
                    VerisureInstallationInfoDTO.class);
        } catch (ExecutionException | InterruptedException | TimeoutException | JsonSyntaxException
                | PostToAPIException e) {
            logger.debug("Failed to query for vacation mode and firmware status: {}", e.getMessage());
            return null;
        }
    }

    private @Nullable VerisureSystemHealthDTO getSystemHealth(VerisureInstallation installation) {
        String operation = "SystemHealth";
        String query = "query " + operation
                + "($giid: String!) {\n installation(giid: $giid) {\n systemHealthAlerts {\n urgencyType\n alertType\n __typename\n }\n __typename\n }\n}\n";
        logger.debug("Querying API for system health");

        try {
            return postJSONVerisureAPI(START_GRAPHQL_MYPAGES, createSingleOperationJSON(operation, installation, query),
                    VerisureSystemHealthDTO.class);
        } catch (ExecutionException | InterruptedException | TimeoutException | JsonSyntaxException
                | PostToAPIException e) {
            logger.debug("Failed to query for system health: {}", e.getMessage());
            return null;
        }
    }

    /**
     * The /graphql/mypages endpoint answers a list with a list, so send a single operation.
     */
    private String createSingleOperationJSON(String operation, VerisureInstallation installation, String query) {
        VariablesDTO variables = new VariablesDTO();
        variables.setGiid(installation.getInstallationId().toString());
        OperationDTO operationJSON = new OperationDTO();
        operationJSON.setOperationName(operation);
        operationJSON.setVariables(variables);
        operationJSON.setQuery(query);
        return gson.toJson(operationJSON);
    }

    /**
     * @param minutes how often the climate sensors are asked to report fresh values, 0 to never ask
     */
    public void setClimateRefreshInterval(int minutes) {
        climateRefreshIntervalMs = TimeUnit.MINUTES.toMillis(Math.max(0, minutes));
    }

    /**
     * Asks the climate sensors of an installation to report fresh values if the configured interval has passed.
     * The sensors answer asynchronously, so the values show up in a later refresh.
     */
    private void refreshClimateSensors(VerisureInstallation installation) {
        long interval = climateRefreshIntervalMs;
        if (interval <= 0) {
            return;
        }
        BigDecimal installationId = installation.getInstallationId();
        long now = System.currentTimeMillis();
        Long last = lastClimateRefresh.get(installationId);
        if (last != null && now - last < interval) {
            return;
        }
        lastClimateRefresh.put(installationId, now);
        String operation = "RefreshClimateSensorValues";
        VariablesDTO variables = new VariablesDTO();
        variables.setGiid(installationId.toString());
        String query = "mutation " + operation + "($giid: String!) {\n ClimateRefreshSensorValues(giid: $giid)\n}\n";
        logger.debug("Asking climate sensors to report fresh values");
        int httpResultCode = postVerisureAPI(START_GRAPHQL, createOperationJSON(operation, variables, query),
                GraphQLErrors.FAIL);
        if (httpResultCode != HttpStatus.OK_200) {
            logger.debug("Failed to refresh climate sensors, HTTP result code {}", httpResultCode);
        }
    }

    private Map<String, Battery> getBatteryStatus(VerisureInstallation installation) {
        String operation = "BatteryStatus";
        String query = "query " + operation
                + "($giid: String!) {\n installation(giid: $giid) {\n deviceBatteryLifeCycle {\n devices {\n device {\n deviceLabel\n __typename\n }\n status\n predictionData {\n estimatedBatteryPercentage\n __typename\n }\n __typename\n }\n __typename\n }\n __typename\n }\n}\n";
        logger.debug("Querying API for battery status");

        try {
            VerisureBatteryStatusDTO batteryStatus = postJSONVerisureAPI(START_GRAPHQL_MYPAGES,
                    createSingleOperationJSON(operation, installation, query), VerisureBatteryStatusDTO.class);
            Map<String, Battery> result = new HashMap<>();
            batteryStatus.getBatteryByDeviceLabel().forEach((deviceLabel, battery) -> result
                    .put(VerisureThingConfiguration.normalizeDeviceId(deviceLabel), battery));
            return result;
        } catch (ExecutionException | InterruptedException | TimeoutException | JsonSyntaxException
                | PostToAPIException e) {
            logger.debug("Failed to query for battery status: {}", e.getMessage());
            return Map.of();
        }
    }

    private synchronized void updateClimateStatus(VerisureInstallation installation,
            Map<String, Battery> batteryStatus) {
        BigDecimal installationId = installation.getInstallationId();
        String url = START_GRAPHQL;
        VariablesDTO variables = new VariablesDTO();
        variables.setGiid(installationId.toString());
        String operation = "Climate";
        String query = "query " + operation
                + "($giid: String!) {\n installation(giid: $giid) {\n climates {\n device {\n deviceLabel\n area\n gui {\n label\n __typename\n }\n __typename\n }\n humidityEnabled\n humidityTimestamp\n humidityValue\n temperatureTimestamp\n temperatureValue\n thresholds {\n sensorType\n min\n max\n minActive\n maxActive\n __typename\n }\n __typename\n }\n __typename\n}\n}\n";

        String queryQLClimates = createOperationJSON(operation, variables, query);
        logger.debug("Querying API for climate status");

        try {
            VerisureClimatesDTO thing = postJSONVerisureAPI(url, queryQLClimates, VerisureClimatesDTO.class);
            logger.debug("REST Response ({})", thing);
            List<VerisureClimatesDTO.Climate> climateList = thing.getData().getInstallation().getClimates();
            if (climateList != null) {
                climateList.forEach(climate -> {
                    // If thing is Mouse detection device, then skip it, but fetch temperature from it
                    Gui gui = climate.getDevice().getGui();
                    String type = gui != null ? gui.getLabel() : null;
                    if ("MOUSE".equals(type)) {
                        logger.debug("Mouse detection device!");
                        String deviceId = climate.getDevice().getDeviceLabel();
                        if (deviceId != null) {
                            deviceId = VerisureThingConfiguration.normalizeDeviceId(deviceId);
                            VerisureThingDTO mouseThing = verisureThings.get(deviceId);
                            if (mouseThing instanceof VerisureMiceDetectionDTO) {
                                VerisureMiceDetectionDTO miceDetectorThing = (VerisureMiceDetectionDTO) mouseThing;
                                miceDetectorThing.setTemperatureValue(climate.getTemperatureValue());
                                miceDetectorThing.setTemperatureTime(climate.getTemperatureTimestamp());
                                miceDetectorThing.setThresholds(climate.getThresholds());
                                notifyListeners(miceDetectorThing);
                                logger.debug("Found climate thing for a Verisure Mouse Detector");
                            }
                        }
                        return;
                    }
                    VerisureClimatesDTO cThing = new VerisureClimatesDTO();
                    VerisureClimatesDTO.Installation inst = new VerisureClimatesDTO.Installation();
                    inst.setClimates(Collections.singletonList(climate));
                    VerisureClimatesDTO.Data data = new VerisureClimatesDTO.Data();
                    data.setInstallation(inst);
                    cThing.setData(data);
                    // Set unique deviceID
                    String deviceId = climate.getDevice().getDeviceLabel();
                    if (deviceId != null) {
                        cThing.setBattery(batteryStatus.get(VerisureThingConfiguration.normalizeDeviceId(deviceId)));
                        // Set location
                        cThing.setLocation(climate.getDevice().getArea());
                        notifyListenersIfChanged(cThing, installation, deviceId);
                    }
                });
            }
        } catch (ExecutionException | InterruptedException | TimeoutException | JsonSyntaxException
                | PostToAPIException e) {
            logger.warn("Failed to send a POST to the API {}", e.getMessage());
        }
    }

    private synchronized void updateDoorWindowStatus(VerisureInstallation installation,
            Map<String, Battery> batteryStatus) {
        BigDecimal installationId = installation.getInstallationId();
        String url = START_GRAPHQL;
        String operation = "DoorWindow";
        VariablesDTO variables = new VariablesDTO();
        variables.setGiid(installationId.toString());
        String query = "query " + operation
                + "($giid: String!) {\n installation(giid: $giid) {\n doorWindows {\n device {\n deviceLabel\n area\n __typename\n }\n type\n state\n wired\n reportTime\n __typename\n }\n __typename\n}\n}\n";

        String queryQLDoorWindow = createOperationJSON(operation, variables, query);
        logger.debug("Querying API for door&window status");

        try {
            VerisureDoorWindowsDTO thing = postJSONVerisureAPI(url, queryQLDoorWindow, VerisureDoorWindowsDTO.class);
            logger.debug("REST Response ({})", thing);
            List<VerisureDoorWindowsDTO.DoorWindow> doorWindowList = thing.getData().getInstallation().getDoorWindows();
            if (doorWindowList != null) {
                doorWindowList.forEach(doorWindow -> {
                    VerisureDoorWindowsDTO dThing = new VerisureDoorWindowsDTO();
                    VerisureDoorWindowsDTO.Installation inst = new VerisureDoorWindowsDTO.Installation();
                    inst.setDoorWindows(Collections.singletonList(doorWindow));
                    VerisureDoorWindowsDTO.Data data = new VerisureDoorWindowsDTO.Data();
                    data.setInstallation(inst);
                    dThing.setData(data);
                    // Set unique deviceID
                    String deviceId = doorWindow.getDevice().getDeviceLabel();
                    if (deviceId != null) {
                        dThing.setBattery(batteryStatus.get(VerisureThingConfiguration.normalizeDeviceId(deviceId)));
                        // Set location
                        dThing.setLocation(doorWindow.getDevice().getArea());
                        notifyListenersIfChanged(dThing, installation, deviceId);
                    }
                });
            }
        } catch (ExecutionException | InterruptedException | TimeoutException | JsonSyntaxException
                | PostToAPIException e) {
            logger.warn("Failed to send a POST to the API {}", e.getMessage());
        }
    }

    private synchronized void updateBroadbandConnectionStatus(VerisureInstallation inst) {
        BigDecimal installationId = inst.getInstallationId();
        String url = START_GRAPHQL;
        String operation = "Broadband";
        VariablesDTO variables = new VariablesDTO();
        variables.setGiid(installationId.toString());
        String query = "query " + operation
                + "($giid: String!) {\n installation(giid: $giid) {\n broadband {\n testDate\n isBroadbandConnected\n __typename\n }\n __typename\n}\n}\n";

        String queryQLBroadbandConnection = createOperationJSON(operation, variables, query);
        logger.debug("Querying API for broadband connection status");

        try {
            VerisureThingDTO thing = postJSONVerisureAPI(url, queryQLBroadbandConnection,
                    VerisureBroadbandConnectionsDTO.class);
            logger.debug("REST Response ({})", thing);
            // Set unique deviceID
            String deviceId = "bc" + installationId;
            notifyListenersIfChanged(thing, inst, deviceId);
        } catch (ExecutionException | InterruptedException | TimeoutException | JsonSyntaxException
                | PostToAPIException e) {
            logger.warn("Failed to send a POST to the API {}", e.getMessage());
        }
    }

    private synchronized void updateUserPresenceStatus(VerisureInstallation installation) {
        BigDecimal installationId = installation.getInstallationId();
        String url = START_GRAPHQL;
        String operation = "userTrackings";
        VariablesDTO variables = new VariablesDTO();
        variables.setGiid(installationId.toString());
        String query = "query " + operation
                + "($giid: String!) {\ninstallation(giid: $giid) {\n userTrackings {\n isCallingUser\n webAccount\n status\n xbnContactId\n currentLocationName\n deviceId\n name\n currentLocationTimestamp\n deviceName\n currentLocationId\n __typename\n}\n __typename\n}\n}\n";

        String queryQLUserPresence = createOperationJSON(operation, variables, query);
        logger.debug("Querying API for user presence status");

        try {
            VerisureUserPresencesDTO thing = postJSONVerisureAPI(url, queryQLUserPresence,
                    VerisureUserPresencesDTO.class);
            logger.debug("REST Response ({})", thing);
            List<VerisureUserPresencesDTO.UserTracking> userTrackingList = thing.getData().getInstallation()
                    .getUserTrackings();
            if (userTrackingList != null) {
                userTrackingList.forEach(userTracking -> {
                    String localUserTrackingStatus = userTracking.getStatus();
                    if ("ACTIVE".equals(localUserTrackingStatus)) {
                        VerisureUserPresencesDTO upThing = new VerisureUserPresencesDTO();
                        VerisureUserPresencesDTO.Installation inst = new VerisureUserPresencesDTO.Installation();
                        inst.setUserTrackings(Collections.singletonList(userTracking));
                        VerisureUserPresencesDTO.Data data = new VerisureUserPresencesDTO.Data();
                        data.setInstallation(inst);
                        upThing.setData(data);
                        // Set unique deviceID
                        String deviceId = "up" + userTracking.getWebAccount() + installationId;
                        notifyListenersIfChanged(upThing, installation, deviceId);
                    }
                });
            }
        } catch (ExecutionException | InterruptedException | TimeoutException | JsonSyntaxException
                | PostToAPIException e) {
            logger.warn("Failed to send a POST to the API {}", e.getMessage());
        }
    }

    private synchronized void updateMiceDetectionStatus(VerisureInstallation installation) {
        BigDecimal installationId = installation.getInstallationId();
        String url = START_GRAPHQL;
        String operation = "Mouse";
        VariablesDTO variables = new VariablesDTO();
        variables.setGiid(installationId.toString());
        String query = "query " + operation
                + "($giid: String!) {\n installation(giid: $giid) {\n mice {\n device {\n deviceLabel\n area\n gui {\n support\n __typename\n}\n __typename\n}\n type\n detections {\n count\n gatewayTime\n nodeTime\n duration\n __typename\n}\n __typename\n}\n __typename\n}\n}\n";

        String queryQLMiceDetection = createOperationJSON(operation, variables, query);
        logger.debug("Querying API for mice detection status");

        try {
            VerisureMiceDetectionDTO thing = postJSONVerisureAPI(url, queryQLMiceDetection,
                    VerisureMiceDetectionDTO.class);
            logger.debug("REST Response ({})", thing);
            List<VerisureMiceDetectionDTO.Mouse> miceList = thing.getData().getInstallation().getMice();
            if (miceList != null) {
                miceList.forEach(mouse -> {
                    VerisureMiceDetectionDTO miceThing = new VerisureMiceDetectionDTO();
                    VerisureMiceDetectionDTO.Installation inst = new VerisureMiceDetectionDTO.Installation();
                    inst.setMice(Collections.singletonList(mouse));
                    VerisureMiceDetectionDTO.Data data = new VerisureMiceDetectionDTO.Data();
                    data.setInstallation(inst);
                    miceThing.setData(data);
                    // Set unique deviceID
                    String deviceId = mouse.getDevice().getDeviceLabel();
                    logger.debug("Mouse id: {} for thing: {}", deviceId, mouse);
                    if (deviceId != null) {
                        // Set location
                        miceThing.setLocation(mouse.getDevice().getArea());
                        notifyListenersIfChanged(miceThing, installation, deviceId);
                    }
                });
            }
        } catch (ExecutionException | InterruptedException | TimeoutException | JsonSyntaxException
                | PostToAPIException e) {
            logger.warn("Failed to send a POST to the API {}", e.getMessage());
        }
    }

    private synchronized void updateEventLogStatus(VerisureInstallation installation) {
        BigDecimal installationId = installation.getInstallationId();
        String url = START_GRAPHQL;
        String operation = "EventLog";
        int offset = 0;
        int numberOfEvents = this.numberOfEvents;
        List<String> eventCategories = new ArrayList<>(Arrays.asList("INTRUSION", "FIRE", "SOS", "WATER", "ANIMAL",
                "TECHNICAL", "WARNING", "ARM", "DISARM", "LOCK", "UNLOCK", "PICTURE", "CLIMATE", "CAMERA_SETTINGS",
                "DOORWINDOW_STATE_OPENED", "DOORWINDOW_STATE_CLOSED", "USERTRACKING"));
        VariablesDTO variables = new VariablesDTO();
        variables.setGiid(installationId.toString());
        variables.setHideNotifications(true);
        variables.setOffset(offset);
        variables.setPagesize(numberOfEvents);
        variables.setEventCategories(eventCategories);
        String query = "query " + operation
                + "($giid: String!, $offset: Int!, $pagesize: Int!, $eventCategories: [String], $fromDate: String, $toDate: String, $eventContactIds: [String]) {\n installation(giid: $giid) {\n eventLog(offset: $offset, pagesize: $pagesize, eventCategories: $eventCategories, eventContactIds: $eventContactIds, fromDate: $fromDate, toDate: $toDate) {\n moreDataAvailable\n pagedList {\n device {\n deviceLabel\n area\n gui {\n label\n __typename\n }\n __typename\n }\n gatewayArea\n eventType\n eventCategory\n eventSource\n eventId\n eventTime\n userName\n armState\n userType\n climateValue\n sensorType\n eventCount\n  __typename\n }\n __typename\n }\n __typename\n }\n}\n";

        String queryQLEventLog = createOperationJSON(operation, variables, query);
        logger.debug("Querying API for event log status");

        try {
            VerisureEventLogDTO thing = postJSONVerisureAPI(url, queryQLEventLog, VerisureEventLogDTO.class);
            logger.debug("REST Response ({})", thing);
            // Set unique deviceID
            String deviceId = "el" + installationId;
            notifyListenersIfChanged(thing, installation, deviceId);
        } catch (ExecutionException | InterruptedException | TimeoutException | JsonSyntaxException
                | PostToAPIException e) {
            logger.warn("Failed to send a POST to the API {}", e.getMessage());
        }
    }

    private synchronized void updateGatewayStatus(VerisureInstallation installation,
            @Nullable VerisureInstallationInfoDTO installationInfo) {
        BigDecimal installationId = installation.getInstallationId();
        String url = START_GRAPHQL;
        String operation = "communicationState";
        VariablesDTO variables = new VariablesDTO();
        variables.setGiid(installationId.toString());

        String query = "query " + operation
                + "($giid: String!) {\n installation(giid: $giid) {\n communicationState {\n hardwareCarrierType\n result\n mediaType\n device {\n deviceLabel\n area\n gui {\n label\n __typename\n }\n __typename\n }\n testDate\n __typename\n }\n __typename\n }\n}";

        String queryQLEventLog = createOperationJSON(operation, variables, query);
        logger.debug("Querying API for gateway status");

        try {
            VerisureGatewayDTO thing = postJSONVerisureAPI(url, queryQLEventLog, VerisureGatewayDTO.class);
            logger.debug("REST Response ({})", thing);
            // Set unique deviceID
            List<CommunicationState> communicationStateList = thing.getData().getInstallation().getCommunicationState();
            if (communicationStateList != null) {
                if (!communicationStateList.isEmpty()) {
                    String deviceId = communicationStateList.get(0).getDevice().getDeviceLabel();
                    if (deviceId != null) {
                        if (installationInfo != null) {
                            thing.setFirmware(
                                    installationInfo
                                            .getRunningFirmware(VerisureThingConfiguration.normalizeDeviceId(deviceId)),
                                    installationInfo.getLatestFirmware());
                        }
                        notifyListenersIfChanged(thing, installation, deviceId);
                    }
                }
            }
        } catch (ExecutionException | InterruptedException | TimeoutException | JsonSyntaxException
                | PostToAPIException e) {
            logger.warn("Failed to send a POST to the API {}", e.getMessage());
        }
    }

    private final class VerisureInstallation {
        private @Nullable String installationName;
        private BigDecimal installationId = BigDecimal.ZERO;
        private @Nullable String pinCode;

        public @Nullable String getPinCode() {
            return pinCode;
        }

        public void setPinCode(@Nullable String pinCode) {
            this.pinCode = pinCode;
        }

        public VerisureInstallation() {
        }

        public BigDecimal getInstallationId() {
            return installationId;
        }

        public @Nullable String getInstallationName() {
            return installationName;
        }

        public void setInstallationId(BigDecimal installationId) {
            this.installationId = installationId;
        }

        public void setInstallationName(@Nullable String installationName) {
            this.installationName = installationName;
        }
    }

    private static class OperationDTO {
        @SuppressWarnings("unused")
        private @Nullable String operationName;
        @SuppressWarnings("unused")
        private VariablesDTO variables = new VariablesDTO();
        @SuppressWarnings("unused")
        private @Nullable String query;

        public void setOperationName(String operationName) {
            this.operationName = operationName;
        }

        public void setVariables(VariablesDTO variables) {
            this.variables = variables;
        }

        public void setQuery(String query) {
            this.query = query;
        }
    }

    private static class VariablesDTO {
        @SuppressWarnings("unused")
        private boolean hideNotifications;
        @SuppressWarnings("unused")
        private int offset;
        @SuppressWarnings("unused")
        private int pagesize;
        @SuppressWarnings("unused")
        private @Nullable List<String> eventCategories = null;
        @SuppressWarnings("unused")
        private @Nullable String giid;

        public void setHideNotifications(boolean hideNotifications) {
            this.hideNotifications = hideNotifications;
        }

        public void setOffset(int offset) {
            this.offset = offset;
        }

        public void setPagesize(int pagesize) {
            this.pagesize = pagesize;
        }

        public void setEventCategories(List<String> eventCategories) {
            this.eventCategories = eventCategories;
        }

        public void setGiid(String giid) {
            this.giid = giid;
        }
    }

    private class PostToAPIException extends Exception {
        private static final long serialVersionUID = 1L;

        public PostToAPIException(String message) {
            super(message);
        }
    }

    private SwitchableCookieStore cookieStore() {
        return (SwitchableCookieStore) httpClient.getHttpCookieStore();
    }

    private HttpCookieStore cookies() {
        return cookieStore().of(this);
    }

    /**
     * Jetty 12 cannot replace the cookie store of a started client, so {@link VerisureHandlerFactory} installs this
     * store before starting the client and the session switches the store it delegates to.
     */
    @NonNullByDefault({})
    static class SwitchableCookieStore implements HttpCookieStore {
        private HttpCookieStore delegate = new HttpCookieStore.Default();
        private HttpCookieStore temporary;
        private Object owner;
        private String userName = "";
        private int requests;

        /**
         * Makes a session the owner of the store. The cookies are kept if the session is for the same user. A previous
         * session that is still running can no longer switch the store.
         *
         * Waits until the requests of the previous owner have ended, as the client adds the cookies of their responses
         * to this store.
         *
         * @param retired tells if the session is replaced, it then does not get the store
         * @return false if the session is replaced
         */
        synchronized boolean claim(Object owner, String userName, BooleanSupplier retired) throws InterruptedException {
            while (!retired.getAsBoolean() && requests > 0 && !owner.equals(this.owner)) {
                wait();
            }
            if (retired.getAsBoolean()) {
                return false;
            }
            if (!userName.equals(this.userName)) {
                delegate = new HttpCookieStore.Default();
                this.userName = userName;
            }
            temporary = null;
            this.owner = owner;
            return true;
        }

        /**
         * Registers a request of the owner.
         *
         * @return false if the session is not the owner, the request must then not be sent
         */
        synchronized boolean begin(Object owner) {
            if (!owner.equals(this.owner)) {
                return false;
            }
            requests++;
            return true;
        }

        /**
         * Ends a request that was registered with {@link #begin(Object)}.
         */
        synchronized void end() {
            requests--;
            notifyAll();
        }

        /**
         * Removes the cookies, if the session is the owner of the store.
         */
        synchronized void release(Object owner) {
            if (owner.equals(this.owner)) {
                delegate = new HttpCookieStore.Default();
                temporary = null;
                userName = "";
                this.owner = null;
            }
        }

        synchronized HttpCookieStore getDelegate() {
            return delegate;
        }

        synchronized void setDelegate(Object owner, HttpCookieStore delegate) {
            if (owner.equals(this.owner)) {
                this.delegate = delegate;
            }
        }

        /**
         * @param temporary the store to use instead of the delegate, or null to use the delegate again
         */
        synchronized void setTemporary(Object owner, HttpCookieStore temporary) {
            if (owner.equals(this.owner)) {
                this.temporary = temporary;
            }
        }

        private synchronized HttpCookieStore active() {
            HttpCookieStore temporary = this.temporary;
            return temporary != null ? temporary : delegate;
        }

        /**
         * @return the cookies of the store while the session is the owner, otherwise an empty store that ignores
         *         changes
         */
        HttpCookieStore of(Object owner) {
            return new HttpCookieStore() {
                @Override
                public boolean add(URI uri, HttpCookie cookie) {
                    synchronized (SwitchableCookieStore.this) {
                        return isOwner() && active().add(uri, cookie);
                    }
                }

                @Override
                public List<HttpCookie> all() {
                    synchronized (SwitchableCookieStore.this) {
                        return isOwner() ? active().all() : List.of();
                    }
                }

                @Override
                public List<HttpCookie> match(URI uri) {
                    synchronized (SwitchableCookieStore.this) {
                        return isOwner() ? active().match(uri) : List.of();
                    }
                }

                @Override
                public boolean remove(URI uri, HttpCookie cookie) {
                    synchronized (SwitchableCookieStore.this) {
                        return isOwner() && active().remove(uri, cookie);
                    }
                }

                @Override
                public boolean clear() {
                    synchronized (SwitchableCookieStore.this) {
                        return isOwner() && active().clear();
                    }
                }

                private boolean isOwner() {
                    return owner.equals(SwitchableCookieStore.this.owner);
                }
            };
        }

        @Override
        public boolean add(URI uri, HttpCookie cookie) {
            return active().add(uri, cookie);
        }

        @Override
        public List<HttpCookie> all() {
            return active().all();
        }

        @Override
        public List<HttpCookie> match(URI uri) {
            return active().match(uri);
        }

        @Override
        public boolean remove(URI uri, HttpCookie cookie) {
            return active().remove(uri, cookie);
        }

        @Override
        public boolean clear() {
            return active().clear();
        }
    }
}

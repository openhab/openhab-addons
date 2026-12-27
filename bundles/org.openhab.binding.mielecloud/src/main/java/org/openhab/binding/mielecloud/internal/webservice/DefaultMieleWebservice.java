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
package org.openhab.binding.mielecloud.internal.webservice;

import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Predicate;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.ContentResponse;
import org.eclipse.jetty.client.Request;
import org.openhab.binding.mielecloud.internal.webservice.api.json.Actions;
import org.openhab.binding.mielecloud.internal.webservice.api.json.ActionsCollection;
import org.openhab.binding.mielecloud.internal.webservice.api.json.DeviceCollection;
import org.openhab.binding.mielecloud.internal.webservice.api.json.Light;
import org.openhab.binding.mielecloud.internal.webservice.api.json.MieleSyntaxException;
import org.openhab.binding.mielecloud.internal.webservice.api.json.ProcessAction;
import org.openhab.binding.mielecloud.internal.webservice.api.json.State;
import org.openhab.binding.mielecloud.internal.webservice.exception.AuthorizationFailedException;
import org.openhab.binding.mielecloud.internal.webservice.exception.MieleWebserviceException;
import org.openhab.binding.mielecloud.internal.webservice.exception.MieleWebserviceInitializationException;
import org.openhab.binding.mielecloud.internal.webservice.exception.MieleWebserviceTransientException;
import org.openhab.binding.mielecloud.internal.webservice.exception.RequestBudgetExhaustedException;
import org.openhab.binding.mielecloud.internal.webservice.exception.TooManyRequestsException;
import org.openhab.binding.mielecloud.internal.webservice.request.RequestFactory;
import org.openhab.binding.mielecloud.internal.webservice.request.RequestFactoryImpl;
import org.openhab.binding.mielecloud.internal.webservice.retry.AuthorizationFailedRetryStrategy;
import org.openhab.binding.mielecloud.internal.webservice.retry.NTimesRetryStrategy;
import org.openhab.binding.mielecloud.internal.webservice.retry.RetryStrategy;
import org.openhab.binding.mielecloud.internal.webservice.retry.RetryStrategyCombiner;
import org.openhab.binding.mielecloud.internal.webservice.sse.ServerSentEvent;
import org.openhab.binding.mielecloud.internal.webservice.sse.SseConnection;
import org.openhab.binding.mielecloud.internal.webservice.sse.SseListener;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.Gson;
import com.google.gson.JsonSyntaxException;

/**
 * Default implementation of the {@link MieleWebservice}.
 *
 * @author Björn Lange - Initial contribution
 * @author Lukas Brinias - Add request budget and optional fetching of actions
 */
@NonNullByDefault
public final class DefaultMieleWebservice implements MieleWebservice, SseListener {
    private static final String SERVER_ADDRESS = "https://api.mcs3.miele.com";
    public static final String THIRD_PARTY_ENDPOINTS_BASENAME = SERVER_ADDRESS + "/thirdparty";
    private static final String ENDPOINT_DEVICES = SERVER_ADDRESS + "/v1/devices/";
    private static final String ENDPOINT_ACTIONS = ENDPOINT_DEVICES + "%s" + "/actions";
    private static final String ENDPOINT_LOGOUT = THIRD_PARTY_ENDPOINTS_BASENAME + "/logout";
    private static final String ENDPOINT_ALL_SSE_EVENTS = ENDPOINT_DEVICES + "all/events";

    private static final String SSE_EVENT_TYPE_DEVICES = "devices";
    public static final String SSE_EVENT_TYPE_ACTIONS = "actions";

    /** How long a command (PUT) waits for a free slot in the request budget before it fails. */
    private static final Duration COMMAND_WAIT = Duration.ofSeconds(30);

    /**
     * Slots of the request budget that fetches leave free, so that a command finds one. The delay after a state change
     * lets the endpoint settle: the cloud itself announces the change about 2,3 s after it happened.
     */
    private static final int SLOTS_RESERVED_FOR_COMMANDS = 1;
    private static final long FETCH_DELAY_SECONDS = 2;
    private static final int FETCH_ATTEMPTS = 3;

    private static final Gson GSON = new Gson();

    private final Logger logger = LoggerFactory.getLogger(DefaultMieleWebservice.class);

    private Optional<String> accessToken = Optional.empty();
    private final RequestFactory requestFactory;

    private final DeviceStateDispatcher deviceStateDispatcher;
    private final List<ConnectionStatusListener> connectionStatusListeners = new ArrayList<>();

    private final RetryStrategy retryStrategy;
    private final RequestBudget requestBudget;

    private volatile Predicate<String> fetchActionsPolicy = deviceId -> false;
    private final ScheduledExecutorService scheduler;
    private final Map<String, State> lastDiscreteStates = new ConcurrentHashMap<>();
    private final Map<String, ScheduledFuture<?>> pendingFetches = new ConcurrentHashMap<>();

    private final SseConnection sseConnection;

    /**
     * Creates a new {@link DefaultMieleWebservice} with default retry configuration which is to retry failed operations
     * once on a transient error. In case an authorization error occurs, a new access token is requested and a retry of
     * the failed request is executed.
     *
     * @param configuration The configuration holding all parameters for constructing the instance.
     * @throws MieleWebserviceInitializationException if initializing the HTTP client fails.
     */
    public DefaultMieleWebservice(MieleWebserviceConfiguration configuration) {
        this(new RequestFactoryImpl(configuration.getHttpClientFactory(), configuration.getLanguageProvider()),
                new RetryStrategyCombiner(new NTimesRetryStrategy(1),
                        new AuthorizationFailedRetryStrategy(configuration.getTokenRefresher(),
                                configuration.getServiceHandle())),
                new DeviceStateDispatcher(), configuration.getScheduler(), configuration.getRequestBudget());
    }

    /**
     * This constructor only exists for testing.
     */
    DefaultMieleWebservice(RequestFactory requestFactory, RetryStrategy retryStrategy,
            DeviceStateDispatcher deviceStateDispatcher, ScheduledExecutorService scheduler) {
        this(requestFactory, retryStrategy, deviceStateDispatcher, scheduler, RequestBudget.unlimited());
    }

    /**
     * This constructor only exists for testing.
     */
    DefaultMieleWebservice(RequestFactory requestFactory, RetryStrategy retryStrategy,
            DeviceStateDispatcher deviceStateDispatcher, ScheduledExecutorService scheduler,
            RequestBudget requestBudget) {
        this.requestFactory = requestFactory;
        this.retryStrategy = retryStrategy;
        this.requestBudget = requestBudget;
        this.scheduler = scheduler;
        this.deviceStateDispatcher = deviceStateDispatcher;
        this.sseConnection = new SseConnection(ENDPOINT_ALL_SSE_EVENTS, this::createSseRequest, scheduler);
        this.sseConnection.addSseListener(this);
    }

    @Override
    public void setAccessToken(String accessToken) {
        this.accessToken = Optional.of(accessToken);
    }

    @Override
    public boolean hasAccessToken() {
        return accessToken.isPresent();
    }

    @Override
    public synchronized void connectSse() {
        sseConnection.connect();
    }

    @Override
    public synchronized void disconnectSse() {
        sseConnection.disconnect();
    }

    @Nullable
    private Request createSseRequest(String endpoint) {
        Optional<String> accessToken = this.accessToken;
        if (accessToken.isEmpty()) {
            logger.warn("No access token present.");
            return null;
        }

        return requestFactory.createSseRequest(endpoint, accessToken.get());
    }

    @Override
    public void onServerSentEvent(ServerSentEvent event) {
        fireConnectionAlive();

        try {
            switch (event.getEvent()) {
                case SSE_EVENT_TYPE_ACTIONS:
                    // There is a bug in the cloud that makes the payload of an actions announcement differ from the
                    // actual values: after a state change the announcement can keep the old actions, in one case for
                    // 65 s until the next announcement was sent. The /actions endpoint delivers the correct data. See
                    // https://github.com/openhab/openhab-addons/issues/12500
                    // Announcements arrive after every state change of any device, every few seconds while an
                    // appliance works, so fetching the endpoint for each of them exceeds the cloud's request limit.
                    // Therefore the payload is used by default. For the devices the policy names it is not used at
                    // all: their actions are fetched after the state changes of the device itself, see
                    // scheduleFetchesForChangedDevices.
                    ActionsCollection announced = ActionsCollection.fromJson(event.getData());
                    for (String deviceIdentifier : announced.getDeviceIdentifiers()) {
                        if (!fetchActionsPolicy.test(deviceIdentifier)) {
                            deviceStateDispatcher.dispatchActionStateUpdates(deviceIdentifier,
                                    announced.getActions(deviceIdentifier));
                        }
                    }
                    break;

                case SSE_EVENT_TYPE_DEVICES:
                    DeviceCollection devices = DeviceCollection.fromJson(event.getData());
                    deviceStateDispatcher.dispatchDeviceStateUpdates(devices);
                    scheduleFetchesForChangedDevices(devices);
                    break;
            }
        } catch (MieleSyntaxException e) {
            logger.warn("SSE payload is not valid Json: {}", event.getData());
        }
    }

    private void fireConnectionAlive() {
        connectionStatusListeners.forEach(ConnectionStatusListener::onConnectionAlive);
    }

    @Override
    public void onConnectionError(ConnectionError connectionError, int failedReconnectAttempts) {
        connectionStatusListeners.forEach(l -> l.onConnectionError(connectionError, failedReconnectAttempts));
    }

    /**
     * Schedules the fetch of the actions for each device the policy names whose state changed in a way that can change
     * its actions, or that is seen for the first time. The values that merely tick while a device works are ignored,
     * see {@link State#hasSameDiscreteStateAs(State)}. The fetch is delayed a little so that the endpoint has settled,
     * and a newer change of the same device replaces a fetch that is still pending.
     */
    private void scheduleFetchesForChangedDevices(DeviceCollection devices) {
        for (String deviceIdentifier : devices.getDeviceIdentifiers()) {
            Optional<State> state = devices.getDevice(deviceIdentifier).getState();
            if (state.isEmpty()) {
                continue;
            }

            State previous = lastDiscreteStates.put(deviceIdentifier, state.get());
            boolean changed = previous == null || !previous.hasSameDiscreteStateAs(state.get());
            if (changed && fetchActionsPolicy.test(deviceIdentifier)) {
                scheduleFetch(deviceIdentifier, FETCH_DELAY_SECONDS, 1);
            }
        }
    }

    private void scheduleFetch(String deviceId, long delaySeconds, int attempt) {
        ScheduledFuture<?> future = scheduler.schedule(() -> fetchActionsAfterStateChange(deviceId, attempt),
                delaySeconds, TimeUnit.SECONDS);
        ScheduledFuture<?> replaced = pendingFetches.put(deviceId, future);
        if (replaced != null) {
            replaced.cancel(false);
        }
    }

    private void fetchActionsAfterStateChange(String deviceId, int attempt) {
        try {
            if (fetchActionsWithinBudget(deviceId)) {
                return;
            }
            if (attempt < FETCH_ATTEMPTS) {
                long delay = Math.max(FETCH_DELAY_SECONDS,
                        requestBudget.secondsUntilFreeKeeping(SLOTS_RESERVED_FOR_COMMANDS)) + 1;
                logger.debug("Fetching the actions of Miele device {} again in {} s (attempt {} of {}).", deviceId,
                        delay, attempt + 1, FETCH_ATTEMPTS);
                scheduleFetch(deviceId, delay, attempt + 1);
            } else {
                logger.debug("Giving up fetching the actions of Miele device {}: the request budget stayed used up.",
                        deviceId);
            }
        } catch (MieleWebserviceException e) {
            logger.debug("Failed to fetch action state for device {}: {} - {}", deviceId, e.getConnectionError(),
                    e.getMessage());
        } catch (AuthorizationFailedException e) {
            logger.warn("Failed to fetch action state for device {}: {}", deviceId, e.getMessage());
            onConnectionError(ConnectionError.AUTHORIZATION_FAILED, 0);
        } catch (TooManyRequestsException e) {
            logger.warn("Failed to fetch action state for device {}: {}", deviceId, e.getMessage());
        }
    }

    @Override
    public void fetchActions(String deviceId) {
        fetchActionsWithinBudget(deviceId);
    }

    /**
     * Fetches the actions of the device unless the request budget is used up.
     *
     * @return {@code false} if the budget did not allow the request, otherwise {@code true}.
     */
    private boolean fetchActionsWithinBudget(String deviceId) {
        try {
            Actions actions = retryStrategy.performRetryableOperation(() -> getActions(deviceId),
                    e -> logger.debug("Cannot poll action state, retrying: {}", e.getMessage()));
            if (actions != null) {
                deviceStateDispatcher.dispatchActionStateUpdates(deviceId, actions);
            } else {
                logger.warn("Cannot poll action state. Response is missing actions.");
            }
            return true;
        } catch (RequestBudgetExhaustedException e) {
            logger.debug("Not fetching the actions of Miele device {}: {}", deviceId, e.getMessage());
            return false;
        }
    }

    @Override
    public void setFetchActionsPolicy(Predicate<String> policy) {
        this.fetchActionsPolicy = policy;
    }

    @Override
    public void putProcessAction(String deviceId, ProcessAction processAction) {
        if (processAction.equals(ProcessAction.UNKNOWN)) {
            throw new IllegalArgumentException("Process action must not be UNKNOWN.");
        }

        String formattedProcessAction = GSON.toJson(processAction, ProcessAction.class);
        formattedProcessAction = formattedProcessAction.substring(1, formattedProcessAction.length() - 1);
        String json = "{\"processAction\":" + formattedProcessAction + "}";

        logger.debug("Activate process action {} of Miele device {}", processAction.toString(), deviceId);
        putActions(deviceId, json);
    }

    @Override
    public void putLight(String deviceId, boolean enabled) {
        Light light = enabled ? Light.ENABLE : Light.DISABLE;
        String json = "{\"light\":" + light.format() + "}";

        logger.debug("Set light of Miele device {} to {}", deviceId, enabled);
        putActions(deviceId, json);
    }

    @Override
    public void putPowerState(String deviceId, boolean enabled) {
        String action = enabled ? "powerOn" : "powerOff";
        String json = "{\"" + action + "\":true}";

        logger.debug("Set power state of Miele device {} to {}", deviceId, action);
        putActions(deviceId, json);
    }

    @Override
    public void putProgram(String deviceId, long programId) {
        String json = "{\"programId\":" + programId + "}";

        logger.debug("Activate program with ID {} of Miele device {}", programId, deviceId);
        putActions(deviceId, json);
    }

    @Override
    public void logout() {
        Optional<String> accessToken = this.accessToken;
        if (accessToken.isEmpty()) {
            logger.debug("No access token present.");
            return;
        }

        try {
            logger.debug("Invalidating Miele webservice access token.");
            Request request = requestFactory.createPostRequest(ENDPOINT_LOGOUT, accessToken.get());
            this.accessToken = Optional.empty();
            sendRequest(request);
        } catch (MieleWebserviceTransientException e) {
            throw new MieleWebserviceException("Transient error occurred during logout.", e, e.getConnectionError());
        }
    }

    /**
     * Sends the given request and wraps the possible exceptions in Miele exception types.
     *
     * @param request The {@link Request} to send.
     * @return The obtained {@link ContentResponse}.
     * @throws MieleWebserviceException if an irrecoverable error occurred.
     * @throws MieleWebserviceTransientException if a recoverable error occurred.
     */
    private ContentResponse sendRequest(Request request) {
        try {
            if (logger.isDebugEnabled()) {
                logger.debug("Send {} request to Miele webservice on uri {}",
                        Optional.ofNullable(request).map(Request::getMethod).orElse("null"),
                        Optional.ofNullable(request).map(Request::getURI).map(URI::toString).orElse("null"));
            }

            ContentResponse response = request.send();
            logger.debug("Received response with status code {}", response.getStatus());
            return response;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new MieleWebserviceException("Interrupted.", e, ConnectionError.REQUEST_INTERRUPTED);
        } catch (TimeoutException e) {
            throw new MieleWebserviceTransientException("Request timed out.", e, ConnectionError.TIMEOUT);
        } catch (ExecutionException e) {
            throw new MieleWebserviceException("Request execution failed.", e,
                    ConnectionError.REQUEST_EXECUTION_FAILED);
        }
    }

    /**
     * Gets all available device actions.
     *
     * @param deviceId The unique device ID.
     *
     * @throws MieleWebserviceException if an error occurs during webservice requests or content parsing.
     * @throws MieleWebserviceTransientException if an error occurs during webservice requests or content parsing that
     *             is recoverable by retrying the operation.
     * @throws AuthorizationFailedException if the authorization against the webservice failed.
     * @throws TooManyRequestsException if too many requests have been made against the webservice recently.
     */
    private Actions getActions(String deviceId) {
        Optional<String> accessToken = this.accessToken;
        if (accessToken.isEmpty()) {
            throw new MieleWebserviceException("Missing access token.", ConnectionError.AUTHORIZATION_FAILED);
        }

        if (!requestBudget.tryAcquireKeepingFree(SLOTS_RESERVED_FOR_COMMANDS)) {
            throw new RequestBudgetExhaustedException(
                    "The budget of REST requests is used up, next request possible in "
                            + requestBudget.secondsUntilFreeKeeping(SLOTS_RESERVED_FOR_COMMANDS) + " s.");
        }

        try {
            logger.debug("Fetch action state description for Miele device {}", deviceId);
            Request request = requestFactory.createGetRequest(String.format(ENDPOINT_ACTIONS, deviceId),
                    accessToken.get());
            ContentResponse response = sendRequest(request);
            checkResponse(response);
            Actions actions = GSON.fromJson(response.getContentAsString(), Actions.class);
            if (actions == null) {
                throw new MieleWebserviceTransientException("Failed to parse response message.",
                        ConnectionError.RESPONSE_MALFORMED);
            }
            return actions;
        } catch (JsonSyntaxException e) {
            throw new MieleWebserviceTransientException("Failed to parse response message.", e,
                    ConnectionError.RESPONSE_MALFORMED);
        }
    }

    /**
     * Performs a PUT request to the actions endpoint for the specified device.
     *
     * @param deviceId The ID of the device to PUT for.
     * @param json The Json body to send with the request.
     * @throws MieleWebserviceException if an error occurs during webservice requests or content parsing.
     * @throws MieleWebserviceTransientException if an error occurs during webservice requests or content parsing that
     *             is recoverable by retrying the operation.
     * @throws AuthorizationFailedException if the authorization against the webservice failed.
     * @throws TooManyRequestsException if too many requests have been made against the webservice recently.
     */
    private void putActions(String deviceId, String json) {
        retryStrategy.performRetryableOperation(() -> {
            Optional<String> accessToken = this.accessToken;
            if (accessToken.isEmpty()) {
                throw new MieleWebserviceException("Missing access token.", ConnectionError.AUTHORIZATION_FAILED);
            }

            if (!requestBudget.acquire(COMMAND_WAIT)) {
                throw new TooManyRequestsException("The budget of REST requests is used up.",
                        Long.toString(requestBudget.secondsUntilFree()));
            }

            Request request = requestFactory.createPutRequest(String.format(ENDPOINT_ACTIONS, deviceId),
                    accessToken.get(), json);
            ContentResponse response = sendRequest(request);
            checkResponse(response);
        }, e -> {
            logger.warn("Failed to perform PUT request: {}. Retrying...", e.getMessage());
        });
    }

    /**
     * Checks the response of a REST request. The cloud signals that its request limit is exceeded with HTTP 503 and
     * does not say when to retry, so a 503 pauses all REST requests of the binding for a growing time and is not
     * retried at once. Any success ends the growth of the pause.
     */
    private void checkResponse(ContentResponse response) {
        try {
            HttpUtil.checkHttpSuccess(response);
        } catch (MieleWebserviceTransientException e) {
            if (e.getConnectionError() == ConnectionError.SERVICE_UNAVAILABLE) {
                Duration pause = requestBudget.rateLimited();
                logger.warn(
                        "The Miele cloud answered HTTP 503, which it uses to signal that its request limit is exceeded. Pausing REST requests for {} s.",
                        pause.toSeconds());
                throw new MieleWebserviceException(Objects.requireNonNullElse(e.getMessage(), "HTTP error 503"), e,
                        ConnectionError.SERVICE_UNAVAILABLE);
            }
            throw e;
        }
        requestBudget.succeeded();
    }

    @Override
    public void dispatchDeviceState(String deviceIdentifier) {
        deviceStateDispatcher.dispatchDeviceState(deviceIdentifier);
    }

    @Override
    public void addDeviceStateListener(DeviceStateListener listener) {
        deviceStateDispatcher.addListener(listener);
    }

    @Override
    public void removeDeviceStateListener(DeviceStateListener listener) {
        deviceStateDispatcher.removeListener(listener);
    }

    @Override
    public void addConnectionStatusListener(ConnectionStatusListener listener) {
        connectionStatusListeners.add(listener);
    }

    @Override
    public void removeConnectionStatusListener(ConnectionStatusListener listener) {
        connectionStatusListeners.remove(listener);
    }

    @Override
    public void close() throws Exception {
        pendingFetches.values().forEach(future -> future.cancel(false));
        pendingFetches.clear();
        requestFactory.close();
    }
}

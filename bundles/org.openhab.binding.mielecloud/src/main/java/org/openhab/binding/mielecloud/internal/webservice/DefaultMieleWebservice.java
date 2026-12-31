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
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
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

    /**
     * Slots of the request budget that fetches leave free, so that a command finds one. The delay after a state change
     * lets the endpoint settle: the cloud itself announces the change about 2,3 s after it happened.
     */
    private static final int SLOTS_RESERVED_FOR_COMMANDS = 1;
    private static final long FETCH_DELAY_SECONDS = 2;
    private static final int FETCH_ATTEMPTS = 3;
    /**
     * When the actions are fetched once more after a state change, in case the endpoint still returned the old ones.
     * Provisional: how long the endpoint can lag has not been measured.
     */
    private static final long VERIFICATION_DELAY_SECONDS = 60;
    /** The errors that pass by themselves, so that a fetch which failed with one of them is worth another attempt. */
    private static final Set<ConnectionError> PASSING_ERRORS = Set.of(ConnectionError.TIMEOUT,
            ConnectionError.SERVER_ERROR, ConnectionError.SERVICE_UNAVAILABLE, ConnectionError.REQUEST_EXECUTION_FAILED,
            ConnectionError.RESPONSE_MALFORMED);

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
    /** The last announced and the last fetched actions of the devices that are fetched. */
    private final Map<String, Actions> lastAnnounced = new ConcurrentHashMap<>();
    private final Map<String, Actions> lastFetched = new ConcurrentHashMap<>();
    /** The verifications waiting for their delay to pass, by device. Guarded by {@link #pendingFetches}. */
    private final Map<String, PendingFetch> verifications = new HashMap<>();
    /**
     * The fetches waiting for their delay to pass, by device. Guards itself, {@link #fetchQueue},
     * {@link #drainScheduled}, {@link #drainFuture} and {@link #closed}.
     */
    private final Map<String, PendingFetch> pendingFetches = new HashMap<>();
    /** The fetches that are due, by device, in the order they are served. One request at a time is in flight. */
    private final Map<String, FetchJob> fetchQueue = new LinkedHashMap<>();
    private boolean drainScheduled;
    private @Nullable ScheduledFuture<?> drainFuture;
    private boolean closed;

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
                    // Therefore the payload is used for the devices the policy does not name. For the others it is not
                    // published: their actions are fetched after the state changes of the device itself, see
                    // scheduleFetchesForChangedDevices, and again if a changed announcement disagrees.
                    ActionsCollection announced = ActionsCollection.fromJson(event.getData());
                    for (String deviceIdentifier : announced.getDeviceIdentifiers()) {
                        if (!fetchActionsPolicy.test(deviceIdentifier)) {
                            deviceStateDispatcher.dispatchActionStateUpdates(deviceIdentifier,
                                    announced.getActions(deviceIdentifier));
                        } else {
                            checkAnnouncement(deviceIdentifier, announced.getActions(deviceIdentifier));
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
     * its actions, or that is seen for the first time since the policy names it. The values that merely tick while a
     * device works are ignored, see {@link State#hasSameDiscreteStateAs(State)}. The fetch is delayed a little so that
     * the endpoint has settled, and a newer change of the same device replaces a fetch that is still pending.
     */
    private void scheduleFetchesForChangedDevices(DeviceCollection devices) {
        for (String deviceIdentifier : devices.getDeviceIdentifiers()) {
            Optional<State> state = devices.getDevice(deviceIdentifier).getState();
            if (state.isEmpty()) {
                continue;
            }
            if (!fetchActionsPolicy.test(deviceIdentifier)) {
                forget(deviceIdentifier);
                continue;
            }

            State previous = lastDiscreteStates.put(deviceIdentifier, state.get());
            if (previous == null || !previous.hasSameDiscreteStateAs(state.get())) {
                scheduleFetch(deviceIdentifier, previous != null);
            }
        }
    }

    private void forget(String deviceId) {
        lastDiscreteStates.remove(deviceId);
        lastAnnounced.remove(deviceId);
        lastFetched.remove(deviceId);
    }

    /**
     * Fetches the actions of a fetched device again if its announcement has changed and disagrees with them: either the
     * fetch was answered with the old actions or the announcement lags.
     */
    private void checkAnnouncement(String deviceId, Actions announced) {
        Actions previous = lastAnnounced.put(deviceId, announced);
        Actions fetched = lastFetched.get(deviceId);
        if (previous == null || previous.equals(announced) || fetched == null || fetched.equals(announced)) {
            return;
        }
        fetchNow(deviceId);
    }

    /** Queues a fetch without the delay after a state change, unless the device already waits for one. */
    private void fetchNow(String deviceId) {
        synchronized (pendingFetches) {
            if (closed || fetchQueue.containsKey(deviceId) || pendingFetches.containsKey(deviceId)) {
                return;
            }
            fetchQueue.put(deviceId, new FetchJob(false, false));
            if (!drainScheduled) {
                // Not on the thread of the caller.
                drainScheduled = true;
                drainFuture = scheduler.schedule(this::drainFetchQueue, 0, TimeUnit.SECONDS);
            }
        }
    }

    private void scheduleFetch(String deviceId, boolean afterChange) {
        synchronized (pendingFetches) {
            if (closed) {
                return;
            }
            PendingFetch verification = verifications.remove(deviceId);
            if (verification != null) {
                verification.cancel();
            }
            PendingFetch fetch = new PendingFetch();
            PendingFetch replaced = pendingFetches.put(deviceId, fetch);
            if (replaced != null) {
                replaced.cancel();
            }
            fetch.future = scheduler.schedule(() -> enqueueFetch(pendingFetches, deviceId, fetch, afterChange, false),
                    FETCH_DELAY_SECONDS, TimeUnit.SECONDS);
        }
    }

    private void enqueueFetch(Map<String, PendingFetch> waiting, String deviceId, PendingFetch fetch, boolean verify,
            boolean later) {
        synchronized (pendingFetches) {
            if (!waiting.remove(deviceId, fetch)) {
                // Replaced by a newer fetch or dropped by close() when it was too late to cancel it.
                return;
            }
            // A device that is queued already keeps its place.
            FetchJob queued = fetchQueue.get(deviceId);
            boolean delayed = later && queued == null;
            fetchQueue.put(deviceId, new FetchJob(verify || (queued != null && queued.verify), delayed));
            if (drainScheduled) {
                return;
            }
            drainScheduled = true;
        }
        drainFetchQueue();
    }

    /**
     * Serves the fetch at the head of the queue and schedules itself for the next one. There is never more than one of
     * these running, so responses cannot overtake each other.
     */
    private void drainFetchQueue() {
        String deviceId;
        FetchJob job;
        synchronized (pendingFetches) {
            var queued = fetchQueue.entrySet().iterator();
            if (closed || !queued.hasNext()) {
                drainScheduled = false;
                return;
            }
            var head = queued.next();
            deviceId = head.getKey();
            job = head.getValue();
        }

        long delay = 0;
        try {
            delay = serve(deviceId, job);
        } finally {
            synchronized (pendingFetches) {
                if (closed || fetchQueue.isEmpty()) {
                    drainScheduled = false;
                } else {
                    drainFuture = scheduler.schedule(this::drainFetchQueue, delay, TimeUnit.SECONDS);
                }
            }
        }
    }

    /**
     * Fetches the actions of one queued device.
     *
     * @return The seconds to wait before the queue is served again.
     */
    private long serve(String deviceId, FetchJob job) {
        if (!fetchActionsPolicy.test(deviceId)) {
            // The device is not fetched anymore. Its state is forgotten, so that the next event counts as the first one
            // in case its thing was only missing for a moment.
            forget(deviceId);
            drop(deviceId, job);
            return 0;
        }
        Actions announcedBefore = lastAnnounced.get(deviceId);
        try {
            Actions actions = retryStrategy.performRetryableOperation(() -> {
                if (job.requests >= FETCH_ATTEMPTS) {
                    throw new MieleWebserviceException("All requests of this fetch are used up.",
                            ConnectionError.TIMEOUT);
                }
                return getActions(deviceId, () -> job.requests++);
            }, e -> logger.debug("Cannot poll action state, retrying: {}", e.getMessage()));
            publish(deviceId, job, actions, announcedBefore);
        } catch (RequestBudgetExhaustedException e) {
            // Nothing was sent, so this costs nothing and the device keeps its place.
            logger.debug("Not fetching the actions of Miele device {} yet: {}", deviceId, e.getMessage());
            return secondsUntilNextFetch();
        } catch (MieleWebserviceException e) {
            logger.debug("Failed to fetch action state for device {}: {} - {}", deviceId, e.getConnectionError(),
                    e.getMessage());
            if (PASSING_ERRORS.contains(e.getConnectionError()) && job.requests < FETCH_ATTEMPTS) {
                return retryLater(deviceId, job) ? secondsUntilNextFetch() : 0;
            }
            logger.debug("Giving up this fetch of the actions of Miele device {}.", deviceId);
            giveUp(deviceId, job, PASSING_ERRORS.contains(e.getConnectionError()), VERIFICATION_DELAY_SECONDS);
        } catch (AuthorizationFailedException e) {
            drop(deviceId, job);
            logger.warn("Failed to fetch action state for device {}: {}", deviceId, e.getMessage());
            onConnectionError(ConnectionError.AUTHORIZATION_FAILED, 0);
        } catch (TooManyRequestsException e) {
            giveUp(deviceId, job, true, Math.max(VERIFICATION_DELAY_SECONDS, e.getSecondsUntilRetry()));
            logger.warn("Failed to fetch action state for device {}: {}", deviceId, e.getMessage());
        } catch (RuntimeException e) {
            // Left in the queue, it would be served again and again.
            drop(deviceId, job);
            logger.warn("Failed to fetch action state for device {}: {}", deviceId, e.getMessage(), e);
        }
        return 0;
    }

    /** Dispatches the result of a fetch, unless a state change since then has a fetch of its own pending. */
    private void publish(String deviceId, FetchJob job, @Nullable Actions actions, @Nullable Actions announcedBefore) {
        synchronized (pendingFetches) {
            boolean current = fetchQueue.remove(deviceId, job);
            if (closed || !current || pendingFetches.containsKey(deviceId)) {
                return;
            }
        }
        if (actions == null) {
            logger.warn("Cannot poll action state. Response is missing actions.");
            return;
        }
        if (!fetchActionsPolicy.test(deviceId)) {
            return;
        }
        lastFetched.put(deviceId, actions);
        deviceStateDispatcher.dispatchActionStateUpdates(deviceId, actions);

        synchronized (pendingFetches) {
            if (closed) {
                return;
            }
            Actions announced = lastAnnounced.get(deviceId);
            if (announced != null && !announced.equals(announcedBefore) && !announced.equals(actions)) {
                // The announcement changed while the request was under way.
                fetchQueue.putIfAbsent(deviceId, new FetchJob(false, false));
            }
            if (job.verify && !pendingFetches.containsKey(deviceId)) {
                scheduleDelayedFetch(deviceId, VERIFICATION_DELAY_SECONDS);
            }
        }
    }

    /**
     * Removes a fetch that did not get through. If the failure passes by itself, the actions are fetched once more
     * after the delay, unless this was that later fetch.
     */
    private void giveUp(String deviceId, FetchJob job, boolean passing, long delaySeconds) {
        synchronized (pendingFetches) {
            if (fetchQueue.remove(deviceId, job) && passing && !job.delayed && !closed
                    && !pendingFetches.containsKey(deviceId)) {
                scheduleDelayedFetch(deviceId, delaySeconds);
            }
        }
    }

    private void scheduleDelayedFetch(String deviceId, long delaySeconds) {
        PendingFetch delayed = new PendingFetch();
        PendingFetch replaced = verifications.put(deviceId, delayed);
        if (replaced != null) {
            replaced.cancel();
        }
        delayed.future = scheduler.schedule(() -> enqueueFetch(verifications, deviceId, delayed, false, true),
                delaySeconds, TimeUnit.SECONDS);
    }

    private void drop(String deviceId, FetchJob job) {
        synchronized (pendingFetches) {
            fetchQueue.remove(deviceId, job);
        }
    }

    /**
     * Moves the fetch to the end of the queue, unless a newer state change has replaced it.
     *
     * @return {@code true} if it is queued again.
     */
    private boolean retryLater(String deviceId, FetchJob job) {
        synchronized (pendingFetches) {
            if (!fetchQueue.remove(deviceId, job) || pendingFetches.containsKey(deviceId)) {
                return false;
            }
            fetchQueue.put(deviceId, job);
            return true;
        }
    }

    private long secondsUntilNextFetch() {
        return Math.max(FETCH_DELAY_SECONDS, requestBudget.secondsUntilFreeKeeping(SLOTS_RESERVED_FOR_COMMANDS)) + 1;
    }

    @Override
    public void fetchActions(String deviceId) {
        try {
            Actions actions = retryStrategy.performRetryableOperation(() -> getActions(deviceId, () -> {
            }), e -> logger.debug("Cannot poll action state, retrying: {}", e.getMessage()));
            if (actions != null) {
                deviceStateDispatcher.dispatchActionStateUpdates(deviceId, actions);
            } else {
                logger.warn("Cannot poll action state. Response is missing actions.");
            }
        } catch (RequestBudgetExhaustedException e) {
            logger.debug("Not fetching the actions of Miele device {}: {}", deviceId, e.getMessage());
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
     * @param onRequest Run when the request budget lets the request through.
     *
     * @throws MieleWebserviceException if an error occurs during webservice requests or content parsing.
     * @throws MieleWebserviceTransientException if an error occurs during webservice requests or content parsing that
     *             is recoverable by retrying the operation.
     * @throws AuthorizationFailedException if the authorization against the webservice failed.
     * @throws TooManyRequestsException if too many requests have been made against the webservice recently.
     */
    private Actions getActions(String deviceId, Runnable onRequest) {
        Optional<String> accessToken = this.accessToken;
        if (accessToken.isEmpty()) {
            throw new MieleWebserviceException("Missing access token.", ConnectionError.AUTHORIZATION_FAILED);
        }

        if (!requestBudget.tryAcquireKeepingFree(SLOTS_RESERVED_FOR_COMMANDS)) {
            throw new RequestBudgetExhaustedException(
                    "The budget of REST requests is used up, next request possible in "
                            + requestBudget.secondsUntilFreeKeeping(SLOTS_RESERVED_FOR_COMMANDS) + " s.");
        }
        onRequest.run();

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

            if (!requestBudget.tryAcquire()) {
                throw new RequestBudgetExhaustedException("The budget of REST requests is used up.",
                        Duration.ofSeconds(Math.max(1, requestBudget.secondsUntilFree())));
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
        // A handler that was just initialized has no actions yet, and the next state change can be hours away.
        if (fetchActionsPolicy.test(deviceIdentifier) && deviceStateDispatcher.isKnown(deviceIdentifier)) {
            fetchNow(deviceIdentifier);
        }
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
        synchronized (pendingFetches) {
            closed = true;
            pendingFetches.values().forEach(PendingFetch::cancel);
            pendingFetches.clear();
            fetchQueue.clear();
            verifications.values().forEach(PendingFetch::cancel);
            verifications.clear();
            ScheduledFuture<?> scheduled = drainFuture;
            if (scheduled != null) {
                scheduled.cancel(false);
            }
        }
        requestFactory.close();
    }

    /** A fetch in the queue. A newer state change replaces it by a new one. */
    private static final class FetchJob {
        /** The requests sent for it. Only the one running drain touches this. */
        private int requests;
        /** Whether the actions are to be fetched once more later, because a state change caused this fetch. */
        private final boolean verify;
        /** Whether this is the later fetch, after which nothing more is scheduled. */
        private final boolean delayed;

        private FetchJob(boolean verify, boolean delayed) {
            this.verify = verify;
            this.delayed = delayed;
        }
    }

    /**
     * A fetch waiting for its delay to pass. Cancelling does not stop a task which has started already, so the task
     * compares this object with the pending one of its device before it sends anything.
     */
    private static final class PendingFetch {
        private @Nullable ScheduledFuture<?> future;

        private void cancel() {
            ScheduledFuture<?> scheduled = future;
            if (scheduled != null) {
                scheduled.cancel(false);
            }
        }
    }
}

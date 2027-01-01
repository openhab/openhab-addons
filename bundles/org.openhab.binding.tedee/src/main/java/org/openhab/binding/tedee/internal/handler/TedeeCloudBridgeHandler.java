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

package org.openhab.binding.tedee.internal.handler;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.http.HttpStatus;
import org.openhab.binding.tedee.internal.api.TedeeApiException;
import org.openhab.binding.tedee.internal.api.TedeeClient;
import org.openhab.binding.tedee.internal.api.TedeeCloudApi;
import org.openhab.binding.tedee.internal.api.TedeeKeypad;
import org.openhab.binding.tedee.internal.api.TedeeLock;
import org.openhab.binding.tedee.internal.api.TedeePin;
import org.openhab.binding.tedee.internal.configuration.TedeeCloudConfiguration;
import org.openhab.binding.tedee.internal.discovery.TedeeCloudDiscoveryService;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.binding.BaseBridgeHandler;
import org.openhab.core.thing.binding.ThingHandlerService;
import org.openhab.core.types.Command;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

/**
 * Handles the Tedee Cloud bridge, including API communication, connection
 * monitoring, and access to Tedee lock operations for child Things.
 *
 * @author Alex Goll - Initial contribution
 * @author Alexander Goll - Keypad state and PIN creation support
 */
@NonNullByDefault
public class TedeeCloudBridgeHandler extends BaseBridgeHandler implements TedeeTransportProvider {

    private static final long DEVICE_REFRESH_DELAY_MILLIS = 500;
    /** Tedee allows 10 lock list requests in 10 minutes, some of which are needed for discovery. */
    private static final long BRIDGE_RETRY_DELAY_SECONDS = 120;

    private final HttpClient client;
    private final Logger logger = LoggerFactory.getLogger(TedeeCloudBridgeHandler.class);

    private volatile @Nullable TedeeCloudApi api;
    private TedeeCloudConfiguration cfg = new TedeeCloudConfiguration();
    private final Map<Integer, TedeeKeypadHandler> registeredKeypads = new ConcurrentHashMap<>();
    private volatile boolean disposed;
    private final AtomicBoolean deviceRefreshQueued = new AtomicBoolean();
    private volatile @Nullable ScheduledFuture<?> deviceRefreshJob;
    private final Object refreshLock = new Object();
    /** The next bridge check; guarded by {@link #refreshLock}. */
    private @Nullable ScheduledFuture<?> job;
    private boolean refreshRunning;
    private boolean bridgeRefreshRequested;
    private boolean keypadRefreshRequested;
    /** Set by a successful bridge check and cleared by a failed one. */
    private volatile @Nullable KnownLocks knownLocks;

    /** Names of the locks by ID, read through the given API session. */
    private record KnownLocks(TedeeCloudApi api, Map<Integer, String> names) {
    }

    private record KeypadRefreshSession(TedeeCloudApi api, Map<Integer, TedeeKeypadHandler> handlers) {
    }

    /**
     * Creates a handler for the Tedee Cloud bridge.
     *
     * @param bridge the Tedee Cloud bridge Thing
     * @param client the HTTP client used for API communication
     */
    public TedeeCloudBridgeHandler(Bridge bridge, HttpClient client) {
        super(bridge);
        this.client = client;
    }

    /**
     * Returns the handler services provided by this bridge.
     *
     * @return the collection of supported handler service classes
     */
    @Override
    public Collection<Class<? extends ThingHandlerService>> getServices() {
        return List.of(TedeeCloudDiscoveryService.class);
    }

    /**
     * Initializes the cloud bridge, validates its configuration, creates the
     * API client, and starts the connectivity checks, each of which schedules the next one.
     */
    @Override
    public void initialize() {
        disposed = false;
        deviceRefreshQueued.set(false);
        cfg = getConfigAs(TedeeCloudConfiguration.class);

        if (cfg.personalAccessKey.isBlank()) {
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "@text/status.cloud-bridge.access-key-required");
            return;
        }

        api = new TedeeCloudApi(client, cfg.personalAccessKey);
        registerChildKeypads();

        scheduler.execute(this::runBridgeRefresh);
    }

    private TedeeCloudApi apiOrThrow() {
        TedeeCloudApi currentApi = api;
        if (currentApi == null) {
            throw new IllegalStateException("Tedee Cloud API is not initialized");
        }
        return currentApi;
    }

    /**
     * Retrieves information about a Tedee lock through the cloud API.
     *
     * @param id the identifier of the lock
     * @return the lock information
     * @throws TedeeApiException if the API request fails
     */
    @Override
    public TedeeLock getLock(int id) throws TedeeApiException {
        return apiOrThrow().getLock(id);
    }

    /**
     * Retrieves the Tedee locks accessible through the cloud account.
     *
     * @return the list of accessible locks
     * @throws TedeeApiException if the API request fails
     */
    @Override
    public List<TedeeLock> getLocks() throws TedeeApiException {
        return apiOrThrow().getLocks();
    }

    public List<TedeeKeypad> getKeypads() throws TedeeApiException {
        return apiOrThrow().getKeypads();
    }

    /**
     * Sends a command to lock the specified Tedee lock.
     *
     * @param id the identifier of the lock
     * @throws TedeeApiException if the API request fails
     */
    @Override
    public void lock(int id) throws TedeeApiException {
        apiOrThrow().lock(id);
    }

    /**
     * Sends a command to unlock the specified Tedee lock.
     *
     * @param id the identifier of the lock
     * @throws TedeeApiException if the API request fails
     */
    @Override
    public void unlock(int id) throws TedeeApiException {
        apiOrThrow().unlock(id);
    }

    /**
     * Sends a command to unlock the specified Tedee lock without pulling the
     * latch.
     *
     * @param id the identifier of the lock
     * @throws TedeeApiException if the API request fails
     */
    @Override
    public void unlockWithoutPull(int id) throws TedeeApiException {
        apiOrThrow().unlockWithoutPull(id);
    }

    /**
     * Sends a command to pull the latch of the specified Tedee lock.
     *
     * @param id the identifier of the lock
     * @throws TedeeApiException if the API request fails
     */
    @Override
    public void pull(int id) throws TedeeApiException {
        apiOrThrow().pull(id);
    }

    /**
     * Sends a command to unlock the specified Tedee lock or pull the latch,
     * according to the supported device operation.
     *
     * @param id the identifier of the lock
     * @throws TedeeApiException if the API request fails
     */
    @Override
    public void unlockOrPull(int id) throws TedeeApiException {
        apiOrThrow().unlockOrPull(id);
    }

    @Override
    public void createPin(int id, JsonObject pin) throws TedeeApiException {
        apiOrThrow().createPin(id, pin);
    }

    @Override
    public List<TedeePin> getPins(int id) throws TedeeApiException {
        return apiOrThrow().getPins(id);
    }

    @Override
    public void deletePin(int id, int pinId) throws TedeeApiException {
        apiOrThrow().deletePin(id, pinId);
    }

    /**
     * Indicates whether the cloud bridge is initialized and online.
     *
     * @return {@code true} if the API client is initialized and the bridge is online;
     *         {@code false} otherwise
     */
    @Override
    public boolean ready() {
        return api != null && getThing().getStatus() == ThingStatus.ONLINE;
    }

    @Override
    public @Nullable TedeeClient session() {
        TedeeCloudApi currentApi = api;
        return !disposed && currentApi != null && getThing().getStatus() == ThingStatus.ONLINE ? currentApi : null;
    }

    @Override
    public boolean isCurrentSession(TedeeClient session) {
        return !disposed && Objects.equals(api, session);
    }

    private void runBridgeRefresh() {
        runRefresh(true);
    }

    /**
     * Runs a refresh unless one is already running, in which case that refresh runs once more after it finished.
     *
     * <p>
     * A bridge refresh checks the bridge and then refreshes the keypads. A keypad refresh only requests the keypads,
     * because Tedee allows just 10 lock list requests in 10 minutes for a personal access key. When both are
     * requested while a refresh is running, a single bridge refresh covers them.
     *
     * <p>
     * Refreshes are serialized so that the response of an older refresh cannot overwrite the lock, keypad or
     * bridge state already published by a newer one. No lock is held while the cloud requests are made.
     *
     * @param includeBridge whether to check the bridge as well, or only refresh the keypads
     */
    private void runRefresh(boolean includeBridge) {
        synchronized (refreshLock) {
            if (refreshRunning) {
                if (includeBridge) {
                    bridgeRefreshRequested = true;
                } else {
                    keypadRefreshRequested = true;
                }
                return;
            }
            refreshRunning = true;
        }

        boolean checkBridge = includeBridge;
        boolean finished = false;
        try {
            while (true) {
                if (checkBridge) {
                    check();
                } else {
                    refreshKeypads();
                }
                synchronized (refreshLock) {
                    if (disposed || !(bridgeRefreshRequested || keypadRefreshRequested)) {
                        endRefresh();
                        finished = true;
                        return;
                    }
                    checkBridge = bridgeRefreshRequested;
                    bridgeRefreshRequested = false;
                    keypadRefreshRequested = false;
                }
            }
        } finally {
            if (!finished) {
                synchronized (refreshLock) {
                    endRefresh();
                }
            }
        }
    }

    /**
     * Must be called while holding {@link #refreshLock}.
     */
    private void endRefresh() {
        bridgeRefreshRequested = false;
        keypadRefreshRequested = false;
        refreshRunning = false;
    }

    private void check() {
        TedeeCloudApi currentApi = api;

        if (disposed || currentApi == null) {
            return;
        }

        long nextCheckDelay = cfg.pollInterval;
        try {
            List<TedeeLock> locks = currentApi.getLocks();
            if (!isCurrentApi(currentApi)) {
                return;
            }
            Map<Integer, String> lockNames = new HashMap<>();
            for (TedeeLock lock : locks) {
                lockNames.put(lock.id, lock.name);
            }
            knownLocks = new KnownLocks(currentApi, lockNames);
            updateStatus(ThingStatus.ONLINE);
            refreshKeypads();
        } catch (TedeeApiException e) {
            if (!isCurrentApi(currentApi)) {
                return;
            }
            knownLocks = null;
            logger.warn("Tedee Cloud check failed: {}", e.getMessage());

            boolean accessDenied = e.getStatus() == HttpStatus.UNAUTHORIZED_401
                    || e.getStatus() == HttpStatus.FORBIDDEN_403;
            if (!accessDenied) {
                nextCheckDelay = Math.max(retryDelay(), e.getRetryAfterSeconds());
            }

            updateStatus(accessDenied ? ThingStatusDetail.CONFIGURATION_ERROR : ThingStatusDetail.COMMUNICATION_ERROR,
                    localizedStatusDescription("status.api-communication-error", e.getMessage()));
        } catch (RuntimeException e) {
            knownLocks = null;
            nextCheckDelay = retryDelay();
            logger.error("Unexpected error while checking Tedee Cloud", e);

            updateStatus(ThingStatusDetail.COMMUNICATION_ERROR,
                    localizedStatusDescription("status.cloud-bridge.unexpected-error", e.getMessage()));
        } finally {
            scheduleNextCheck(currentApi, nextCheckDelay);
        }
    }

    private long retryDelay() {
        return Math.min(cfg.pollInterval, BRIDGE_RETRY_DELAY_SECONDS);
    }

    private void scheduleNextCheck(TedeeCloudApi currentApi, long delay) {
        synchronized (refreshLock) {
            if (isCurrentApi(currentApi)) {
                job = scheduler.schedule(this::runBridgeRefresh, delay, TimeUnit.SECONDS);
            }
        }
    }

    private static String localizedStatusDescription(String key, @Nullable String detail) {
        if (detail == null || detail.isBlank()) {
            return "@text/status.unknown-error";
        }

        JsonArray arguments = new JsonArray();
        arguments.add(detail);
        return "@text/" + key + " " + arguments;
    }

    /**
     * Handles commands received by the cloud bridge.
     *
     * <p>
     * The bridge does not currently expose command channels, so commands
     * received here are not processed.
     *
     * @param channel the channel on which the command was received
     * @param command the command to handle
     */
    @Override
    public void handleCommand(ChannelUID channel, Command command) {
    }

    /**
     * Cancels the scheduled connectivity check and releases the API client
     * reference when the bridge handler is disposed.
     */
    @Override
    public void dispose() {
        disposed = true;
        ScheduledFuture<?> currentJob;
        synchronized (refreshLock) {
            currentJob = job;
            job = null;
        }
        if (currentJob != null) {
            currentJob.cancel(true);
        }
        ScheduledFuture<?> currentRefreshJob = deviceRefreshJob;
        if (currentRefreshJob != null) {
            currentRefreshJob.cancel(false);
            deviceRefreshJob = null;
        }
        deviceRefreshQueued.set(false);

        api = null;
        knownLocks = null;
        registeredKeypads.clear();
        super.dispose();
    }

    /**
     * Registers the handlers of keypads that are already initialized. When the bridge configuration changes, the
     * framework disposes and initializes this handler again while its child handlers stay initialized, so they do
     * not register themselves again.
     */
    private void registerChildKeypads() {
        for (Thing child : getThing().getThings()) {
            if (child.getHandler() instanceof TedeeKeypadHandler keypadHandler) {
                int keypadId = keypadHandler.getKeypadId();
                if (keypadId > 0) {
                    registerKeypadHandler(keypadId, keypadHandler);
                }
            }
        }
    }

    void registerKeypadHandler(int keypadId, TedeeKeypadHandler handler) {
        if (!disposed) {
            registeredKeypads.put(keypadId, handler);
        }
    }

    void unregisterKeypadHandler(int keypadId, TedeeKeypadHandler handler) {
        registeredKeypads.remove(keypadId, handler);
    }

    /**
     * Requests a refresh of the registered keypads.
     *
     * <p>
     * Every keypad initialization and every channel REFRESH command calls this method, so at startup it is called
     * many times in quick succession. Requests that arrive while a refresh is still queued are merged into that
     * refresh, so each burst causes a single keypad request.
     */
    void refreshDevices() {
        if (disposed || !deviceRefreshQueued.compareAndSet(false, true)) {
            return;
        }
        deviceRefreshJob = scheduler.schedule(this::runDeviceRefresh, DEVICE_REFRESH_DELAY_MILLIS,
                TimeUnit.MILLISECONDS);
    }

    private void runDeviceRefresh() {
        // Cleared before the refresh so that a request arriving during this refresh queues another one.
        deviceRefreshQueued.set(false);
        if (!disposed && !registeredKeypads.isEmpty()) {
            runRefresh(false);
        }
    }

    /**
     * Refreshes the registered keypads, using the lock names of the last bridge check. Without a successful check
     * there is nothing to do: the next one refreshes the keypads itself.
     */
    private void refreshKeypads() {
        KnownLocks locks = knownLocks;
        if (locks == null) {
            return;
        }
        KeypadRefreshSession session = keypadRefreshSession(locks.api());
        if (session == null) {
            return;
        }

        try {
            List<TedeeKeypad> keypads = session.api().getKeypads();
            if (isCurrentSession(session)) {
                publishKeypadStates(session, keypads, locks.names());
            }
        } catch (TedeeApiException e) {
            logger.debug("Tedee Cloud keypad refresh failed: {}", e.getMessage());
        } catch (RuntimeException e) {
            logger.error("Unexpected error during Tedee Cloud keypad refresh", e);
        }
    }

    private @Nullable KeypadRefreshSession keypadRefreshSession(TedeeCloudApi currentApi) {
        if (!isCurrentApi(currentApi) || registeredKeypads.isEmpty()) {
            return null;
        }
        return new KeypadRefreshSession(currentApi, Map.copyOf(registeredKeypads));
    }

    private boolean isCurrentApi(TedeeCloudApi currentApi) {
        return !disposed && Objects.equals(api, currentApi);
    }

    private boolean isCurrentSession(KeypadRefreshSession session) {
        return isCurrentApi(session.api());
    }

    private void publishKeypadStates(KeypadRefreshSession session, List<TedeeKeypad> keypads,
            Map<Integer, String> lockNames) {
        Map<Integer, TedeeKeypad> keypadsById = new HashMap<>();
        for (TedeeKeypad keypad : keypads) {
            keypadsById.put(keypad.id, keypad);
        }

        // The keypad endpoint is not paged, so a keypad missing from a successful response is no longer assigned
        // to the account.
        for (Map.Entry<Integer, TedeeKeypadHandler> entry : session.handlers().entrySet()) {
            if (!isCurrentSession(session)) {
                return;
            }
            // A keypad Thing reconfigured during the request now represents another keypad and is registered under
            // its new ID.
            if (!entry.getValue().equals(registeredKeypads.get(entry.getKey()))) {
                continue;
            }
            TedeeKeypad keypad = keypadsById.get(entry.getKey());
            if (keypad == null) {
                entry.getValue().updateKeypadMissing(entry.getKey());
            } else {
                Integer lockId = keypad.connectedToLockId;
                entry.getValue().updateKeypadData(keypad, lockId == null ? null : lockNames.get(lockId));
            }
        }
    }
}

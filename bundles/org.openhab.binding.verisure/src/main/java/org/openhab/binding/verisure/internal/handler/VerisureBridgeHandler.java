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
package org.openhab.binding.verisure.internal.handler;

import static org.openhab.binding.verisure.internal.VerisureBindingConstants.*;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.HttpClient;
import org.openhab.binding.verisure.internal.DeviceStatusListener;
import org.openhab.binding.verisure.internal.VerisureBridgeConfiguration;
import org.openhab.binding.verisure.internal.action.VerisureBridgeActions;
import org.openhab.binding.verisure.internal.api.VerisureApiClient;
import org.openhab.binding.verisure.internal.api.VerisureAuthManager;
import org.openhab.binding.verisure.internal.api.VerisureAuthManager.AuthState;
import org.openhab.binding.verisure.internal.api.VerisureCookieStore;
import org.openhab.binding.verisure.internal.api.exception.VerisureApiException;
import org.openhab.binding.verisure.internal.api.exception.VerisureAuthException;
import org.openhab.binding.verisure.internal.api.exception.VerisureMfaRequiredException;
import org.openhab.binding.verisure.internal.api.exception.VerisureRateLimitException;
import org.openhab.binding.verisure.internal.discovery.VerisureThingDiscoveryService;
import org.openhab.binding.verisure.internal.dto.VerisureThingDTO;
import org.openhab.binding.verisure.internal.session.VerisureSession;
import org.openhab.binding.verisure.internal.web.VerisureAuthService;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.storage.Storage;
import org.openhab.core.storage.StorageService;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingTypeUID;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.BaseBridgeHandler;
import org.openhab.core.thing.binding.ThingHandlerService;
import org.openhab.core.types.Command;
import org.openhab.core.types.RefreshType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The {@link VerisureBridgeHandler} manages authentication, MFA step-up, scheduled polling,
 * Thing properties, and lifecycle coordination for a Verisure account bridge.
 *
 * @author l3rum - Initial contribution
 * @author Jan Gustafsson - Further development
 * @author Pauli Anttila - MFA support, Thing properties, and generation-guarded lifecycle
 */
@NonNullByDefault
public class VerisureBridgeHandler extends BaseBridgeHandler {

    public static final Set<ThingTypeUID> SUPPORTED_THING_TYPES = Set.of(THING_TYPE_BRIDGE);

    private static final String STORAGE_NAME = "verisure_auth";
    private static final int REFRESH_DELAY_SECONDS = 30;
    private static final int MIN_REFRESH_SECONDS = 10;
    private static final long[] COMM_ERROR_BACKOFF_SECONDS = { 30L, 60L, 120L, 300L };

    private final Logger logger = LoggerFactory.getLogger(VerisureBridgeHandler.class);
    private final Object lifecycleLock = new Object();
    private final AtomicLong nextGeneration = new AtomicLong(0);
    private final HttpClient httpClient;
    private final Storage<String> authStorage;
    private final @Nullable VerisureAuthService authService;

    private volatile long activeGeneration = 0;
    private volatile String configuredUsername = "";
    private volatile int configuredRefreshSeconds = 600;

    private @Nullable VerisureCookieStore cookieStore;
    private @Nullable VerisureSession session;
    private @Nullable Future<?> initJob;
    private @Nullable ScheduledFuture<?> refreshJob;
    private @Nullable ScheduledFuture<?> immediateRefreshJob;
    private @Nullable Consumer<VerisureThingDTO> discoveryListener;
    private int consecutiveCommErrors = 0;

    public VerisureBridgeHandler(Bridge bridge, HttpClient httpClient, StorageService storageService,
            @Nullable VerisureAuthService authService) {
        super(bridge);
        this.httpClient = httpClient;
        this.authStorage = storageService.getStorage(STORAGE_NAME, VerisureBridgeHandler.class.getClassLoader());
        this.authService = authService;
    }

    /**
     * Package-private constructor for unit testing with an injected {@link VerisureSession}.
     */
    VerisureBridgeHandler(Bridge bridge, HttpClient httpClient, Storage<String> authStorage,
            @Nullable VerisureAuthService authService, @Nullable VerisureSession injectedSession) {
        super(bridge);
        this.httpClient = httpClient;
        this.authStorage = authStorage;
        this.authService = authService;
        this.session = injectedSession;
    }

    @Override
    public void handleCommand(ChannelUID channelUID, Command command) {
        logger.debug("VerisureBridgeHandler handleCommand {} on channelUID: {}", command, channelUID);
        if (command instanceof RefreshType) {
            if (CHANNEL_STATUS.equals(channelUID.getId()) && channelUID.getThingUID().equals(getThing().getUID())) {
                scheduleImmediateRefresh(0);
            } else {
                scheduleImmediateRefresh(REFRESH_DELAY_SECONDS);
            }
        } else {
            logger.warn("Unsupported command {} on bridge channel {}", command, channelUID);
        }
    }

    public @Nullable VerisureSession getSession() {
        return session;
    }

    public ThingUID getUID() {
        return getThing().getUID();
    }

    public String getConfiguredUsername() {
        return configuredUsername;
    }

    public AuthState getAuthState() {
        VerisureSession localSession = session;
        return localSession != null ? localSession.getAuthManager().getAuthState() : AuthState.UNAUTHENTICATED;
    }

    public String getAuthStatusMessage() {
        VerisureSession localSession = session;
        return localSession != null ? localSession.getAuthManager().getStatusMessage() : "Bridge not initialized";
    }

    public boolean hasPersistedTrustCookie() {
        VerisureSession localSession = session;
        return localSession != null && localSession.getAuthManager().hasTrustCookie();
    }

    @Override
    public void initialize() {
        logger.debug("Initializing Verisure bridge {}", getThing().getUID());
        VerisureBridgeConfiguration config = getConfigAs(VerisureBridgeConfiguration.class);

        if (config.username.isBlank() || config.password.isBlank()) {
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "Configuration of username and password is mandatory");
            return;
        }
        if (config.refresh < MIN_REFRESH_SECONDS) {
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR,
                    "Refresh interval must be at least " + MIN_REFRESH_SECONDS + " seconds");
            return;
        }

        final long generation;
        final VerisureSession localSession;
        final @Nullable String submittedMfaCode = (config.mfaCode != null && !config.mfaCode.isBlank())
                ? config.mfaCode.trim()
                : null;
        final String mfaMethod = config.mfaMethod;
        logger.debug(
                "Configuring Verisure bridge {} (refresh={}s, climateRefresh={}m, mfaMethod={}, pinConfigured={}, oneShotMfaCodeProvided={})",
                getThing().getUID(), config.refresh, config.climateRefresh, mfaMethod,
                config.pin != null && !config.pin.isBlank(), submittedMfaCode != null);

        synchronized (lifecycleLock) {
            generation = nextGeneration.incrementAndGet();
            activeGeneration = generation;
            configuredUsername = config.username;
            configuredRefreshSeconds = config.refresh;
            consecutiveCommErrors = 0;

            cancelScheduledJobsLocked();

            if (this.session == null) {
                VerisureCookieStore store = new VerisureCookieStore(authStorage, getThing().getUID().getAsString(),
                        config.username);
                this.cookieStore = store;
                VerisureApiClient apiClient = new VerisureApiClient(httpClient, store);
                VerisureAuthManager authManager = new VerisureAuthManager(apiClient, store);
                this.session = new VerisureSession(apiClient, authManager);
            }
            localSession = this.session;
            localSession.configure(config.username, config.password, config.pin, config.climateRefresh);
            localSession.setErrorListener(e -> handleSessionError(generation, localSession, e));

            Consumer<VerisureThingDTO> listener = discoveryListener;
            if (listener != null) {
                localSession.registerDiscoveryListener(listener);
            }
        }

        VerisureAuthService localAuthService = authService;
        if (localAuthService != null) {
            localAuthService.registerBridge(this);
        }

        // Clear one-shot mfaCode from Thing config so it is not persisted on disk
        if (submittedMfaCode != null) {
            clearMfaCodeConfig();
        }

        updateStatus(ThingStatus.UNKNOWN);

        synchronized (lifecycleLock) {
            if (isActive(generation)) {
                this.initJob = scheduler.submit(
                        () -> runInitialConnect(generation, localSession, submittedMfaCode, mfaMethod, config.refresh));
            }
        }
    }

    @Override
    public void dispose() {
        logger.debug("Disposing Verisure bridge {}", getThing().getUID());
        VerisureAuthService localAuthService = authService;
        if (localAuthService != null) {
            localAuthService.unregisterBridge(this);
        }
        synchronized (lifecycleLock) {
            activeGeneration = 0;
            cancelScheduledJobsLocked();
            VerisureSession localSession = this.session;
            Consumer<VerisureThingDTO> listener = this.discoveryListener;
            if (localSession != null && listener != null) {
                localSession.unregisterDiscoveryListener(listener);
            }
            if (localSession != null) {
                localSession.setErrorListener(null);
            }
        }
    }

    @Override
    public void handleRemoval() {
        logger.debug("Removing Verisure bridge {} and clearing persisted authentication storage", getThing().getUID());
        VerisureCookieStore store = this.cookieStore;
        if (store != null) {
            store.clearAll();
        } else {
            VerisureCookieStore.clearAllForBridge(authStorage, getThing().getUID().getAsString());
        }
        super.handleRemoval();
    }

    /**
     * Triggers an MFA code request via SMS/phone or email (invoked from {@code /verisure} servlet,
     * Karaf console, or Thing actions).
     */
    public void requestMfa(String method) throws VerisureApiException {
        logger.debug("Bridge {} requesting MFA code (method={})", getThing().getUID(), method);
        VerisureSession localSession = this.session;
        if (localSession == null) {
            throw new VerisureApiException("Bridge session is not initialized");
        }
        localSession.getAuthManager().requestMfa(method);
        long gen = activeGeneration;
        if (isActive(gen)) {
            updateOfflineStatus(ThingStatusDetail.CONFIGURATION_PENDING,
                    localSession.getAuthManager().getStatusMessage());
            updateBridgeProperties(localSession);
        }
    }

    /**
     * Submits a user-entered MFA OTP code, marks the device as trusted, and triggers an immediate poll.
     */
    public void submitMfaCode(String code) throws VerisureApiException {
        logger.debug("Bridge {} submitting MFA verification code", getThing().getUID());
        VerisureSession localSession = this.session;
        if (localSession == null) {
            throw new VerisureApiException("Bridge session is not initialized");
        }
        localSession.getAuthManager().validateMfa(code);
        long gen = activeGeneration;
        if (isActive(gen)) {
            updateBridgeProperties(localSession);
            scheduleAutomaticRefreshIfNeeded(gen, configuredRefreshSeconds);
            scheduleImmediateRefresh(0);
        }
    }

    /**
     * Clears persisted trust/refresh cookies and restarts authentication.
     */
    public void resetAuthentication() {
        logger.debug("Bridge {} resetting authentication state and cookies", getThing().getUID());
        VerisureSession localSession = this.session;
        if (localSession != null) {
            localSession.getAuthManager().resetAuth();
            long gen = activeGeneration;
            if (isActive(gen)) {
                updateOfflineStatus(ThingStatusDetail.CONFIGURATION_PENDING,
                        "Authentication reset. Open /verisure or re-initialize the bridge to authenticate.");
                updateBridgeProperties(localSession);
            }
        }
    }

    public void setDiscoveryListener(@Nullable Consumer<VerisureThingDTO> listener) {
        synchronized (lifecycleLock) {
            VerisureSession localSession = this.session;
            Consumer<VerisureThingDTO> oldListener = this.discoveryListener;
            if (localSession != null && oldListener != null) {
                localSession.unregisterDiscoveryListener(oldListener);
            }
            this.discoveryListener = listener;
            if (localSession != null && listener != null) {
                localSession.registerDiscoveryListener(listener);
            }
        }
    }

    public <T extends VerisureThingDTO> boolean registerObjectStatusListener(
            DeviceStatusListener<T> deviceStatusListener) {
        VerisureSession mySession = session;
        if (mySession != null) {
            return mySession.registerDeviceStatusListener(deviceStatusListener);
        }
        return false;
    }

    public <T extends VerisureThingDTO> boolean unregisterObjectStatusListener(
            DeviceStatusListener<T> deviceStatusListener) {
        VerisureSession mySession = session;
        if (mySession != null) {
            return mySession.unregisterDeviceStatusListener(deviceStatusListener);
        }
        return false;
    }

    @Override
    public Collection<Class<? extends ThingHandlerService>> getServices() {
        return Set.of(VerisureThingDiscoveryService.class, VerisureBridgeActions.class);
    }

    public void triggerRefreshNow() {
        scheduleImmediateRefresh(0);
    }

    public void refreshClimateSensorsNow() {
        VerisureSession localSession = this.session;
        if (localSession != null) {
            scheduler.execute(localSession::refreshClimateSensorsNow);
        }
    }

    void scheduleImmediateRefresh(int refreshDelaySeconds) {
        synchronized (lifecycleLock) {
            long gen = activeGeneration;
            if (gen == 0) {
                return;
            }
            ScheduledFuture<?> existing = this.immediateRefreshJob;
            if (existing != null && !existing.isDone() && existing.getDelay(TimeUnit.SECONDS) <= refreshDelaySeconds) {
                logger.debug("Skipping immediate refresh in {}s for bridge {}; earlier refresh already pending",
                        refreshDelaySeconds, getThing().getUID());
                return;
            }
            if (existing != null && !existing.isDone()) {
                existing.cancel(false);
            }
            try {
                logger.debug("Scheduling immediate refresh in {}s for bridge {} (gen={})", refreshDelaySeconds,
                        getThing().getUID(), gen);
                this.immediateRefreshJob = scheduler.schedule(() -> refreshAndUpdateStatus(gen), refreshDelaySeconds,
                        TimeUnit.SECONDS);
            } catch (RejectedExecutionException e) {
                logger.warn("Immediate refresh job could not be scheduled: {}", e.getMessage());
            }
        }
    }

    private void runInitialConnect(long generation, VerisureSession localSession, @Nullable String submittedMfaCode,
            String mfaMethod, int refreshSeconds) {
        if (!isActive(generation)) {
            return;
        }
        logger.debug("Starting initial connect for bridge {} (gen={}, oneShotMfaCodeProvided={})", getThing().getUID(),
                generation, submittedMfaCode != null);
        try {
            if (submittedMfaCode != null) {
                localSession.getAuthManager().validateMfa(submittedMfaCode);
            }
            localSession.initialize();
            localSession.refresh();
            synchronized (lifecycleLock) {
                if (!isActive(generation)) {
                    return;
                }
                consecutiveCommErrors = 0;
                scheduleAutomaticRefreshLocked(generation, refreshSeconds, refreshSeconds);
            }
            if (isActive(generation)) {
                logger.debug("Bridge {} initial connect succeeded; setting ONLINE", getThing().getUID());
                updateStatus(ThingStatus.ONLINE);
                updateBridgeProperties(localSession);
            }
        } catch (VerisureApiException e) {
            handleApiException(generation, localSession, e, mfaMethod, refreshSeconds);
        }
    }

    private void refreshAndUpdateStatus(long generation) {
        VerisureSession localSession = this.session;
        if (localSession == null || !isActive(generation)) {
            return;
        }
        logger.debug("Refreshing Verisure bridge {} (gen={})", getThing().getUID(), generation);
        try {
            localSession.refresh();
            synchronized (lifecycleLock) {
                if (!isActive(generation)) {
                    return;
                }
                boolean recovering = consecutiveCommErrors > 0;
                consecutiveCommErrors = 0;
                if (recovering) {
                    logger.debug("Bridge {} recovered from communication error(s); restoring {}s refresh interval",
                            getThing().getUID(), configuredRefreshSeconds);
                    scheduleAutomaticRefreshLocked(generation, configuredRefreshSeconds, configuredRefreshSeconds);
                }
            }
            if (isActive(generation)) {
                updateStatus(ThingStatus.ONLINE);
                updateBridgeProperties(localSession);
            }
        } catch (VerisureApiException e) {
            handleApiException(generation, localSession, e, null, configuredRefreshSeconds);
        }
    }

    private void handleSessionError(long generation, VerisureSession localSession, VerisureApiException e) {
        if (!isActive(generation)) {
            return;
        }
        logger.debug("Bridge {} received session error ({}): {}", getThing().getUID(), e.getClass().getSimpleName(),
                e.getMessage());
        handleApiException(generation, localSession, e, null, configuredRefreshSeconds);
    }

    private void handleApiException(long generation, VerisureSession localSession, VerisureApiException e,
            @Nullable String initialMfaMethod, int refreshSeconds) {
        if (!isActive(generation)) {
            return;
        }
        if (e instanceof VerisureMfaRequiredException mfaEx) {
            if (initialMfaMethod != null) {
                handleMfaRequired(generation, localSession, mfaEx, initialMfaMethod);
            } else if (isActive(generation)) {
                logger.debug("Bridge {} requires MFA: {}", getThing().getUID(), mfaEx.getMessage());
                updateOfflineStatus(ThingStatusDetail.CONFIGURATION_PENDING, mfaEx.getMessage());
                updateBridgeProperties(localSession);
            }
        } else if (e instanceof VerisureRateLimitException rateLimit) {
            handleRateLimit(generation, localSession, rateLimit, refreshSeconds);
        } else if (e instanceof VerisureAuthException) {
            logger.debug("Bridge {} auth failed: {}", getThing().getUID(), e.getMessage());
            if (isActive(generation)) {
                updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, e.getMessage());
                updateBridgeProperties(localSession);
            }
        } else {
            handleCommunicationError(generation, localSession, e.getMessage());
        }
    }

    private void handleCommunicationError(long generation, VerisureSession localSession, @Nullable String message) {
        synchronized (lifecycleLock) {
            if (!isActive(generation)) {
                return;
            }
            long retryDelaySeconds = computeCommErrorRetryDelaySeconds(consecutiveCommErrors, configuredRefreshSeconds);
            consecutiveCommErrors++;
            logger.debug("Communication error #{}; retrying in {}s: {}", consecutiveCommErrors, retryDelaySeconds,
                    message);
            scheduleAutomaticRefreshLocked(generation, retryDelaySeconds, configuredRefreshSeconds);
        }
        if (isActive(generation)) {
            updateStatus(ThingStatusDetail.COMMUNICATION_ERROR, message);
            updateBridgeProperties(localSession);
        }
    }

    static long computeCommErrorRetryDelaySeconds(int consecutiveErrors, int refreshSeconds) {
        int idx = Math.min(Math.max(0, consecutiveErrors), COMM_ERROR_BACKOFF_SECONDS.length - 1);
        return Math.min(COMM_ERROR_BACKOFF_SECONDS[idx], Math.max(MIN_REFRESH_SECONDS, refreshSeconds));
    }

    private void handleMfaRequired(long generation, VerisureSession localSession, VerisureMfaRequiredException e,
            String mfaMethod) {
        logger.debug("Bridge {} initial connect requires MFA: {}", getThing().getUID(), e.getMessage());
        // Automatically send the initial MFA code once if not already awaiting code
        if (!e.isAwaitingCode()) {
            try {
                localSession.getAuthManager().requestMfa(mfaMethod);
            } catch (VerisureApiException mfaEx) {
                logger.debug("Automatic initial MFA code request failed: {}", mfaEx.getMessage());
            }
        }
        if (isActive(generation)) {
            updateOfflineStatus(ThingStatusDetail.CONFIGURATION_PENDING,
                    localSession.getAuthManager().getStatusMessage());
            updateBridgeProperties(localSession);
        }
    }

    private void handleRateLimit(long generation, VerisureSession localSession, VerisureRateLimitException e,
            int refreshSeconds) {
        logger.debug("Bridge {} rate-limited: {}", getThing().getUID(), e.getMessage());
        long delaySeconds = Math.max(e.getRetryAfterSeconds(), refreshSeconds);
        synchronized (lifecycleLock) {
            if (!isActive(generation)) {
                return;
            }
            scheduleAutomaticRefreshLocked(generation, delaySeconds, refreshSeconds);
        }
        if (isActive(generation)) {
            updateStatus(ThingStatusDetail.COMMUNICATION_ERROR, e.getMessage());
            updateBridgeProperties(localSession);
        }
    }

    private void scheduleAutomaticRefreshIfNeeded(long generation, int refreshSeconds) {
        synchronized (lifecycleLock) {
            if (!isActive(generation)) {
                return;
            }
            ScheduledFuture<?> existing = this.refreshJob;
            if (existing == null || existing.isCancelled() || existing.isDone()) {
                scheduleAutomaticRefreshLocked(generation, refreshSeconds, refreshSeconds);
            }
        }
    }

    private void scheduleAutomaticRefreshLocked(long generation, long initialDelaySeconds, int periodSeconds) {
        ScheduledFuture<?> existing = this.refreshJob;
        if (existing != null) {
            existing.cancel(false);
        }
        try {
            logger.debug("Scheduling automatic refresh for bridge {} (initialDelay={}s, period={}s, gen={})",
                    getThing().getUID(), initialDelaySeconds, periodSeconds, generation);
            this.refreshJob = scheduler.scheduleWithFixedDelay(() -> refreshAndUpdateStatus(generation),
                    initialDelaySeconds, periodSeconds, TimeUnit.SECONDS);
        } catch (RejectedExecutionException e) {
            logger.warn("Automatic refresh job could not be started: {}", e.getMessage());
        }
    }

    private void cancelScheduledJobsLocked() {
        Future<?> existingInit = this.initJob;
        if (existingInit != null) {
            existingInit.cancel(true);
            this.initJob = null;
        }
        ScheduledFuture<?> existingRefresh = this.refreshJob;
        if (existingRefresh != null) {
            existingRefresh.cancel(true);
            this.refreshJob = null;
        }
        ScheduledFuture<?> existingImmediate = this.immediateRefreshJob;
        if (existingImmediate != null) {
            existingImmediate.cancel(true);
            this.immediateRefreshJob = null;
        }
    }

    @SuppressWarnings("deprecation")
    private void updateOfflineStatus(ThingStatusDetail detail, @Nullable String description) {
        updateStatus(ThingStatus.OFFLINE, detail, description);
    }

    private boolean isActive(long generation) {
        return generation != 0 && activeGeneration == generation;
    }

    private void clearMfaCodeConfig() {
        try {
            Configuration config = editConfiguration();
            if (config.get(CONFIG_MFA_CODE) != null) {
                config.put(CONFIG_MFA_CODE, "");
                updateConfiguration(config);
            }
        } catch (RuntimeException e) {
            logger.debug("Could not clear one-shot mfaCode from configuration: {}", e.getMessage());
        }
    }

    private void updateBridgeProperties(VerisureSession localSession) {
        Map<String, String> props = new HashMap<>(editProperties());
        props.put(Thing.PROPERTY_VENDOR, "Verisure");
        if (!configuredUsername.isBlank()) {
            props.put(PROPERTY_ACCOUNT_EMAIL, configuredUsername);
        }
        props.put(PROPERTY_INSTALLATION_COUNT, Integer.toString(localSession.getInstallations().size()));
        props.put(PROPERTY_AUTH_STATE, localSession.getAuthManager().getAuthState().name());
        props.put(PROPERTY_API_SERVER, localSession.getApiClient().getActiveServer());
        if (!props.equals(getThing().getProperties())) {
            updateProperties(props);
        }
    }
}

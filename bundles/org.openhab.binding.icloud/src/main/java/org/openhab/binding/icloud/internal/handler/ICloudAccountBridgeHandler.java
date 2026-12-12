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
package org.openhab.binding.icloud.internal.handler;

import static java.util.concurrent.TimeUnit.*;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.Callable;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.icloud.internal.ICloudApiResponseException;
import org.openhab.binding.icloud.internal.ICloudDeviceInformationListener;
import org.openhab.binding.icloud.internal.ICloudService;
import org.openhab.binding.icloud.internal.ICloudSession;
import org.openhab.binding.icloud.internal.auth.AuthResult;
import org.openhab.binding.icloud.internal.auth.CodeResult;
import org.openhab.binding.icloud.internal.auth.PendingInfo;
import org.openhab.binding.icloud.internal.auth.SignInException;
import org.openhab.binding.icloud.internal.auth.TwoFactorChallenge;
import org.openhab.binding.icloud.internal.auth.TwoFactorMethod;
import org.openhab.binding.icloud.internal.configuration.ICloudAccountThingConfiguration;
import org.openhab.binding.icloud.internal.handler.dto.json.response.ICloudAccountDataResponse;
import org.openhab.binding.icloud.internal.handler.dto.json.response.ICloudDeviceInformation;
import org.openhab.binding.icloud.internal.utilities.JsonUtils;
import org.openhab.core.cache.ExpiringCache;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.storage.Storage;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.binding.BaseBridgeHandler;
import org.openhab.core.types.Command;
import org.openhab.core.types.RefreshType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Retrieves the data for a given account from iCloud and passes the information to
 * {@link org.openhab.binding.icloud.internal.discovery.ICloudDeviceDiscovery} and to the {@link ICloudDeviceHandler}s.
 *
 * @author Patrik Gfeller - Initial contribution
 * @author Hans-Jörg Merk - Extended support with initial Contribution
 * @author Simon Spielmann - Rework for new iCloud API
 * @author Simon Spielmann - Recover status after bridge and communication failures
 * @author Simon Spielmann - Code entry without re-initialization, status texts, session removal
 * @author Simon Spielmann - Sign in again when Find My refuses the session
 */
@NonNullByDefault
public class ICloudAccountBridgeHandler extends BaseBridgeHandler {

    private final Logger logger = LoggerFactory.getLogger(ICloudAccountBridgeHandler.class);

    private static final int CACHE_EXPIRY = (int) SECONDS.toMillis(10);
    /** Time a further Find My HTTP 450 waits for the next sign-in. */
    private static final Duration SIGN_IN_AFTER_450_COOLDOWN = Duration.ofHours(1);
    private static final String CODE_KEY = "code";
    private static final String VALIDATION_ERROR = "Error while validating 2-FA code.";

    private volatile @Nullable ICloudService iCloudService;

    private @Nullable ExpiringCache<String> iCloudDeviceInformationCache;

    private volatile AuthState authState = AuthState.INITIAL;

    private final Object synchronizeRefresh = new Object();

    /**
     * Incremented on every {@link #dispose()}, so that tasks of a previous lifecycle cannot publish a status or
     * schedule jobs.
     */
    private volatile int lifecycleGeneration;

    /**
     * {@code false} after {@link #dispose()} and {@link #handleRemoval()}: no status, no service, no scheduling, no
     * stored code. Changed under the handler monitor; a task checks it under the monitor in the step that publishes
     * or stores, so dispose and removal cannot run between the check and the effect.
     */
    private volatile boolean active;

    /** Budget of the one automatic new challenge. */
    private volatile int automaticChallengesLeft;

    /** Time of the last sign-in after a Find My HTTP 450, or null; guarded by the handler monitor. */
    private @Nullable Instant signInAfter450At;

    /** Time an open challenge waits for a code. Package-private so tests can shorten it. */
    Duration challengeTtl = Duration.ofMinutes(10);

    /** Package-private so tests can move the time on. */
    Clock clock = Clock.systemUTC();

    private Set<ICloudDeviceInformationListener> deviceInformationListeners = Collections
            .synchronizedSet(new HashSet<>());

    @Nullable
    ScheduledFuture<?> refreshJob;

    @Nullable
    ScheduledFuture<?> initTask;

    @Nullable
    ScheduledFuture<?> challengeTtlJob;

    private Storage<String> storage;

    private static final String AUTH_CODE_KEY = "AUTH_CODE";

    /**
     * The constructor.
     *
     * @param bridge The bridge to set
     * @param storage The storage service to set.
     */
    public ICloudAccountBridgeHandler(Bridge bridge, Storage<String> storage) {
        super(bridge);
        this.storage = storage;
    }

    @Override
    public void handleCommand(ChannelUID channelUID, Command command) {
        logger.trace("Command '{}' received for channel '{}'", command, channelUID);

        if (command instanceof RefreshType) {
            refreshData();
        }
    }

    @SuppressWarnings("null")
    @Override
    public void initialize() {
        logger.debug("iCloud bridge handler initializing ...");

        final int generation;
        synchronized (this) {
            active = true;
            generation = lifecycleGeneration;
            authState = AuthState.INITIAL;
            automaticChallengesLeft = 1;
            signInAfter450At = null;
            iCloudService = null;
        }

        this.iCloudDeviceInformationCache = new ExpiringCache<>(CACHE_EXPIRY,
                () -> callApiWithRetryAndExceptionHandling(generation, () ->
                // callApiWithRetryAndExceptionHanlding ensures that iCloudService is not null when the following is
                // called. Cannot use method local iCloudService instance here, because instance may be replaced with a
                // new
                // one during retry.
                findMySucceeded(generation, iCloudService.getDevices().refreshClient())));

        updateStatus(ThingStatus.UNKNOWN);

        synchronized (this) {
            // Init has to be done async becaue it requires sync network calls, which are not allowed in init.
            Callable<?> asyncInit = () -> {
                callApiWithRetryAndExceptionHandling(generation, () -> {
                    logger.debug("Dummy call for initial authentication.");
                    return null;
                });
                scheduleRefresh(generation);
                return null;
            };
            initTask = this.scheduler.schedule(asyncInit, 0, TimeUnit.SECONDS);
        }
        logger.debug("iCloud bridge handler initialized.");
    }

    /**
     * Schedules the periodic refresh. It is also scheduled if the initial login failed, so that transient
     * failures are retried with the next refresh instead of leaving the bridge offline until it is re-initialized.
     */
    private void scheduleRefresh(int generation) {
        ICloudAccountThingConfiguration config = getConfigAs(ICloudAccountThingConfiguration.class);
        long initialDelay = authState == AuthState.AUTHENTICATED ? 0 : config.refreshTimeInMinutes;
        synchronized (this) {
            if (!isCurrent(generation)) {
                return;
            }
            cancelRefresh();
            this.refreshJob = this.scheduler.scheduleWithFixedDelay(() -> refreshData(generation), initialDelay,
                    config.refreshTimeInMinutes, MINUTES);
        }
    }

    private boolean isCurrent(int generation) {
        return active && generation == lifecycleGeneration;
    }

    /** Sets the login state unless the task belongs to an ended lifecycle; returns whether it was set. */
    private boolean setAuthState(int generation, AuthState state) {
        synchronized (this) {
            if (!isCurrent(generation)) {
                return false;
            }
            authState = state;
            return true;
        }
    }

    /**
     * Records a sign-in after a Find My HTTP 450; returns false if the last one is less than the cooldown ago.
     */
    private boolean useSignInAfter450(int generation) {
        synchronized (this) {
            Instant now = clock.instant();
            Instant last = signInAfter450At;
            if (!isCurrent(generation) || (last != null && now.isBefore(last.plus(SIGN_IN_AFTER_450_COOLDOWN)))) {
                return false;
            }
            signInAfter450At = now;
            return true;
        }
    }

    /** Frees the sign-in after a Find My HTTP 450 again and passes the result through. */
    private <@Nullable T> T findMySucceeded(int generation, T result) {
        synchronized (this) {
            if (isCurrent(generation)) {
                signInAfter450At = null;
            }
        }
        return result;
    }

    /**
     * The only place that reports a status from asynchronous code. Nothing is reported after {@link #dispose()} or
     * {@link #handleRemoval()}: the check and the update run under the handler monitor, which both of them take.
     */
    private void reportStatus(int generation, ThingStatus status, ThingStatusDetail detail,
            @Nullable String description) {
        synchronized (this) {
            if (isCurrent(generation)) {
                updateStatus(status, detail, description);
            }
        }
    }

    private void reportOffline(int generation, ThingStatusDetail detail, String description) {
        reportStatus(generation, ThingStatus.OFFLINE, detail, description);
    }

    // Package-private to allow replacing the service in unit tests.
    ICloudService createICloudService(String appleId, String password) {
        ICloudAccountThingConfiguration config = getConfigAs(ICloudAccountThingConfiguration.class);
        return new ICloudService(appleId, password, storage, TwoFactorMethod.fromConfig(config.twoFactorMethod));
    }

    private <@Nullable T> T callApiWithRetryAndExceptionHandling(int generation, Callable<T> wrapped) {
        int retryCount = 1;
        boolean success = false;
        synchronized (synchronizeRefresh) {
            if (!isCurrent(generation)) {
                return null;
            }
            if (this.iCloudService == null) {
                ICloudAccountThingConfiguration config = getConfigAs(ICloudAccountThingConfiguration.class);
                final String localAppleId = config.appleId;
                final String localPassword = config.password;

                if (localAppleId != null && localPassword != null) {
                    // Creating the service already stores session data, so it is created only while the lifecycle is
                    // current, and dispose() or handleRemoval() see either no service or this one.
                    synchronized (this) {
                        if (!isCurrent(generation)) {
                            return null;
                        }
                        this.iCloudService = createICloudService(localAppleId, localPassword);
                    }
                } else {
                    reportOffline(generation, ThingStatusDetail.CONFIGURATION_ERROR,
                            "Apple ID or password is not set!");
                    return null;
                }
            }

            if (authState == AuthState.INITIAL || authState == AuthState.SESSION_INVALID) {
                success = checkLogin(generation);
            }
            if (authState != AuthState.AUTHENTICATED && !success) {
                // Waiting for a code is event driven: submitCode() is called when the code arrives.
                return null;
            }

            // Intermediate results are not reported, so a single call sets the bridge status only once.
            String failure = "iCloud request failed";
            do {
                if (authState != AuthState.AUTHENTICATED && !checkLogin(generation)) {
                    // checkLogin() has reported the status.
                    return null;
                }
                try {
                    return wrapped.call();
                } catch (ICloudApiResponseException e) {
                    logger.debug("ICloudApiResponseException with status code {}", e.getStatusCode());
                    failure = "iCloud request failed with HTTP status " + e.getStatusCode();
                    if (e.getStatusCode() == 421) {
                        logger.debug("Authentication error detected (code 421), triggering re-authentication");
                        setAuthState(generation, AuthState.INITIAL);
                    } else if (e.getStatusCode() == 450) {
                        if (!useSignInAfter450(generation)) {
                            // the sign-in after the last 450 did not help; the next one waits for the cooldown
                            logger.debug(
                                    "Find My refused the session again (code 450), not signing in again before the cooldown ends.");
                            setAuthState(generation, AuthState.INITIAL);
                            reportOffline(generation, ThingStatusDetail.COMMUNICATION_ERROR, failure);
                            return null;
                        }
                        logger.debug("Find My refused the session (code 450), signing in again.");
                        setAuthState(generation, AuthState.SESSION_INVALID);
                    }
                } catch (IllegalStateException e) {
                    // Thrown if the session lacks the web service URLs. Only a new login provides them.
                    logger.debug("iCloud session is not usable, triggering re-authentication.", e);
                    failure = "iCloud session is not usable";
                    setAuthState(generation, AuthState.INITIAL);
                } catch (IOException e) {
                    logger.debug("Unable to refresh device data", e);
                    reportOffline(generation, ThingStatusDetail.COMMUNICATION_ERROR, describe(e));
                    return null;
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return null;
                } catch (Exception e) {
                    logger.debug("Unexpected exception occurred", e);
                    reportOffline(generation, ThingStatusDetail.COMMUNICATION_ERROR, describe(e));
                    return null;
                }

                retryCount++;
                try {
                    Thread.sleep(200);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return null;
                }
            } while (retryCount < 3);

            // Transient server errors such as HTTP 503 end up here. They are reported as communication error, the
            // next refresh retries the request.
            logger.debug("iCloud request failed after retries: {}", failure);
            reportOffline(generation, ThingStatusDetail.COMMUNICATION_ERROR, failure);
            return null;
        }
    }

    // ---- code entry ----

    @Override
    public void handleConfigurationUpdate(Map<String, Object> configurationParameters) {
        // REST path: the parameters can be a subset of the configuration.
        Map<String, Object> current = getThing().getConfiguration().getProperties();
        if (isCodeOnlyChange(changedKeys(current, configurationParameters, false))) {
            TwoFactorChallenge challenge = openChallenge();
            if (challenge != null) {
                validateConfigurationParameters(configurationParameters);
                Configuration configuration = editConfiguration();
                configurationParameters.forEach(configuration::put);
                // The handler's own update is not reported back to it, so it is not re-initialized.
                updateConfiguration(configuration);
                submitCodeAsync(challenge, codeOf(configurationParameters.get(CODE_KEY)));
                return;
            }
        }
        super.handleConfigurationUpdate(configurationParameters);
    }

    @Override
    public void thingUpdated(Thing thing) {
        // Thing replaced (UI save, .things file): the full configurations are compared.
        TwoFactorChallenge challenge = openChallenge();
        if (challenge != null && isCodeOnlyChange(changedKeys(getThing().getConfiguration().getProperties(),
                thing.getConfiguration().getProperties(), true))) {
            setThing(thing);
            submitCodeAsync(challenge, codeOf(thing.getConfiguration().get(CODE_KEY)));
            return;
        }
        super.thingUpdated(thing);
    }

    private static Set<String> changedKeys(Map<String, Object> current, Map<String, Object> updated,
            boolean fullComparison) {
        Set<String> changed = new TreeSet<>();
        for (Map.Entry<String, Object> entry : updated.entrySet()) {
            if (!Objects.equals(current.get(entry.getKey()), entry.getValue())) {
                changed.add(entry.getKey());
            }
        }
        if (fullComparison) {
            current.keySet().stream().filter(k -> !updated.containsKey(k)).forEach(changed::add);
        }
        return changed;
    }

    private static boolean isCodeOnlyChange(Set<String> changed) {
        return changed.size() == 1 && changed.contains(CODE_KEY);
    }

    private static @Nullable String codeOf(@Nullable Object value) {
        return value == null ? null : value.toString();
    }

    private @Nullable TwoFactorChallenge openChallenge() {
        ICloudService local = iCloudService;
        return active && local != null ? local.openChallenge() : null;
    }

    private void submitCodeAsync(TwoFactorChallenge challenge, @Nullable String code) {
        if (code == null || code.isBlank()) {
            return;
        }
        final int generation = lifecycleGeneration;
        scheduler.submit(() -> submitCode(generation, challenge, code));
    }

    private void submitCode(int generation, TwoFactorChallenge challenge, String code) {
        synchronized (synchronizeRefresh) {
            ICloudService service = iCloudService;
            if (!isCurrent(generation) || authState != AuthState.WAIT_FOR_CODE || service == null
                    || !challenge.equals(service.openChallenge())) {
                return;
            }
            cancelChallengeTtl();
            CodeResult result;
            try {
                result = service.submitCode(challenge, code);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
            if (!isCurrent(generation)) {
                return;
            }
            handleCodeResult(generation, service, code, result);
        }
    }

    private void handleCodeResult(int generation, ICloudService service, String code, CodeResult result) {
        // Remember the code only after Apple answered, so a failed validation request can be retried with it.
        if (!(result instanceof CodeResult.Temporary || result instanceof CodeResult.ChallengeEnded
                || result instanceof CodeResult.Stale)) {
            synchronized (this) {
                // a removed Thing keeps no code
                if (isCurrent(generation)) {
                    storage.put(AUTH_CODE_KEY, code);
                }
            }
        }
        if (result instanceof CodeResult.Accepted) {
            automaticChallengesLeft = 1;
            setAuthState(generation, AuthState.AUTHENTICATED);
            Configuration configuration = editConfiguration();
            configuration.put(CODE_KEY, "");
            updateConfiguration(configuration);
            logger.debug("2-FA code accepted.");
            reportStatus(generation, ThingStatus.UNKNOWN, ThingStatusDetail.NONE, null);
            scheduleRefresh(generation);
        } else if (result instanceof CodeResult.WrongCode) {
            retryOrFail(generation, service, true, StatusTexts.invalidCode());
        } else if (result instanceof CodeResult.ChallengeEnded) {
            retryOrFail(generation, service, true, StatusTexts.challengeEnded());
        } else if (result instanceof CodeResult.Temporary) {
            reportOffline(generation, ThingStatusDetail.COMMUNICATION_ERROR, VALIDATION_ERROR);
            retryOrFail(generation, service, false, null);
        } else if (result instanceof CodeResult.Locked locked) {
            fail(generation, service, ThingStatusDetail.CONFIGURATION_ERROR, StatusTexts.lock(locked.reason()));
        } else if (result instanceof CodeResult.RepairRequired) {
            fail(generation, service, ThingStatusDetail.CONFIGURATION_ERROR, StatusTexts.repairRequired());
        } else if (result instanceof CodeResult.Untrusted) {
            fail(generation, service, ThingStatusDetail.CONFIGURATION_ERROR, StatusTexts.trustFailed());
        } else if (result instanceof CodeResult.ApiError) {
            fail(generation, service, ThingStatusDetail.CONFIGURATION_ERROR, VALIDATION_ERROR);
        } else {
            logger.debug("Ignoring a code for a challenge that is no longer open.");
        }
    }

    /** Starts the one automatic new challenge, or ends in the status given for the case without budget. */
    private void retryOrFail(int generation, ICloudService service, boolean reportEnd, @Nullable String endText) {
        if (!isCurrent(generation)) {
            return;
        }
        if (automaticChallengesLeft > 0) {
            automaticChallengesLeft--;
            try {
                AuthResult started = service.startNewChallenge();
                if (started instanceof AuthResult.CodeRequired required) {
                    openedChallenge(generation, required.pending(), true);
                }
            } catch (SignInException e) {
                handleSignInFailure(generation, e);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return;
        }
        service.closeChallenge();
        setAuthState(generation, AuthState.USER_PW_INVALID);
        if (reportEnd && endText != null) {
            reportOffline(generation, ThingStatusDetail.CONFIGURATION_ERROR, endText);
        }
    }

    private void fail(int generation, ICloudService service, ThingStatusDetail detail, String description) {
        if (!isCurrent(generation)) {
            return;
        }
        service.closeChallenge();
        setAuthState(generation, AuthState.USER_PW_INVALID);
        reportOffline(generation, detail, description);
    }

    /** Reports the open challenge and starts its time limit. */
    private void openedChallenge(int generation, PendingInfo pending, boolean replacement) {
        if (!setAuthState(generation, AuthState.WAIT_FOR_CODE)) {
            return;
        }
        ICloudAccountThingConfiguration config = getConfigAs(ICloudAccountThingConfiguration.class);
        String configured = config.code;
        boolean staleCode = configured != null && !configured.isBlank()
                && !configured.equals(storage.get(AUTH_CODE_KEY));
        logger.debug("iCloud authentication requires a 2-FA code for thing '{}'.", getThing().getUID().getAsString());
        reportOffline(generation, ThingStatusDetail.CONFIGURATION_ERROR,
                replacement || staleCode ? StatusTexts.newCode(pending) : StatusTexts.pending(pending));
        scheduleChallengeTtl(generation);
    }

    private void scheduleChallengeTtl(int generation) {
        ICloudService service = iCloudService;
        TwoFactorChallenge challenge = service == null ? null : service.openChallenge();
        if (challenge == null) {
            return;
        }
        synchronized (this) {
            if (!isCurrent(generation)) {
                return;
            }
            cancelChallengeTtl();
            challengeTtlJob = scheduler.schedule(() -> onChallengeTtl(generation, challenge), challengeTtl.toMillis(),
                    MILLISECONDS);
        }
    }

    private void onChallengeTtl(int generation, TwoFactorChallenge challenge) {
        synchronized (synchronizeRefresh) {
            ICloudService service = iCloudService;
            if (!isCurrent(generation) || authState != AuthState.WAIT_FOR_CODE || service == null
                    || !challenge.equals(service.openChallenge())) {
                return;
            }
            service.closeChallenge();
            setAuthState(generation, AuthState.USER_PW_INVALID);
            reportOffline(generation, ThingStatusDetail.CONFIGURATION_ERROR, StatusTexts.challengeEnded());
        }
    }

    private void cancelChallengeTtl() {
        synchronized (this) {
            ScheduledFuture<?> job = challengeTtlJob;
            if (job != null) {
                job.cancel(false);
                challengeTtlJob = null;
            }
        }
    }

    /**
     * @param e the exception to report
     * @return its message, or its class name if it has none, as some exceptions of Java's HTTP client do
     */
    private static String describe(Exception e) {
        String message = e.getMessage();
        return message == null || message.isBlank() ? e.getClass().getSimpleName() : message;
    }

    @Override
    public void handleRemoval() {
        // The storage holds cookies and tokens: it is deleted with the Thing, not when it is only disposed.
        synchronized (this) {
            // Ends the lifecycle for running tasks: they create no service, report no status and store no code.
            active = false;
            ICloudService service = iCloudService;
            if (service != null) {
                // a request that is still running must not store the session again
                service.deleteSessionData();
            }
            storage.remove(ICloudSession.SESSION_DATA_KEY);
            storage.remove(AUTH_CODE_KEY);
        }
        // outside the monitor section: the REMOVED status lets the framework dispose this handler
        super.handleRemoval();
    }

    @Override
    public void dispose() {
        ICloudService service;
        synchronized (this) {
            lifecycleGeneration++;
            active = false;
            final ScheduledFuture<?> localInitTask = this.initTask;
            if (localInitTask != null) {
                localInitTask.cancel(true);
                this.initTask = null;
            }
            cancelRefresh();
            final ScheduledFuture<?> ttl = this.challengeTtlJob;
            if (ttl != null) {
                ttl.cancel(true);
                this.challengeTtlJob = null;
            }
            // taken under the monitor that a task holds while it creates the service, so none is left behind
            service = this.iCloudService;
            this.iCloudService = null;
        }
        // Closes the challenge, the push connection and the HTTP client without waiting for a running request.
        if (service != null) {
            service.close();
        }
        super.dispose();
    }

    private void cancelRefresh() {
        final ScheduledFuture<?> localrefreshJob = this.refreshJob;
        if (localrefreshJob != null) {
            localrefreshJob.cancel(true);
            this.refreshJob = null;
        }
    }

    @SuppressWarnings("null")
    public void findMyDevice(String deviceId) throws IOException, InterruptedException {
        final int generation = lifecycleGeneration;
        callApiWithRetryAndExceptionHandling(generation, () -> {
            // callApiWithRetryAndExceptionHanlding ensures that iCloudService is not null when the following is
            // called. Cannot use method local iCloudService instance here, because instance may be replaced with a new
            // one during retry.
            iCloudService.getDevices().playSound(deviceId);
            return findMySucceeded(generation, null);
        });
    }

    public void registerListener(ICloudDeviceInformationListener listener) {
        this.deviceInformationListeners.add(listener);
    }

    public void unregisterListener(ICloudDeviceInformationListener listener) {
        this.deviceInformationListeners.remove(listener);
    }

    /**
     * Checks login to iCloud account. A stored session is restored, otherwise Apple is asked to sign in, which may
     * open a 2-FA challenge. The code is then entered in the thing configuration and submitted by
     * {@link #submitCode(int, TwoFactorChallenge, String)}.
     */
    private boolean checkLogin(int generation) {
        logger.debug("Starting iCloud authentication (AuthState={}, Thing={})...", authState,
                getThing().getUID().getAsString());
        final ICloudService localICloudService = this.iCloudService;
        if (authState == AuthState.WAIT_FOR_CODE || localICloudService == null) {
            throw new IllegalStateException("2-FA authentication not completed.");
        }
        try {
            AuthResult result = authState == AuthState.SESSION_INVALID ? localICloudService.signInAgain()
                    : localICloudService.authenticate();
            if (!isCurrent(generation)) {
                return false;
            }
            if (result instanceof AuthResult.CodeRequired required) {
                // The code in the configuration, if any, belongs to a session that no longer exists and is not sent.
                logger.debug(
                        "iCloud authentication requires 2-FA code. Please provide code configuration for thing '{}'.",
                        getThing().getUID().getAsString());
                openedChallenge(generation, required.pending(), false);
                return false;
            }
            // ONLINE is reported by the caller once the actual request succeeded.
            if (!setAuthState(generation, AuthState.AUTHENTICATED)) {
                return false;
            }
            logger.debug("iCloud bridge handler authenticated.");
            return true;
        } catch (IOException e) {
            // authState is left unchanged, so the login is retried with the next refresh.
            logger.debug("iCloud authentication failed due to a communication error.", e);
            reportOffline(generation, ThingStatusDetail.COMMUNICATION_ERROR, describe(e));
            return false;
        } catch (ICloudApiResponseException e) {
            int statusCode = e.getStatusCode();
            if (statusCode >= 500) {
                logger.debug("iCloud authentication failed due to a temporary server error.", e);
                reportOffline(generation, ThingStatusDetail.COMMUNICATION_ERROR,
                        "iCloud login failed with HTTP status " + statusCode);
            } else {
                // Any other HTTP error of the login is treated as a rejected login. Retrying it automatically could
                // get the account locked.
                setAuthState(generation, AuthState.USER_PW_INVALID);
                logger.debug("iCloud login was rejected with HTTP status {}.", statusCode);
                reportOffline(generation, ThingStatusDetail.CONFIGURATION_ERROR,
                        "iCloud login rejected with HTTP status " + statusCode);
            }
            return false;
        } catch (SignInException e) {
            handleSignInFailure(generation, e);
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        } catch (Exception e) {
            reportOffline(generation, ThingStatusDetail.CONFIGURATION_ERROR, describe(e));
            return false;
        }
    }

    private void handleSignInFailure(int generation, SignInException e) {
        if (!isCurrent(generation)) {
            // a task of a disposed lifecycle must not touch the state or the challenge of the new one
            return;
        }
        logger.debug("iCloud sign-in ended with {}.", e.getFailure());
        setAuthState(generation, AuthState.USER_PW_INVALID);
        ICloudService service = iCloudService;
        if (service != null) {
            service.closeChallenge();
        }
        StatusTexts.Status status = StatusTexts.of(e);
        reportOffline(generation, status.detail(), status.description());
    }

    /**
     * Refresh iCloud device data.
     *
     * Never throws: this method runs as a periodic scheduled job, which would be cancelled silently by an uncaught
     * exception, and is also called from device handlers.
     */
    public void refreshData() {
        refreshData(lifecycleGeneration);
    }

    private void refreshData(int generation) {
        if (!isCurrent(generation)) {
            return;
        }
        // WAIT_FOR_CODE ends when the code is entered, USER_PW_INVALID when the handler is re-initialized.
        AuthState localAuthState = authState;
        if (localAuthState == AuthState.WAIT_FOR_CODE || localAuthState == AuthState.USER_PW_INVALID) {
            logger.debug("Skipping iCloud refresh, waiting for configuration change (AuthState={}).", localAuthState);
            return;
        }
        logger.debug("iCloud bridge refreshing data ...");
        synchronized (this.synchronizeRefresh) {
            ExpiringCache<String> localCache = this.iCloudDeviceInformationCache;
            if (localCache == null) {
                return;
            }
            try {
                String json = localCache.getValue();
                logger.trace("Device data received, length {}.", json == null ? 0 : json.length());

                if (json == null) {
                    // The failure has already been reported. Do not keep it cached, so the next refresh retries.
                    localCache.invalidateValue();
                    return;
                }

                ICloudAccountDataResponse iCloudData = JsonUtils.fromJson(json, ICloudAccountDataResponse.class);
                if (iCloudData == null) {
                    return;
                }
                int statusCode = Integer.parseUnsignedInt(iCloudData.getICloudAccountStatusCode());
                if (statusCode == 200) {
                    reportStatus(generation, ThingStatus.ONLINE, ThingStatusDetail.NONE, null);
                    informDeviceInformationListeners(iCloudData.getICloudDeviceInformationList());
                } else {
                    reportOffline(generation, ThingStatusDetail.COMMUNICATION_ERROR,
                            "iCloud reported status " + statusCode);
                }
                logger.debug("iCloud bridge data refresh complete.");
            } catch (RuntimeException e) {
                logger.debug("iCloud refresh failed.", e);
                reportOffline(generation, ThingStatusDetail.COMMUNICATION_ERROR,
                        "iCloud response invalid: " + e.getMessage());
            }
        }
    }

    private void informDeviceInformationListeners(List<ICloudDeviceInformation> deviceInformationList) {
        this.deviceInformationListeners.forEach(discovery -> discovery.deviceInformationUpdate(deviceInformationList));
    }
}

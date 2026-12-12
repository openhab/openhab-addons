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
package org.openhab.binding.ojelectronics.internal;

import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.Set;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.HttpClient;
import org.openhab.binding.ojelectronics.internal.config.OJElectronicsBridgeConfiguration;
import org.openhab.binding.ojelectronics.internal.models.SignalRResultModel;
import org.openhab.binding.ojelectronics.internal.models.groups.GroupContentResponseModel;
import org.openhab.binding.ojelectronics.internal.services.OJDiscoveryService;
import org.openhab.binding.ojelectronics.internal.services.RefreshGroupContentService;
import org.openhab.binding.ojelectronics.internal.services.RefreshService;
import org.openhab.binding.ojelectronics.internal.services.RefreshThermostatsService;
import org.openhab.binding.ojelectronics.internal.services.SignInService;
import org.openhab.binding.ojelectronics.internal.services.UpdateService;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.binding.BaseBridgeHandler;
import org.openhab.core.thing.binding.ThingHandlerService;
import org.openhab.core.types.Command;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Handles all traffic with OJ Electronics cloud
 *
 * @author Christian Kittel - Initial Contribution
 * @author Arne Seime - Restart an interrupted SignalR connection without going offline
 */
@NonNullByDefault
public class OJCloudHandler extends BaseBridgeHandler {

    // the cloud's SignalR keep-alives are regularly late; restarting the connection more often than this means that
    // the cloud is not reachable, which is reported as such
    private static final Duration MIN_INTERVAL_BETWEEN_RESTARTS = Duration.ofMinutes(5);
    private static final long RESTART_DELAY_SECONDS = 1;

    private final Logger logger = LoggerFactory.getLogger(OJCloudHandler.class);
    private final HttpClient httpClient;
    private final Object taskLock = new Object();

    private @Nullable RefreshService refreshService;
    private @Nullable UpdateService updateService;
    private @Nullable SignInService signInService;
    private OJElectronicsBridgeConfiguration configuration;
    private @Nullable ScheduledFuture<?> signTask;
    private @Nullable ScheduledFuture<?> restartTask;
    private @Nullable ScheduledFuture<?> updateTask;
    private @Nullable OJDiscoveryService discoveryService;
    private volatile @Nullable String sessionId;
    // whether the cloud has accepted the current session at least once, see handleUnauthorized()
    private volatile boolean sessionConfirmed;
    private volatile @Nullable Instant lastRestart;
    private volatile boolean disposed;

    /**
     * Creates a new instance of {@link OJCloudHandler}
     *
     * @param bridge {@link Bridge}
     * @param httpClient HttpClient
     */
    public OJCloudHandler(Bridge bridge, HttpClient httpClient) {
        super(bridge);
        this.httpClient = httpClient;
        this.configuration = new OJElectronicsBridgeConfiguration();
    }

    /**
     * Initializes the binding.
     */
    @Override
    public void initialize() {
        disposed = false;
        configuration = getConfigAs(OJElectronicsBridgeConfiguration.class);
        ensureSignIn();
    }

    /**
     * Disposes the binding.
     */
    @Override
    public void dispose() {
        disposed = true;
        synchronized (taskLock) {
            cancel(signTask);
            signTask = null;
            cancel(restartTask);
            restartTask = null;
            cancel(updateTask);
            updateTask = null;
        }
        final RefreshService localRefreshService = this.refreshService;
        if (localRefreshService != null) {
            localRefreshService.stop();
        }
        this.refreshService = null;
        signInService = null;
        sessionId = null;
        super.dispose();
    }

    private static void cancel(@Nullable ScheduledFuture<?> task) {
        if (task != null) {
            task.cancel(false);
        }
    }

    @Override
    public void handleCommand(ChannelUID channelUID, Command command) {
    }

    public void updateThinksChannelValuesToCloud() {
        final UpdateService localUpdateService = this.updateService;
        if (localUpdateService != null) {
            synchronized (taskLock) {
                if (disposed) {
                    return;
                }
                cancel(updateTask);
                this.updateTask = scheduler.schedule(() -> {
                    localUpdateService.updateAllThermostats(getThing().getThings());
                }, 2, TimeUnit.SECONDS);
            }
        }
    }

    private void ensureSignIn() {
        if (disposed) {
            return;
        }
        if (signInService == null) {
            signInService = new SignInService(configuration, httpClient);
        }
        final SignInService localSignInService = this.signInService;
        if (localSignInService != null) {
            localSignInService.signIn(sessionId -> handleSignInDone(localSignInService, sessionId),
                    this::handleConnectionLost, this::handleUnauthorizedWhileSignIn);
        }
    }

    private void initializationDone(@Nullable GroupContentResponseModel groupContentResponse,
            @Nullable String errorMessage) {
        logger.trace("OJElectronicsCloudHandler.initializationDone({})", groupContentResponse);
        if (disposed) {
            return;
        }
        if (groupContentResponse != null && groupContentResponse.errorCode == 0) {
            sessionConfirmed = true;
            internalInitializationDone(groupContentResponse);
        } else {
            handleConnectionLost((errorMessage == null) ? "Wrong or no result model" : errorMessage);
        }
    }

    private void refreshDone(@Nullable SignalRResultModel resultModel, @Nullable String errorMessage) {
        logger.trace("OJElectronicsCloudHandler.refreshDone({})", resultModel);
        if (disposed) {
            return;
        }
        if (resultModel != null) {
            new RefreshThermostatsService(resultModel.getThermostats(), resultModel.getThermostatRealTimes(),
                    getThing().getThings()).handle();
        } else {
            handleConnectionLost((errorMessage == null) ? "Wrong or no result model" : errorMessage);
        }
    }

    private void internalInitializationDone(GroupContentResponseModel groupContentResponse) {
        new RefreshGroupContentService(groupContentResponse.groupContents, getThing().getThings()).handle();
        final OJDiscoveryService localDiscoveryService = this.discoveryService;
        if (localDiscoveryService != null) {
            localDiscoveryService.setScanResultForDiscovery(groupContentResponse.groupContents);
        }
    }

    private void handleSignInDone(SignInService signInService, String sessionId) {
        logger.trace("OJElectronicsCloudHandler.handleSignInDone()");
        // a sign-in started before the handler was disposed and initialized again belongs to the earlier lifecycle
        if (disposed || !signInService.equals(this.signInService)) {
            return;
        }
        this.sessionId = sessionId;
        sessionConfirmed = false;
        if (refreshService == null) {
            refreshService = createRefreshService();
        }
        final RefreshService localRefreshService = this.refreshService;
        if (localRefreshService != null) {
            startRefreshService(localRefreshService, sessionId);
            if (disposed) {
                return;
            }
            updateStatus(ThingStatus.ONLINE);
        }
        this.updateService = new UpdateService(configuration, httpClient, this::handleConnectionLost,
                this::handleUnauthorized);
    }

    private void startRefreshService(RefreshService refreshService, String sessionId) {
        refreshService.start(sessionId, this::initializationDone, this::refreshDone, this::handleConnectionLost,
                this::handleConnectionInterrupted, this::handleUnauthorized);
        // dispose() may have stopped the service while it was being started here. dispose() sets disposed before
        // that stop and only clears the field after it, so whichever of the two runs last stops the service.
        if (!isActive(refreshService)) {
            refreshService.stop();
        }
    }

    RefreshService createRefreshService() {
        return new RefreshService(configuration, httpClient);
    }

    /**
     * A refresh service is active until the handler is disposed. dispose() drops it, and a later initialize() never
     * uses it again, so work that belongs to an earlier lifecycle can tell that it is outdated.
     */
    private boolean isActive(RefreshService refreshService) {
        return !disposed && refreshService.equals(this.refreshService);
    }

    /**
     * Called when an established SignalR connection is lost, typically because the cloud's keep-alive messages are
     * late. The session is still valid, so only the connection is restarted, without signing in again and without
     * taking the bridge offline. Restarting also reads the group contents again, which updates the values that may
     * have changed meanwhile. If the restarted connection fails, or connections keep getting lost, the bridge goes
     * offline and signs in again as for any other connection loss.
     */
    private void handleConnectionInterrupted() {
        logger.trace("OJElectronicsCloudHandler.handleConnectionInterrupted()");
        if (disposed) {
            return;
        }
        final String sessionId = this.sessionId;
        final RefreshService refreshService = this.refreshService;
        final Instant now = Instant.now();
        final Instant lastRestart = this.lastRestart;
        if (sessionId == null || refreshService == null
                || (lastRestart != null && now.isBefore(lastRestart.plus(MIN_INTERVAL_BETWEEN_RESTARTS)))) {
            handleConnectionLost("Connection broken");
            return;
        }
        this.lastRestart = now;
        logger.debug("The connection to the OJ Electronics cloud was interrupted, restarting it");
        synchronized (taskLock) {
            // dispose() cancels the restart task under the same lock, so it is not scheduled after that
            if (!isActive(refreshService)) {
                return;
            }
            cancel(restartTask);
            // not on the calling thread, as the SignalR library holds its locks while it reports the lost connection
            restartTask = scheduler.schedule(() -> restartRefreshService(refreshService, sessionId),
                    RESTART_DELAY_SECONDS, TimeUnit.SECONDS);
        }
    }

    /**
     * Restarts the refresh service whose connection was interrupted, with the session it was using. Once the handler
     * has been disposed, that service and session are outdated, also if the handler was initialized again meanwhile.
     */
    private void restartRefreshService(RefreshService refreshService, String sessionId) {
        if (!isActive(refreshService)) {
            return;
        }
        startRefreshService(refreshService, sessionId);
    }

    /**
     * Called when the cloud rejects the session. A session that has worked before has expired, so the binding signs in
     * again at once. If the cloud rejects a session it has just issued, signing in again at once would repeat without
     * end, so this is handled as a lost connection, which takes the bridge offline and signs in again later.
     */
    private void handleUnauthorized() {
        logger.trace("OJElectronicsCloudHandler.handleUnauthorized()");
        if (disposed) {
            return;
        }
        if (!sessionConfirmed) {
            handleConnectionLost("Session rejected");
            return;
        }
        final RefreshService localRefreshService = this.refreshService;
        if (localRefreshService != null) {
            localRefreshService.stop();
        }
        restartRefreshServiceAsync(1);
    }

    private void handleUnauthorizedWhileSignIn() {
        logger.trace("OJElectronicsCloudHandler.handleUnauthorizedWhileSignIn()");
        if (disposed) {
            return;
        }
        updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "Could not sign in. Check user name and password.");
        final RefreshService localRefreshService = this.refreshService;
        if (localRefreshService != null) {
            localRefreshService.stop();
        }
    }

    public void reInitialize() {
        logger.trace("OJElectronicsCloudHandler.reInitialize()");
        final RefreshService localRefreshService = this.refreshService;
        if (localRefreshService != null) {
            localRefreshService.stop();
        }
        restartRefreshServiceAsync(1);
    }

    private void handleConnectionLost(@Nullable String message) {
        logger.trace("OJElectronicsCloudHandler.handleConnectionLost()");
        if (disposed) {
            return;
        }
        updateStatus(ThingStatusDetail.COMMUNICATION_ERROR, message);
        final RefreshService localRefreshService = this.refreshService;
        if (localRefreshService != null) {
            localRefreshService.stop();
        }
        restartRefreshServiceAsync(30);
    }

    private void restartRefreshServiceAsync(long delayInSeconds) {
        synchronized (taskLock) {
            if (disposed) {
                return;
            }
            cancel(restartTask);
            restartTask = null;
            cancel(signTask);
            signTask = scheduler.schedule(this::ensureSignIn, delayInSeconds, TimeUnit.SECONDS);
        }
    }

    public void setDiscoveryService(OJDiscoveryService ojDiscoveryService) {
        this.discoveryService = ojDiscoveryService;
    }

    @Override
    public Collection<Class<? extends ThingHandlerService>> getServices() {
        return Set.of(OJDiscoveryService.class);
    }
}

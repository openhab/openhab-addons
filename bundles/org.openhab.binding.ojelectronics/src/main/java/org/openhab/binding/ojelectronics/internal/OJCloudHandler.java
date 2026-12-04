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
            localSignInService.signIn(this::handleSignInDone, this::handleConnectionLost,
                    this::handleUnauthorizedWhileSignIn);
        }
    }

    private void initializationDone(@Nullable GroupContentResponseModel groupContentResponse,
            @Nullable String errorMessage) {
        logger.trace("OJElectronicsCloudHandler.initializationDone({})", groupContentResponse);
        if (disposed) {
            return;
        }
        if (groupContentResponse != null && groupContentResponse.errorCode == 0) {
            internalInitializationDone(groupContentResponse);
        } else {
            updateStatus(ThingStatusDetail.COMMUNICATION_ERROR,
                    (errorMessage == null) ? "Wrong or no result model; Refreshing stoppped" : errorMessage);
            final RefreshService localRefreshService = this.refreshService;
            if (localRefreshService != null) {
                localRefreshService.stop();
            }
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
            updateStatus(ThingStatusDetail.COMMUNICATION_ERROR,
                    (errorMessage == null) ? "Wrong or no result model; Refreshing stoppped" : errorMessage);
            final RefreshService localRefreshService = this.refreshService;
            if (localRefreshService != null) {
                localRefreshService.stop();
            }
        }
    }

    private void internalInitializationDone(GroupContentResponseModel groupContentResponse) {
        new RefreshGroupContentService(groupContentResponse.groupContents, getThing().getThings()).handle();
        final OJDiscoveryService localDiscoveryService = this.discoveryService;
        if (localDiscoveryService != null) {
            localDiscoveryService.setScanResultForDiscovery(groupContentResponse.groupContents);
        }
    }

    private void handleSignInDone(String sessionId) {
        logger.trace("OJElectronicsCloudHandler.handleSignInDone()");
        if (disposed) {
            return;
        }
        this.sessionId = sessionId;
        if (refreshService == null) {
            refreshService = new RefreshService(configuration, httpClient);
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
        // dispose() may have stopped the service while it was being started here; disposed is set before that stop,
        // so whichever of the two runs last stops the service
        if (disposed) {
            refreshService.stop();
        }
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
        final Instant now = Instant.now();
        final Instant lastRestart = this.lastRestart;
        if (sessionId == null
                || (lastRestart != null && now.isBefore(lastRestart.plus(MIN_INTERVAL_BETWEEN_RESTARTS)))) {
            handleConnectionLost("Connection broken");
            return;
        }
        this.lastRestart = now;
        logger.debug("The connection to the OJ Electronics cloud was interrupted, restarting it");
        synchronized (taskLock) {
            cancel(restartTask);
            // not on the calling thread, as the SignalR library holds its locks while it reports the lost connection
            restartTask = scheduler.schedule(() -> restartRefreshService(sessionId), RESTART_DELAY_SECONDS,
                    TimeUnit.SECONDS);
        }
    }

    private void restartRefreshService(String sessionId) {
        final RefreshService localRefreshService = this.refreshService;
        if (disposed || localRefreshService == null) {
            return;
        }
        startRefreshService(localRefreshService, sessionId);
    }

    private void handleUnauthorized() {
        logger.trace("OJElectronicsCloudHandler.handleUnauthorized()");
        if (disposed) {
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

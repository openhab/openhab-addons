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
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.HttpClient;
import org.openhab.binding.verisure.internal.DeviceStatusListener;
import org.openhab.binding.verisure.internal.VerisureBridgeConfiguration;
import org.openhab.binding.verisure.internal.VerisureMfaState;
import org.openhab.binding.verisure.internal.VerisureSession;
import org.openhab.binding.verisure.internal.discovery.VerisureThingDiscoveryService;
import org.openhab.binding.verisure.internal.dto.VerisureThingDTO;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.storage.Storage;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ChannelUID;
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
 * The {@link VerisureBridgeHandler} is responsible for handling commands, which are
 * sent to one of the channels.
 *
 * @author l3rum - Initial contribution
 * @author Jan Gustafsson - Furher development
 */
@NonNullByDefault
public class VerisureBridgeHandler extends BaseBridgeHandler {

    public static final Set<ThingTypeUID> SUPPORTED_THING_TYPES = Set.of(THING_TYPE_BRIDGE);

    private static final int REFRESH_DELAY_SECONDS = 30;
    private final Logger logger = LoggerFactory.getLogger(VerisureBridgeHandler.class);
    private final ReentrantLock immediateRefreshJobLock = new ReentrantLock();
    private final HttpClient httpClient;
    private final Storage<String> storage;
    private final VerisureMfaState mfaState = new VerisureMfaState();

    private String authstring = "";
    private @Nullable String pinCode;
    private @Nullable ScheduledFuture<?> refreshJob;
    private @Nullable ScheduledFuture<?> immediateRefreshJob;
    private @Nullable Future<?> initializeJob;
    private @Nullable VerisureSession session;

    public VerisureBridgeHandler(Bridge bridge, HttpClient httpClient, Storage<String> storage) {
        super(bridge);
        this.httpClient = httpClient;
        this.storage = storage;
    }

    @Override
    public void handleCommand(ChannelUID channelUID, Command command) {
        logger.debug("VerisureBridgeHandler Handle command {} on channelUID: {}", command, channelUID);
        if (command instanceof RefreshType) {
            if (channelUID.getId().equals(CHANNEL_STATUS) && channelUID.getThingUID().equals(getThing().getUID())) {
                logger.debug("Refresh command on status channel {} will trigger instant refresh", channelUID);
                scheduleImmediateRefresh(0);
            } else {
                logger.debug("Refresh command on channel {} will trigger refresh in {} seconds", channelUID,
                        REFRESH_DELAY_SECONDS);
                scheduleImmediateRefresh(REFRESH_DELAY_SECONDS);
            }
        } else {
            logger.warn("unknown command! {}", command);
        }
    }

    public @Nullable VerisureSession getSession() {
        return session;
    }

    public @Nullable ThingUID getUID() {
        return getThing().getUID();
    }

    @Override
    public void initialize() {
        logger.debug("Initializing Verisure Binding");
        VerisureBridgeConfiguration config = getConfigAs(VerisureBridgeConfiguration.class);

        this.pinCode = config.pin;
        if (config.username.isBlank() || config.password.isBlank()) {
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "@text/offline.conf-error-missing-credentials");

        } else if (config.refresh < 10) {
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "@text/offline.conf-error-refresh");
        } else {
            authstring = "j_username=" + config.username;
            VerisureSession session = new VerisureSession(httpClient, mfaState, storage,
                    getThing().getUID().toString());
            this.session = session;
            updateStatus(ThingStatus.UNKNOWN);
            initializeJob = scheduler.submit(() -> {
                session.setClimateRefreshInterval(config.climateRefresh);
                boolean initialized = session.initialize(authstring, pinCode, config.username, config.password,
                        config.mfaCode);
                if (!session.equals(this.session)) {
                    // The handler was disposed while the session logged in
                    return;
                }
                if (initialized) {
                    clearMfaCode();
                } else {
                    updateOfflineStatus("@text/offline.login-failed");
                }
                startAutomaticRefresh(config.refresh);
            });
        }
    }

    @Override
    public void dispose() {
        logger.debug("Handler disposed.");
        Future<?> initializeJob = this.initializeJob;
        if (initializeJob != null) {
            initializeJob.cancel(true);
            this.initializeJob = null;
        }
        stopAutomaticRefresh();
        stopImmediateRefresh();
        VerisureSession session = this.session;
        if (session != null) {
            session.dispose();
        }
        this.session = null;
    }

    @Override
    public void handleConfigurationUpdate(Map<String, Object> configurationParameters) {
        if (mfaState.getStatus() != VerisureMfaState.Status.NOT_REQUIRED
                && !isModifyingCurrentConfig(configurationParameters)) {
            // Saving the unchanged configuration requests a new verification code
            mfaState.restart();
            dispose();
            initialize();
            return;
        }
        super.handleConfigurationUpdate(configurationParameters);
    }

    @Override
    public void handleRemoval() {
        VerisureSession session = this.session;
        // A login that is still running must not store the trust token again
        dispose();
        if (session != null) {
            session.clearCookies();
        }
        // Forget the trusted device
        storage.remove(getThing().getUID().toString());
        super.handleRemoval();
    }

    public <T extends VerisureThingDTO> boolean registerObjectStatusListener(
            DeviceStatusListener<T> deviceStatusListener) {
        VerisureSession mySession = session;
        if (mySession != null) {
            logger.debug("registerObjectStatusListener for listener {}", deviceStatusListener);
            return mySession.registerDeviceStatusListener(deviceStatusListener);
        }
        return false;
    }

    public <T extends VerisureThingDTO> boolean unregisterObjectStatusListener(
            DeviceStatusListener<T> deviceStatusListener) {
        VerisureSession mySession = session;
        if (mySession != null) {
            logger.debug("unregisterObjectStatusListener for listener {}", deviceStatusListener);
            return mySession.unregisterDeviceStatusListener(deviceStatusListener);
        }
        return false;
    }

    @Override
    public Collection<Class<? extends ThingHandlerService>> getServices() {
        return Set.of(VerisureThingDiscoveryService.class);
    }

    private void refreshAndUpdateStatus() {
        logger.debug("Refresh and update status!");
        VerisureSession session = this.session;
        if (session != null) {
            if (session.refresh()) {
                updateStatus(ThingStatus.ONLINE);
                clearMfaCode();
            } else {
                updateOfflineStatus(null);
            }
        }
    }

    private void updateOfflineStatus(@Nullable String description) {
        switch (mfaState.getStatus()) {
            case CODE_REQUESTED:
                updateStatus(ThingStatusDetail.AUTHORIZATION_PENDING,
                        (mfaState.isPreviousCodeRejected() ? "@text/offline.mfa-code-rejected-retry"
                                : "@text/offline.mfa-code-requested") + " [\"" + mfaState.getDestination() + "\"]");
                break;
            case CODE_REJECTED:
                updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "@text/offline.mfa-code-rejected");
                break;
            case REQUEST_FAILED:
                updateStatus(ThingStatusDetail.COMMUNICATION_ERROR, "@text/offline.mfa-request-failed");
                break;
            default:
                if (description != null) {
                    updateStatus(ThingStatusDetail.COMMUNICATION_ERROR, description);
                } else {
                    updateStatus(ThingStatusDetail.COMMUNICATION_ERROR);
                }
        }
    }

    // A verification code can only be used once
    private void clearMfaCode() {
        Object mfaCode = getConfig().get(CONFIG_MFA_CODE);
        if (mfaCode == null || mfaCode.toString().isBlank()) {
            return;
        }
        try {
            Configuration configuration = editConfiguration();
            configuration.put(CONFIG_MFA_CODE, "");
            updateConfiguration(configuration);
        } catch (IllegalStateException e) {
            logger.debug("Failed to clear the verification code: {}", e.getMessage());
        }
    }

    void scheduleImmediateRefresh(int refreshDelay) {
        logger.debug("VerisureBridgeHandler - scheduleImmediateRefresh");
        immediateRefreshJobLock.lock();
        ScheduledFuture<?> refreshJob = this.refreshJob;
        ScheduledFuture<?> immediateRefreshJob = this.immediateRefreshJob;
        try {
            // We schedule in 10 sec, to avoid multiple updates
            if (refreshJob != null) {
                logger.debug("Current remaining delay {} for refresh job {}", refreshJob.getDelay(TimeUnit.SECONDS),
                        refreshJob);
                if (immediateRefreshJob != null) {
                    logger.debug("Current remaining delay {} for immediate refresh job {}",
                            immediateRefreshJob.getDelay(TimeUnit.SECONDS), immediateRefreshJob);
                }

                if (refreshJob.getDelay(TimeUnit.SECONDS) > refreshDelay) {
                    if (immediateRefreshJob == null || immediateRefreshJob.getDelay(TimeUnit.SECONDS) <= 0) {
                        if (immediateRefreshJob != null) {
                            logger.debug("Current remaining delay {} for immediate refresh job {}",
                                    immediateRefreshJob.getDelay(TimeUnit.SECONDS), immediateRefreshJob);
                        }
                        // Note we are using getDelay() instead of isDone() as we want to allow Things to schedule a
                        // refresh if their status is pending. As the status update happens inside the
                        // refreshAndUpdateStatus
                        // execution the isDone() will return false and would not allow the rescheduling of the task.
                        this.immediateRefreshJob = scheduler.schedule(this::refreshAndUpdateStatus, refreshDelay,
                                TimeUnit.SECONDS);
                        logger.debug("Scheduling new immediate refresh job {}", immediateRefreshJob);
                    }
                }
            }
        } catch (RejectedExecutionException e) {
            logger.warn("Immediate refresh job cannot be scheduled!");
        } finally {
            immediateRefreshJobLock.unlock();
        }
    }

    private void startAutomaticRefresh(int refresh) {
        ScheduledFuture<?> refreshJob = this.refreshJob;
        logger.debug("Start automatic refresh {}", refreshJob);
        if (refreshJob == null || refreshJob.isCancelled()) {
            try {
                this.refreshJob = scheduler.scheduleWithFixedDelay(this::refreshAndUpdateStatus, 0, refresh,
                        TimeUnit.SECONDS);
                logger.debug("Scheduling at fixed delay refreshjob {}", this.refreshJob);
            } catch (RejectedExecutionException e) {
                logger.warn("Automatic refresh job cannot be started!");
            }
        }
    }

    private void stopAutomaticRefresh() {
        ScheduledFuture<?> refreshJob = this.refreshJob;
        logger.debug("Stop automatic refresh for job {}", refreshJob);
        if (refreshJob != null) {
            refreshJob.cancel(true);
            this.refreshJob = null;
        }
    }

    private void stopImmediateRefresh() {
        immediateRefreshJobLock.lock();
        ScheduledFuture<?> immediateRefreshJob = this.immediateRefreshJob;
        try {
            logger.debug("Stop immediate refresh for job {}", immediateRefreshJob);
            if (immediateRefreshJob != null) {
                immediateRefreshJob.cancel(true);
                this.immediateRefreshJob = null;
            }
        } catch (RejectedExecutionException e) {
            logger.warn("Immediate refresh job cannot be scheduled!");
        } finally {
            immediateRefreshJobLock.unlock();
        }
    }
}

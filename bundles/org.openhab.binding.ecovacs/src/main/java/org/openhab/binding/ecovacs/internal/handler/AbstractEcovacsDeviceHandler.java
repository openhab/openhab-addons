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
package org.openhab.binding.ecovacs.internal.handler;

import static org.openhab.binding.ecovacs.internal.EcovacsBindingConstants.*;

import java.util.Optional;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.ecovacs.internal.api.EcovacsApi;
import org.openhab.binding.ecovacs.internal.api.EcovacsApiException;
import org.openhab.binding.ecovacs.internal.api.EcovacsDevice;
import org.openhab.binding.ecovacs.internal.api.commands.AbstractNoResponseCommand;
import org.openhab.binding.ecovacs.internal.api.model.CleanMode;
import org.openhab.binding.ecovacs.internal.api.util.SchedulerTask;
import org.openhab.binding.ecovacs.internal.config.EcovacsVacuumConfiguration;
import org.openhab.core.i18n.ConfigurationException;
import org.openhab.core.i18n.LocaleProvider;
import org.openhab.core.i18n.TranslationProvider;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.binding.BaseThingHandler;
import org.openhab.core.thing.binding.builder.ThingBuilder;
import org.openhab.core.types.Command;
import org.openhab.core.types.RefreshType;
import org.osgi.framework.Bundle;
import org.osgi.framework.FrameworkUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The {@link AbstractEcovacsDeviceHandler} provides shared functionality for Ecovacs device handlers.
 *
 * @author Danny Baumann - Initial contribution
 * @author Stefan Höhn - Refactored from vacuum and mower handlers
 */
@NonNullByDefault
public abstract class AbstractEcovacsDeviceHandler extends BaseThingHandler implements EcovacsDevice.EventListener {

    @FunctionalInterface
    protected interface DeviceAction {
        void run(EcovacsDevice device) throws EcovacsApiException, InterruptedException;
    }

    protected final Logger logger = LoggerFactory.getLogger(getClass());
    protected final TranslationProvider i18Provider;
    protected final LocaleProvider localeProvider;
    protected final Bundle bundle;

    protected final SchedulerTask initTask;
    protected final SchedulerTask reconnectTask;
    protected final SchedulerTask pollTask;

    /**
     * {@code connectionGeneration} is a marker for the current connection lifecycle.
     * It lets asynchronous work tell whether the connection it started under is still current.
     */
    protected volatile long connectionGeneration;
    private volatile boolean disposed;
    protected volatile @Nullable EcovacsDevice device;
    protected volatile @Nullable Boolean lastWasCharging;
    protected volatile @Nullable CleanMode lastCleanMode;
    protected long lastSuccessfulPollTimestamp;
    protected String serialNumber = "<unset>";

    protected AbstractEcovacsDeviceHandler(Thing thing, TranslationProvider i18Provider,
            LocaleProvider localeProvider) {
        super(thing);
        this.i18Provider = i18Provider;
        this.localeProvider = localeProvider;
        this.bundle = FrameworkUtil.getBundle(getClass());

        initTask = new SchedulerTask(scheduler, logger, "Init", this::initDevice);
        reconnectTask = new SchedulerTask(scheduler, logger, "Connection", this::connectToDevice);
        pollTask = new SchedulerTask(scheduler, logger, "Poll", this::pollData);
    }

    @Override
    public void initialize() {
        disposed = false;
        Bridge bridge = getBridge();
        if (bridge == null) {
            logger.debug("Bridge unavailable while initializing Thing: {}", thing.getUID());
            return;
        }
        serialNumber = getConfigAs(EcovacsVacuumConfiguration.class).serialNumber;
        if (serialNumber.isEmpty()) {
            updateStatus(ThingStatusDetail.COMMUNICATION_ERROR, "@text/offline.config-error-no-serial");
        } else {
            logger.debug("{}: Initializing handler", serialNumber);
            if (bridge.getStatus() == ThingStatus.OFFLINE) {
                updateStatus(ThingStatusDetail.BRIDGE_OFFLINE);
            } else {
                updateStatus(ThingStatus.UNKNOWN);
            }
            initTask.setNamePrefix(serialNumber);
            reconnectTask.setNamePrefix(serialNumber);
            pollTask.setNamePrefix(serialNumber);

            if (bridge.getStatus() == ThingStatus.ONLINE) {
                initTask.submit();
            }
        }
    }

    @Override
    public synchronized void dispose() {
        disposed = true;
        logger.debug("{}: Disposing handler", serialNumber);
        teardown(false);
    }

    @Override
    public void bridgeStatusChanged(ThingStatusInfo bridgeStatusInfo) {
        logger.debug("{}: Bridge status changed to {}", serialNumber, bridgeStatusInfo);
        if (bridgeStatusInfo.getStatus() == ThingStatus.ONLINE) {
            if (!disposed) {
                initTask.submit();
            }
        } else if (bridgeStatusInfo.getStatus() == ThingStatus.OFFLINE) {
            teardown(false);
            updateStatus(ThingStatusDetail.BRIDGE_OFFLINE);
        }
    }

    @Override
    public void onFirmwareVersionChanged(EcovacsDevice device, String fwVersion) {
        updateProperty(Thing.PROPERTY_FIRMWARE_VERSION, fwVersion);
    }

    @Override
    public void onBatteryLevelUpdated(EcovacsDevice device, int newLevelPercent) {
        // Some devices report weird values (> 100%), so better clamp to supported range
        int actualPercent = Math.max(0, Math.min(newLevelPercent, 100));
        updateState(CHANNEL_ID_BATTERY_LEVEL, new DecimalType(actualPercent));
    }

    @Override
    public void onEventStreamFailure(final EcovacsDevice device, Throwable error) {
        logger.debug("{}: Device connection failed, reconnecting", serialNumber, error);
        teardownAndScheduleReconnection();
    }

    protected void teardownAndScheduleReconnection() {
        teardown(true);
    }

    protected synchronized void teardown(boolean scheduleReconnection) {
        connectionGeneration++;
        EcovacsDevice device = this.device;
        if (device != null) {
            device.disconnect(scheduler);
        }

        pollTask.cancel();
        reconnectTask.cancel();
        initTask.cancel();

        if (scheduleReconnection && !disposed) {
            SchedulerTask connectTask = device != null ? reconnectTask : initTask;
            connectTask.schedule(5);
        }
    }

    protected synchronized void scheduleNextPoll(long initialDelaySeconds) {
        final EcovacsVacuumConfiguration config = getConfigAs(EcovacsVacuumConfiguration.class);
        final long delayUntilNextPoll;
        if (initialDelaySeconds < 0) {
            long intervalSeconds = config.refresh * 60;
            long secondsSinceLastPoll = (System.currentTimeMillis() - lastSuccessfulPollTimestamp) / 1000;
            long deltaRemaining = intervalSeconds - secondsSinceLastPoll;
            delayUntilNextPoll = Math.max(0, deltaRemaining);
        } else {
            delayUntilNextPoll = initialDelaySeconds;
        }
        logger.debug("{}: Scheduling next poll in {}s, refresh interval {}min", serialNumber, delayUntilNextPoll,
                config.refresh);
        pollTask.cancel();
        pollTask.schedule(delayUntilNextPoll);
    }

    protected @Nullable EcovacsApiHandler getApiHandler() {
        final Bridge bridge = getBridge();
        return bridge != null ? (EcovacsApiHandler) bridge.getHandler() : null;
    }

    protected boolean removeUnsupportedChannel(ThingBuilder builder, String channelId) {
        ChannelUID channelUID = new ChannelUID(getThing().getUID(), channelId);
        if (getThing().getChannel(channelUID) == null) {
            return false;
        }
        logger.debug("{}: Removing unsupported channel {}", serialNumber, channelId);
        builder.withoutChannel(channelUID);
        return true;
    }

    @SuppressWarnings("PMD.CompareObjectsWithEquals") // A replacement may represent the same physical device.
    protected boolean isCurrentDevice(EcovacsDevice device) {
        return device == this.device;
    }

    /**
     * Dispatches an openHAB channel command to the current device. Refresh requests go to specific
     * {@link #handleRefresh}, while other commands are converted by the device-specific handler
     * before they are sent.
     */
    @Override
    public void handleCommand(ChannelUID channelUID, Command command) {
        final EcovacsDevice device = this.device;
        if (device == null) {
            logger.debug("{}: Ignoring command {}, no active connection", serialNumber, command);
            return;
        }

        String channel = channelUID.getId();
        if (command == RefreshType.REFRESH) {
            handleRefresh(device, channel);
            return;
        }

        try {
            Optional<AbstractNoResponseCommand> deviceCommand = convertCommand(device, channel, command);
            if (deviceCommand.isPresent()) {
                sendDeviceCommand(device, deviceCommand.get());
            } else {
                logger.debug("{}: Ignoring unsupported command {} for channel {}", serialNumber, command, channel);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (EcovacsApiException e) {
            logger.debug("{}: Handling device command {} for channel {} failed", serialNumber, command, channel, e);
        }
    }

    protected void handleRefresh(EcovacsDevice device, String channel) {
    }

    /**
     * Selects the device command for a non-refresh channel command. The implementation can use the
     * device's capabilities and query any data needed to build the command. The shared handler sends
     * the returned command to the same device instance.
     *
     * @return the command to send, or an empty optional if the command should be skipped
     * @throws EcovacsApiException if a required device query fails
     * @throws InterruptedException if a required device query is interrupted
     */
    protected abstract Optional<AbstractNoResponseCommand> convertCommand(EcovacsDevice device, String channel,
            Command command) throws EcovacsApiException, InterruptedException;

    protected void sendDeviceCommand(EcovacsDevice device, AbstractNoResponseCommand command)
            throws EcovacsApiException, InterruptedException {
        device.sendCommand(command);
    }

    protected void doWithDevice(DeviceAction action) {
        doWithDevice(action, () -> true);
    }

    protected void doWithDevice(DeviceAction action, BooleanSupplier isCurrent) {
        final EcovacsDevice device = this.device;
        if (device == null || !isCurrent.getAsBoolean()) {
            return;
        }
        try {
            action.run(device);
        } catch (CancellationException e) {
            logger.debug("{}: Device operation cancelled", serialNumber, e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (EcovacsApiException e) {
            if (!isCurrentDevice(device) || !isCurrent.getAsBoolean()) {
                return;
            }
            updateStatus(ThingStatusDetail.COMMUNICATION_ERROR, e.getMessage());
            if (e.isAuthFailure) {
                EcovacsApiHandler apiHandler = getApiHandler();
                teardown(false);
                if (apiHandler != null) {
                    apiHandler.onLoginExpired();
                }
            } else {
                logger.debug("{}: Failed communicating to device, reconnecting", serialNumber, e);
                teardownAndScheduleReconnection();
            }
        }
    }

    private void initDevice() {
        // The device-list request can outlive cancellation of its scheduled task.
        long generation = connectionGeneration;
        if (disposed) {
            return;
        }
        Bridge bridge = getBridge();
        if (bridge == null) {
            logger.debug("Bridge unavailable for Thing: {}", thing.getUID());
            return;
        }
        if (bridge.getStatus() != ThingStatus.ONLINE) {
            if (bridge.getStatus() == ThingStatus.OFFLINE) {
                updateStatus(ThingStatusDetail.BRIDGE_OFFLINE);
            } else {
                updateStatus(ThingStatus.UNKNOWN);
            }
            return;
        }
        final EcovacsApiHandler handler = (EcovacsApiHandler) bridge.getHandler();
        if (handler == null) {
            updateStatus(ThingStatus.UNKNOWN);
            return;
        }

        try {
            final EcovacsApi api = handler.getApi();
            Optional<EcovacsDevice> deviceOpt = api.getDevices().stream()
                    .filter(d -> serialNumber.equals(d.getSerialNumber())).findFirst();
            if (deviceOpt.isPresent()) {
                EcovacsDevice device = deviceOpt.get();
                synchronized (this) {
                    if (!isCurrentConnection(generation)) {
                        return;
                    }
                    this.device = device;
                }
                updateProperty(Thing.PROPERTY_MODEL_ID, device.getModelName());
                updateProperty(Thing.PROPERTY_SERIAL_NUMBER, device.getSerialNumber());
                handleDeviceFound(device);
                connectToDevice(generation);
            } else if (isCurrentConnection(generation)) {
                logger.info("{}: Device not found in device list, setting offline", serialNumber);
                updateStatus(ThingStatus.OFFLINE);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (ConfigurationException e) {
            if (isCurrentConnection(generation)) {
                updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, e.getRawMessage());
            }
        } catch (EcovacsApiException e) {
            if (isCurrentConnection(generation)) {
                logger.debug("API Exception: {}", e.getMessage(), e);
                updateStatus(ThingStatusDetail.COMMUNICATION_ERROR, e.getMessage());
            }
        }
    }

    /**
     * Called after the device has been found during initialization, before connecting.
     * Subclasses use this to set up state options and remove unsupported channels.
     */
    protected abstract void handleDeviceFound(EcovacsDevice device);

    protected final boolean isCurrentConnection(long generation) {
        return !disposed && generation == connectionGeneration;
    }

    protected final void connectToDevice() {
        connectToDevice(connectionGeneration);
    }

    /**
     * Connect to the device and fetch initial state for the lifecycle that started the connection.
     */
    protected abstract void connectToDevice(long generation);

    /**
     * Poll device data.
     */
    protected abstract void pollData();
}

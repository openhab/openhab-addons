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
package org.openhab.binding.nuki.internal.handler;

import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeParseException;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.regex.Pattern;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.nuki.internal.configuration.NukiDeviceConfiguration;
import org.openhab.binding.nuki.internal.constants.NukiBindingConstants;
import org.openhab.binding.nuki.internal.dataexchange.BridgeListResponse;
import org.openhab.binding.nuki.internal.dataexchange.BridgeLockActionResponse;
import org.openhab.binding.nuki.internal.dataexchange.BridgeLockStateResponse;
import org.openhab.binding.nuki.internal.dataexchange.NukiBaseResponse;
import org.openhab.binding.nuki.internal.dataexchange.NukiHttpClient;
import org.openhab.binding.nuki.internal.dto.BridgeApiDeviceStateDto;
import org.openhab.binding.nuki.internal.dto.BridgeApiListDeviceDto;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.library.types.DateTimeType;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.Channel;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.binding.BaseThingHandler;
import org.openhab.core.types.Command;
import org.openhab.core.types.RefreshType;
import org.openhab.core.types.State;
import org.openhab.core.types.UnDefType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The {@link AbstractNukiDeviceHandler} is a base class for implementing ThingHandlers for Nuki devices
 *
 * @author Jan Vybíral - Initial contribution
 * @author Leo Siepel - Guard scheduled device work across reinitialization
 */
@NonNullByDefault
public abstract class AbstractNukiDeviceHandler<T extends NukiDeviceConfiguration> extends BaseThingHandler {

    protected final Logger logger = LoggerFactory.getLogger(getClass());
    private static final int JOB_INTERVAL = 60;
    private static final Pattern NUKI_ID_HEX_PATTERN = Pattern.compile("[A-F\\d]*[A-F]+[A-F\\d]*",
            Pattern.CASE_INSENSITIVE);

    private record Lifecycle<C extends NukiDeviceConfiguration>(C configuration) {
    }

    private @Nullable ScheduledFuture<?> reInitJob;
    private volatile @Nullable Lifecycle<T> lifecycle;
    protected final boolean readOnly;

    public AbstractNukiDeviceHandler(Thing thing, boolean readOnly) {
        super(thing);
        this.readOnly = readOnly;
    }

    private static String hexToDecimal(String hexString) {
        return String.valueOf(Integer.parseInt(hexString, 16));
    }

    /**
     * Performs migration of old device configuration
     * 
     * @return true if configuration was change and reload is needed
     */
    protected boolean migrateConfiguration() {
        String nukiId = getConfig().get(NukiBindingConstants.PROPERTY_NUKI_ID).toString();
        // legacy support - check if nukiId is hexadecimal (which might have been set by previous binding version)
        // and convert it to decimal
        if (NUKI_ID_HEX_PATTERN.matcher(nukiId).matches()) {
            if (!readOnly) {
                logger.warn(
                        "SmartLock '{}' was created by old version of binding. It is recommended to delete it and discover again",
                        thing.getUID());
            }
            Configuration newConfig = editConfiguration();
            newConfig.put(NukiBindingConstants.PROPERTY_NUKI_ID, hexToDecimal(nukiId));
            updateConfiguration(newConfig);
            return true;
        } else {
            return false;
        }
    }

    @Override
    public synchronized void initialize() {
        if (lifecycle != null) {
            return;
        }
        migrateConfiguration();
        Lifecycle<T> started = new Lifecycle<>(getConfigAs(getConfigurationClass()));
        lifecycle = started;
        scheduler.execute(() -> initializeHandler(started));
    }

    @Override
    public synchronized void dispose() {
        lifecycle = null;
        stopReInitJob();
    }

    // The same configuration can be used in a new handler lifecycle.
    @SuppressWarnings("PMD.CompareObjectsWithEquals")
    private boolean isCurrent(Lifecycle<T> started) {
        return lifecycle == started;
    }

    private void initializeHandler(Lifecycle<T> started) {
        Bridge bridge;
        NukiBridgeHandler bridgeHandler;
        NukiHttpClient client;
        synchronized (this) {
            if (!isCurrent(started)) {
                return;
            }
            Bridge parent = getBridge();
            if (parent == null || !(parent.getHandler() instanceof NukiBridgeHandler handler)) {
                updateStatus(ThingStatus.UNKNOWN);
                stopReInitJob();
                return;
            }
            if (parent.getStatus() != ThingStatus.ONLINE) {
                updateStatus(ThingStatusDetail.BRIDGE_OFFLINE);
                stopReInitJob();
                return;
            }
            NukiHttpClient activeClient = handler.getNukiHttpClient();
            if (activeClient == null) {
                // The bridge has disposed its client and will notify its children when it reconnects.
                return;
            }
            bridge = parent;
            bridgeHandler = handler;
            client = activeClient;
        }

        BooleanSupplier active = () -> isCurrent(started) && bridgeHandler.isCurrentClient(client)
                && bridge.getStatus() == ThingStatus.ONLINE;
        BridgeListResponse response = client.getList(active);
        synchronized (this) {
            if (!active.getAsBoolean() || !handleResponse(started, bridgeHandler, client, response)) {
                return;
            }
            String nukiId = started.configuration().nukiId;
            BridgeApiListDeviceDto device = response.getDevice(nukiId);
            if (device == null) {
                logger.warn("Configured Nuki device [{}] not present in bridge device list", nukiId);
            } else {
                updateStatus(ThingStatus.ONLINE);
                refreshData(device);
                stopReInitJob();
            }
        }
    }

    protected void refreshData(BridgeApiListDeviceDto device) {
        updateProperty(NukiBindingConstants.PROPERTY_NAME, device.getName());
        if (device.getFirmwareVersion() != null) {
            updateProperty(NukiBindingConstants.PROPERTY_FIRMWARE_VERSION, device.getFirmwareVersion());
        }

        if (device.getLastKnownState() != null) {
            refreshState(device.getLastKnownState());
        }
    }

    /**
     * Method to refresh state of this thing. Implementors should read values from state and update corresponding
     * channels.
     * 
     * @param state Current state of this thing as obtained from Bridge API
     */
    public final synchronized void refreshState(BridgeApiDeviceStateDto state) {
        if (lifecycle != null) {
            publishDeviceState(state);
        }
    }

    protected abstract void publishDeviceState(BridgeApiDeviceStateDto state);

    protected <U> void updateState(String channelId, U state, Function<U, State> transform) {
        Channel channel = thing.getChannel(channelId);
        if (channel != null) {
            updateState(channel.getUID(), state, transform);
        }
    }

    @Override
    protected void triggerChannel(String channelId, String event) {
        Channel channel = thing.getChannel(channelId);
        if (channel != null) {
            triggerChannel(channel.getUID(), event);
        }
    }

    protected <U> void updateState(ChannelUID channel, U state, Function<U, State> transform) {
        updateState(channel, state == null ? UnDefType.NULL : transform.apply(state));
    }

    protected State toDateTime(String dateTimeString) {
        try {
            ZonedDateTime date = OffsetDateTime.parse(dateTimeString).atZoneSameInstant(ZoneId.systemDefault());
            return new DateTimeType(date);
        } catch (DateTimeParseException e) {
            logger.debug("Failed to parse date from '{}'", dateTimeString);
            return UnDefType.UNDEF;
        }
    }

    @Override
    public void bridgeStatusChanged(ThingStatusInfo bridgeStatusInfo) {
        Lifecycle<T> started = lifecycle;
        if (started != null) {
            scheduler.execute(() -> initializeHandler(started));
        }
    }

    @Override
    public void handleCommand(ChannelUID channelUID, Command command) {
        Lifecycle<T> started = lifecycle;
        if (started == null || thing.getStatus() != ThingStatus.ONLINE) {
            return;
        }
        Bridge bridge = getBridge();
        if (bridge == null || bridge.getStatus() != ThingStatus.ONLINE
                || !(bridge.getHandler() instanceof NukiBridgeHandler bridgeHandler)) {
            return;
        }
        NukiHttpClient client = bridgeHandler.getNukiHttpClient();
        if (client == null) {
            return;
        }
        BooleanSupplier active = () -> isCurrent(started) && bridgeHandler.isCurrentClient(client)
                && bridge.getStatus() == ThingStatus.ONLINE;
        scheduler.execute(() -> {
            if (!active.getAsBoolean()) {
                return;
            }
            T configuration = started.configuration();
            if (command instanceof RefreshType) {
                BridgeLockStateResponse response = client.getBridgeLockState(configuration.nukiId,
                        getDeviceType(configuration), active);
                synchronized (this) {
                    if (active.getAsBoolean() && handleResponse(started, bridgeHandler, client, response)) {
                        refreshState(response.getBridgeApiLockStateDto());
                    }
                }
            } else {
                BridgeLockActionResponse response = sendDeviceCommand(client, configuration, active, channelUID,
                        command);
                if (response != null) {
                    synchronized (this) {
                        if (active.getAsBoolean()) {
                            handleResponse(started, bridgeHandler, client, response);
                        }
                    }
                } else {
                    logger.debug("Unexpected command[{}] for channelUID[{}]", command, channelUID);
                }
            }
        });
    }

    /**
     * Get type of this device
     * 
     * @return Device type
     */
    protected abstract int getDeviceType(T configuration);

    /**
     * Get class of configuration
     *
     * @return Configuration class
     */
    protected abstract Class<T> getConfigurationClass();

    protected abstract @Nullable BridgeLockActionResponse sendDeviceCommand(NukiHttpClient client, T configuration,
            BooleanSupplier active, ChannelUID channelUID, Command command);

    private boolean handleResponse(Lifecycle<T> started, NukiBridgeHandler bridge, NukiHttpClient client,
            NukiBaseResponse response) {
        if (response.getStatus() == 200 && response.isSuccess()) {
            return true;
        }
        logger.debug("Nuki request for [{}] failed with status {}: {}", started.configuration().nukiId,
                response.getStatus(), response.getMessage());
        updateStatus(ThingStatusDetail.COMMUNICATION_ERROR, response.getMessage());
        updateState(NukiBindingConstants.CHANNEL_SMARTLOCK_LOCK, OnOffType.OFF, Function.identity());
        updateState(NukiBindingConstants.CHANNEL_SMARTLOCK_STATE, NukiBindingConstants.LOCK_STATES_UNDEFINED,
                DecimalType::new);
        updateState(NukiBindingConstants.CHANNEL_SMARTLOCK_DOOR_STATE, NukiBindingConstants.DOORSENSOR_STATES_UNKNOWN,
                DecimalType::new);

        scheduler.execute(() -> {
            if (!isCurrent(started) || !bridge.isCurrentClient(client)) {
                return;
            }
            bridge.checkBridgeOnline(client);
            synchronized (this) {
                if (isCurrent(started) && bridge.isCurrentClient(client) && thing.getStatus() != ThingStatus.ONLINE
                        && reInitJob == null) {
                    reInitJob = scheduler.scheduleWithFixedDelay(() -> initializeHandler(started), 1, JOB_INTERVAL,
                            TimeUnit.SECONDS);
                }
            }
        });
        return false;
    }

    private void stopReInitJob() {
        ScheduledFuture<?> job = reInitJob;
        reInitJob = null;
        if (job != null) {
            job.cancel(false);
        }
    }
}

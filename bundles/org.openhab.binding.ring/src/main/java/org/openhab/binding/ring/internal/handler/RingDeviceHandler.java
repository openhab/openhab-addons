/*
 * Copyright (c) 2010-2027 Contributors to the openHAB project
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
package org.openhab.binding.ring.internal.handler;

import static org.openhab.binding.ring.RingBindingConstants.*;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.http.HttpMethod;
import org.openhab.binding.ring.internal.RingAccount;
import org.openhab.binding.ring.internal.api.RingDeviceTO;
import org.openhab.binding.ring.internal.config.RingThingConfig;
import org.openhab.binding.ring.internal.device.RingDevice;
import org.openhab.binding.ring.internal.errors.IllegalDeviceClassException;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.library.types.DateTimeType;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.IncreaseDecreaseType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.library.types.UpDownType;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.types.Command;
import org.openhab.core.types.RefreshType;

/**
 * The {@link RingDeviceHandler} is responsible for handling commands, which are
 * sent to one of the channels.
 *
 * @author Wim Vissers - Initial contribution
 * @author Ben Rosenblum - Updated for OH4 / New Maintainer
 */

@NonNullByDefault
public abstract class RingDeviceHandler extends AbstractRingHandler {
    /**
     * The RingDevice instance linked to this thing.
     */
    protected @Nullable RingDevice device;
    protected RingThingConfig config = new RingThingConfig();

    protected RingDeviceHandler(Thing thing) {
        super(thing);
    }

    @Override
    public void initialize() {
        setUpDevice();

        if (this.refreshJob == null) {
            startAutomaticRefresh(config.refreshInterval);
        }
    }

    /**
     * Link the device and add the channels it supports. Must not start the refresh job, because a tick of that job
     * calls this too and may still be running after dispose().
     */
    protected abstract void setUpDevice();

    protected void setUpDevice(Class<? extends RingDevice> deviceClass) {
        config = getConfigAs(RingThingConfig.class);

        if (config.id.isBlank()) {
            // try updating config from legacy thing
            Configuration cfg = getConfig();
            cfg.put("id", getThing().getUID().getId());
            updateConfiguration(cfg);
            config = getConfigAs(RingThingConfig.class);
        }

        try {
            linkDevice(deviceClass);
            updateStatus(ThingStatus.ONLINE);
        } catch (IllegalDeviceClassException e) {
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "Device with id '" + config.id + "' of wrong type");
        }
    }

    /**
     * Set up the device if the device list arrived after this handler was initialized.
     */
    protected void linkMissingDevice() {
        // refreshJob is null once disposed
        if (refreshJob != null && device == null && getDevice() != null) {
            logger.debug("Device data is now available for {}. Setting it up.", getThing().getUID().getId());
            setUpDevice();
        }
    }

    protected @Nullable RingDevice getDevice() {
        if (getBridge() instanceof Bridge bridge) {
            if (bridge.getHandler() instanceof RingAccount ringAccount) {
                return ringAccount.getDevice(config.id);
            }
        }
        return null;
    }

    protected long getSnapshotTimestamp() {
        if (getBridge() instanceof Bridge bridge) {
            if (bridge.getHandler() instanceof RingAccount ringAccount) {
                return ringAccount.getSnapshotTimestamp(config.id);
            }
        }
        return -1;
    }

    protected byte[] getSnapshot() {
        if (getBridge() instanceof Bridge bridge) {
            if (bridge.getHandler() instanceof RingAccount ringAccount) {
                return ringAccount.getSnapshot(config.id);
            }
        }
        return new byte[0];
    }

    protected void sendCommand(String url, String command) {
        if (getBridge() instanceof Bridge bridge) {
            if (bridge.getHandler() instanceof RingAccount ringAccount) {
                ringAccount.sendCommand(url + "/" + config.id + command);
            }
        }
    }

    protected void sendCommand(String url, String command, HttpMethod httpMethod, String payload) {
        if (getBridge() instanceof Bridge bridge) {
            if (bridge.getHandler() instanceof RingAccount ringAccount) {
                ringAccount.sendCommand(url + "/" + config.id + command, httpMethod, payload);
            }
        }
    }

    /**
     * Receives instant event metadata (motion/dings) pushed down from the Account Bridge
     */
    protected void updateInstantEvent(DateTimeType createdAt, String kind, String extendedDescription) {
        updateState(CHANNEL_EVENT_CREATED_AT, createdAt);
        updateState(CHANNEL_EVENT_KIND, new StringType(kind));
        updateState(CHANNEL_EVENT_EXTENDED_DESCRIPTION, new StringType(extendedDescription));
    }

    /**
     * Link the device, and update the device with the status CONFIGURED.
     *
     * @param deviceClass the expected class
     */
    protected void linkDevice(Class<? extends RingDevice> deviceClass) throws IllegalDeviceClassException {
        device = getDevice();

        if (device != null) {
            RingDeviceTO deviceTO = device.getDeviceStatus();
            if (deviceClass.equals(device.getClass())) {
                thing.setProperty(THING_PROPERTY_DESCRIPTION, deviceTO.description);
                thing.setProperty(THING_PROPERTY_KIND, deviceTO.kind);
                thing.setProperty(THING_PROPERTY_DEVICE_ID, deviceTO.deviceId);
            } else {
                throw new IllegalDeviceClassException("Class '" + deviceClass.getName() + "' expected but '"
                        + device.getClass().getName() + "' found.");
            }
        }
    }

    /**
     * Handle generic commands, common to all Ring Devices.
     */
    @Override
    public void handleCommand(ChannelUID channelUID, Command command) {
        if (command instanceof Number || command instanceof RefreshType || command instanceof IncreaseDecreaseType
                || command instanceof UpDownType) {
            switch (channelUID.getId()) {
                case CHANNEL_CONTROL_ENABLED:
                    updateState(channelUID, enabled);
                    break;
                case CHANNEL_STATUS_BATTERY:
                    RingDeviceTO deviceTO = device.getDeviceStatus();
                    updateState(channelUID, new DecimalType(deviceTO.health.batteryPercentage));
                    break;
                default:
                    logger.debug("Command received for an unknown channel: {}", channelUID.getId());
                    break;
            }
            refreshState();
        } else if (command instanceof OnOffType xcommand) {
            switch (channelUID.getId()) {
                case CHANNEL_CONTROL_ENABLED:
                    if (!enabled.equals(xcommand)) {
                        enabled = xcommand;
                        updateState(channelUID, enabled);
                        if (enabled.equals(OnOffType.ON)) {
                            startAutomaticRefresh(config.refreshInterval);
                        } else {
                            stopAutomaticRefresh();
                        }
                    }
                    break;
                default:
                    logger.debug("Command received for an unknown channel: {}", channelUID.getId());
                    break;
            }
        } else {
            logger.debug("Command {} is not supported for channel: {}", command, channelUID.getId());
        }
    }
}

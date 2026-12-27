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
package org.openhab.binding.elroconnects.internal.handler;

import static org.openhab.binding.elroconnects.internal.ElroConnectsBindingConstants.*;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.elroconnects.internal.ElroConnectsBindingConstants.ElroDeviceType;
import org.openhab.binding.elroconnects.internal.devices.ElroConnectsDevice;
import org.openhab.binding.elroconnects.internal.util.ElroConnectsUtil;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.binding.BaseThingHandler;
import org.openhab.core.thing.type.ChannelKind;
import org.openhab.core.types.Command;
import org.openhab.core.types.RefreshType;
import org.openhab.core.types.State;
import org.openhab.core.types.UnDefType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The {@link ElroConnectsDeviceHandler} represents the thing handler for an ELRO Connects device.
 *
 * @author Mark Herwege - Initial contribution
 */
@NonNullByDefault
public class ElroConnectsDeviceHandler extends BaseThingHandler {
    private final Logger logger = LoggerFactory.getLogger(ElroConnectsDeviceHandler.class);

    protected int deviceId;

    public ElroConnectsDeviceHandler(Thing thing) {
        super(thing);
    }

    @Override
    public void initialize() {
        ElroConnectsDeviceConfiguration config = getConfigAs(ElroConnectsDeviceConfiguration.class);
        deviceId = config.deviceId;

        ElroConnectsBridgeHandler bridgeHandler = getBridgeHandler();
        if (bridgeHandler == null) {
            invalidateChannels();
            return;
        }

        if (bridgeHandler.getThing().getStatus() == ThingStatus.ONLINE) {
            ElroConnectsDevice device = bridgeHandler.getDevice(deviceId);
            if (device != null) {
                ElroDeviceType deviceType = TYPE_MAP.get(device.getDeviceType());
                if ((deviceType == null) || !thing.getThingTypeUID().equals(THING_TYPE_MAP.get(deviceType))) {
                    String msg = String.format("@text/offline.invalid-device-type [ \"%s\" ]", deviceType);
                    updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, msg);
                    invalidateChannels();
                } else {
                    bridgeHandler.setDeviceHandler(deviceId, this);
                    updateProperties(bridgeHandler);
                    updateDeviceName(bridgeHandler);
                    refreshChannels(bridgeHandler);
                }
            } else {
                String msg = String.format("@text/offline.invalid-device-id [ \"%d\" ]", deviceId);
                updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, msg);
                invalidateChannels();
            }
        } else {
            updateStatus(ThingStatusDetail.BRIDGE_OFFLINE);
            invalidateChannels();
        }
    }

    @Override
    public void dispose() {
        ElroConnectsBridgeHandler bridgeHandler = getBridgeHandler();

        if (bridgeHandler != null) {
            bridgeHandler.unsetDeviceHandler(deviceId, this);
        }
    }

    /**
     * Get the bridge handler for this thing handler.
     *
     * @return {@link ElroConnectsBridgeHandler}, null if no bridge handler set
     */
    protected @Nullable ElroConnectsBridgeHandler getBridgeHandler() {
        Bridge bridge = getBridge();
        if (bridge == null) {
            logger.debug("Bridge unavailable for Thing: {}", thing.getUID());
            return null;
        }

        ElroConnectsBridgeHandler bridgeHandler = (ElroConnectsBridgeHandler) bridge.getHandler();
        if (bridgeHandler == null) {
            String msg = String.format("@text/offline.no-bridge-handler [ \"%d\" ]", deviceId);
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, msg);
            return null;
        }

        return bridgeHandler;
    }

    @Override
    public void bridgeStatusChanged(ThingStatusInfo bridgeStatusInfo) {
        if (bridgeStatusInfo.getStatus() == ThingStatus.ONLINE) {
            initialize();
        } else {
            updateStatus(ThingStatusDetail.BRIDGE_OFFLINE);
            invalidateChannels();
        }
    }

    /**
     * Set all state channels to UNDEF when the device status cannot be received, because the K1 hub is offline or
     * the device cannot be found. They are updated again from the device status after the next device sync. Command
     * only channels are skipped, as their state is never updated.
     */
    private void invalidateChannels() {
        thing.getChannels().stream()
                .filter(channel -> channel.getKind() == ChannelKind.STATE
                        && !COMMAND_ONLY_CHANNELS.contains(channel.getUID().getId()))
                .forEach(channel -> updateState(channel.getUID(), UnDefType.UNDEF));
    }

    @Override
    public void handleCommand(ChannelUID channelUID, Command command) {
        ElroConnectsBridgeHandler bridgeHandler = getBridgeHandler();
        if (bridgeHandler != null) {
            if (command instanceof RefreshType) {
                refreshChannels(bridgeHandler);
            }
        }
    }

    /**
     * Update thing properties.
     *
     * @param bridgeHandler
     */
    protected void updateProperties(ElroConnectsBridgeHandler bridgeHandler) {
        ElroConnectsDevice device = bridgeHandler.getDevice(deviceId);
        if (device != null) {
            updateProperty("deviceType", ElroConnectsUtil.stringOrEmpty(device.getDeviceType()));
        }
    }

    protected void updateDeviceName(ElroConnectsBridgeHandler bridgeHandler) {
        ElroConnectsDevice device = bridgeHandler.getDevice(deviceId);
        String deviceName = thing.getLabel();
        if ((device != null) && (deviceName != null)) {
            device.updateDeviceName(deviceName);
        }
    }

    /**
     * Refresh all thing channels.
     *
     * @param bridgeHandler
     */
    protected void refreshChannels(ElroConnectsBridgeHandler bridgeHandler) {
        ElroConnectsDevice device = bridgeHandler.getDevice(deviceId);
        if (device != null) {
            device.updateState();
        }
    }

    @Override
    public void updateState(String channelID, State state) {
        super.updateState(channelID, state);
    }

    @Override
    public void updateStatus(ThingStatus thingStatus, @Nullable String description) {
        super.updateStatus(thingStatus, description);
    }

    @Override
    public void updateStatus(ThingStatusDetail thingStatusDetail, @Nullable String description) {
        super.updateStatus(thingStatusDetail, description);
    }

    @Override
    public void updateStatus(ThingStatus thingStatus) {
        super.updateStatus(thingStatus);
    }

    /**
     * Method to be called when an alarm event is received from the K1 hub. This should trigger a trigger channel. The
     * method should be implemented in subclasses for the appropriate trigger channel if it applies.
     */
    public void triggerAlarm() {
        // nothing by default
    }
}

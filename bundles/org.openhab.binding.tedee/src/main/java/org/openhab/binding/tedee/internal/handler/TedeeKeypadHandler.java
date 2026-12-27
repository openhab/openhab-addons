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

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.tedee.internal.TedeeBindingConstants;
import org.openhab.binding.tedee.internal.api.TedeeKeypad;
import org.openhab.binding.tedee.internal.configuration.TedeeKeypadConfiguration;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.binding.BaseThingHandler;
import org.openhab.core.types.Command;
import org.openhab.core.types.RefreshType;
import org.openhab.core.types.UnDefType;

/**
 * Updates state channels for a Tedee Cloud keypad.
 *
 * @author Alexander Goll - Initial contribution
 */
@NonNullByDefault
public class TedeeKeypadHandler extends BaseThingHandler {
    private volatile int keypadId;
    private volatile boolean disposed;

    public TedeeKeypadHandler(Thing thing) {
        super(thing);
    }

    @Override
    public void initialize() {
        disposed = false;
        keypadId = getConfigAs(TedeeKeypadConfiguration.class).keypadId;
        if (keypadId <= 0) {
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "Keypad ID is required");
            return;
        }
        TedeeCloudBridgeHandler bridgeHandler = getBridgeHandler();
        if (bridgeHandler == null) {
            updateStatus(ThingStatusDetail.BRIDGE_OFFLINE);
            return;
        }
        bridgeHandler.registerKeypadHandler(keypadId, this);
        updateStatus(ThingStatus.UNKNOWN);
        bridgeHandler.refreshDevices();
    }

    @Override
    public void dispose() {
        disposed = true;
        TedeeCloudBridgeHandler bridgeHandler = getBridgeHandler();
        if (bridgeHandler != null) {
            bridgeHandler.unregisterKeypadHandler(keypadId, this);
        }
        super.dispose();
    }

    @Override
    public void handleCommand(ChannelUID channelUID, Command command) {
        if (command instanceof RefreshType) {
            TedeeCloudBridgeHandler bridgeHandler = getBridgeHandler();
            if (bridgeHandler != null) {
                bridgeHandler.refreshDevices();
            }
        }
    }

    void updateKeypadData(TedeeKeypad keypad, @Nullable String connectedLockName) {
        if (!isCurrent(keypad.id)) {
            return;
        }
        Boolean connected = keypad.isConnected;
        updateState(TedeeBindingConstants.C_KEYPAD_CONNECTED,
                connected == null ? UnDefType.UNDEF : OnOffType.from(connected.booleanValue()));
        // The cloud reports no battery level once the last reading is older than 30 days.
        Integer batteryLevel = keypad.batteryLevel;
        updateState(TedeeBindingConstants.C_BATTERY,
                batteryLevel == null ? UnDefType.UNDEF : new DecimalType(batteryLevel.intValue()));
        updateState(TedeeBindingConstants.C_CONNECTED_LOCK,
                connectedLockName == null ? UnDefType.UNDEF : new StringType(connectedLockName));
        if (connected == null) {
            updateStatus(ThingStatus.UNKNOWN);
        } else if (connected) {
            updateStatus(ThingStatus.ONLINE);
        } else {
            updateStatus(ThingStatusDetail.COMMUNICATION_ERROR, "@text/status.keypad.disconnected");
        }
    }

    /**
     * Marks the keypad as gone after a complete keypad list from the cloud did not contain it.
     *
     * @param id the keypad ID that was looked up
     */
    void updateKeypadMissing(int id) {
        if (!isCurrent(id)) {
            return;
        }
        updateStatus(ThingStatusDetail.GONE, "@text/status.keypad.not-found");
    }

    /**
     * A configuration change initializes this same handler again, possibly with another keypad ID, while a refresh
     * started before may still deliver the state of the previous keypad.
     */
    private boolean isCurrent(int id) {
        return !disposed && id == keypadId;
    }

    int getKeypadId() {
        return keypadId;
    }

    private @Nullable TedeeCloudBridgeHandler getBridgeHandler() {
        Bridge bridge = getBridge();
        return bridge != null && bridge.getHandler() instanceof TedeeCloudBridgeHandler handler ? handler : null;
    }
}

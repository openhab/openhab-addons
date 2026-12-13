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
package org.openhab.binding.shelly.internal.handler.component;

import static org.openhab.binding.shelly.internal.ShellyBindingConstants.*;
import static org.openhab.binding.shelly.internal.util.ShellyUtils.*;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.shelly.internal.api1.Shelly1ApiJsonDTO.ShellySettingsStatus;
import org.openhab.binding.shelly.internal.api2.dto.Shelly2StatusJsonDTO.Shelly2DeviceStatus.Shelly2DeviceStatusResult;
import org.openhab.binding.shelly.internal.api2.dto.ShellyStorageJsonDTO.Shelly2DeviceStatusStorage;
import org.openhab.binding.shelly.internal.handler.ShellyThingInterface;
import org.openhab.binding.shelly.internal.provider.ShellyChannelDefinitions;
import org.openhab.core.library.unit.Units;
import org.openhab.core.thing.Channel;

/**
 * The {@link ShellyComponentStorage} implements the Storage component (Shelly Camera microSD card or NFS share):
 * status mapping, channel creation and channel updates. The device's internal filesystem stays in the diagnostics
 * channels.
 *
 * @author Markus Michels - Initial contribution
 */
@NonNullByDefault
public class ShellyComponentStorage {
    static final String STATE_READY = "ready";
    static final String STATE_INACTIVE = "inactive";
    static final String STATE_MISSING = "missing";

    private static final String[] CHANNELS = { CHANNEL_DEVST_STORAGE_STATE, CHANNEL_DEVST_STORAGE_SIZE,
            CHANNEL_DEVST_STORAGE_FREE };

    /**
     * Only a full GetStatus is taken over: a NotifyStatus delta omits unchanged fields, so a missing {@code errors}
     * array wouldn't tell whether an error was cleared.
     */
    public static void fillStatus(ShellySettingsStatus status, Shelly2DeviceStatusResult result, boolean fullStatus) {
        if (fullStatus) {
            status.storage = result.storage0;
        }
    }

    /**
     * Create the channels once the device reports a storage component and publish its state and capacity.
     */
    public static void updateChannels(ShellyThingInterface thingHandler, ShellySettingsStatus status) {
        Shelly2DeviceStatusStorage storage = status.storage;
        if (storage == null) {
            return;
        }

        Map<String, Channel> channels = new LinkedHashMap<>();
        for (String channel : CHANNELS) {
            ShellyChannelDefinitions.addChannel(thingHandler.getThing(), channels, true, CHANNEL_GROUP_DEV_STATUS,
                    channel);
        }
        thingHandler.updateThingChannels(Map.of(), channels);

        thingHandler.updateChannel(CHANNEL_GROUP_DEV_STATUS, CHANNEL_DEVST_STORAGE_STATE,
                getStringType(getState(storage)));
        thingHandler.updateChannel(CHANNEL_GROUP_DEV_STATUS, CHANNEL_DEVST_STORAGE_SIZE,
                toQuantityType(storage.fsSize, Units.BYTE));
        thingHandler.updateChannel(CHANNEL_GROUP_DEV_STATUS, CHANNEL_DEVST_STORAGE_FREE,
                toQuantityType(storage.fsFree, Units.BYTE));
    }

    /**
     * @return the active error/transient condition (e.g. needs_formatting, mounting), otherwise ready, inactive or
     *         missing
     */
    static String getState(Shelly2DeviceStatusStorage storage) {
        List<String> errors = storage.errors;
        @Nullable
        String error = errors != null && !errors.isEmpty() ? errors.get(0) : null;
        if (error != null) {
            return error;
        }
        if (getBool(storage.active)) {
            return STATE_READY;
        }
        return getBool(storage.present) ? STATE_INACTIVE : STATE_MISSING;
    }
}

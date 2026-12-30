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
package org.openhab.binding.zendure.internal;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.core.thing.ThingTypeUID;
import org.openhab.core.thing.type.ChannelGroupTypeUID;

/**
 * The {@link ZendureBindingConstants} class defines common constants, which are
 * used across the whole binding.
 *
 * @author Michael Haener - Initial contribution
 */
@NonNullByDefault
public class ZendureBindingConstants {

    public static final String BINDING_ID = "zendure";

    public static final ThingTypeUID THING_TYPE_SOLARFLOW = new ThingTypeUID(BINDING_ID, "solarflow");
    public static final ChannelGroupTypeUID CHANNEL_GROUP_TYPE_PACK = new ChannelGroupTypeUID(BINDING_ID, "pack");

    public static final String CONFIG_HOSTNAME = "hostname";
    public static final String CONFIG_PORT = "port";

    public static final String PROPERTY_PRODUCT = "product";

    public static final String GROUP_BATTERY = "battery";
    public static final String GROUP_POWER = "power";
    public static final String GROUP_SETTINGS = "settings";
    public static final String GROUP_DEVICE = "device";
    /** Prefix of the groups pack1, pack2, ... that are added for the reported battery packs. */
    public static final String GROUP_PACK_PREFIX = "pack";

    // Used by the battery and the pack groups
    public static final String CHANNEL_LEVEL = "level";
    public static final String CHANNEL_STATE = "state";
    public static final String CHANNEL_VOLTAGE = "voltage";
    public static final String CHANNEL_HEATING = "heating";

    // Battery group
    public static final String CHANNEL_LIMIT_STATE = "limit-state";
    public static final String CHANNEL_CALIBRATING = "calibrating";

    // Power group
    public static final String CHANNEL_GRID_INPUT = "grid-input";
    public static final String CHANNEL_HOME_OUTPUT = "home-output";
    public static final String CHANNEL_BATTERY_CHARGE = "battery-charge";
    public static final String CHANNEL_BATTERY_DISCHARGE = "battery-discharge";
    public static final String CHANNEL_SOLAR_INPUT = "solar-input";
    public static final String CHANNEL_OFF_GRID = "off-grid";

    // Settings group
    public static final String CHANNEL_POWER_SETPOINT = "power-setpoint";
    public static final String CHANNEL_AC_MODE = "ac-mode";
    public static final String CHANNEL_INPUT_LIMIT = "input-limit";
    public static final String CHANNEL_OUTPUT_LIMIT = "output-limit";
    public static final String CHANNEL_MAX_CHARGE_POWER = "max-charge-power";
    public static final String CHANNEL_MAX_OUTPUT_POWER = "max-output-power";
    public static final String CHANNEL_MIN_LEVEL = "min-level";
    public static final String CHANNEL_MAX_LEVEL = "max-level";
    public static final String CHANNEL_SMART_MODE = "smart-mode";

    // Device group
    public static final String CHANNEL_TEMPERATURE = "temperature";
    public static final String CHANNEL_RSSI = "rssi";
    public static final String CHANNEL_ERROR = "error";
    public static final String CHANNEL_FAULT_LEVEL = "fault-level";

    // Pack groups
    public static final String CHANNEL_POWER = "power";
    public static final String CHANNEL_CURRENT = "current";
    public static final String CHANNEL_MAX_TEMPERATURE = "max-temperature";
    public static final String CHANNEL_MIN_CELL_VOLTAGE = "min-cell-voltage";
    public static final String CHANNEL_MAX_CELL_VOLTAGE = "max-cell-voltage";
}

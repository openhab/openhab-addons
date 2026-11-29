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
package org.openhab.binding.e3dc.internal;

import java.util.Set;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.core.thing.ThingTypeUID;

/**
 * Channel groups, channel ids and thing type ids of the binding.
 *
 * @author Bernd Weymann - Initial contribution
 */
@NonNullByDefault
public final class E3DCBindingConstants {

    public static final String BINDING_ID = "e3dc";

    public static final ThingTypeUID THING_TYPE_BRIDGE = new ThingTypeUID(BINDING_ID, "device");

    public static final ThingTypeUID THING_TYPE_POWER_PLANT = new ThingTypeUID(BINDING_ID, "power-plant");

    public static final ThingTypeUID THING_TYPE_WALLBOX = new ThingTypeUID(BINDING_ID, "wallbox");

    public static final ThingTypeUID THING_TYPE_POWER_METER = new ThingTypeUID(BINDING_ID, "power-meter");

    public static final ThingTypeUID THING_TYPE_BATTERY = new ThingTypeUID(BINDING_ID, "battery");

    public static final ThingTypeUID THING_TYPE_BATTERY_MODULE = new ThingTypeUID(BINDING_ID, "battery-module");

    public static final Set<ThingTypeUID> SUPPORTED_THING_TYPES = Set.of(THING_TYPE_BRIDGE, THING_TYPE_POWER_PLANT,
            THING_TYPE_WALLBOX, THING_TYPE_POWER_METER, THING_TYPE_BATTERY, THING_TYPE_BATTERY_MODULE);

    public static final String GROUP_POWER = "power";
    public static final String GROUP_BATTERY = "battery";
    public static final String GROUP_INVERTER = "inverter";
    public static final String GROUP_GRID = "grid";
    public static final String GROUP_SYSTEM = "system";

    /** The stored system messages: a switch and the messages as JSON. */
    public static final String CHANNEL_HAS_MESSAGES = "has-messages";
    public static final String CHANNEL_MESSAGES = "messages";

    public static final String GROUP_BATTERY_LIMITS = "battery-limits";

    /** The operating mode of the energy manager, including a temporary override. */
    public static final String GROUP_BATTERY_MODE = "battery-mode";

    /** The time windows during which the battery is locked against charging or discharging. */
    public static final String GROUP_IDLE_PERIODS = "idle-periods";

    /** The order in which the power plant assigns solar power to the battery and the car. */
    public static final String GROUP_WALLBOX_PRIORITY = "wallbox-priority";

    public static final String GROUP_MANUAL_BATTERY_CHARGE = "manual-battery-charge";

    public static final String GROUP_STATISTICS = "statistics";

    public static final String GROUP_HISTORY = "history";

    public static final String GROUP_EMERGENCY = "emergency";

    /** The wallbox data request shared by its channel groups. */
    public static final String GROUP_WALLBOX = "wallbox";

    public static final String GROUP_WALLBOX_STATUS_CONTROL = "status-control";
    public static final String GROUP_WALLBOX_SESSION = "session";
    public static final String GROUP_WALLBOX_COUNTERS = "counters";

    public static final String GROUP_METER = "meter";

    public static final String GROUP_PACK = "pack";

    public static final String GROUP_MODULE = "module";

    public static final String CHANNEL_POWER = "power";
    public static final String CHANNEL_SOC = "soc";
    public static final String CHANNEL_ENERGY = "energy";

    /** The index of the addressed device, shared by all thing types with one index. */
    public static final String CONFIG_DEVICE_INDEX = "deviceIndex";
    /** The battery index of a cell module, which additionally has a module index. */
    public static final String CONFIG_BATTERY_INDEX = "batteryIndex";
    public static final String CONFIG_MODULE_INDEX = "moduleIndex";

    /** Property keys of the values that describe a device instead of measuring it. */
    public static final String PROPERTY_DEVICE_NAME = "deviceName";
    public static final String PROPERTY_MANUFACTURE_DATE = "manufactureDate";
    public static final String PROPERTY_SERIAL_CODE = "serialCode";
    public static final String PROPERTY_PROTOCOL_VERSION = "protocolVersion";
    public static final String PROPERTY_TABLE_VERSION = "tableVersion";
    public static final String PROPERTY_PCB_VERSION = "pcbVersion";
    public static final String PROPERTY_DESIGN_VOLTAGE = "designVoltage";
    public static final String PROPERTY_MAX_CHARGE_VOLTAGE = "maxChargeVoltage";
    public static final String PROPERTY_MAX_CHARGE_CURRENT = "maxChargeCurrent";
    public static final String PROPERTY_MAX_DISCHARGE_CURRENT = "maxDischargeCurrent";
    public static final String PROPERTY_SENSOR_COUNT = "sensorCount";
    public static final String PROPERTY_SERIES_CELL_COUNT = "seriesCellCount";
    public static final String PROPERTY_PARALLEL_CELL_COUNT = "parallelCellCount";
    public static final String PROPERTY_MODULE_COUNT = "moduleCount";
    public static final String PROPERTY_PRODUCTION_DATE = "productionDate";
    public static final String PROPERTY_TIME_ZONE = "timeZone";
    public static final String PROPERTY_INSTALLED_PEAK_POWER = "installedPeakPower";
    public static final String PROPERTY_INVERTER_COUNT = "inverterCount";
    public static final String PROPERTY_BATTERY_COUNT = "batteryCount";
    public static final String PROPERTY_COUPLING_MODE = "couplingMode";

    public static final String CHANNEL_LOOP_RATIO = "loop-ratio";
    public static final String CHANNEL_POLL_DURATION = "poll-duration";
    public static final String CHANNEL_DEVICE_WAIT = "device-wait";
    public static final String CHANNEL_DISPATCH_TIME = "dispatch-time";
    public static final String CHANNEL_ANSWER_SIZE = "answer-size";
    public static final String CHANNEL_LOOP_RATIO_AVERAGE = "loop-ratio-average";
    public static final String CHANNEL_LOOP_RATIO_PEAK = "loop-ratio-peak";

    /** Watt hours per kilowatt hour; the device reports energy in watt hours. */
    public static final double WH_PER_KWH = 1000;

    public static final String THREAD_POOL = "e3dc";

    private E3DCBindingConstants() {
    }
}

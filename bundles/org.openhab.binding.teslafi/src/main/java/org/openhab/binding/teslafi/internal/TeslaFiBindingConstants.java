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
package org.openhab.binding.teslafi.internal;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.core.thing.ThingTypeUID;

/**
 * The {@link TeslaFiBindingConstants} class defines common constants, which are
 * used across the whole binding.
 *
 * @author Hakan Tandogan - Initial contribution
 */
@NonNullByDefault
public class TeslaFiBindingConstants {

    public static final String BINDING_ID = "teslafi";

    public static final ThingTypeUID THING_TYPE_VEHICLE = new ThingTypeUID(BINDING_ID, "vehicle");

    // List of all channel ids
    public static final String CHANNEL_VIN = "vin";
    public static final String CHANNEL_VEHICLE_NAME = "vehicle-name";
    public static final String CHANNEL_VEHICLE_STATE = "vehicle-state";
    public static final String CHANNEL_ODOMETER = "odometer";
    public static final String CHANNEL_SPEED = "speed";
    public static final String CHANNEL_SHIFT_STATE = "shift-state";
    public static final String CHANNEL_HEADING = "heading";
    public static final String CHANNEL_LOCATION = "location";
    public static final String CHANNEL_HOMELINK = "homelink";
    public static final String CHANNEL_USER_PRESENT = "user-present";
    public static final String CHANNEL_DOOR_LOCK = "door-lock";
    public static final String CHANNEL_DRIVER_FRONT_DOOR = "driver-front-door";
    public static final String CHANNEL_DRIVER_REAR_DOOR = "driver-rear-door";
    public static final String CHANNEL_PASSENGER_FRONT_DOOR = "passenger-front-door";
    public static final String CHANNEL_PASSENGER_REAR_DOOR = "passenger-rear-door";
    public static final String CHANNEL_FRONT_TRUNK = "front-trunk";
    public static final String CHANNEL_REAR_TRUNK = "rear-trunk";
    public static final String CHANNEL_FRONT_DRIVER_WINDOW = "front-driver-window";
    public static final String CHANNEL_FRONT_PASSENGER_WINDOW = "front-passenger-window";
    public static final String CHANNEL_REAR_DRIVER_WINDOW = "rear-driver-window";
    public static final String CHANNEL_REAR_PASSENGER_WINDOW = "rear-passenger-window";
    public static final String CHANNEL_BATTERY_LEVEL = "battery-level";
    public static final String CHANNEL_USABLE_BATTERY_LEVEL = "usable-battery-level";
    public static final String CHANNEL_BATTERY_RANGE = "battery-range";
    public static final String CHANNEL_CHARGING_STATE = "charging-state";
    public static final String CHANNEL_CHARGE_LIMIT_SOC = "charge-limit-soc";
    public static final String CHANNEL_CHARGE_ENERGY_ADDED = "charge-energy-added";
    public static final String CHANNEL_CHARGER_POWER = "charger-power";
    public static final String CHANNEL_CHARGE_AMPS = "charge-amps";
    public static final String CHANNEL_CHARGER_VOLTAGE = "charger-voltage";
    public static final String CHANNEL_TIME_TO_FULL_CHARGE = "time-to-full-charge";
    public static final String CHANNEL_CHARGE_RATE = "charge-rate";
    public static final String CHANNEL_INSIDE_TEMP = "inside-temp";
    public static final String CHANNEL_OUTSIDE_TEMP = "outside-temp";
    public static final String CHANNEL_DRIVER_TEMP = "driver-temp";
    public static final String CHANNEL_PASSENGER_TEMP = "passenger-temp";
    public static final String CHANNEL_CLIMATE = "climate";
    public static final String CHANNEL_AUTO_CONDITIONING = "auto-conditioning";
    public static final String CHANNEL_PRECONDITIONING = "preconditioning";
    public static final String CHANNEL_SENTRY_MODE = "sentry-mode";
    public static final String CHANNEL_VALET_MODE = "valet-mode";
    public static final String CHANNEL_TPMS_PRESSURE_FL = "tpms-pressure-fl";
    public static final String CHANNEL_TPMS_PRESSURE_FR = "tpms-pressure-fr";
    public static final String CHANNEL_TPMS_PRESSURE_RL = "tpms-pressure-rl";
    public static final String CHANNEL_TPMS_PRESSURE_RR = "tpms-pressure-rr";
    public static final String CHANNEL_DESTINATION = "destination";
    public static final String CHANNEL_MINUTES_TO_ARRIVAL = "minutes-to-arrival";
    public static final String CHANNEL_CAR_VERSION = "car-version";
    public static final String CHANNEL_SOFTWARE_UPDATE_AVAILABLE = "software-update-available";
    public static final String CHANNEL_SOFTWARE_UPDATE_STATUS = "software-update-status";
    public static final String CHANNEL_SOFTWARE_UPDATE_VERSION = "software-update-version";
    public static final String CHANNEL_LAST_UPDATE = "last-update";
    public static final String CHANNEL_DATA_AGE = "data-age";
    public static final String CHANNEL_DATA_STALE = "data-stale";
    public static final String CHANNEL_LAST_SUCCESS = "last-success";
    public static final String CHANNEL_DATA_SOURCE = "data-source";

    // Thing properties
    public static final String PROPERTY_VIN = "vin";
    public static final String PROPERTY_NAME = "name";
    public static final String PROPERTY_MODEL = "model";
    public static final String PROPERTY_SOFTWARE = "softwareVersion";
}

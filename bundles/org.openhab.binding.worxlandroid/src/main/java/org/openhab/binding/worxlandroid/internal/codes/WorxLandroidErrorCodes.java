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
package org.openhab.binding.worxlandroid.internal.codes;

import org.eclipse.jdt.annotation.NonNullByDefault;

import com.google.gson.annotations.SerializedName;

/**
 * The {@link WorxLandroidErrorCodes} hosts error codes
 *
 * @author Nils Billing - Initial contribution
 * @author Pauli Anttila - Added numeric code lookup
 */
@NonNullByDefault
public enum WorxLandroidErrorCodes {
    @SerializedName("-1")
    UNKNOWN(-1),
    @SerializedName("0")
    NO_ERR(0),
    @SerializedName("1")
    TRAPPED(1),
    @SerializedName("2")
    LIFTED(2),
    @SerializedName("3")
    WIRE_MISSING(3),
    @SerializedName("4")
    OUTSIDE_WIRE(4),
    @SerializedName("5")
    RAINING(5),
    @SerializedName("6")
    CLOSE_DOOR_TO_MOW(6),
    @SerializedName("7")
    CLOSE_DOOR_TO_GO_HOME(7),
    @SerializedName("8")
    BLADE_MOTOR_BLOCKED(8),
    @SerializedName("9")
    WHEEL_MOTOR_BLOCKED(9),
    @SerializedName("10")
    TRAPPED_TIMEOUT(10),
    @SerializedName("11")
    UPSIDE_DOWN(11),
    @SerializedName("12")
    BATTERY_LOW(12),
    @SerializedName("13")
    REVERSE_WIRE(13),
    @SerializedName("14")
    CHARGE_ERROR(14),
    @SerializedName("15")
    TIMEOUT_FINDING_HOME(15),
    @SerializedName("16")
    MOWER_LOCKED(16),
    @SerializedName("17")
    BATTERY_OVER_TEMPERATURE(17),
    @SerializedName("18")
    DUMMY_MODEL(18),
    @SerializedName("19")
    BATTERY_TRUNK_OPEN_TIMEOUT(19),
    @SerializedName("20")
    MOWER_OUTSIDE_WIRE(20),
    @SerializedName("21")
    MSG_NUM(21),
    @SerializedName("100")
    CHARGING_STATION_DOCKING_ERROR(100),
    @SerializedName("101")
    HBI_ERROR(101),
    @SerializedName("102")
    OTA_ERROR(102),
    @SerializedName("103")
    MAP_ERROR(103),
    @SerializedName("104")
    EXCESSIVE_SLOPE(104),
    @SerializedName("105")
    UNREACHABLE_ZONE(105),
    @SerializedName("106")
    UNREACHABLE_CHARGING_STATION(106),
    @SerializedName("108")
    INSUFFICIENT_SENSOR_DATA(108),
    @SerializedName("109")
    TRAINING_START_DISALLOWED(109),
    @SerializedName("110")
    CAMERA_ERROR(110),
    @SerializedName("111")
    MAPPING_EXPLORATION_REQUIRED(111),
    @SerializedName("112")
    MAPPING_EXPLORATION_FAILED(112),
    @SerializedName("113")
    RFID_READER_ERROR(113),
    @SerializedName("114")
    HEADLIGHT_ERROR(114),
    @SerializedName("115")
    MISSING_CHARGING_STATION(115),
    @SerializedName("116")
    BLADE_HEIGHT_ADJUSTMENT_BLOCKED(116);

    public final int code;

    WorxLandroidErrorCodes(int code) {
        this.code = code;
    }

    public static WorxLandroidErrorCodes fromCode(int code) {
        for (WorxLandroidErrorCodes error : values()) {
            if (error.code == code) {
                return error;
            }
        }
        return UNKNOWN;
    }
}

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
 * The {@link WorxLandroidStatusCodes} hosts status codes
 *
 * @author Nils Billing - Initial contribution
 * @author Pauli Anttila - Added numeric code lookup
 */
@NonNullByDefault
public enum WorxLandroidStatusCodes {
    @SerializedName("-1")
    UNKNOWN(-1),
    @SerializedName("0")
    IDLE(0),
    @SerializedName("1")
    HOME(1),
    @SerializedName("2")
    START_SEQUENCE(2),
    @SerializedName("3")
    LEAVING_HOME(3),
    @SerializedName("4")
    FOLLOW_WIRE(4),
    @SerializedName("5")
    SEARCHING_HOME(5),
    @SerializedName("6")
    SEARCHING_WIRE(6),
    @SerializedName("7")
    MOWING(7),
    @SerializedName("8")
    LIFTED(8),
    @SerializedName("9")
    TRAPPED(9),
    @SerializedName("10")
    BLADE_BLOCKED(10),
    @SerializedName("11")
    DEBUG(11),
    @SerializedName("12")
    REMOTE_CONTROL(12),
    @SerializedName("13")
    ESCAPE_FROM_OLM(13),
    @SerializedName("30")
    GOING_HOME(30),
    @SerializedName("31")
    ZONE_TRAINING(31),
    @SerializedName("32")
    BORDER_CUT(32),
    @SerializedName("33")
    SEARCHING_ZONE(33),
    @SerializedName("34")
    PAUSE(34),
    @SerializedName("99")
    MANUAL_STOP(99),
    @SerializedName("103")
    VISION_SEARCHING_ZONE(103),
    @SerializedName("104")
    VISION_SEARCHING_HOME(104),
    @SerializedName("110")
    BORDER_CROSSING(110),
    @SerializedName("111")
    EXPLORING_LAWN(111);

    public final int code;

    WorxLandroidStatusCodes(int code) {
        this.code = code;
    }

    public static WorxLandroidStatusCodes fromCode(int code) {
        for (WorxLandroidStatusCodes status : values()) {
            if (status.code == code) {
                return status;
            }
        }
        return UNKNOWN;
    }
}

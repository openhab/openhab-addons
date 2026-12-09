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
package org.openhab.binding.lutron.internal.protocol.leap.dto;

import java.util.regex.Pattern;

import org.openhab.binding.lutron.internal.protocol.leap.AbstractMessageBody;

import com.google.gson.annotations.SerializedName;

/**
 * LEAP DeviceStatus object
 *
 * @author Christopher Smith - Initial contribution
 */
public class DeviceStatus extends AbstractMessageBody {
    public static final Pattern DEVICE_HREF_PATTERN = Pattern.compile("/device/([0-9]+)");

    @SerializedName("href")
    public String href;

    @SerializedName("Device")
    public Href device;

    @SerializedName("BatteryStatus")
    public BatteryStatus batteryStatus;

    public DeviceStatus() {
    }

    public int getDevice() {
        if (device != null && device.href != null) {
            return hrefNumber(DEVICE_HREF_PATTERN, device.href);
        } else {
            return 0;
        }
    }

    public static class BatteryStatus {
        @SerializedName("LevelState")
        public String levelState; // Good, Low or Unknown
    }
}

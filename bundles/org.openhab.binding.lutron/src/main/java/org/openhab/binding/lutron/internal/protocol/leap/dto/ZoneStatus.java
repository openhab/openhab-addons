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

import org.openhab.binding.lutron.internal.protocol.FanSpeedType;
import org.openhab.binding.lutron.internal.protocol.leap.AbstractMessageBody;

import com.google.gson.annotations.SerializedName;

/**
 * LEAP ZoneStatus Object
 *
 * @author Bob Adair - Initial contribution
 */
public class ZoneStatus extends AbstractMessageBody {
    public static final Pattern ZONE_HREF_PATTERN = Pattern.compile("/zone/([0-9]+)");

    @SerializedName("href")
    public String href = "";
    @SerializedName("Level")
    public Integer level; // 0-100, missing for zones that report only a tilt, a fan speed or a CCO level
    @SerializedName("SwitchedLevel")
    public String switchedLevel = ""; // "On" or "Off"
    @SerializedName("FanSpeed")
    public FanSpeedType fanSpeed;
    @SerializedName("Tilt")
    public Integer tilt; // 0-100, reported by blinds
    @SerializedName("ColorTuningStatus")
    public ColorTuningStatus colorTuningStatus; // reported by SpectrumTune, ColorTune and WhiteTune zones
    @SerializedName("CCOLevel")
    public String ccoLevel; // "Open" or "Closed", reported by CCO zones instead of Level
    @SerializedName("Zone")
    public Href zone = new Href();
    @SerializedName("StatusAccuracy")
    public String statusAccuracy = ""; // "Good" or ??

    public ZoneStatus() {
    }

    public int getZone() {
        if (zone != null) {
            return hrefNumber(ZONE_HREF_PATTERN, zone.href);
        } else {
            return 0;
        }
    }

    public boolean statusAccuracyGood() {
        return "Good".equals(statusAccuracy);
    }

    public boolean switchedLevelOn() {
        return "On".equals(switchedLevel);
    }
}

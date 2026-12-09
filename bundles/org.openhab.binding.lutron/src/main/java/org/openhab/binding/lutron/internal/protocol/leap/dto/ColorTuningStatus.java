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

import com.google.gson.JsonElement;
import com.google.gson.annotations.SerializedName;

/**
 * LEAP ColorTuningStatus object, part of the status of SpectrumTune, ColorTune and WhiteTune zones
 *
 * @author Christopher Smith - Initial contribution
 */
public class ColorTuningStatus {
    @SerializedName("HSVTuningLevel")
    public HsvTuningLevel hsvTuningLevel;

    @SerializedName("WhiteTuningLevel")
    public WhiteTuningLevel whiteTuningLevel;

    // An object with a Curve while warm dim is on, and JSON null while it is off. Missing from a push that leaves
    // warm dim unchanged, because pushes hold only what changed.
    @SerializedName("CurveDimming")
    public JsonElement curveDimming;

    public static class HsvTuningLevel {
        @SerializedName("Hue")
        public int hue; // 0-360

        @SerializedName("Saturation")
        public int saturation; // 0-100
    }

    public static class WhiteTuningLevel {
        @SerializedName("Kelvin")
        public int kelvin;
    }

    public boolean reportsWarmDim() {
        return curveDimming != null;
    }

    public boolean isWarmDimOn() {
        return curveDimming != null && curveDimming.isJsonObject() && curveDimming.getAsJsonObject().has("Curve");
    }
}

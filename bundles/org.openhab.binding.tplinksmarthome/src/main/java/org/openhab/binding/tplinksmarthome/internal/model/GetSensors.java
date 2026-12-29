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
package org.openhab.binding.tplinksmarthome.internal.model;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

import com.google.gson.annotations.SerializedName;

/**
 * Data class for getting the state of the motion sensor (PIR) and the ambient light sensor (LAS) of a switch.
 * Only getter methods as the values are set by gson based on the retrieved json.
 *
 * @author Christopher Smith - Initial contribution
 */
@NonNullByDefault
public class GetSensors {

    private static class MotionConfig {
        private @Nullable Integer enable;
    }

    private static class MotionSensor {
        private MotionConfig getConfig = new MotionConfig();
    }

    private static class Brightness {
        private @Nullable Integer value;
    }

    private static class LightSensor {
        private Brightness getCurrentBrt = new Brightness();
    }

    @SerializedName("smartlife.iot.PIR")
    private MotionSensor motionSensor = new MotionSensor();
    @SerializedName("smartlife.iot.LAS")
    private LightSensor lightSensor = new LightSensor();

    /**
     * @return whether the motion sensor is enabled, or null if the device doesn't report it
     */
    public @Nullable Boolean isMotionSensorEnabled() {
        final Integer enable = motionSensor.getConfig.enable;
        return enable == null ? null : enable != 0;
    }

    /**
     * @return the light level as a percentage of the range of the sensor, or null if the device doesn't report it
     */
    public @Nullable Integer getLightLevel() {
        return lightSensor.getCurrentBrt.value;
    }

    @Override
    public String toString() {
        return "GetSensors {motionSensorEnabled:" + isMotionSensorEnabled() + ", lightLevel:" + getLightLevel() + "}";
    }
}

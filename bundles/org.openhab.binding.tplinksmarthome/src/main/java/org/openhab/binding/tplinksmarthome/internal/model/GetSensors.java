/*
 * Copyright (c) 2010-2027 Contributors to the openHAB project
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
 * Only getter methods as the values are set by gson based on the retrieved json. Gson leaves an object that is missing
 * or null in the json as null.
 *
 * @author Christopher Smith - Initial contribution
 */
@NonNullByDefault
public class GetSensors {

    /**
     * Distance from the middle of the range that counts as motion, as a percentage of half the range. Readings of a
     * KS200M stay below 3% without motion and are above 11% with motion.
     */
    private static final int MOTION_THRESHOLD_PERCENT = 10;

    private static class MotionConfig {
        private @Nullable Integer enable;
        private @Nullable Integer minAdc;
        private @Nullable Integer maxAdc;
    }

    private static class SensorValue {
        private @Nullable Integer value;
    }

    private static class MotionSensor {
        private @Nullable MotionConfig getConfig;
        private @Nullable SensorValue getAdcValue;
    }

    private static class LightSensor {
        private @Nullable SensorValue getCurrentBrt;
    }

    @SerializedName("smartlife.iot.PIR")
    private @Nullable MotionSensor motionSensor;
    @SerializedName("smartlife.iot.LAS")
    private @Nullable LightSensor lightSensor;

    /**
     * @return whether the motion sensor is enabled, or null if the device doesn't report it
     */
    public @Nullable Boolean isMotionSensorEnabled() {
        final MotionSensor sensor = motionSensor;
        final MotionConfig config = sensor == null ? null : sensor.getConfig;
        final Integer enable = config == null ? null : config.enable;
        return enable == null ? null : enable != 0;
    }

    /**
     * The sensor reports the middle of its range without motion. Motion moves the value up or down.
     *
     * @return whether the sensor sees motion at the moment of the reading, or null if the motion sensor is disabled or
     *         the device doesn't report it
     */
    public @Nullable Boolean isMotionDetected() {
        final MotionSensor sensor = motionSensor;
        final MotionConfig config = sensor == null ? null : sensor.getConfig;
        final SensorValue adcValue = sensor == null ? null : sensor.getAdcValue;
        if (config == null || adcValue == null) {
            return null;
        }
        final Integer value = adcValue.value;
        final Integer min = config.minAdc;
        final Integer max = config.maxAdc;
        if (!Boolean.TRUE.equals(isMotionSensorEnabled()) || value == null || min == null || max == null
                || max <= min) {
            return null;
        }
        final double middle = (min + max) / 2.0;
        return Math.abs(value - middle) * 100 >= MOTION_THRESHOLD_PERCENT * (max - middle);
    }

    /**
     * @return the light level from 0 to 100, relative to the range of the sensor and not in lux, or null if the device
     *         doesn't report it
     */
    public @Nullable Integer getLightLevel() {
        final LightSensor sensor = lightSensor;
        final SensorValue brightness = sensor == null ? null : sensor.getCurrentBrt;
        return brightness == null ? null : brightness.value;
    }

    @Override
    public String toString() {
        return "GetSensors {motionSensorEnabled:" + isMotionSensorEnabled() + ", motionDetected:" + isMotionDetected()
                + ", lightLevel:" + getLightLevel() + "}";
    }
}

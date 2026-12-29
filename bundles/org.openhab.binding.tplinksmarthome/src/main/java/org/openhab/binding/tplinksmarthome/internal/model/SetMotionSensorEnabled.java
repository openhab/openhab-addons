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
import org.openhab.core.library.types.OnOffType;

import com.google.gson.annotations.Expose;
import com.google.gson.annotations.SerializedName;

/**
 * Data class to enable or disable the motion sensor (PIR) of a switch.
 * Only setter methods as the object is only used to send values.
 *
 * @author Christopher Smith - Initial contribution
 */
@NonNullByDefault
public class SetMotionSensorEnabled implements HasErrorResponse {

    public static class Enable extends ErrorResponse {
        @Expose
        private int enable;

        @Override
        public String toString() {
            return "enable:" + enable + super.toString();
        }
    }

    public static class MotionSensor extends ErrorResponse {
        @Expose
        private Enable setEnable = new Enable();

        @Override
        public String toString() {
            return "set_enable:{" + setEnable + "}" + super.toString();
        }
    }

    @Expose
    @SerializedName("smartlife.iot.PIR")
    private MotionSensor motionSensor = new MotionSensor();

    /**
     * A device without a motion sensor reports the error on the module instead of the command.
     */
    @Override
    public ErrorResponse getErrorResponse() {
        return motionSensor.getErrorCode() == 0 ? motionSensor.setEnable : motionSensor;
    }

    public void setEnabled(OnOffType onOff) {
        motionSensor.setEnable.enable = onOff == OnOffType.ON ? 1 : 0;
    }

    @Override
    public String toString() {
        return "SetMotionSensorEnabled {smartlife.iot.PIR:{" + motionSensor + "}";
    }
}

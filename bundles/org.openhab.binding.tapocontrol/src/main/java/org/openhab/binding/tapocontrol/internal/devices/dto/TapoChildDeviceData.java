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
package org.openhab.binding.tapocontrol.internal.devices.dto;

import org.eclipse.jdt.annotation.NonNullByDefault;

import com.google.gson.annotations.Expose;
import com.google.gson.annotations.SerializedName;

/**
 * Tapo Child Device Information class
 *
 * @author Gaël L'hopital - Initial contribution
 * @author Christian Wild - Integrating TapoHub
 * @author Manfred Krämer - resorted in common and device specific
 */
@NonNullByDefault
public class TapoChildDeviceData extends TapoBaseDeviceData {

    /* Common attributes */
    @SerializedName("at_low_battery")
    @Expose(serialize = false, deserialize = true)
    private boolean atLowBattery = false;

    @SerializedName("battery_percentage")
    @Expose(serialize = false, deserialize = true)
    private int batteryPercentage = 0;

    @SerializedName("bind_count")
    @Expose(serialize = false, deserialize = true)
    private int bindCount = 0;

    @Expose(serialize = false, deserialize = true)
    private String category = "";

    @SerializedName("jamming_rssi")
    @Expose(serialize = false, deserialize = true)
    private int jammingRssi = 0;

    @SerializedName("jamming_signal_level")
    @Expose(serialize = false, deserialize = true)
    private int jammingSignalLevel = 0;

    @SerializedName("lastOnboardingTimestamp")
    @Expose(serialize = false, deserialize = true)
    private long lastOnboardingTimestamp = 0;

    @SerializedName("parent_device_id")
    @Expose(serialize = false, deserialize = true)
    private String parentDeviceId = "";

    @Expose(serialize = false, deserialize = true)
    private int position = 0;

    @SerializedName("report_interval")
    @Expose(serialize = false, deserialize = true)
    private int reportInterval = 0;

    @SerializedName("slot_number")
    @Expose(serialize = false, deserialize = true)
    private int slotNumber = 0;

    @Expose(serialize = false, deserialize = true)
    private String status = "";

    @SerializedName("status_follow_edge")
    @Expose(serialize = false, deserialize = true)
    private boolean statusFollowEedge = false;

    /* Weather sensors */
    @SerializedName("temp_unit")
    @Expose(serialize = false, deserialize = true)
    private String tempUnit = "celsius";

    @SerializedName("current_temp")
    @Expose(serialize = false, deserialize = true)
    private double currentTemp = 0.0;

    @SerializedName("current_humidity")
    @Expose(serialize = false, deserialize = true)
    private int currentHumidity = 0;

    /* Switches */
    @SerializedName("device_on")
    @Expose(serialize = true, deserialize = true)
    private boolean deviceOn = false;

    @SerializedName("on_time")
    @Expose(serialize = false, deserialize = true)
    private long onTime = 0;

    /* Window/Door sensor */
    @Expose(serialize = false, deserialize = true)
    private boolean open = false;

    /* Motor Control Tapo S112, child category: "plug.relaymodel.sub-motor" */
    @SerializedName("motor_status")
    @Expose(serialize = true, deserialize = true)
    private String motorStatus = "";

    @SerializedName("current_pos")
    @Expose(serialize = false, deserialize = true)
    private int currentPosition = 0;

    @SerializedName("target_pos")
    @Expose(serialize = true, deserialize = true)
    private int targetPosition = 0;

    @SerializedName("active_status")
    @Expose(serialize = false, deserialize = true)
    private String activeStatus = "";

    @SerializedName("last_target_pos")
    @Expose(serialize = false, deserialize = true)
    private int lastTargetPosition = 0;

    @SerializedName("full_action_time")
    @Expose(serialize = false, deserialize = true)
    private int fullActionTime = 0;

    /***********************************
     *
     * GET VALUES
     *
     ************************************/

    /* common attributes */
    public boolean batteryIsLow() {
        return atLowBattery;
    }

    public boolean getStatusFollowEedge() {
        return statusFollowEedge;
    }

    public int getBatteryPercentage() {
        return batteryPercentage;
    }

    public boolean isOnline() {
        return "online".equals(status);
    }

    public int getBindCount() {
        return bindCount;
    }

    public int getJammingRssi() {
        return jammingRssi;
    }

    public int getJammingSignalLevel() {
        return jammingSignalLevel;
    }

    public int getPosition() {
        return position;
    }

    public int getReportInterval() {
        return reportInterval;
    }

    public int getSlotNumber() {
        return slotNumber;
    }

    public long getLastOnboardingTimestamp() {
        return lastOnboardingTimestamp;
    }

    public String getCategory() {
        return category;
    }

    public String getParentDeviceId() {
        return parentDeviceId;
    }

    @Override
    public String getRepresentationProperty() {
        return getDeviceId();
    }

    /* switches */
    public boolean isOff() {
        return !deviceOn;
    }

    public boolean isOn() {
        return deviceOn;
    }

    public Number getOnTime() {
        return onTime;
    }

    /* weather sensors */
    public double getTemperature() {
        return currentTemp;
    }

    public String getTempUnit() {
        return tempUnit;
    }

    public int getHumidity() {
        return currentHumidity;
    }

    /* windows/door contact sensor */
    public boolean isOpen() {
        return open;
    }

    /* motor control Blinds */
    public String getMotorStatus() {
        return motorStatus;
    }

    public int getCurrentPosition() {
        return currentPosition;
    }

    public int getTargetPosition() {
        return targetPosition;
    }

    public int getLastTargetPosition() {
        return lastTargetPosition;
    }

    public String getActiveStatus() {
        return activeStatus;
    }

    public int getFullActionTime() {
        return fullActionTime;
    }

    /***********************************
     *
     * SET VALUES
     *
     ************************************/

    /* switches */
    public void setDeviceOn(boolean deviceOn) {
        this.deviceOn = deviceOn;
    }

    /* motor control */
    public void setTargetPosition(int targetPosition) {
        this.targetPosition = targetPosition;
    }

    public void setLastTargetPosition(int lastTargetPosition) {
        this.lastTargetPosition = lastTargetPosition;
    }

    public void setCurrentPosition(int currentPosition) {
        this.currentPosition = currentPosition;
    }

    /* motor control */
    public void setMotorStatus(String motorStatus) {
        this.motorStatus = motorStatus;
    }
}

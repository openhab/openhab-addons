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

import java.util.List;

import com.google.gson.annotations.Expose;
import com.google.gson.annotations.SerializedName;

/**
 * The {@link TapoChildLogListData} class defines data structure of all trigger log data for a client
 * e.g. S200B Button sends it's events (e.g. clicked) in this structure
 *
 * @author Manfred Kraemer - Initial contribution
 ***/
public class TapoChildLogListData {

    private String deviceId;

    @Expose
    @SerializedName("start_id")
    private int startIndex = 0;

    @Expose
    private int sum = 0;

    @Expose
    @SerializedName("logs")
    private List<TapoChildLogData> childDeviceList = List.of();

    /**
     * get device id of the client
     *
     * @return device id
     */
    public String getDeviceId() {
        return deviceId;
    }

    /**
     * set device id of the client
     *
     * @return device id
     */
    public void setDeviceId(String deviceId) {
        this.deviceId = deviceId;
    }

    /**
     * get start index of the logs
     *
     * @return start index of logs
     */
    public int getStartIndex() {
        return startIndex;
    }

    /**
     * get log structure of a single log e.g. clicked event
     *
     * @param index index of log to get
     * @return log of one event
     */
    public TapoChildLogData getEvent(int index) {
        for (TapoChildLogData log : childDeviceList) {
            if (index == log.getId()) {
                return log;
            }
        }
        return null;
    }
}

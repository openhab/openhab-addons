/*
 * Copyright (c) 2010-2025 Contributors to the openHAB project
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

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.eclipse.jdt.annotation.NonNull;

/**
 * represents all trigger log data in the hub for all his childs
 *
 * @author Manfred Kraemer - initial contribution
 */
public class TapoChildsLogList {

    private @NonNull List<TapoChildLogListData> childLogList = Collections.synchronizedList(new ArrayList<>());

    /**
     * adds of modifies trigger log data of a child
     *
     * @param childLogListData log data received by the hub
     */
    public void AddOrModifyDeviceLogs(TapoChildLogListData childLogListData) {
        synchronized (childLogList) {
            for (int idx = 0; idx < childLogList.size(); idx++) {
                TapoChildLogListData logData = childLogList.get(idx);
                if (logData.getDeviceId().equals(childLogListData.getDeviceId())) {
                    childLogList.set(idx, childLogListData);
                    return;
                }
            }
            childLogList.add(childLogListData);
        }
    }

    /**
     * get trigger log data of a specific child from the hub
     *
     * @param deviceId device identifier (serial No)
     * @return
     */
    public TapoChildLogListData getResult(String deviceId) {
        synchronized (childLogList) {
            for (TapoChildLogListData data : childLogList) {
                if (data.getDeviceId().equals(deviceId)) {
                    return data;
                }
            }
            return null;
        }
    }
}

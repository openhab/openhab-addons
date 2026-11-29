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

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.tapocontrol.internal.dto.TapoMultipleRequest;

import com.google.gson.annotations.Expose;

/**
 * request parameter for child control request
 * used for getting log data from child
 *
 * @author Mafred Krämer - initial contribution
 */
@NonNullByDefault
public class ControlChildParam {

    @Expose
    private String device_id = "";

    @Expose
    private TapoMultipleRequest requestData = new TapoMultipleRequest();

    /***********************************
     *
     * SET VALUES
     *
     ************************************/
    /**
     * set child device id (serial No)
     *
     * @param deviceId device Identifier for child control request
     */
    public void setDeviceId(String deviceId) {
        device_id = deviceId;
    }

    /**
     * set request parameter for child control request
     *
     * @param childRequest
     */
    public void setChildRequest(TapoMultipleRequest childRequest) {
        requestData = childRequest;
    }

}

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
package org.openhab.binding.tapocontrol.internal.dto;

/**
 * The {@link TapoChildResponse} class defines hub response with a childId reference
 * the reference is used to identify the client for log requests
 *
 * @author Manfred Kraemer - Initial contribution
 ***/

public class TapoChildResponse {

    private String childId = "";
    private TapoResponse tapoResponse = new TapoResponse();

    /**
     * ctr to build response object with client reference
     *
     * @param childId client identifier (serial number)
     * @param tapoResponse
     */
    public TapoChildResponse(String childId, TapoResponse tapoResponse) {
        this.childId = childId;
        this.tapoResponse = tapoResponse;
    }

    /**
     * ctr to build response object with client reference
     */
    public TapoChildResponse() {
    }

    /**
     * get child response
     *
     * @return child logs
     */
    public TapoResponse getResponse() {
        return tapoResponse;
    }

    /**
     * get child reference
     *
     * @return child reference
     */
    public String getChildId() {
        return childId;
    }
}

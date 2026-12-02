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

/**
 * request parameter to build a request on the hub to get trigger logs
 *
 * @author Manfred Kraemer - Initial contribution
 */
@NonNullByDefault
public class TapoTriggerLogParams {

    @Expose
    private int page_size;

    @Expose
    private int start_id;

    /***********************************
     *
     * SET VALUES
     *
     ************************************/
    /**
     * number of events to fetch from child
     *
     * @param pageSize
     */
    public void setPageSize(int pageSize) {
        page_size = pageSize;
    }

    /**
     * first event to fetch 0=newest
     *
     * @param startId
     */
    public void setStartId(int startId) {
        start_id = startId;
    }
}

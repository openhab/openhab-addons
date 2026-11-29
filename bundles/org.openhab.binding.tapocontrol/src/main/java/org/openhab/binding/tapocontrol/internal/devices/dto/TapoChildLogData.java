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

import com.google.gson.JsonObject;
import com.google.gson.annotations.Expose;
import com.google.gson.annotations.SerializedName;

/**
 * The {@link TapoChildLogData} class defines data structure of a specific
 * trigger event (e.g. clicked) for a client
 *
 *
 * @author Manfred Kraemer - Initial contribution
 ***/
public class TapoChildLogData {

    @SerializedName("id")
    @Expose(serialize = false, deserialize = true)
    private int id = 0;

    @SerializedName("timestamp")
    @Expose(serialize = false, deserialize = true)
    private int timestamp = 0;

    @SerializedName("eventId")
    @Expose(serialize = false, deserialize = true)
    private String eventId = "";

    @SerializedName("event")
    @Expose(serialize = false, deserialize = true)
    private String event = "";

    @SerializedName("params")
    @Expose(serialize = false, deserialize = true)
    private JsonObject params;

    // getter / setter
    /**
     * get Id of the event
     *
     * @return
     */
    public int getId() {
        return id;
    }

    /**
     * get event name
     *
     * @return
     */
    public String getEvent() {
        return event;
    }

    /**
     * get event specific parameters as json
     *
     * @return
     */
    public JsonObject getparams() {
        return params;
    }
}

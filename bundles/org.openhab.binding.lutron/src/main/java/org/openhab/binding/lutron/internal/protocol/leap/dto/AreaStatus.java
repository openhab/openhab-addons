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
package org.openhab.binding.lutron.internal.protocol.leap.dto;

import org.openhab.binding.lutron.internal.protocol.leap.AbstractMessageBody;

import com.google.gson.annotations.SerializedName;

/**
 * LEAP AreaStatus object. On processors, the occupancy of an area takes the place of an occupancy group.
 *
 * @author Christopher Smith - Initial contribution
 */
public class AreaStatus extends AbstractMessageBody {
    @SerializedName("href")
    public String href; // /area/<id>/status
    @SerializedName("OccupancyStatus")
    public String occupancyStatus; // Occupied, Unoccupied or Unknown; missing when the area has no sensors

    public int getArea() {
        return hrefNumber(Area.AREA_HREF_PATTERN, href);
    }
}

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
package org.openhab.binding.ecovacs.internal.api.impl.dto.response.deviceapi.json;

import java.util.ArrayList;
import java.util.List;

import org.openhab.binding.ecovacs.internal.api.model.MapPoint;
import org.openhab.binding.ecovacs.internal.api.model.MapTrace;
import org.openhab.binding.ecovacs.internal.api.util.CompressedMapData;
import org.openhab.binding.ecovacs.internal.api.util.DataParsingException;

import com.google.gson.annotations.SerializedName;

/**
 * Report of getMapTrace / onMapTrace.
 *
 * The compressed trace value contains 5 bytes per point: x and y as little endian 16 bit values in units of 10 mm,
 * and a flag byte whose highest bit is set if the robot did not drive to this point from the previous one.
 *
 * @author Andreas Rothstein - Initial contribution
 */
public class MapTraceReport {
    private static final int POINT_SIZE = 5;
    private static final int UNIT_MM = 10;

    @SerializedName("tid")
    public String traceId;
    @SerializedName("traceStart")
    public int start;
    @SerializedName("totalCount")
    public int total;
    @SerializedName("traceValue")
    public String value;

    public MapTrace toTrace() throws DataParsingException {
        if (start < 0) {
            throw new DataParsingException("Invalid map trace offset: " + start);
        }
        List<MapTrace.Point> points = new ArrayList<>();
        if (value != null && !value.isEmpty()) {
            byte[] data = CompressedMapData.decode(value);
            for (int i = 0; i + POINT_SIZE <= data.length; i += POINT_SIZE) {
                int x = (short) ((data[i] & 0xff) | (data[i + 1] << 8));
                int y = (short) ((data[i + 2] & 0xff) | (data[i + 3] << 8));
                boolean connected = (data[i + 4] & 0x80) == 0;
                points.add(new MapTrace.Point(new MapPoint(x * UNIT_MM, y * UNIT_MM), connected));
            }
        }
        return new MapTrace(traceId != null ? traceId : "", start, total, points);
    }
}

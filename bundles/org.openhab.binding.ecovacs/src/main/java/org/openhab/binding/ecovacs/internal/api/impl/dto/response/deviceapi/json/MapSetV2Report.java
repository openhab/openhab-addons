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

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import org.openhab.binding.ecovacs.internal.api.model.MapPoint;
import org.openhab.binding.ecovacs.internal.api.model.MapRoom;
import org.openhab.binding.ecovacs.internal.api.util.CompressedMapData;
import org.openhab.binding.ecovacs.internal.api.util.DataParsingException;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;
import com.google.gson.annotations.SerializedName;

/**
 * Report of getMapSet_V2.
 *
 * The compressed subsets contain one list per entry. For rooms (type {@code ar}), the list contains id, name, icon, two
 * unknown values, center x, center y, ... For virtual walls (type {@code vw}), it contains id, shape and the x and y
 * values of two (line) or four (rectangle) points.
 *
 * @author Andreas Rothstein - Initial contribution
 */
public class MapSetV2Report {
    @SerializedName("mid")
    public String mapId;
    @SerializedName("subsets")
    public String subsets;

    public List<MapRoom> toRooms(Gson gson) throws DataParsingException {
        List<MapRoom> rooms = new ArrayList<>();
        for (String[] room : decodeSubsets(gson)) {
            if (room != null && room.length >= 7) {
                rooms.add(new MapRoom(room[0], room[1], parsePoint(room, 5)));
            }
        }
        return rooms;
    }

    public List<List<MapPoint>> toVirtualWalls(Gson gson) throws DataParsingException {
        List<List<MapPoint>> walls = new ArrayList<>();
        for (String[] wall : decodeSubsets(gson)) {
            if (wall == null) {
                continue;
            }
            List<MapPoint> points = new ArrayList<>();
            for (int i = 2; i + 1 < wall.length; i += 2) {
                points.add(parsePoint(wall, i));
            }
            if (points.size() >= 2) {
                walls.add(points);
            }
        }
        return walls;
    }

    private String[][] decodeSubsets(Gson gson) throws DataParsingException {
        if (subsets == null) {
            throw new DataParsingException("Map set without subsets");
        }
        String json = new String(CompressedMapData.decode(subsets), StandardCharsets.UTF_8);
        try {
            String[][] result = gson.fromJson(json, String[][].class);
            return result != null ? result : new String[0][];
        } catch (JsonParseException e) {
            throw new DataParsingException(e);
        }
    }

    private static MapPoint parsePoint(String[] values, int index) throws DataParsingException {
        try {
            return new MapPoint((int) Math.round(Double.parseDouble(values[index])),
                    (int) Math.round(Double.parseDouble(values[index + 1])));
        } catch (NumberFormatException e) {
            throw new DataParsingException(e);
        }
    }
}

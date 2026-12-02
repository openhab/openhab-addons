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

import org.openhab.binding.ecovacs.internal.api.model.MapLayout;
import org.openhab.binding.ecovacs.internal.api.model.MapPoint;
import org.openhab.binding.ecovacs.internal.api.util.CompressedMapData;
import org.openhab.binding.ecovacs.internal.api.util.DataParsingException;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;
import com.google.gson.annotations.SerializedName;

/**
 * Report of getMapInfo_V2 / onMapInfo_V2.
 *
 * The compressed info contains a list of layers. Each layer is a list whose first element is the layer type, followed
 * by one entry per room in the form {@code roomId;x,y;x,y;...}. Points of the wall layer may carry a third value,
 * where {@code 3-1-0} means there's no wall between the previous point and this one.
 *
 * @author Andreas Rothstein - Initial contribution
 */
public class MapInfoReport {
    private static final String LAYER_WALLS = "1";
    private static final String LAYER_ROOMS = "2";
    private static final String LAYER_FLOOR = "6";
    private static final String NO_WALL = "3-1-0";

    @SerializedName("mid")
    public String mapId;
    @SerializedName("info")
    public String info;

    public MapLayout toLayout(Gson gson) throws DataParsingException {
        if (info == null) {
            throw new DataParsingException("Map info without outline data");
        }
        String json = new String(CompressedMapData.decode(info), StandardCharsets.UTF_8);
        String[][] layers;
        try {
            layers = gson.fromJson(json, String[][].class);
        } catch (JsonParseException e) {
            throw new DataParsingException(e);
        }
        if (layers == null) {
            throw new DataParsingException("Map info without outline data");
        }
        List<MapLayout.Area> rooms = List.of();
        List<MapLayout.Area> floor = List.of();
        List<List<MapPoint>> walls = new ArrayList<>();
        for (String[] layer : layers) {
            if (layer == null || layer.length == 0) {
                continue;
            }
            switch (layer[0]) {
                case LAYER_WALLS -> {
                    for (int i = 1; i < layer.length; i++) {
                        walls.addAll(parseWalls(layer[i]));
                    }
                }
                case LAYER_ROOMS -> rooms = parseAreas(layer);
                case LAYER_FLOOR -> floor = parseAreas(layer);
                default -> {
                }
            }
        }
        if (rooms.isEmpty() && walls.isEmpty()) {
            throw new DataParsingException("Map info contains no outline");
        }
        return new MapLayout(rooms, floor, walls);
    }

    private static List<MapLayout.Area> parseAreas(String[] layer) throws DataParsingException {
        List<MapLayout.Area> areas = new ArrayList<>();
        for (int i = 1; i < layer.length; i++) {
            String[] parts = layer[i].split(";");
            List<MapPoint> points = new ArrayList<>();
            for (int p = 1; p < parts.length; p++) {
                points.add(parsePoint(parts[p].split(",")));
            }
            if (points.size() >= 3) {
                areas.add(new MapLayout.Area(parts[0], points));
            }
        }
        return areas;
    }

    private static List<List<MapPoint>> parseWalls(String entry) throws DataParsingException {
        String[] parts = entry.split(";");
        List<List<MapPoint>> lines = new ArrayList<>();
        List<MapPoint> line = new ArrayList<>();
        boolean closed = true;
        for (int p = 1; p < parts.length; p++) {
            String[] values = parts[p].split(",");
            boolean connected = values.length < 3 || !NO_WALL.equals(values[2]);
            if (p == 1) {
                // the first point says whether the wall continues from the last point back to the first one
                closed = connected;
            } else if (!connected) {
                addLine(lines, line);
                line = new ArrayList<>();
            }
            line.add(parsePoint(values));
        }
        if (closed && !line.isEmpty() && parts.length > 1) {
            line.add(parsePoint(parts[1].split(",")));
        }
        addLine(lines, line);
        return lines;
    }

    private static void addLine(List<List<MapPoint>> lines, List<MapPoint> line) {
        if (line.size() >= 2) {
            lines.add(line);
        }
    }

    private static MapPoint parsePoint(String[] values) throws DataParsingException {
        if (values.length < 2) {
            throw new DataParsingException("Invalid map point");
        }
        try {
            return new MapPoint((int) Math.round(Double.parseDouble(values[0])),
                    (int) Math.round(Double.parseDouble(values[1])));
        } catch (NumberFormatException e) {
            throw new DataParsingException(e);
        }
    }
}

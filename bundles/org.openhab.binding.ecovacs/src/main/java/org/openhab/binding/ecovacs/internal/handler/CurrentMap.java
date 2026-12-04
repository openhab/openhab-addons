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
package org.openhab.binding.ecovacs.internal.handler;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.ecovacs.internal.api.EcovacsApiException;
import org.openhab.binding.ecovacs.internal.api.EcovacsDevice;
import org.openhab.binding.ecovacs.internal.api.commands.GetActiveMapIdCommand;
import org.openhab.binding.ecovacs.internal.api.commands.GetMapLayoutCommand;
import org.openhab.binding.ecovacs.internal.api.commands.GetMapPositionsCommand;
import org.openhab.binding.ecovacs.internal.api.commands.GetMapRoomsCommand;
import org.openhab.binding.ecovacs.internal.api.commands.GetMapTraceCommand;
import org.openhab.binding.ecovacs.internal.api.commands.GetVirtualWallsCommand;
import org.openhab.binding.ecovacs.internal.api.model.MapPoint;
import org.openhab.binding.ecovacs.internal.api.model.MapPositions;
import org.openhab.binding.ecovacs.internal.api.model.MapRoom;
import org.openhab.binding.ecovacs.internal.api.model.MapTrace;
import org.openhab.binding.ecovacs.internal.util.MapRenderer;

/**
 * Keeps the data of the active map and renders it.
 *
 * @author Andreas Rothstein - Initial contribution
 */
@NonNullByDefault
class CurrentMap {
    private @Nullable MapRenderer renderer;
    private List<MapRoom> rooms = List.of();
    private List<List<MapPoint>> virtualWalls = List.of();
    private MapPositions positions = new MapPositions(null, null);
    private String traceId = "";
    private final List<MapTrace.Point> trace = new ArrayList<>();

    /**
     * Fetches the active map from the device. Of the trace, only the first part and the unknown parts are fetched.
     */
    void refresh(EcovacsDevice device) throws EcovacsApiException, InterruptedException {
        String mapId = device.sendCommand(new GetActiveMapIdCommand());
        MapRenderer renderer = new MapRenderer(device.sendCommand(new GetMapLayoutCommand(mapId)));
        List<MapRoom> rooms = device.sendCommand(new GetMapRoomsCommand(mapId));
        List<List<MapPoint>> virtualWalls = device.sendCommand(new GetVirtualWallsCommand(mapId));
        MapPositions positions = device.sendCommand(new GetMapPositionsCommand());
        synchronized (this) {
            this.renderer = renderer;
            this.rooms = rooms;
            this.virtualWalls = virtualWalls;
            this.positions = positions;
        }
        MapTrace first = device.sendCommand(new GetMapTraceCommand(0));
        if (!isKnownTrace(first.traceId()) || traceLength() < first.points().size()) {
            addTrace(first);
        }
        while (traceLength() < first.total()) {
            if (!addTrace(device.sendCommand(new GetMapTraceCommand(traceLength())))) {
                break;
            }
        }
    }

    synchronized void setPositions(MapPositions positions) {
        this.positions = positions;
    }

    /**
     * Adds a part of the trace. Points it overlaps are replaced, points after it are kept. A part from another cleaning
     * run replaces the known trace.
     *
     * @return whether the part was added
     */
    synchronized boolean addTrace(MapTrace part) {
        if (!part.traceId().equals(traceId)) {
            traceId = part.traceId();
            trace.clear();
        }
        if (part.start() > trace.size() || part.points().isEmpty()) {
            return false;
        }
        int overlap = Math.min(trace.size() - part.start(), part.points().size());
        trace.subList(part.start(), part.start() + overlap).clear();
        trace.addAll(part.start(), part.points());
        return true;
    }

    synchronized byte @Nullable [] render() throws IOException {
        MapRenderer renderer = this.renderer;
        return renderer != null ? renderer.render(rooms, virtualWalls, positions, trace) : null;
    }

    synchronized int traceLength() {
        return trace.size();
    }

    private synchronized boolean isKnownTrace(String id) {
        return traceId.equals(id);
    }
}

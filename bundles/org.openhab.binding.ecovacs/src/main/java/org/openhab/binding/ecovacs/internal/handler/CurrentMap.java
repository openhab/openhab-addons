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
import java.util.Objects;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.ecovacs.internal.api.EcovacsApiException;
import org.openhab.binding.ecovacs.internal.api.EcovacsDevice;
import org.openhab.binding.ecovacs.internal.api.commands.GetMapLayoutCommand;
import org.openhab.binding.ecovacs.internal.api.commands.GetMapPositionsCommand;
import org.openhab.binding.ecovacs.internal.api.commands.GetMapRoomsCommand;
import org.openhab.binding.ecovacs.internal.api.commands.GetMapTraceCommand;
import org.openhab.binding.ecovacs.internal.api.commands.GetSavedMapsCommand;
import org.openhab.binding.ecovacs.internal.api.commands.GetVirtualWallsCommand;
import org.openhab.binding.ecovacs.internal.api.model.MapPoint;
import org.openhab.binding.ecovacs.internal.api.model.MapPositions;
import org.openhab.binding.ecovacs.internal.api.model.MapRoom;
import org.openhab.binding.ecovacs.internal.api.model.MapTrace;
import org.openhab.binding.ecovacs.internal.api.model.SavedMap;
import org.openhab.binding.ecovacs.internal.util.MapRenderer;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

/**
 * Keeps the data of the active map and renders it.
 *
 * @author Andreas Rothstein - Initial contribution
 */
@NonNullByDefault
class CurrentMap {
    private List<SavedMap> savedMaps = List.of();
    // counts the saved maps received from the device, to tell whether a refresh received them
    private long savedMapsRevision;
    private String mapId = "";
    private final Object refreshLock = new Object();
    private @Nullable MapRenderer renderer;
    private List<MapRoom> rooms = List.of();
    private List<List<MapPoint>> virtualWalls = List.of();
    private MapPositions positions = new MapPositions(null, null);
    private String traceId = "";
    private final List<MapTrace.Point> trace = new ArrayList<>();

    /**
     * Receives the refreshed map data to publish.
     */
    interface Publisher {
        /**
         * @param rooms the description of the rooms, or null if there is no map
         */
        void publishRooms(@Nullable String rooms);

        /**
         * Publishes the image, which may be rendered from this map.
         */
        void publishImage();

        /**
         * @param savedMaps the saved maps reported by the device, one of them the active map
         */
        void publishSavedMaps(List<SavedMap> savedMaps);
    }

    /**
     * Fetches the map and publishes it. Overlapping refreshes are serialized including their publication, so that an
     * older refresh can't publish the rooms of the previous map after a newer one, e.g. after switching the map.
     *
     * @param withPositions whether to fetch the positions and the trace and to publish the image
     */
    void refresh(EcovacsDevice device, boolean withPositions, Publisher publisher)
            throws EcovacsApiException, InterruptedException {
        synchronized (refreshLock) {
            long previousSavedMapsRevision = savedMapsRevision();
            boolean savedMapsPublished = false;
            try {
                boolean hasActiveMap = refreshLayout(device);
                // the active map is published together with its first image and rooms
                publisher.publishSavedMaps(savedMaps());
                savedMapsPublished = true;
                if (!hasActiveMap) {
                    publisher.publishRooms(null);
                    publisher.publishImage();
                    return;
                }
                // the rooms don't depend on the positions and the trace, which are only needed for the image
                publisher.publishRooms(describeRooms());
                if (withPositions) {
                    // publish the image of the map together with its rooms, e.g. after switching the floor, and
                    // update it once the positions and the trace are fetched
                    publisher.publishImage();
                    refreshPositions(device);
                    publisher.publishImage();
                }
            } catch (EcovacsApiException e) {
                // a failed layout of another map still commits the saved maps, which name the new active map; if this
                // refresh didn't receive any, the saved maps published before stay
                if (!savedMapsPublished && savedMapsRevision() != previousSavedMapsRevision) {
                    publisher.publishSavedMaps(savedMaps());
                }
                if (!hasLayout()) {
                    publisher.publishRooms(null);
                }
                // e.g. the positions failed after loading the map of another floor
                publisher.publishImage();
                throw e;
            }
        }
    }

    @FunctionalInterface
    interface TraceSource {
        MapTrace fetch(int start) throws EcovacsApiException, InterruptedException;
    }

    /**
     * Fetches the outlines, rooms and virtual walls of the active map from the device. Without an active map, the data
     * of the previous one is dropped. If the device switched to another map whose data can't be fetched, the data of
     * the previous map is dropped as well, so that its rooms can't be mistaken for those of the new one.
     *
     * @return whether the device has an active map
     * @throws EcovacsApiException if the device rejects the query of its saved maps, which keeps the known data
     */
    boolean refreshLayout(EcovacsDevice device) throws EcovacsApiException, InterruptedException {
        // overlapping polls must not commit an older map after a newer one, e.g. after switching the map
        synchronized (refreshLock) {
            List<SavedMap> savedMaps = Objects.requireNonNull(device.sendCommand(new GetSavedMapsCommand())
                    .orElseThrow(() -> new EcovacsApiException("Saved maps query was rejected")));
            SavedMap activeMap = savedMaps.stream().filter(SavedMap::active).findFirst().orElse(null);
            if (activeMap == null) {
                synchronized (this) {
                    this.savedMaps = savedMaps;
                    savedMapsRevision++;
                    clearMapData();
                }
                return false;
            }
            String mapId = activeMap.id();
            final MapRenderer renderer;
            final List<MapRoom> rooms;
            final List<List<MapPoint>> virtualWalls;
            try {
                renderer = new MapRenderer(device.sendCommand(new GetMapLayoutCommand(mapId)), activeMap.angle());
                rooms = device.sendCommand(new GetMapRoomsCommand(mapId));
                virtualWalls = device.sendCommand(new GetVirtualWallsCommand(mapId));
            } catch (EcovacsApiException e) {
                synchronized (this) {
                    this.savedMaps = savedMaps;
                    savedMapsRevision++;
                    if (!mapId.equals(this.mapId)) {
                        clearMapData();
                    }
                }
                throw e;
            }
            synchronized (this) {
                if (!mapId.equals(this.mapId)) {
                    // positions and trace belong to the previous map
                    clearMapData();
                }
                this.savedMaps = savedMaps;
                savedMapsRevision++;
                this.mapId = mapId;
                this.renderer = renderer;
                this.rooms = rooms;
                this.virtualWalls = virtualWalls;
            }
            return true;
        }
    }

    private synchronized void clearMapData() {
        mapId = "";
        renderer = null;
        rooms = List.of();
        virtualWalls = List.of();
        positions = new MapPositions(null, null);
        traceId = "";
        trace.clear();
    }

    private synchronized long savedMapsRevision() {
        return savedMapsRevision;
    }

    synchronized boolean hasLayout() {
        return renderer != null;
    }

    /**
     * Fetches the positions on the map and the trace of the cleaning run from the device.
     */
    void refreshPositions(EcovacsDevice device) throws EcovacsApiException, InterruptedException {
        setPositions(device.sendCommand(new GetMapPositionsCommand()));
        fetchTrace(start -> device.sendCommand(new GetMapTraceCommand(start)));
    }

    /**
     * Fetches the first part of the trace and the parts after the known points. A part is dropped if the device
     * reported another cleaning run while it was requested.
     */
    void fetchTrace(TraceSource source) throws EcovacsApiException, InterruptedException {
        String requestedId = traceId();
        MapTrace first = source.fetch(0);
        if (!first.traceId().equals(requestedId) || traceLength() < first.points().size()) {
            addRequestedTrace(first, requestedId);
        }
        int length = traceLength();
        while (length < first.total() && first.traceId().equals(traceId())) {
            addRequestedTrace(source.fetch(length), first.traceId());
            int newLength = traceLength();
            if (newLength <= length) {
                // the part didn't add new points, stop instead of requesting it again
                break;
            }
            length = newLength;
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
        if (part.traceId().isEmpty() && part.points().isEmpty()) {
            return false;
        }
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

    private synchronized void addRequestedTrace(MapTrace part, String requestedId) {
        if (traceId.equals(requestedId)) {
            addTrace(part);
        }
    }

    /**
     * Describes the rooms of the map as JSON array. Each room has the letter used by the spotArea command as ID, its
     * name, and its center and outline in percent of the width and height of the rendered image.
     */
    synchronized @Nullable String describeRooms() {
        MapRenderer renderer = this.renderer;
        if (renderer == null) {
            return null;
        }
        JsonArray result = new JsonArray();
        for (MapRoom room : rooms) {
            String letter = toRoomLetter(room.id());
            if (letter == null) {
                continue;
            }
            JsonArray outline = new JsonArray();
            renderer.getLayout().rooms().stream().filter(area -> area.roomId().equals(room.id())).findFirst()
                    .ifPresent(area -> area.points().forEach(p -> outline.add(toJson(renderer.toImagePercent(p)))));
            JsonObject entry = new JsonObject();
            entry.addProperty("id", letter);
            entry.addProperty("name", room.name());
            entry.add("center", toJson(renderer.toImagePercent(room.center())));
            entry.add("outline", outline);
            result.add(entry);
        }
        return result.toString();
    }

    private static @Nullable String toRoomLetter(String roomId) {
        try {
            int index = Integer.parseInt(roomId);
            return index >= 0 && index < 26 ? String.valueOf((char) ('A' + index)) : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static JsonArray toJson(double[] point) {
        JsonArray result = new JsonArray();
        result.add(point[0]);
        result.add(point[1]);
        return result;
    }

    synchronized byte @Nullable [] render() throws IOException {
        MapRenderer renderer = this.renderer;
        return renderer != null ? renderer.render(rooms, virtualWalls, positions, trace) : null;
    }

    synchronized List<SavedMap> savedMaps() {
        return savedMaps;
    }

    synchronized int traceLength() {
        return trace.size();
    }

    synchronized String traceId() {
        return traceId;
    }
}

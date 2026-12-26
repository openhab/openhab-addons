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

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.Test;
import org.openhab.binding.ecovacs.internal.api.EcovacsApiException;
import org.openhab.binding.ecovacs.internal.api.EcovacsDevice;
import org.openhab.binding.ecovacs.internal.api.commands.GetMapLayoutCommand;
import org.openhab.binding.ecovacs.internal.api.commands.GetMapPositionsCommand;
import org.openhab.binding.ecovacs.internal.api.commands.GetMapRoomsCommand;
import org.openhab.binding.ecovacs.internal.api.commands.GetMapTraceCommand;
import org.openhab.binding.ecovacs.internal.api.commands.GetSavedMapsCommand;
import org.openhab.binding.ecovacs.internal.api.commands.GetVirtualWallsCommand;
import org.openhab.binding.ecovacs.internal.api.model.MapLayout;
import org.openhab.binding.ecovacs.internal.api.model.MapPoint;
import org.openhab.binding.ecovacs.internal.api.model.MapPositions;
import org.openhab.binding.ecovacs.internal.api.model.MapRoom;
import org.openhab.binding.ecovacs.internal.api.model.MapTrace;
import org.openhab.binding.ecovacs.internal.api.model.SavedMap;

/**
 * @author Andreas Rothstein - Initial contribution
 */
@NonNullByDefault
class CurrentMapTest {

    @Test
    void describesRoomsWithoutPositionsAndTrace() throws Exception {
        List<MapPoint> outline = List.of(new MapPoint(0, 0), new MapPoint(2000, 0), new MapPoint(2000, 1000),
                new MapPoint(0, 1000));
        EcovacsDevice device = mock(EcovacsDevice.class);
        when(device.sendCommand(any(GetSavedMapsCommand.class)))
                .thenReturn(Optional.of(List.of(new SavedMap("1", "Ground floor", true, 0))));
        when(device.sendCommand(any(GetMapLayoutCommand.class)))
                .thenReturn(new MapLayout(List.of(new MapLayout.Area("0", outline)), List.of(), List.of(outline)));
        when(device.sendCommand(any(GetMapRoomsCommand.class)))
                .thenReturn(List.of(new MapRoom("0", "Kitchen", new MapPoint(1000, 500))));
        when(device.sendCommand(any(GetVirtualWallsCommand.class))).thenReturn(List.of());
        when(device.sendCommand(any(GetMapPositionsCommand.class))).thenReturn(new MapPositions(null, null));
        when(device.sendCommand(any(GetMapTraceCommand.class))).thenThrow(new EcovacsApiException("timeout"));
        CurrentMap map = new CurrentMap();

        map.refreshLayout(device);

        assertEquals("[{\"id\":\"A\",\"name\":\"Kitchen\",\"center\":[50.0,50.0],"
                + "\"outline\":[[14.3,77.8],[85.7,77.8],[85.7,22.2],[14.3,22.2]]}]", map.describeRooms());
        verify(device, never()).sendCommand(any(GetMapPositionsCommand.class));
        verify(device, never()).sendCommand(any(GetMapTraceCommand.class));
        // a failing trace request doesn't affect the rooms fetched before
        assertThrows(EcovacsApiException.class, () -> map.refreshPositions(device));
        assertNotNull(map.describeRooms());
    }

    @Test
    void dropsMapWithoutActiveMap() throws Exception {
        List<MapPoint> outline = List.of(new MapPoint(0, 0), new MapPoint(2000, 0), new MapPoint(2000, 1000),
                new MapPoint(0, 1000));
        EcovacsDevice device = mock(EcovacsDevice.class);
        when(device.sendCommand(any(GetSavedMapsCommand.class)))
                .thenReturn(Optional.of(List.of(new SavedMap("1", "Ground floor", true, 0))))
                .thenReturn(Optional.of(List.of(new SavedMap("1", "Ground floor", false, 0))));
        when(device.sendCommand(any(GetMapLayoutCommand.class)))
                .thenReturn(new MapLayout(List.of(new MapLayout.Area("0", outline)), List.of(), List.of(outline)));
        when(device.sendCommand(any(GetMapRoomsCommand.class)))
                .thenReturn(List.of(new MapRoom("0", "Kitchen", new MapPoint(1000, 500))));
        when(device.sendCommand(any(GetVirtualWallsCommand.class))).thenReturn(List.of());
        CurrentMap map = new CurrentMap();
        assertTrue(map.refreshLayout(device));
        map.addTrace(new MapTrace("trace", 0, 1, List.of(new MapTrace.Point(new MapPoint(100, 100), true))));

        assertFalse(map.refreshLayout(device));

        assertNull(map.describeRooms());
        assertNull(map.render());
        assertEquals(0, map.traceLength());
    }

    @Test
    void keepsMapIfSavedMapsAreRejected() throws Exception {
        EcovacsDevice device = deviceWithMap();
        when(device.sendCommand(any(GetSavedMapsCommand.class)))
                .thenReturn(Optional.of(List.of(new SavedMap("1", "Ground floor", true, 0))))
                .thenReturn(Optional.empty());
        CurrentMap map = new CurrentMap();
        assertTrue(map.refreshLayout(device));

        assertThrows(EcovacsApiException.class, () -> map.refreshLayout(device));

        assertNotNull(map.describeRooms());
        assertEquals(List.of(new SavedMap("1", "Ground floor", true, 0)), map.savedMaps());
    }

    @Test
    void dropsPreviousMapIfNewOneCantBeFetched() throws Exception {
        EcovacsDevice device = deviceWithMap();
        List<SavedMap> secondFloor = List.of(new SavedMap("1", "Ground floor", false, 0),
                new SavedMap("2", "First floor", true, 0));
        when(device.sendCommand(any(GetSavedMapsCommand.class)))
                .thenReturn(Optional.of(List.of(new SavedMap("1", "Ground floor", true, 0))))
                .thenReturn(Optional.of(secondFloor));
        CurrentMap map = new CurrentMap();
        assertTrue(map.refreshLayout(device));
        when(device.sendCommand(any(GetMapRoomsCommand.class))).thenThrow(new EcovacsApiException("timeout"));

        assertThrows(EcovacsApiException.class, () -> map.refreshLayout(device));

        assertFalse(map.hasLayout());
        assertNull(map.describeRooms());
        assertEquals(secondFloor, map.savedMaps());
    }

    @Test
    void keepsMapIfItCantBeFetchedAgain() throws Exception {
        EcovacsDevice device = deviceWithMap();
        when(device.sendCommand(any(GetSavedMapsCommand.class)))
                .thenReturn(Optional.of(List.of(new SavedMap("1", "Ground floor", true, 0))));
        CurrentMap map = new CurrentMap();
        assertTrue(map.refreshLayout(device));
        when(device.sendCommand(any(GetMapRoomsCommand.class))).thenThrow(new EcovacsApiException("timeout"));

        assertThrows(EcovacsApiException.class, () -> map.refreshLayout(device));

        assertNotNull(map.describeRooms());
    }

    @Test
    void commitsNewerMapIfRefreshesOverlap() throws Exception {
        EcovacsDevice device = deviceWithMap();
        List<SavedMap> groundFloor = List.of(new SavedMap("1", "Ground floor", true, 0),
                new SavedMap("2", "First floor", false, 0));
        List<SavedMap> firstFloor = List.of(new SavedMap("1", "Ground floor", false, 0),
                new SavedMap("2", "First floor", true, 0));
        when(device.sendCommand(any(GetSavedMapsCommand.class))).thenReturn(Optional.of(groundFloor))
                .thenReturn(Optional.of(firstFloor));
        MapLayout layout = device.sendCommand(new GetMapLayoutCommand("1"));
        CountDownLatch olderLayoutRequested = new CountDownLatch(1);
        CountDownLatch releaseOlderLayout = new CountDownLatch(1);
        AtomicInteger layoutRequests = new AtomicInteger();
        when(device.sendCommand(any(GetMapLayoutCommand.class))).thenAnswer(invocation -> {
            if (layoutRequests.getAndIncrement() == 0) {
                olderLayoutRequested.countDown();
                assertTrue(releaseOlderLayout.await(10, TimeUnit.SECONDS));
            }
            return layout;
        });
        CurrentMap map = new CurrentMap();
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            // the older refresh fetches the ground floor and waits for its layout while the newer one starts
            Future<Boolean> older = executor.submit(() -> map.refreshLayout(device));
            assertTrue(olderLayoutRequested.await(10, TimeUnit.SECONDS));
            Future<Boolean> newer = executor.submit(() -> map.refreshLayout(device));
            releaseOlderLayout.countDown();
            assertTrue(older.get(10, TimeUnit.SECONDS));
            assertTrue(newer.get(10, TimeUnit.SECONDS));
        } finally {
            executor.shutdownNow();
        }

        assertEquals(firstFloor, map.savedMaps());
    }

    @Test
    void publishesNewerRoomsIfRefreshesOverlap() throws Exception {
        EcovacsDevice device = deviceWithMap();
        when(device.sendCommand(any(GetSavedMapsCommand.class)))
                .thenReturn(Optional.of(List.of(new SavedMap("1", "Ground floor", true, 0),
                        new SavedMap("2", "First floor", false, 0))))
                .thenReturn(Optional.of(List.of(new SavedMap("1", "Ground floor", false, 0),
                        new SavedMap("2", "First floor", true, 0))));
        when(device.sendCommand(any(GetMapRoomsCommand.class)))
                .thenReturn(List.of(new MapRoom("0", "Kitchen", new MapPoint(1000, 500))))
                .thenReturn(List.of(new MapRoom("0", "Bedroom", new MapPoint(1000, 500))));
        CountDownLatch olderRoomsPublishing = new CountDownLatch(1);
        CountDownLatch releaseOlderRooms = new CountDownLatch(1);
        List<@Nullable String> publishedRooms = new CopyOnWriteArrayList<>();
        CurrentMap.Publisher publisher = new CurrentMap.Publisher() {
            @Override
            public void publishRooms(@Nullable String rooms) {
                if (publishedRooms.isEmpty() && olderRoomsPublishing.getCount() > 0) {
                    // the older refresh is about to publish the rooms of the ground floor
                    olderRoomsPublishing.countDown();
                    try {
                        assertTrue(releaseOlderRooms.await(10, TimeUnit.SECONDS));
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }
                publishedRooms.add(rooms);
            }

            @Override
            public void publishImage() {
            }

            @Override
            public void publishSavedMaps(List<SavedMap> savedMaps) {
            }
        };
        CurrentMap map = new CurrentMap();
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<?> older = executor.submit(() -> {
                map.refresh(device, false, publisher);
                return null;
            });
            assertTrue(olderRoomsPublishing.await(10, TimeUnit.SECONDS));
            Future<?> newer = executor.submit(() -> {
                map.refresh(device, false, publisher);
                return null;
            });
            releaseOlderRooms.countDown();
            older.get(10, TimeUnit.SECONDS);
            newer.get(10, TimeUnit.SECONDS);
        } finally {
            executor.shutdownNow();
        }

        assertEquals(2, publishedRooms.size());
        assertTrue(Objects.requireNonNull(publishedRooms.get(1)).contains("Bedroom"));
    }

    @Test
    void publishesActiveMapImageAndRoomsBeforeFetchingPositions() throws Exception {
        EcovacsDevice device = deviceWithMap();
        when(device.sendCommand(any(GetSavedMapsCommand.class)))
                .thenReturn(Optional.of(List.of(new SavedMap("1", "Ground floor", true, 0))));
        List<String> events = new CopyOnWriteArrayList<>();
        when(device.sendCommand(any(GetMapPositionsCommand.class))).thenAnswer(invocation -> {
            events.add("positions");
            return new MapPositions(null, null);
        });
        when(device.sendCommand(any(GetMapTraceCommand.class))).thenReturn(new MapTrace("trace", 0, 0, List.of()));
        CurrentMap map = new CurrentMap();

        map.refresh(device, true, new CurrentMap.Publisher() {
            @Override
            public void publishRooms(@Nullable String rooms) {
                events.add("rooms");
            }

            @Override
            public void publishImage() {
                events.add("image");
            }

            @Override
            public void publishSavedMaps(List<SavedMap> savedMaps) {
                events.add("saved maps");
            }
        });

        assertEquals(List.of("saved maps", "rooms", "image", "positions", "image"), events);
    }

    @Test
    void keepsPublishedSavedMapsIfRefreshDoesNotReceiveThem() throws Exception {
        EcovacsDevice device = deviceWithMap();
        when(device.sendCommand(any(GetSavedMapsCommand.class))).thenThrow(new EcovacsApiException("timeout"));
        List<List<SavedMap>> publishedSavedMaps = new CopyOnWriteArrayList<>();
        CurrentMap map = new CurrentMap();

        assertThrows(EcovacsApiException.class, () -> map.refresh(device, true, new CurrentMap.Publisher() {
            @Override
            public void publishRooms(@Nullable String rooms) {
            }

            @Override
            public void publishImage() {
            }

            @Override
            public void publishSavedMaps(List<SavedMap> savedMaps) {
                publishedSavedMaps.add(savedMaps);
            }
        }));

        assertEquals(List.of(), publishedSavedMaps);
    }

    private static EcovacsDevice deviceWithMap() throws Exception {
        List<MapPoint> outline = List.of(new MapPoint(0, 0), new MapPoint(2000, 0), new MapPoint(2000, 1000),
                new MapPoint(0, 1000));
        EcovacsDevice device = mock(EcovacsDevice.class);
        when(device.sendCommand(any(GetMapLayoutCommand.class)))
                .thenReturn(new MapLayout(List.of(new MapLayout.Area("0", outline)), List.of(), List.of(outline)));
        when(device.sendCommand(any(GetMapRoomsCommand.class)))
                .thenReturn(List.of(new MapRoom("0", "Kitchen", new MapPoint(1000, 500))));
        when(device.sendCommand(any(GetVirtualWallsCommand.class))).thenReturn(List.of());
        return device;
    }

    @Test
    void appendsAndReplacesTraceParts() {
        CurrentMap map = new CurrentMap();

        assertTrue(map.addTrace(trace("a", 0, 1, 2)));
        assertTrue(map.addTrace(trace("a", 2, 3)));
        // overlapping part replaces the overlapped points
        assertTrue(map.addTrace(trace("a", 1, 4, 5)));
        assertEquals(3, map.traceLength());
        assertTrue(map.addTrace(trace("a", 3, 6, 7)));
        // a shorter part in the middle keeps the points after it
        assertTrue(map.addTrace(trace("a", 1, 8)));
        assertEquals(5, map.traceLength());
        // a part after a gap is ignored
        assertFalse(map.addTrace(trace("a", 6, 9)));
        assertEquals(5, map.traceLength());
        // a part of another cleaning run replaces the trace
        assertTrue(map.addTrace(trace("b", 0, 7)));
        assertEquals(1, map.traceLength());
    }

    @Test
    void keepsTraceOnEmptyReply() {
        CurrentMap map = new CurrentMap();
        map.addTrace(trace("a", 0, 1, 2));

        // a request outside of the trace is answered with an empty part without trace ID
        assertFalse(map.addTrace(new MapTrace("", 5, 0, List.of())));

        assertEquals("a", map.traceId());
        assertEquals(2, map.traceLength());
    }

    @Test
    void dropsRequestedPartOfOlderRun() throws Exception {
        CurrentMap map = new CurrentMap();
        map.addTrace(trace("a", 0, 1, 2));

        // the device reports run b while the part of run a is requested
        map.fetchTrace(start -> {
            if (start == 0) {
                map.addTrace(trace("b", 0, 3));
            }
            return trace("a", start, 1, 2, 4);
        });

        assertEquals("b", map.traceId());
        assertEquals(1, map.traceLength());
    }

    @Test
    void stopsWhenPartsDontAddPoints() throws Exception {
        CurrentMap map = new CurrentMap();
        AtomicInteger requests = new AtomicInteger();

        // the device keeps sending the same part of a longer trace
        map.fetchTrace(start -> {
            requests.incrementAndGet();
            return trace("a", 0, 1, 2);
        });

        assertEquals(2, map.traceLength());
        assertEquals(2, requests.get());
    }

    private static MapTrace trace(String id, int start, int... xs) {
        List<MapTrace.Point> points = Arrays.stream(xs).mapToObj(x -> new MapTrace.Point(new MapPoint(x, 0), true))
                .toList();
        return new MapTrace(id, start, 100, points);
    }
}

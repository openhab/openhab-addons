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
import java.util.concurrent.atomic.AtomicInteger;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.ecovacs.internal.api.EcovacsApiException;
import org.openhab.binding.ecovacs.internal.api.EcovacsDevice;
import org.openhab.binding.ecovacs.internal.api.commands.GetMapLayoutCommand;
import org.openhab.binding.ecovacs.internal.api.commands.GetMapPositionsCommand;
import org.openhab.binding.ecovacs.internal.api.commands.GetMapRoomsCommand;
import org.openhab.binding.ecovacs.internal.api.commands.GetMapTraceCommand;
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
    private static final SavedMap GROUND_FLOOR = new SavedMap("1", "Ground floor", true, 0);
    private static final SavedMap FIRST_FLOOR = new SavedMap("2", "First floor", true, 0);

    @Test
    void describesRoomsWithoutPositionsAndTrace() throws Exception {
        EcovacsDevice device = deviceWithMap();
        when(device.sendCommand(any(GetMapPositionsCommand.class))).thenReturn(new MapPositions(null, null));
        when(device.sendCommand(any(GetMapTraceCommand.class))).thenThrow(new EcovacsApiException("timeout"));
        CurrentMap map = new CurrentMap();

        map.refreshLayout(device, GROUND_FLOOR);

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
        EcovacsDevice device = deviceWithMap();
        CurrentMap map = new CurrentMap();
        map.refreshLayout(device, GROUND_FLOOR);
        map.addTrace(trace("a", 0, 1));

        map.refreshLayout(device, null);

        assertNull(map.describeRooms());
        assertNull(map.render());
        assertEquals(0, map.traceLength());
    }

    @Test
    void keepsPreviousMapWhileFetchingNewOne() throws Exception {
        EcovacsDevice device = deviceWithMap();
        CurrentMap map = new CurrentMap();
        map.refreshLayout(device, GROUND_FLOOR);
        when(device.sendCommand(any(GetMapRoomsCommand.class))).thenAnswer(invocation -> {
            // the image is also rendered when the device reports a position meanwhile
            assertNotNull(map.render());
            return List.of(new MapRoom("0", "Bedroom", new MapPoint(1000, 500)));
        });

        map.refreshLayout(device, FIRST_FLOOR);

        assertTrue(String.valueOf(map.describeRooms()).contains("Bedroom"));
    }

    @Test
    void dropsPreviousMapIfNewOneCantBeFetched() throws Exception {
        EcovacsDevice device = deviceWithMap();
        CurrentMap map = new CurrentMap();
        map.refreshLayout(device, GROUND_FLOOR);
        when(device.sendCommand(any(GetMapRoomsCommand.class))).thenThrow(new EcovacsApiException("timeout"));

        assertThrows(EcovacsApiException.class, () -> map.refreshLayout(device, FIRST_FLOOR));

        assertNull(map.describeRooms());
        assertNull(map.render());
    }

    @Test
    void keepsMapIfItCantBeFetchedAgain() throws Exception {
        EcovacsDevice device = deviceWithMap();
        CurrentMap map = new CurrentMap();
        map.refreshLayout(device, GROUND_FLOOR);
        when(device.sendCommand(any(GetMapRoomsCommand.class))).thenThrow(new EcovacsApiException("timeout"));

        assertThrows(EcovacsApiException.class, () -> map.refreshLayout(device, GROUND_FLOOR));

        assertNotNull(map.describeRooms());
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

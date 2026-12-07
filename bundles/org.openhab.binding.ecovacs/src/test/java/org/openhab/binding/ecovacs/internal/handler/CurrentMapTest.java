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

import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.ecovacs.internal.api.model.MapPoint;
import org.openhab.binding.ecovacs.internal.api.model.MapTrace;

/**
 * @author Andreas Rothstein - Initial contribution
 */
@NonNullByDefault
class CurrentMapTest {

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

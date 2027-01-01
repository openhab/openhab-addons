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

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.ecovacs.internal.api.model.MapLayout;
import org.openhab.binding.ecovacs.internal.api.model.MapPoint;
import org.openhab.binding.ecovacs.internal.api.model.MapPositions;
import org.openhab.binding.ecovacs.internal.api.model.MapRoom;
import org.openhab.binding.ecovacs.internal.api.model.MapTrace;
import org.openhab.binding.ecovacs.internal.api.model.SavedMap;
import org.openhab.binding.ecovacs.internal.api.util.DataParsingException;

import com.google.gson.Gson;

/**
 * @author Andreas Rothstein - Initial contribution
 */
@NonNullByDefault
class MapReportsTest {
    private final Gson gson = new Gson();

    @Test
    void parsesMapLayout() throws DataParsingException {
        MapInfoReport report = new MapInfoReport();
        // walls: room 0 has a door between (3000,0) and (3000,2000); rooms 0 and 1; floor of room 0; empty layer 5
        report.info = "KLUv/SDV/QIAdANbWyIxIiwiMDswLDA7MzAwMjAwMCwzLTEtMjAwMCwxNTIwMCJdLFsiMjYxMDA7Mjk5MDk1Il1dDwB9yMJn"
                + "hlmnBRMMLuEJA1G44AqrYGVGJQHYO4rYUvF8BklFAQM=";

        MapLayout layout = report.toLayout(gson);

        assertEquals(2, layout.rooms().size());
        assertEquals("1", layout.rooms().get(1).roomId());
        assertEquals(4, layout.rooms().get(1).points().size());
        assertEquals(1, layout.floor().size());
        assertEquals(new MapPoint(100, 100), layout.floor().get(0).points().get(0));
        assertEquals(List.of(List.of(p(0, 0), p(3000, 0)), List.of(p(3000, 2000), p(0, 2000), p(0, 0)),
                List.of(p(3000, 0), p(5000, 0), p(5000, 2000), p(3000, 2000), p(3000, 0))), layout.walls());
    }

    @Test
    void parsesSavedMaps() {
        // as reported by a Deebot X12S, with unused map slots
        String json = """
                {"enable":1,"info":[
                {"angle":0,"built":0,"index":3,"mid":"0","name":"","using":0},
                {"angle":0,"built":1,"index":0,"mid":"303436921","name":"Ground floor","using":1},
                {"angle":270,"built":1,"index":1,"mid":"713895165","name":"First floor","using":0}]}
                """;

        CachedMapInfoReport report = gson.fromJson(json, CachedMapInfoReport.class);

        assertEquals(List.of(new SavedMap("303436921", "Ground floor", true, 0),
                new SavedMap("713895165", "First floor", false, 270)), report.toSavedMaps());
    }

    @Test
    void keepsMapInUseWithoutBuiltFlag() {
        String json = """
                {"info":[{"index":0,"mid":"303436921","name":"Ground floor","using":1},
                {"index":1,"mid":"713895165","name":"First floor","using":0}]}
                """;

        CachedMapInfoReport report = gson.fromJson(json, CachedMapInfoReport.class);

        assertEquals(List.of(new SavedMap("303436921", "Ground floor", true, 0)), report.toSavedMaps());
    }

    @Test
    void parsesRooms() throws DataParsingException {
        MapSetV2Report report = new MapSetV2Report();
        report.subsets = "KLUv/SCSPQIAlAJbWyIwIiwiS2l0Y2hlbiIsMjE1MDEwLTAtMiIsIiAwXSxbQmF0aDQwXQsAKMEgUDjgLJLzzkq5ojK8"
                + "WK4yWGaYlbyinUs=";

        assertEquals(List.of(new MapRoom("0", "Kitchen", p(1500, 1000)), new MapRoom("1", "Bath", p(4000, 1000))),
                report.toRooms(gson));
    }

    @Test
    void parsesVirtualWalls() throws DataParsingException {
        MapSetV2Report report = new MapSetV2Report();
        report.subsets = "KLUv/SBelQEAwFtbIjAiLDEwNTI1Ml0sWyIxMjAwMCJdXQsAEAAJBroaAEKbigB3oDEgAq6bgvjLFQE=";

        assertEquals(List.of(List.of(p(100, 100), p(100, 500), p(200, 500), p(200, 100)),
                List.of(p(1000, 0), p(1000, 2000))), report.toVirtualWalls(gson));
    }

    @Test
    void parsesTrace() throws DataParsingException {
        MapTraceReport report = new MapTraceReport();
        report.traceId = "42";
        report.start = 3;
        report.total = 6;
        report.value = "XQAABAAFAAAAAEoAALkRj/vgAA==";

        MapTrace trace = report.toTrace();

        assertEquals("42", trace.traceId());
        assertEquals(3, trace.start());
        assertEquals(6, trace.total());
        assertEquals(List.of(new MapTrace.Point(p(1480, 2950), true)), trace.points());
    }

    @Test
    void rejectsNegativeTraceStart() {
        MapTraceReport report = new MapTraceReport();
        report.traceId = "42";
        report.start = -1;
        report.value = "XQAABAAFAAAAAEoAALkRj/vgAA==";

        assertThrows(DataParsingException.class, report::toTrace);
    }

    @Test
    void parsesPositions() {
        String json = "{\"chargePos\":[{\"a\":2,\"invalid\":0,\"t\":3,\"x\":-302,\"y\":580}],"
                + "\"deebotPos\":{\"a\":2,\"invalid\":0,\"x\":123,\"y\":595}}";
        PositionReport report = gson.fromJson(json, PositionReport.class);
        assertEquals(new MapPositions(p(123, 595), p(-302, 580)), report.toPositions());

        PositionReport invalid = gson.fromJson("{\"deebotPos\":{\"invalid\":1,\"x\":1,\"y\":2}}", PositionReport.class);
        assertEquals(new MapPositions(null, null), invalid.toPositions());
    }

    private static MapPoint p(int x, int y) {
        return new MapPoint(x, y);
    }
}

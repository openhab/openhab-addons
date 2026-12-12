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
package org.openhab.binding.ecovacs.internal.util;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.util.Arrays;
import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.ecovacs.internal.api.model.MapLayout;
import org.openhab.binding.ecovacs.internal.api.model.MapPoint;
import org.openhab.binding.ecovacs.internal.api.model.MapPositions;

/**
 * @author Andreas Rothstein - Initial contribution
 */
@NonNullByDefault
class MapRendererTest {

    @Test
    void rendersPng() throws IOException {
        MapRenderer renderer = new MapRenderer(layout(new MapPoint(0, 0), new MapPoint(2000, 1000)));
        MapPositions positions = new MapPositions(new MapPoint(500, 500), null);

        byte[] image = renderer.render(List.of(), List.of(), positions, List.of());

        assertArrayEquals(new byte[] { (byte) 0x89, 'P', 'N', 'G' }, Arrays.copyOf(image, 4));
    }

    @Test
    void convertsPointsToImagePercent() {
        // 2000 x 1000 mm at 20 mm per pixel plus a margin of 20 pixels: 140 x 90 pixels
        MapRenderer renderer = new MapRenderer(layout(new MapPoint(0, 0), new MapPoint(2000, 1000)));

        assertArrayEquals(new double[] { 14.3, 77.8 }, renderer.toImagePercent(new MapPoint(0, 0)));
        assertArrayEquals(new double[] { 50.0, 50.0 }, renderer.toImagePercent(new MapPoint(1000, 500)));
    }

    @Test
    void rotatesClockwise() {
        // rotated by 90 degrees the map is 1000 x 2000 mm: 90 x 140 pixels
        MapRenderer renderer = new MapRenderer(layout(new MapPoint(0, 0), new MapPoint(2000, 1000)), 90);

        // the bottom left corner moves to the top left, the bottom right corner to the bottom left
        assertArrayEquals(new double[] { 22.2, 14.3 }, renderer.toImagePercent(new MapPoint(0, 0)));
        assertArrayEquals(new double[] { 22.2, 85.7 }, renderer.toImagePercent(new MapPoint(2000, 0)));
    }

    @Test
    void rejectsHugeMaps() {
        MapPoint min = new MapPoint(Integer.MIN_VALUE, Integer.MIN_VALUE);
        MapPoint max = new MapPoint(Integer.MAX_VALUE, 0);
        MapRenderer renderer = new MapRenderer(layout(min, max));
        MapPositions positions = new MapPositions(null, null);

        assertThrows(IOException.class, () -> renderer.render(List.of(), List.of(), positions, List.of()));
    }

    private static MapLayout layout(MapPoint min, MapPoint max) {
        List<MapPoint> points = List.of(min, new MapPoint(max.x(), min.y()), max, new MapPoint(min.x(), max.y()));
        return new MapLayout(List.of(new MapLayout.Area("0", points)), List.of(), List.of(points));
    }
}

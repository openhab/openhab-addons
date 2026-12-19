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

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.geom.Area;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import java.util.stream.Stream;

import javax.imageio.ImageIO;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.ecovacs.internal.api.model.MapLayout;
import org.openhab.binding.ecovacs.internal.api.model.MapPoint;
import org.openhab.binding.ecovacs.internal.api.model.MapPositions;
import org.openhab.binding.ecovacs.internal.api.model.MapRoom;
import org.openhab.binding.ecovacs.internal.api.model.MapTrace;

/**
 * Renders a map layout with rooms, virtual walls, positions and the cleaning trace as PNG image.
 *
 * @author Andreas Rothstein - Initial contribution
 */
@NonNullByDefault
public class MapRenderer {
    private static final double MM_PER_PIXEL = 20;
    private static final int MARGIN = 20;
    // limits the image to about 64 MB of memory, which is enough for an area of 80 x 80 meters
    private static final long MAX_PIXELS = 16_000_000;
    // dark enough for the white trace to be visible
    private static final Color[] ROOM_COLORS = { new Color(0x64b5f6), new Color(0x81c784), new Color(0xe57373),
            new Color(0xffb74d), new Color(0xba68c8), new Color(0x4db6ac), new Color(0x7986cb), new Color(0xa1887f) };
    private static final Color HATCH_COLOR = new Color(0, 0, 0, 60);
    private static final int HATCH_SPACING = 7;
    private static final Color WALL_COLOR = new Color(0x444444);
    private static final Color VIRTUAL_WALL_COLOR = new Color(0xe53935);
    private static final Color TRACE_COLOR = Color.WHITE;
    private static final Color CHARGER_COLOR = new Color(0x2e7d32);
    private static final Color ROBOT_COLOR = new Color(0x1565c0);
    private static final Color LABEL_COLOR = new Color(0x333333);

    private final MapLayout layout;
    private final int angle;
    private final int minX;
    private final int maxX;
    private final int minY;
    private final int maxY;
    private final long width;
    private final long height;

    public MapRenderer(MapLayout layout) {
        this(layout, 0);
    }

    /**
     * @param angle clockwise rotation of the rendered map in degrees, a multiple of 90
     */
    public MapRenderer(MapLayout layout, int angle) {
        this.layout = layout;
        this.angle = Math.floorMod(angle, 360) / 90 * 90;
        List<MapPoint> points = Stream
                .concat(Stream.concat(layout.rooms().stream(), layout.floor().stream()).map(MapLayout.Area::points),
                        layout.walls().stream())
                .flatMap(List::stream).map(this::rotate).toList();
        minX = points.stream().mapToInt(MapPoint::x).min().orElse(0);
        maxX = points.stream().mapToInt(MapPoint::x).max().orElse(0);
        minY = points.stream().mapToInt(MapPoint::y).min().orElse(0);
        maxY = points.stream().mapToInt(MapPoint::y).max().orElse(0);
        width = (long) Math.ceil(((long) maxX - minX) / MM_PER_PIXEL) + 2 * MARGIN;
        height = (long) Math.ceil(((long) maxY - minY) / MM_PER_PIXEL) + 2 * MARGIN;
    }

    public MapLayout getLayout() {
        return layout;
    }

    /**
     * @return x and y of the point on the rendered image, in percent of the image's width and height
     */
    public double[] toImagePercent(MapPoint point) {
        return new double[] { percent(toX(point), width), percent(toY(point), height) };
    }

    private static double percent(double value, long size) {
        return Math.round(1000 * value / size) / 10.0;
    }

    public byte[] render(List<MapRoom> rooms, List<List<MapPoint>> virtualWalls, MapPositions positions,
            List<MapTrace.Point> trace) throws IOException {
        if (width * height > MAX_PIXELS) {
            throw new IOException("Map of " + width + " x " + height + " pixels is too large");
        }
        BufferedImage image = new BufferedImage((int) width, (int) height, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = image.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            drawAreas(g);
            drawWalls(g);
            drawVirtualWalls(g, virtualWalls);
            drawTrace(g, trace);
            drawLabels(g, rooms);
            drawMarker(g, positions.charger(), CHARGER_COLOR, 6);
            drawMarker(g, positions.robot(), ROBOT_COLOR, 7);
        } finally {
            g.dispose();
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(image, "png", out);
        return out.toByteArray();
    }

    private void drawAreas(Graphics2D g) {
        Area unreachable = new Area();
        for (MapLayout.Area room : layout.rooms()) {
            Path2D path = toPath(room.points(), true);
            g.setColor(roomColor(room.roomId()));
            g.fill(path);
            unreachable.add(new Area(path));
        }
        if (layout.floor().isEmpty()) {
            return;
        }
        // hatch the parts of the rooms the robot can't reach, e.g. because of furniture
        for (MapLayout.Area floor : layout.floor()) {
            unreachable.subtract(new Area(toPath(floor.points(), true)));
        }
        Shape clip = g.getClip();
        g.clip(unreachable);
        g.setColor(HATCH_COLOR);
        g.setStroke(new BasicStroke(1.5f));
        Rectangle bounds = unreachable.getBounds();
        for (int x = bounds.x - bounds.height; x < bounds.x + bounds.width; x += HATCH_SPACING) {
            g.drawLine(x, bounds.y + bounds.height, x + bounds.height, bounds.y);
        }
        g.setClip(clip);
    }

    private void drawWalls(Graphics2D g) {
        g.setColor(WALL_COLOR);
        g.setStroke(new BasicStroke(3, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        for (List<MapPoint> wall : layout.walls()) {
            g.draw(toPath(wall, false));
        }
    }

    private void drawVirtualWalls(Graphics2D g, List<List<MapPoint>> virtualWalls) {
        g.setColor(VIRTUAL_WALL_COLOR);
        g.setStroke(new BasicStroke(2));
        for (List<MapPoint> wall : virtualWalls) {
            // more than two points describe an area the robot must not enter
            g.draw(toPath(wall, wall.size() > 2));
        }
    }

    private void drawTrace(Graphics2D g, List<MapTrace.Point> trace) {
        Path2D path = new Path2D.Double();
        boolean started = false;
        for (MapTrace.Point point : trace) {
            double x = toX(point.position());
            double y = toY(point.position());
            if (started && point.connected()) {
                path.lineTo(x, y);
            } else {
                path.moveTo(x, y);
                started = true;
            }
        }
        g.setColor(TRACE_COLOR);
        g.setStroke(new BasicStroke(1.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.draw(path);
    }

    private void drawLabels(Graphics2D g, List<MapRoom> rooms) {
        g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 13));
        g.setColor(LABEL_COLOR);
        FontMetrics metrics = g.getFontMetrics();
        for (MapRoom room : rooms) {
            int x = (int) toX(room.center()) - metrics.stringWidth(room.name()) / 2;
            int y = (int) toY(room.center()) + metrics.getAscent() / 2;
            g.drawString(room.name(), x, y);
        }
    }

    private void drawMarker(Graphics2D g, @Nullable MapPoint position, Color color, double radius) {
        if (position == null) {
            return;
        }
        Ellipse2D circle = new Ellipse2D.Double(toX(position) - radius, toY(position) - radius, 2 * radius, 2 * radius);
        g.setColor(color);
        g.fill(circle);
        g.setColor(Color.WHITE);
        g.setStroke(new BasicStroke(2));
        g.draw(circle);
    }

    private Color roomColor(String roomId) {
        return ROOM_COLORS[Math.floorMod(roomId.hashCode(), ROOM_COLORS.length)];
    }

    private Path2D toPath(List<MapPoint> points, boolean close) {
        Path2D path = new Path2D.Double();
        path.moveTo(toX(points.get(0)), toY(points.get(0)));
        for (int i = 1; i < points.size(); i++) {
            path.lineTo(toX(points.get(i)), toY(points.get(i)));
        }
        if (close) {
            path.closePath();
        }
        return path;
    }

    private double toX(MapPoint point) {
        return MARGIN + ((double) rotate(point).x() - minX) / MM_PER_PIXEL;
    }

    // the device's y axis points up
    private double toY(MapPoint point) {
        return MARGIN + ((double) maxY - rotate(point).y()) / MM_PER_PIXEL;
    }

    private MapPoint rotate(MapPoint point) {
        return switch (angle) {
            case 90 -> new MapPoint(point.y(), -point.x());
            case 180 -> new MapPoint(-point.x(), -point.y());
            case 270 -> new MapPoint(-point.y(), point.x());
            default -> point;
        };
    }
}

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
package org.openhab.binding.ecovacs.internal.api.model;

import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * Vector outline of a map.
 *
 * @author Andreas Rothstein - Initial contribution
 *
 * @param rooms the area of each room, including space covered by furniture
 * @param floor the area of each room the robot can actually reach, empty if not reported
 * @param walls wall lines; doors are gaps between the lines
 */
@NonNullByDefault
public record MapLayout(List<Area> rooms, List<Area> floor, List<List<MapPoint>> walls) {
    public record Area(String roomId, List<MapPoint> points) {
    }
}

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
 * A part of the path the robot drove during the current or last cleaning run.
 *
 * @author Andreas Rothstein - Initial contribution
 *
 * @param traceId identifies the cleaning run
 * @param start index of the first point in this part
 * @param total number of points of the whole trace
 * @param points the points of this part
 */
@NonNullByDefault
public record MapTrace(String traceId, int start, int total, List<Point> points) {
    /**
     * @param connected whether the robot drove from the previous point to this one
     */
    public record Point(MapPoint position, boolean connected) {
    }
}

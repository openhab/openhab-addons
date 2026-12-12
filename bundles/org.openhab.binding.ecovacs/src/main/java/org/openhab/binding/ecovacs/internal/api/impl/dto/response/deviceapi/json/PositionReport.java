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

import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.ecovacs.internal.api.model.MapPoint;
import org.openhab.binding.ecovacs.internal.api.model.MapPositions;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.annotations.SerializedName;

/**
 * Report of getPos / onPos. Each position is sent either as a single object or as a list of objects.
 *
 * @author Andreas Rothstein - Initial contribution
 */
public class PositionReport {
    @SerializedName("deebotPos")
    public JsonElement robotPosition;
    @SerializedName("chargePos")
    public JsonElement chargerPosition;

    public MapPositions toPositions() {
        return new MapPositions(toPoint(robotPosition), toPoint(chargerPosition));
    }

    private static @Nullable MapPoint toPoint(@Nullable JsonElement element) {
        JsonElement entry = element;
        if (entry instanceof JsonArray array) {
            entry = array.isEmpty() ? null : array.get(0);
        }
        if (!(entry instanceof JsonObject position) || !position.has("x") || !position.has("y")) {
            return null;
        }
        if (position.has("invalid") && position.get("invalid").getAsInt() != 0) {
            return null;
        }
        return new MapPoint(position.get("x").getAsInt(), position.get("y").getAsInt());
    }
}

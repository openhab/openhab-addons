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
package org.openhab.binding.unifi.internal.protect.util;

import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.unifi.internal.protect.api.priv.dto.devices.Camera;
import org.openhab.binding.unifi.internal.protect.api.priv.dto.gson.JsonUtil;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

/**
 * Utilities for managing the privacy zone owned by openHAB without changing user-created zones.
 *
 * @author Joseph Matz - Initial contribution
 */
@NonNullByDefault
public final class PrivacyZoneHelper {

    private static final String OPENHAB_PRIVACY_ZONE_COLOR = "#586CED";
    private static final List<List<Double>> FULL_FRAME = List.of(List.of(0.0, 0.0), List.of(1.0, 0.0),
            List.of(1.0, 1.0), List.of(0.0, 1.0));

    private PrivacyZoneHelper() {
    }

    private static String zoneName(String owner, int id) {
        return "openHAB " + owner + "-" + id;
    }

    private static boolean isManagedZone(Camera.@Nullable PrivacyZone zone, String owner) {
        return zone != null && zone.id != null && zone.id > 0 && zoneName(owner, zone.id).equals(zone.name)
                && FULL_FRAME.equals(zone.points);
    }

    public static boolean isPrivacyModeEnabled(@Nullable List<Camera.PrivacyZone> privacyZones,
            @Nullable String owner) {
        return owner != null && !owner.isBlank() && privacyZones != null
                && privacyZones.stream().anyMatch(zone -> isManagedZone(zone, owner));
    }

    /**
     * Preserve the raw JSON of unrelated zones, including masks edited in Protect.
     * The owner marker is persisted on the camera Thing. Including the ID in the name
     * prevents a copy with a different ID from being mistaken for the original.
     */
    public static JsonArray updatePrivacyZones(JsonArray privacyZones, boolean enabled, String owner) {
        if (owner.isBlank()) {
            throw new IllegalArgumentException("Missing privacy zone owner");
        }
        JsonArray updated = new JsonArray();
        int nextId = 1;
        boolean managedZoneKept = false;

        for (JsonElement zoneElement : privacyZones) {
            JsonObject zone = zoneElement.getAsJsonObject();
            if (!(zone.get("id") instanceof JsonPrimitive id) || !id.isNumber()) {
                throw new IllegalArgumentException("Invalid privacy zone ID");
            }
            int zoneId = id.getAsBigDecimal().intValueExact();
            nextId = Math.max(nextId, Math.incrementExact(zoneId));
            if (isManagedZone(JsonUtil.getGson().fromJson(zone, Camera.PrivacyZone.class), owner)) {
                if (!enabled || managedZoneKept) {
                    continue;
                }
                managedZoneKept = true;
            }
            updated.add(zone.deepCopy());
        }

        if (enabled && !managedZoneKept) {
            updated.add(createManagedZone(nextId, owner));
        }
        return updated;
    }

    private static JsonObject createManagedZone(int id, String owner) {
        JsonObject zone = new JsonObject();
        zone.addProperty("id", id);
        zone.addProperty("name", zoneName(owner, id));
        zone.addProperty("color", OPENHAB_PRIVACY_ZONE_COLOR);

        JsonArray points = new JsonArray();
        points.add(point(0, 0));
        points.add(point(1, 0));
        points.add(point(1, 1));
        points.add(point(0, 1));
        zone.add("points", points);

        zone.addProperty("isTriggerLightEnabled", false);
        zone.add("direction", JsonNull.INSTANCE);
        zone.addProperty("uniqueId", "privacyZones-" + id);
        zone.add("mergeId", JsonNull.INSTANCE);
        zone.add("objectTypes", new JsonArray());
        zone.add("sensitivity", JsonNull.INSTANCE);
        zone.add("loiterTriggers", new JsonArray());
        zone.add("quality", JsonNull.INSTANCE);
        zone.add("isTargetCounting", JsonNull.INSTANCE);
        zone.add("plan", JsonNull.INSTANCE);
        zone.add("originalType", JsonNull.INSTANCE);
        zone.add("zoneIds", JsonNull.INSTANCE);
        return zone;
    }

    private static JsonArray point(int x, int y) {
        JsonArray point = new JsonArray();
        point.add(x);
        point.add(y);
        return point;
    }
}

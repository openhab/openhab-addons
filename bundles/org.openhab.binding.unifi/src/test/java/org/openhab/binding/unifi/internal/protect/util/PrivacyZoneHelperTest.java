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

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Objects;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.unifi.internal.protect.api.priv.dto.devices.Camera;
import org.openhab.binding.unifi.internal.protect.api.priv.dto.gson.JsonUtil;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

/**
 * Tests privacy-zone preservation and idempotent openHAB privacy-mode updates.
 *
 * @author Joseph Matz - Initial contribution
 */
@NonNullByDefault
public class PrivacyZoneHelperTest {
    private static final String OWNER = "abcd0123456789ef";

    @Test
    public void enablePreservesExistingZoneAndAddsManagedZone() {
        JsonObject existing = zone(7, "Driveway");
        existing.addProperty("futureField", "keep-me");
        JsonArray privacyZones = new JsonArray();
        privacyZones.add(existing);

        JsonArray updated = PrivacyZoneHelper.updatePrivacyZones(privacyZones, true, OWNER);

        assertEquals(2, updated.size());
        assertEquals(existing, updated.get(0));
        assertEquals("keep-me", updated.get(0).getAsJsonObject().get("futureField").getAsString());

        JsonObject managed = updated.get(1).getAsJsonObject();
        assertEquals(8, managed.get("id").getAsInt());
        assertEquals("openHAB " + OWNER + "-8", managed.get("name").getAsString());
        assertEquals("privacyZones-8", managed.get("uniqueId").getAsString());
        assertFalse(managed.get("isTriggerLightEnabled").getAsBoolean());
        assertEquals(4, managed.getAsJsonArray("points").size());

        assertEquals(1, privacyZones.size(), "input array must not be mutated");
    }

    @Test
    public void disableRemovesOnlyManagedZone() {
        JsonObject first = zone(1, "Front Walk");
        first.addProperty("unknownSetting", 123);
        JsonObject managed = managedZone(2);
        managed.addProperty("serverOnlyField", "preserve-while-enabled");
        JsonObject third = zone(9, "Neighbor Window");

        JsonArray privacyZones = new JsonArray();
        privacyZones.add(first);
        privacyZones.add(managed);
        privacyZones.add(third);

        JsonArray updated = PrivacyZoneHelper.updatePrivacyZones(privacyZones, false, OWNER);

        assertEquals(2, updated.size());
        assertEquals(first, updated.get(0));
        assertEquals(third, updated.get(1));
        assertEquals(3, privacyZones.size(), "input array must not be mutated");
    }

    @Test
    public void enableIsIdempotentAndPreservesManagedZoneFields() {
        JsonObject existing = zone(5, "Existing");
        JsonObject managed = managedZone(12);
        managed.addProperty("serverOnlyField", "keep-me");

        JsonArray privacyZones = new JsonArray();
        privacyZones.add(existing);
        privacyZones.add(managed);

        JsonArray updated = PrivacyZoneHelper.updatePrivacyZones(privacyZones, true, OWNER);

        assertEquals(privacyZones, updated);
        assertEquals("keep-me", updated.get(1).getAsJsonObject().get("serverOnlyField").getAsString());
    }

    @Test
    public void duplicateManagedZonesAreCollapsed() {
        JsonArray zones = new JsonArray();
        zones.add(managedZone(1));
        zones.add(zone(2, "Existing"));
        zones.add(managedZone(3));
        JsonArray updated = PrivacyZoneHelper.updatePrivacyZones(zones, true, OWNER);
        assertEquals(2, updated.size());
        assertEquals(zones.get(0), updated.get(0));
        assertEquals(zones.get(1), updated.get(1));
    }

    @Test
    public void sameNameAndCopiedNameDoNotEstablishOwnership() {
        JsonObject manual = managedZone(1);
        manual.addProperty("name", "openHAB Privacy Mode");
        JsonObject copy = managedZone(1);
        copy.addProperty("id", 2);
        JsonArray zones = new JsonArray();
        zones.add(manual);
        zones.add(copy);
        assertPreserved(zones);
    }

    @Test
    public void resizedMaskIsPreservedAndReplacedByASeparateFullFrameMask() {
        JsonArray zones = new JsonArray();
        JsonObject resized = managedZone(1);
        resized.getAsJsonArray("points").get(1).getAsJsonArray().set(0, new JsonPrimitive(0.5));
        zones.add(resized);
        assertPreserved(zones);
    }

    @Test
    public void crossedCornersDoNotCoverTheFrame() {
        JsonArray zones = new JsonArray();
        JsonObject crossed = managedZone(1);
        JsonArray points = crossed.getAsJsonArray("points");
        points.set(2, points.set(1, points.get(2)));
        zones.add(crossed);
        assertPreserved(zones);
    }

    private static void assertPreserved(JsonArray zones) {
        Camera.PrivacyZone[] typed = Objects
                .requireNonNull(JsonUtil.getGson().fromJson(zones, Camera.PrivacyZone[].class));
        assertFalse(PrivacyZoneHelper.isPrivacyModeEnabled(List.of(typed), OWNER));
        assertEquals(zones, PrivacyZoneHelper.updatePrivacyZones(zones, false, OWNER));
        JsonArray enabled = PrivacyZoneHelper.updatePrivacyZones(zones, true, OWNER);
        assertEquals(zones.size() + 1, enabled.size());
        assertEquals(zones, PrivacyZoneHelper.updatePrivacyZones(enabled, false, OWNER));
    }

    @Test
    public void missingOrDifferentOwnerCannotClaimMask() {
        JsonArray zones = PrivacyZoneHelper.updatePrivacyZones(new JsonArray(), true, OWNER);
        Camera.PrivacyZone zone = Objects
                .requireNonNull(JsonUtil.getGson().fromJson(zones.get(0), Camera.PrivacyZone.class));
        assertFalse(PrivacyZoneHelper.isPrivacyModeEnabled(null, OWNER));
        assertFalse(PrivacyZoneHelper.isPrivacyModeEnabled(List.of(zone), null));
        assertFalse(PrivacyZoneHelper.isPrivacyModeEnabled(List.of(zone), "other"));
        assertEquals(zones, PrivacyZoneHelper.updatePrivacyZones(zones, false, "other"));
        zone.points = null;
        assertFalse(PrivacyZoneHelper.isPrivacyModeEnabled(List.of(zone), OWNER));
    }

    private static JsonObject managedZone(int id) {
        JsonArray zones = new JsonArray();
        zones.add(zone(id - 1, "Earlier zone"));
        return PrivacyZoneHelper.updatePrivacyZones(zones, true, OWNER).get(1).getAsJsonObject();
    }

    @Test
    public void generatedCoordinatesAreWholeNumbersAndRoundTripThroughCameraDto() {
        JsonArray zones = PrivacyZoneHelper.updatePrivacyZones(new JsonArray(), true, OWNER);
        JsonArray points = zones.get(0).getAsJsonObject().getAsJsonArray("points");
        assertEquals("[[0,0],[1,0],[1,1],[0,1]]", points.toString());
        JsonObject cameraJson = new JsonObject();
        cameraJson.add("privacyZones", zones);
        Camera camera = Objects.requireNonNull(JsonUtil.getGson().fromJson(cameraJson, Camera.class));
        assertEquals(List.of(List.of(0.0, 0.0), List.of(1.0, 0.0), List.of(1.0, 1.0), List.of(0.0, 1.0)),
                camera.privacyZones.get(0).points);
        assertTrue(PrivacyZoneHelper.isPrivacyModeEnabled(camera.privacyZones, OWNER));
    }

    @Test
    public void persistedMaskCanBeRemovedAfterRestartWithoutTouchingExistingZone() {
        JsonArray baseline = new JsonArray();
        JsonObject existing = zone(7, "Neighbor Window");
        existing.addProperty("futureField", "preserve-me");
        baseline.add(existing);
        JsonArray enabled = PrivacyZoneHelper.updatePrivacyZones(baseline, true, OWNER);
        JsonArray reloaded = Objects.requireNonNull(JsonUtil.getGson().fromJson(enabled.toString(), JsonArray.class));
        assertEquals(baseline, PrivacyZoneHelper.updatePrivacyZones(reloaded, false, OWNER));
        assertEquals(2, reloaded.size());
    }

    private static JsonObject zone(int id, String name) {
        JsonObject zone = new JsonObject();
        zone.addProperty("id", id);
        zone.addProperty("name", name);
        zone.addProperty("color", "#123456");
        zone.add("points", new JsonArray());
        return zone;
    }
}

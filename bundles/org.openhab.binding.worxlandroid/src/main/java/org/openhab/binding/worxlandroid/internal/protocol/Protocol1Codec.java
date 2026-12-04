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
package org.openhab.binding.worxlandroid.internal.protocol;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.worxlandroid.internal.codes.WorxLandroidActionCodes;
import org.openhab.binding.worxlandroid.internal.model.ScheduleModel;
import org.openhab.binding.worxlandroid.internal.model.ZoneState;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * Protocol 1 (Worx Vision, Kress RTKn, and newer Positec mowers) implementation of {@link ProtocolCodec}.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
public class Protocol1Codec extends AbstractProtocolCodec {
    private static final Set<Integer> VALID_BORDER_DISTANCES = Set.of(50, 100, 150, 200);

    public Protocol1Codec() {
        this(Clock.systemUTC());
    }

    public Protocol1Codec(Clock clock) {
        super(clock);
    }

    @Override
    protected @Nullable Instant parseTimestamp(@Nullable JsonObject cfg, @Nullable JsonObject dat, ZoneId mowerZone) {
        String tm = getString(dat, "tm", "");
        if (tm.isBlank()) {
            return null;
        }
        try {
            return Instant.parse(tm);
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    @Override
    protected ZoneState decodeZones(@Nullable JsonObject cfg, @Nullable JsonObject dat) {
        List<Integer> rtkZoneIds = new ArrayList<>();
        JsonObject rtk = getObjectOrNull(cfg, "rtk");
        if (rtk != null && rtk.has("zs") && rtk.get("zs").isJsonArray()) {
            for (JsonElement el : rtk.getAsJsonArray("zs")) {
                if (el.isJsonObject()) {
                    Integer id = getNullableInt(el.getAsJsonObject(), "id");
                    if (id != null) {
                        rtkZoneIds.add(id);
                    }
                }
            }
        }
        if (rtkZoneIds.isEmpty() && dat != null && dat.has("mz") && dat.get("mz").isJsonArray()) {
            for (JsonElement el : dat.getAsJsonArray("mz")) {
                if (el.isJsonObject()) {
                    Integer id = getNullableInt(el.getAsJsonObject(), "id");
                    if (id != null) {
                        rtkZoneIds.add(id);
                    }
                }
            }
        }

        JsonObject cut = getObjectOrNull(dat, "cut");
        Integer currentZoneId = getNullableInt(cut, "z");
        int index = currentZoneId != null ? rtkZoneIds.indexOf(currentZoneId) : -1;
        return new ZoneState(List.of(), List.of(), index, rtkZoneIds, currentZoneId);
    }

    @Override
    protected ScheduleModel decodeSchedule(@Nullable JsonObject cfg) {
        return ScheduleCodec.decodeProtocol1(getObjectOrNull(cfg, "sc"));
    }

    @Override
    public String encodeRainDelay(int minutes) {
        int clamped = Math.max(0, Math.min(1440, minutes));
        JsonObject cfg = new JsonObject();
        cfg.addProperty("rd", clamped);
        JsonObject root = new JsonObject();
        root.add("cfg", cfg);
        return root.toString();
    }

    @Override
    public String encodeTorque(int torque) {
        int clamped = Math.max(-50, Math.min(50, torque));
        JsonObject cfg = new JsonObject();
        cfg.addProperty("tq", clamped);
        JsonObject root = new JsonObject();
        root.add("cfg", cfg);
        return root.toString();
    }

    @Override
    public String encodePartyMode(boolean enabled) {
        JsonObject sc = new JsonObject();
        sc.addProperty("enabled", enabled ? 0 : 1);
        JsonObject root = new JsonObject();
        root.addProperty("cmd", 0);
        root.add("sc", sc);
        return root.toString();
    }

    @Override
    public String encodeOneTimeSchedule(boolean edgecut, int durationMinutes) {
        JsonObject cut = new JsonObject();
        cut.addProperty("b", edgecut ? 1 : 0);
        cut.add("z", new JsonArray());

        JsonObject cfg = new JsonObject();
        cfg.add("cut", cut);

        JsonObject once = new JsonObject();
        once.add("cfg", cfg);
        once.addProperty("time", Math.max(0, durationMinutes));

        JsonObject sc = new JsonObject();
        sc.add("once", once);

        JsonObject root = new JsonObject();
        root.addProperty("cmd", 10);
        root.add("sc", sc);
        return root.toString();
    }

    @Override
    public String encodeEdgeCut() {
        return encodeAction(WorxLandroidActionCodes.EDGE_CUT);
    }

    @Override
    public String encodeSchedule(ScheduleModel schedule, boolean twoSlotsSupported) {
        return ScheduleCodec.encodeProtocol1(schedule);
    }

    /**
     * Encodes Protocol 1 border-cut settings ({@code ob} = cut over border, {@code bd} = border distance in mm).
     */
    public String encodeBorderCutSettings(@Nullable JsonObject rawCfg, @Nullable Boolean cutOverBorder,
            @Nullable Integer borderDistanceMm) {
        if (borderDistanceMm != null && !VALID_BORDER_DISTANCES.contains(borderDistanceMm)) {
            throw new IllegalArgumentException(
                    "Border distance must be one of 50, 100, 150, 200 mm (got " + borderDistanceMm + ")");
        }

        JsonObject mz = getObjectOrNull(rawCfg, "mz");
        if (mz != null && mz.has("s") && mz.get("s").isJsonArray() && !mz.getAsJsonArray("s").isEmpty()) {
            JsonObject clonedMz = mz.deepCopy();
            for (JsonElement zoneEl : clonedMz.getAsJsonArray("s")) {
                if (!zoneEl.isJsonObject()) {
                    continue;
                }
                JsonObject zone = zoneEl.getAsJsonObject();
                JsonObject zCfg = getOrCreateObject(zone, "cfg");
                JsonObject zCut = getOrCreateObject(zCfg, "cut");
                if (cutOverBorder != null) {
                    zCut.addProperty("ob", cutOverBorder ? 1 : 0);
                }
                if (borderDistanceMm != null) {
                    zCut.addProperty("bd", borderDistanceMm);
                }
            }
            JsonObject root = new JsonObject();
            root.add("mz", clonedMz);
            return root.toString();
        }

        JsonObject cut = new JsonObject();
        if (cutOverBorder != null) {
            cut.addProperty("ob", cutOverBorder ? 1 : 0);
        }
        if (borderDistanceMm != null) {
            cut.addProperty("bd", borderDistanceMm);
        }
        JsonObject root = new JsonObject();
        root.add("cut", cut);
        return root.toString();
    }

    /**
     * Encodes a Protocol 1 RTK per-zone cutting height update ({@code {"zs": [...]}}).
     */
    public String encodeZoneCuttingHeight(@Nullable JsonObject rawCfg, int zoneId, int heightMm) {
        JsonObject rtk = getObjectOrNull(rawCfg, "rtk");
        if (rtk == null || !rtk.has("zs") || !rtk.get("zs").isJsonArray()) {
            throw new IllegalArgumentException("RTK zone configuration (cfg.rtk.zs) is not available");
        }
        JsonArray clonedZs = rtk.getAsJsonArray("zs").deepCopy();
        boolean found = false;
        for (JsonElement el : clonedZs) {
            if (!el.isJsonObject()) {
                continue;
            }
            JsonObject zone = el.getAsJsonObject();
            Integer id = getNullableInt(zone, "id");
            if (id != null && id == zoneId) {
                JsonObject zCfg = getOrCreateObject(zone, "cfg");
                JsonObject modules = getOrCreateObject(zCfg, "modules");
                JsonObject ea = getOrCreateObject(modules, "EA");
                ea.addProperty("h", Math.max(0, heightMm));
                found = true;
                break;
            }
        }
        if (!found) {
            throw new IllegalArgumentException("RTK zone ID " + zoneId + " not found");
        }
        JsonObject root = new JsonObject();
        root.add("zs", clonedZs);
        return root.toString();
    }

    private static JsonObject getOrCreateObject(JsonObject parent, String key) {
        JsonElement el = parent.get(key);
        if (el != null && el.isJsonObject()) {
            return el.getAsJsonObject();
        }
        JsonObject created = new JsonObject();
        parent.add(key, created);
        return created;
    }
}

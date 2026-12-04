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
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.worxlandroid.internal.model.ScheduleModel;
import org.openhab.binding.worxlandroid.internal.model.ZoneState;

import com.google.gson.JsonObject;

/**
 * Protocol 0 (legacy boundary-wire Positec mowers) implementation of {@link ProtocolCodec}.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
public class Protocol0Codec extends AbstractProtocolCodec {
    private static final DateTimeFormatter P0_DATE = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final DateTimeFormatter P0_TIME = DateTimeFormatter.ofPattern("HH:mm:ss");

    public Protocol0Codec() {
        this(Clock.systemUTC());
    }

    public Protocol0Codec(Clock clock) {
        super(clock);
    }

    @Override
    protected @Nullable Instant parseTimestamp(@Nullable JsonObject cfg, @Nullable JsonObject dat, ZoneId mowerZone) {
        String dt = getString(cfg, "dt", "");
        String tm = getString(cfg, "tm", "");
        if (dt.isBlank() || tm.isBlank()) {
            return null;
        }
        try {
            LocalDate date = LocalDate.parse(dt, P0_DATE);
            LocalTime time = LocalTime.parse(tm, P0_TIME);
            return LocalDateTime.of(date, time).atZone(mowerZone).toInstant();
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    @Override
    protected ZoneState decodeZones(@Nullable JsonObject cfg, @Nullable JsonObject dat) {
        List<Integer> startingPoints = getIntList(cfg, "mz");
        List<Integer> allocations = getIntList(cfg, "mzv");
        int lastZoneIndex = getInt(dat, "lz", -1);
        return new ZoneState(startingPoints, allocations, lastZoneIndex, List.of(), null);
    }

    @Override
    protected ScheduleModel decodeSchedule(@Nullable JsonObject cfg) {
        return ScheduleCodec.decodeProtocol0(getObjectOrNull(cfg, "sc"));
    }

    @Override
    public String encodeRainDelay(int minutes) {
        int clamped = Math.max(0, Math.min(1440, minutes));
        JsonObject root = new JsonObject();
        root.addProperty("rd", clamped);
        return root.toString();
    }

    @Override
    public String encodeTorque(int torque) {
        int clamped = Math.max(-50, Math.min(50, torque));
        JsonObject root = new JsonObject();
        root.addProperty("tq", clamped);
        return root.toString();
    }

    @Override
    public String encodePartyMode(boolean enabled) {
        JsonObject sc = new JsonObject();
        sc.addProperty("m", enabled ? 2 : 1);
        sc.addProperty("distm", 0);
        JsonObject root = new JsonObject();
        root.add("sc", sc);
        return root.toString();
    }

    @Override
    public String encodeOneTimeSchedule(boolean edgecut, int durationMinutes) {
        JsonObject ots = new JsonObject();
        ots.addProperty("bc", edgecut ? 1 : 0);
        ots.addProperty("wtm", Math.max(0, durationMinutes));
        JsonObject sc = new JsonObject();
        sc.add("ots", ots);
        JsonObject root = new JsonObject();
        root.add("sc", sc);
        return root.toString();
    }

    @Override
    public String encodeEdgeCut() {
        return encodeOneTimeSchedule(true, 0);
    }

    @Override
    public String encodeSchedule(ScheduleModel schedule, boolean twoSlotsSupported) {
        return ScheduleCodec.encodeProtocol0(schedule, twoSlotsSupported);
    }
}

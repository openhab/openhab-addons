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

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.worxlandroid.internal.model.ScheduleModel;
import org.openhab.binding.worxlandroid.internal.model.ScheduleSlot;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * Decodes and encodes Positec schedules and computes the next upcoming mowing window across all slots.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
public final class ScheduleCodec {
    private static final DateTimeFormatter HH_MM = DateTimeFormatter.ofPattern("HH:mm");

    public record ScheduleWindow(ZonedDateTime start, ZonedDateTime stop) {
    }

    private ScheduleCodec() {
    }

    /**
     * Decodes a Protocol 0 {@code cfg.sc} JSON object into a normalized {@link ScheduleModel}.
     */
    public static ScheduleModel decodeProtocol0(@Nullable JsonObject sc) {
        if (sc == null) {
            return ScheduleModel.EMPTY;
        }
        int mode = getInt(sc, "m", 1);
        int timeExtension = getInt(sc, "p", 0);
        boolean enabled = mode != 0 && timeExtension != -100;
        boolean partyMode = mode == 2;

        List<ScheduleSlot> slots = new ArrayList<>();
        decodeDayArray(sc.get("d"), 0, slots);
        decodeDayArray(sc.get("dd"), 1, slots);

        boolean otsEdgecut = false;
        int otsDuration = 0;
        JsonElement otsEl = sc.get("ots");
        if (otsEl != null && otsEl.isJsonObject()) {
            JsonObject ots = otsEl.getAsJsonObject();
            otsEdgecut = getInt(ots, "bc", 0) == 1;
            otsDuration = getInt(ots, "wtm", 0);
        }

        return new ScheduleModel(0, enabled, partyMode, timeExtension, slots, otsEdgecut, otsDuration, sc.deepCopy());
    }

    /**
     * Encodes a Protocol 0 {@link ScheduleModel} into a {@code {"sc":{...}}} JSON payload.
     */
    public static String encodeProtocol0(ScheduleModel model, boolean includeSecondarySlots) {
        JsonObject sc = new JsonObject();
        sc.addProperty("p", model.timeExtension());
        sc.add("d", encodeDayArray(model, 0));
        if (includeSecondarySlots) {
            sc.add("dd", encodeDayArray(model, 1));
        }

        JsonObject root = new JsonObject();
        root.add("sc", sc);
        return root.toString();
    }

    /**
     * Decodes a Protocol 1 (Vision / Kress RTKn) {@code cfg.sc} JSON object into a normalized {@link ScheduleModel}.
     */
    public static ScheduleModel decodeProtocol1(@Nullable JsonObject sc) {
        if (sc == null) {
            return new ScheduleModel(1, true, false, 0, List.of(), false, 0, null);
        }
        boolean enabled = getInt(sc, "enabled", 1) == 1;
        boolean partyMode = !enabled;

        boolean otsEdgecut = false;
        int otsDuration = 0;
        JsonElement onceEl = sc.get("once");
        if (onceEl != null && onceEl.isJsonObject()) {
            JsonObject once = onceEl.getAsJsonObject();
            otsDuration = getInt(once, "time", 0);
            JsonObject cut = getNestedObject(once, "cfg", "cut");
            if (cut != null) {
                otsEdgecut = getInt(cut, "b", 0) == 1;
            }
        }

        List<ScheduleSlot> slots = new ArrayList<>();
        int[] perDayCount = new int[7];
        JsonElement slotsEl = sc.get("slots");
        if (slotsEl != null && slotsEl.isJsonArray()) {
            for (JsonElement el : slotsEl.getAsJsonArray()) {
                if (!el.isJsonObject()) {
                    continue;
                }
                JsonObject obj = el.getAsJsonObject();
                int day = getInt(obj, "d", -1);
                if (day < 0 || day > 6) {
                    continue;
                }
                int slotIdx = perDayCount[day]++;
                boolean slotEnabled = getInt(obj, "e", 0) == 1;
                int startMinutes = Math.max(0, Math.min(1439, getInt(obj, "s", 0)));
                LocalTime startTime = LocalTime.of(startMinutes / 60, startMinutes % 60);
                int duration = Math.max(0, getInt(obj, "t", 0));

                boolean edgecut = false;
                List<Integer> zoneIds = new ArrayList<>();
                JsonObject cut = getNestedObject(obj, "cfg", "cut");
                if (cut != null) {
                    edgecut = getInt(cut, "b", 0) == 1;
                    JsonElement zEl = cut.get("z");
                    if (zEl != null && zEl.isJsonArray()) {
                        for (JsonElement z : zEl.getAsJsonArray()) {
                            if (z.isJsonPrimitive() && z.getAsJsonPrimitive().isNumber()) {
                                zoneIds.add(z.getAsInt());
                            }
                        }
                    }
                }
                slots.add(new ScheduleSlot(day, slotIdx, startTime, duration, edgecut, zoneIds, slotEnabled));
            }
        }

        return new ScheduleModel(1, enabled, partyMode, 0, slots, otsEdgecut, otsDuration, sc.deepCopy());
    }

    /**
     * Encodes a Protocol 1 {@link ScheduleModel} into a {@code {"sc":{...}}} JSON payload, preserving
     * existing {@code sc} properties and all slots (including extra slots beyond 2/day and zone IDs).
     */
    public static String encodeProtocol1(ScheduleModel model) {
        JsonObject raw = model.rawSc();
        JsonObject sc = raw != null ? raw.deepCopy() : new JsonObject();
        sc.addProperty("enabled", model.enabled() ? 1 : 0);

        JsonArray slotsArray = new JsonArray();
        for (ScheduleSlot slot : model.slots()) {
            JsonObject slotObj = new JsonObject();
            slotObj.addProperty("e", slot.enabled() ? 1 : 0);
            slotObj.addProperty("d", slot.dayIndex());
            slotObj.addProperty("s", slot.startTime().getHour() * 60 + slot.startTime().getMinute());
            slotObj.addProperty("t", slot.durationMinutes());

            JsonArray zones = new JsonArray();
            for (Integer zoneId : slot.zoneIds()) {
                zones.add(zoneId);
            }
            JsonObject cut = new JsonObject();
            cut.addProperty("b", slot.edgecut() ? 1 : 0);
            cut.add("z", zones);

            JsonObject cfg = new JsonObject();
            cfg.add("cut", cut);
            slotObj.add("cfg", cfg);
            slotsArray.add(slotObj);
        }
        sc.add("slots", slotsArray);

        JsonObject root = new JsonObject();
        root.add("sc", sc);
        return root.toString();
    }

    /**
     * Computes the earliest upcoming (or currently active) mowing window across all slots in the mower's timezone.
     */
    public static Optional<ScheduleWindow> findNextWindow(ScheduleModel model, ZonedDateTime now) {
        if (!model.enabled() || model.partyMode() || model.slots().isEmpty()) {
            return Optional.empty();
        }
        int extension = model.protocol() == 0 ? model.timeExtension() : 0;
        if (extension <= -100) {
            return Optional.empty();
        }

        ScheduleWindow earliest = null;
        LocalDate today = now.toLocalDate();

        for (ScheduleSlot slot : model.slots()) {
            int duration = slot.getEffectiveDuration(extension);
            if (duration <= 0) {
                continue;
            }
            DayOfWeek targetDay = slot.getDayOfWeek();
            int dayDiff = (targetDay.getValue() - today.getDayOfWeek().getValue() + 7) % 7;
            LocalDate candidateDate = today.plusDays(dayDiff);
            ZonedDateTime start = ZonedDateTime.of(candidateDate, slot.startTime(), now.getZone());
            ZonedDateTime stop = start.plusMinutes(duration);

            if (!stop.isAfter(now)) {
                start = start.plusWeeks(1);
                stop = start.plusMinutes(duration);
            }

            if (earliest == null || start.isBefore(earliest.start())) {
                earliest = new ScheduleWindow(start, stop);
            }
        }
        return Optional.ofNullable(earliest);
    }

    private static void decodeDayArray(@Nullable JsonElement arrayEl, int slotIndex, List<ScheduleSlot> target) {
        if (arrayEl == null || !arrayEl.isJsonArray()) {
            return;
        }
        JsonArray days = arrayEl.getAsJsonArray();
        for (int day = 0; day < Math.min(7, days.size()); day++) {
            JsonElement entryEl = days.get(day);
            if (!entryEl.isJsonArray()) {
                continue;
            }
            JsonArray entry = entryEl.getAsJsonArray();
            if (entry.size() < 3) {
                continue;
            }
            LocalTime startTime = parseLocalTime(entry.get(0).getAsString());
            int duration = entry.get(1).getAsInt();
            boolean edgecut = entry.get(2).getAsInt() == 1;
            target.add(new ScheduleSlot(day, slotIndex, startTime, duration, edgecut, List.of(), duration > 0));
        }
    }

    private static JsonArray encodeDayArray(ScheduleModel model, int slotIndex) {
        JsonArray days = new JsonArray();
        for (int day = 0; day < 7; day++) {
            Optional<ScheduleSlot> maybeSlot = model.getSlot(day, slotIndex);
            ScheduleSlot slot = maybeSlot.isPresent() ? maybeSlot.get()
                    : new ScheduleSlot(day, slotIndex, LocalTime.MIDNIGHT, 0, false, List.of(), false);
            JsonArray entry = new JsonArray();
            entry.add(HH_MM.format(slot.startTime()));
            entry.add(slot.isActive() ? slot.durationMinutes() : 0);
            entry.add(slot.edgecut() ? 1 : 0);
            days.add(entry);
        }
        return days;
    }

    private static LocalTime parseLocalTime(String value) {
        try {
            return LocalTime.parse(value, HH_MM);
        } catch (DateTimeParseException e) {
            return LocalTime.MIDNIGHT;
        }
    }

    private static @Nullable JsonObject getNestedObject(JsonObject root, String... keys) {
        JsonObject current = root;
        for (String key : keys) {
            JsonElement el = current.get(key);
            if (el == null || !el.isJsonObject()) {
                return null;
            }
            current = el.getAsJsonObject();
        }
        return current;
    }

    private static int getInt(JsonObject obj, String key, int defaultValue) {
        JsonElement el = obj.get(key);
        if (el != null && el.isJsonPrimitive() && el.getAsJsonPrimitive().isNumber()) {
            return el.getAsInt();
        }
        return defaultValue;
    }
}

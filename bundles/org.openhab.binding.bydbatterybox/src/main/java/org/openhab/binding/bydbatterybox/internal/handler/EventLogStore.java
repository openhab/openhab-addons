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
package org.openhab.binding.bydbatterybox.internal.handler;

import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.Map;
import java.util.Set;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.bydbatterybox.internal.dto.EventRecord;
import org.openhab.core.storage.Storage;
import org.openhab.core.thing.ThingUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;

/**
 * Remembers the newest event log entry of every unit across restarts, so that the binding reads a log only as far
 * back as openHAB missed instead of as far back as the battery offers.
 * <p>
 * It also remembers what the history of a unit was recovered with, which a position alone does not say: a log
 * read while no item was linked advances the position although the history reached nobody, a channel that is
 * linked later has to be filled from a new reading, and a log has to be read again when more pages are allowed
 * than the history was read with.
 * <p>
 * The position belongs to one battery: a replaced battery starts its logs over, and an entry of the old one would
 * never be reached again. The serial number is therefore stored with the position and a position of another battery
 * is discarded.
 * <p>
 * The correction of the event times is stored with them, because it has to stay the same for as long as the stored
 * entries do: it is measured against a clock of one second resolution and would otherwise differ between two
 * readings of the same entry, which publishes that entry twice.
 *
 * @author Michael Weger - Initial contribution
 */
@NonNullByDefault
class EventLogStore {

    private static final String SERIAL_NUMBER = "serialNumber";
    private static final String CLOCK_OFFSET = "clockOffset";
    private static final String UNITS = "units";
    private static final String CODE = "code";
    private static final String TIME = "time";
    private static final String DATA = "data";
    private static final String HISTORY = "history";
    private static final String PAGES = "pages";
    private static final String FROM = "from";
    /** Pages a history was read with before the number became configurable, for a record that does not name it. */
    private static final int LEGACY_PAGES = 5;

    private final Logger logger = LoggerFactory.getLogger(EventLogStore.class);
    private final Storage<String> storage;
    private final String key;
    /** Guards {@link #removed} together with the write to the storage, so that no write can follow the removal. */
    private final Object lock = new Object();
    private boolean removed;

    EventLogStore(Storage<String> storage, ThingUID thingUID) {
        this.storage = storage;
        this.key = thingUID.getAsString();
    }

    /**
     * @param positions the newest entry of every unit when it was last read
     * @param recovered per unit what its history was recovered with
     * @param clockOffset whole seconds the event times are corrected by, {@code null} if none was pinned yet
     */
    record Stored(Map<Integer, EventRecord> positions, Map<Integer, EventTracker.Recovery> recovered,
            @Nullable Duration clockOffset) {
        static final Stored NOTHING = new Stored(Map.of(), Map.of(), null);
    }

    /**
     * @param serialNumber serial number of the battery that is being read
     * @return what was stored for this battery, or nothing
     */
    Stored load(String serialNumber) {
        String stored = storage.get(key);
        if (stored == null) {
            return Stored.NOTHING;
        }
        try {
            JsonObject root = object(JsonParser.parseString(stored), "root");
            if (!serialNumber.equals(string(root, SERIAL_NUMBER))) {
                logger.debug("Discarding the event log position of {}: it belongs to another battery", key);
                storage.remove(key);
                return Stored.NOTHING;
            }
            Map<Integer, EventRecord> positions = new HashMap<>();
            Map<Integer, EventTracker.Recovery> recovered = new HashMap<>();
            for (Map.Entry<String, JsonElement> entry : object(root.get(UNITS), UNITS).entrySet()) {
                int unit = Integer.parseInt(entry.getKey());
                JsonObject record = object(entry.getValue(), entry.getKey());
                positions.put(unit, new EventRecord(unit, primitive(record, CODE).getAsInt(),
                        LocalDateTime.parse(string(record, TIME)), HexFormat.of().parseHex(string(record, DATA))));
                // a member that is absent or a flag written before the channels were tracked counts as missing, so
                // that the log is read once more and the channels it reached are recorded
                JsonElement history = record.get(HISTORY);
                if (history != null && history.isJsonArray()) {
                    Set<String> channels = new HashSet<>();
                    // an element that is not a value names no channel; leaving it out only reads the log again
                    history.getAsJsonArray().forEach(channel -> {
                        if (channel.isJsonPrimitive()) {
                            channels.add(channel.getAsString());
                        }
                    });
                    JsonElement pages = record.get(PAGES);
                    // a history without a limit names none, which is also what a record of an earlier version says
                    JsonElement from = record.get(FROM);
                    recovered.put(unit,
                            new EventTracker.Recovery(channels,
                                    pages != null && pages.isJsonPrimitive() ? pages.getAsInt() : LEGACY_PAGES,
                                    from != null && from.isJsonPrimitive() ? Instant.parse(from.getAsString()) : null));
                }
            }
            // a record written before the correction was pinned names none, and one is pinned on the next reading
            JsonElement offset = root.get(CLOCK_OFFSET);
            return new Stored(positions, recovered,
                    offset != null && offset.isJsonPrimitive() ? Duration.ofSeconds(offset.getAsLong()) : null);
        } catch (JsonParseException | IllegalArgumentException | DateTimeException e) {
            // the text was written by another version of the binding, or the storage is damaged
            logger.warn("Discarding the unreadable event log position of {}: {}", key, e.getMessage());
            storage.remove(key);
            return Stored.NOTHING;
        }
    }

    void save(String serialNumber, @Nullable Duration clockOffset, Map<Integer, EventRecord> newestSeen,
            Map<Integer, EventTracker.Recovery> recovered) {
        JsonObject units = new JsonObject();
        newestSeen.forEach((unit, record) -> {
            JsonObject stored = new JsonObject();
            stored.addProperty(CODE, record.getCode());
            stored.addProperty(TIME, record.getTimestamp().toString());
            stored.addProperty(DATA, record.dataHex());
            EventTracker.Recovery done = recovered.getOrDefault(unit, EventTracker.Recovery.NONE);
            JsonArray channels = new JsonArray();
            done.channels().stream().sorted().forEach(channels::add);
            stored.add(HISTORY, channels);
            stored.addProperty(PAGES, done.pages());
            Instant from = done.from();
            if (from != null) {
                stored.addProperty(FROM, from.toString());
            }
            units.add(String.valueOf(unit), stored);
        });
        JsonObject root = new JsonObject();
        root.addProperty(SERIAL_NUMBER, serialNumber);
        if (clockOffset != null) {
            root.addProperty(CLOCK_OFFSET, clockOffset.toSeconds());
        }
        root.add(UNITS, units);
        synchronized (lock) {
            // the thing may have been removed while this text was built; writing it now would bring its position
            // back and a thing that is created again with the same UID would inherit it
            if (!removed) {
                storage.put(key, root.toString());
            }
        }
    }

    /**
     * Forgets the position of the thing for good. The polling job is only stopped after the thing was removed, so a
     * cycle that is still running would otherwise write the position of a thing that is gone back into the storage.
     */
    void remove() {
        synchronized (lock) {
            removed = true;
            storage.remove(key);
        }
    }

    private static String string(JsonObject object, String member) {
        return primitive(object, member).getAsString();
    }

    /**
     * The accessors of Gson report a member of an unexpected kind as an unchecked exception of a type that depends on
     * the kind, up to {@link NullPointerException} for a member that is not there at all. Every member is therefore
     * checked here, so that {@link #load} can discard the text of an earlier version or of a damaged database instead
     * of letting it break the reading of the event log for good.
     */
    private static JsonPrimitive primitive(JsonObject object, String member) {
        JsonElement value = object.get(member);
        if (value == null || !value.isJsonPrimitive()) {
            throw new JsonParseException("member " + member + " is missing or not a value");
        }
        return value.getAsJsonPrimitive();
    }

    private static JsonObject object(@Nullable JsonElement value, String member) {
        if (value == null || !value.isJsonObject()) {
            throw new JsonParseException("member " + member + " is missing or not an object");
        }
        return value.getAsJsonObject();
    }
}

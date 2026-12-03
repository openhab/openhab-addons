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
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.bydbatterybox.internal.dto.EventRecord;
import org.openhab.core.storage.Storage;
import org.openhab.core.thing.ThingUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;

/**
 * Remembers the newest event log entry of every unit across restarts, so that the binding reads a log only as far
 * back as openHAB missed instead of as far back as the battery offers.
 * <p>
 * The position belongs to one battery: a replaced battery starts its logs over, and an entry of the old one would
 * never be reached again. The serial number is therefore stored with the position and a position of another battery
 * is discarded.
 *
 * @author Michael Weger - Initial contribution
 */
@NonNullByDefault
class EventLogStore {

    private static final String SERIAL_NUMBER = "serialNumber";
    private static final String UNITS = "units";
    private static final String CODE = "code";
    private static final String TIME = "time";
    private static final String DATA = "data";

    private final Logger logger = LoggerFactory.getLogger(EventLogStore.class);
    private final Storage<String> storage;
    private final String key;

    EventLogStore(Storage<String> storage, ThingUID thingUID) {
        this.storage = storage;
        this.key = thingUID.getAsString();
    }

    /**
     * @param serialNumber serial number of the battery that is being read
     * @return the newest entry of every unit when it was last read, or empty if nothing was stored for this battery
     */
    Map<Integer, EventRecord> load(String serialNumber) {
        String stored = storage.get(key);
        if (stored == null) {
            return Map.of();
        }
        try {
            JsonObject root = JsonParser.parseString(stored).getAsJsonObject();
            if (!serialNumber.equals(string(root, SERIAL_NUMBER))) {
                logger.debug("Discarding the event log position of {}: it belongs to another battery", key);
                storage.remove(key);
                return Map.of();
            }
            Map<Integer, EventRecord> positions = new HashMap<>();
            for (Map.Entry<String, JsonElement> entry : root.getAsJsonObject(UNITS).entrySet()) {
                int unit = Integer.parseInt(entry.getKey());
                JsonObject record = entry.getValue().getAsJsonObject();
                positions.put(unit, new EventRecord(unit, record.get(CODE).getAsInt(),
                        LocalDateTime.parse(string(record, TIME)), HexFormat.of().parseHex(string(record, DATA))));
            }
            return positions;
        } catch (JsonParseException | IllegalStateException | IllegalArgumentException | DateTimeException e) {
            // the text was written by another version of the binding, or the storage is damaged
            logger.warn("Discarding the unreadable event log position of {}: {}", key, e.getMessage());
            storage.remove(key);
            return Map.of();
        }
    }

    void save(String serialNumber, Map<Integer, EventRecord> newestSeen) {
        JsonObject units = new JsonObject();
        newestSeen.forEach((unit, record) -> {
            JsonObject stored = new JsonObject();
            stored.addProperty(CODE, record.getCode());
            stored.addProperty(TIME, record.getTimestamp().toString());
            stored.addProperty(DATA, record.dataHex());
            units.add(String.valueOf(unit), stored);
        });
        JsonObject root = new JsonObject();
        root.addProperty(SERIAL_NUMBER, serialNumber);
        root.add(UNITS, units);
        storage.put(key, root.toString());
    }

    void remove() {
        storage.remove(key);
    }

    private static String string(JsonObject object, String member) {
        JsonElement value = object.get(member);
        if (value == null) {
            throw new JsonParseException("missing member " + member);
        }
        return value.getAsString();
    }
}

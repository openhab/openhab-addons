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
package org.openhab.binding.moonraker.test.server;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Objects;

import org.eclipse.jdt.annotation.NonNullByDefault;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * In-memory Klipper objects exposed by the test server.
 *
 * @author Martin Grześlowski - Initial contribution
 */
@NonNullByDefault
public final class FakePrinter {
    private final Object stateLock = new Object();
    private JsonObject status = fixture("objects");
    private long eventTime = 100;
    private String klippy = "ready";

    public JsonObject info() {
        synchronized (stateLock) {
            JsonObject info = new JsonObject();
            info.addProperty("klippy_connected", !"disconnected".equals(klippy));
            info.addProperty("klippy_state", klippy);
            info.addProperty("moonraker_version", "v0.9.3-test");
            return info;
        }
    }

    public void klippy(String state) {
        synchronized (stateLock) {
            klippy = state;
        }
    }

    public void reboot() {
        synchronized (stateLock) {
            status = fixture("objects");
            eventTime = 1;
        }
    }

    public JsonObject snapshot(JsonObject selection) {
        synchronized (stateLock) {
            JsonObject response = new JsonObject();
            response.addProperty("eventtime", eventTime);
            response.add("status", select(status, selection).deepCopy());
            return response;
        }
    }

    static JsonObject select(JsonObject supplied, JsonObject selection) {
        JsonObject selected = new JsonObject();
        selection.entrySet().forEach(entry -> {
            String name = entry.getKey();
            if (!(supplied.get(name) instanceof JsonObject values)) {
                return;
            }
            if (entry.getValue().isJsonArray()) {
                JsonObject attributes = new JsonObject();
                for (JsonElement field : entry.getValue().getAsJsonArray()) {
                    String attribute = field.getAsString();
                    if (values.has(attribute)) {
                        attributes.add(attribute, values.get(attribute));
                    }
                }
                selected.add(name, attributes);
            } else {
                selected.add(name, values);
            }
        });
        return selected;
    }

    public JsonObject names() {
        synchronized (stateLock) {
            JsonArray names = new JsonArray();
            status.keySet().forEach(names::add);
            JsonObject result = new JsonObject();
            result.add("objects", names);
            return result;
        }
    }

    public void remove(String object) {
        synchronized (stateLock) {
            status.remove(object);
            eventTime++;
        }
    }

    public JsonArray apply(JsonObject patch) {
        synchronized (stateLock) {
            patch.entrySet().forEach(entry -> {
                String name = entry.getKey();
                JsonObject changes = entry.getValue().getAsJsonObject();
                if (!(status.get(name) instanceof JsonObject)) {
                    status.add(name, new JsonObject());
                }
                JsonObject component = status.getAsJsonObject(name);
                changes.entrySet().forEach(field -> component.add(field.getKey(), field.getValue().deepCopy()));
            });
            JsonArray params = new JsonArray();
            params.add(patch);
            params.add(++eventTime);
            return params;
        }
    }

    public JsonObject job(String state, String filename, double progress, int duration) {
        JsonObject values = new JsonObject();
        values.addProperty("filename", filename);
        values.addProperty("state", state);
        values.addProperty("print_duration", duration);
        values.addProperty("total_duration", duration + 5);
        JsonObject sdCard = new JsonObject();
        sdCard.addProperty("progress", progress);
        JsonObject pause = new JsonObject();
        pause.addProperty("is_paused", "paused".equals(state));
        JsonObject changes = new JsonObject();
        changes.add("print_stats", values);
        changes.add("virtual_sdcard", sdCard);
        changes.add("pause_resume", pause);
        return changes;
    }

    public JsonObject jobTransition(String state) {
        synchronized (stateLock) {
            JsonObject print = status.getAsJsonObject("print_stats");
            double progress = status.getAsJsonObject("virtual_sdcard").get("progress").getAsDouble();
            return job(state, print.get("filename").getAsString(), progress, print.get("print_duration").getAsInt());
        }
    }

    public static JsonObject fixture(String name) {
        try (var stream = Objects.requireNonNull(FakePrinter.class.getResourceAsStream("/fixtures/" + name + ".json"));
                var reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
            return JsonParser.parseReader(reader).getAsJsonObject();
        } catch (IOException e) {
            throw new IllegalStateException("Cannot load fake Moonraker fixture " + name, e);
        }
    }

    public static JsonObject json(String value) {
        return JsonParser.parseString(value).getAsJsonObject();
    }

    public static JsonElement result(JsonObject message, String field) {
        return message.has(field) ? message.get(field) : JsonNull.INSTANCE;
    }
}

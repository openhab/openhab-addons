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
package org.openhab.binding.moonraker.internal.api;

import static org.openhab.binding.moonraker.internal.api.dto.MoonrakerJson.*;

import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.moonraker.internal.api.MoonrakerRestClient.Failure;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

/**
 * Provides the protocol operations used by the printer handler and commands.
 *
 * @author Martin Grześlowski - Initial contribution
 */
@NonNullByDefault
public final class MoonrakerApi {
    private final MoonrakerRestClient rest;
    private final AuthenticationService authentication;

    public MoonrakerApi(MoonrakerRestClient rest, AuthenticationService authentication) {
        this.rest = rest;
        this.authentication = authentication;
    }

    public JsonObject serverInfo() {
        JsonObject info = get("/server/info", Map.of());
        String state = string(info, "klippy_state");
        if (bool(info, "klippy_connected") == null || state == null || state.isBlank()) {
            throw new Failure(0, "Invalid Moonraker server information");
        }
        return info;
    }

    public JsonObject printerInfo() {
        return get("/printer/info", Map.of());
    }

    public JsonObject processStats() {
        return get("/machine/proc_stats", Map.of());
    }

    public JsonObject directoryInfo() {
        return get("/server/files/directory", Map.of("path", "gcodes"));
    }

    public JsonObject metadata(String filename) {
        return get("/server/files/metadata", Map.of("filename", filename));
    }

    public Map<String, String> webSocketHeaders() {
        return authentication.headers();
    }

    public Set<String> objects() {
        var objects = get("/printer/objects/list", Map.of()).get("objects");
        if (objects == null || !objects.isJsonArray()) {
            throw new Failure(0, "Invalid Moonraker printer object list");
        }
        return objects.getAsJsonArray().asList().stream() //
                .map(value -> {
                    if (value instanceof JsonPrimitive name && name.isString() && !name.getAsString().isBlank()) {
                        return name.getAsString();
                    }
                    throw new Failure(0, "Invalid Moonraker printer object name");
                }) //
                .collect(Collectors.toUnmodifiableSet());
    }

    public JsonObject query(Map<String, @Nullable String> objects) {
        Map<String, String> fields = new TreeMap<>();
        objects.forEach((name, value) -> fields.put(name, value == null ? "" : value));
        JsonObject response = get("/printer/objects/query", fields);
        Double eventTime = number(response, "eventtime");
        if (eventTime == null || eventTime < 0 || !(response.get("status") instanceof JsonObject)) {
            throw new Failure(0, "Invalid Moonraker printer snapshot");
        }
        return response;
    }

    public void start(String filename) {
        JsonObject body = new JsonObject();
        body.addProperty("filename", filename);
        requireAcknowledgement(request("/printer/print/start", Map.of(), body));
    }

    public void printControl(String operation) {
        requireAcknowledgement(request("/printer/print/" + operation, Map.of(), new JsonObject()));
    }

    public void gcode(String script) {
        JsonObject body = new JsonObject();
        body.addProperty("script", script);
        requireAcknowledgement(request("/printer/gcode/script", Map.of(), body));
    }

    private static void requireAcknowledgement(JsonElement response) {
        if (!response.isJsonPrimitive() || !response.getAsJsonPrimitive().isString()
                || !"ok".equals(response.getAsString())) {
            throw new Failure(0, "Invalid Moonraker command acknowledgement");
        }
    }

    private JsonObject get(String path, Map<String, String> query) {
        JsonElement response = request(path, query, null);
        if (!response.isJsonObject()) {
            throw new Failure(0, "Moonraker returned an invalid result");
        }
        return response.getAsJsonObject();
    }

    private JsonElement request(String path, Map<String, String> query, @Nullable JsonObject body) {
        Map<String, String> headers = authentication.headers();
        try {
            return rest.request(path, query, body, headers);
        } catch (Failure failure) {
            if (failure.status() != 401 && failure.status() != 403) {
                throw failure;
            }
            authentication.rejected(headers);
            if (body != null) {
                throw failure;
            }
            return rest.request(path, query, null, authentication.headers());
        }
    }
}

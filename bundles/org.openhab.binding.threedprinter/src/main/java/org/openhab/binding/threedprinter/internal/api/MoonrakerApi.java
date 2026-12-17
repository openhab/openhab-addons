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
package org.openhab.binding.threedprinter.internal.api;

import static org.openhab.binding.threedprinter.internal.api.dto.MoonrakerJson.*;

import java.net.URI;
import java.util.ArrayList;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.ContentResponse;
import org.eclipse.jetty.http.HttpHeader;
import org.openhab.binding.threedprinter.internal.api.MoonrakerRestClient.Failure;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.JsonArray;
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
    private static final Set<String> SNAPSHOT_MEDIA_TYPES = Set.of("image/jpeg", "image/png", "image/webp",
            "image/gif");

    public record CameraSnapshot(byte[] data, String mediaType) {
    }

    private static final long MAX_SNAPMAKER_FRAME_AGE_MILLIS = 5000;

    private final Logger logger = LoggerFactory.getLogger(MoonrakerApi.class);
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

    public byte @Nullable [] thumbnail(String filename, JsonObject metadata) {
        if (!(metadata.get("thumbnails") instanceof JsonArray thumbnails)) {
            return null;
        }
        String largest = null;
        double largestSize = -1;
        for (JsonElement element : thumbnails) {
            JsonObject entry = object(element);
            String relativePath = string(entry, "relative_path");
            Double size = number(entry, "size");
            if (relativePath != null && !relativePath.isBlank() && size != null && size > largestSize) {
                largest = relativePath;
                largestSize = size;
            }
        }
        if (largest == null) {
            return null;
        }
        String directory = filename.substring(0, filename.lastIndexOf('/') + 1);
        var encoded = new ArrayList<String>();
        for (String segment : (directory + largest).split("/", -1)) {
            if (segment.isBlank() || ".".equals(segment) || "..".equals(segment) || segment.indexOf('\\') >= 0) {
                return null;
            }
            encoded.add(MoonrakerRestClient.encode(segment));
        }
        String path = "/server/files/gcodes/" + String.join("/", encoded);
        return authenticated(headers -> rest.bytes(path, headers), true);
    }

    public @Nullable CameraSnapshot cameraSnapshot(@Nullable URI override, Runnable wakeSnapmakerCamera) {
        URI url = override != null ? override : discoverCamera();
        if (url == null) {
            return null;
        }
        boolean snapmaker = rest.isSnapmakerSnapshot(url);
        if (snapmaker) {
            wakeSnapmakerCamera.run();
        }
        var response = rest.isMoonrakerFile(url) ? authenticated(headers -> rest.snapshot(url, headers), true)
                : rest.snapshot(url, Map.of());
        if (snapmaker && isStaleSnapmakerFrame(response)) {
            return null;
        }
        String mediaType = response.getMediaType();
        if (mediaType == null || !SNAPSHOT_MEDIA_TYPES.contains(mediaType.toLowerCase(Locale.ROOT))
                || response.getContent().length == 0) {
            throw new Failure(0, "Camera snapshot response did not contain a supported image");
        }
        return new CameraSnapshot(response.getContent(), mediaType.toLowerCase(Locale.ROOT));
    }

    private boolean isStaleSnapmakerFrame(ContentResponse response) {
        // The U1 can keep serving its last JPEG after its camera monitor goes idle.
        var headers = response.getHeaders();
        try {
            long date = headers.getDateField(HttpHeader.DATE);
            long modified = headers.getDateField(HttpHeader.LAST_MODIFIED);
            return date >= 0 && modified >= 0 && date - modified > MAX_SNAPMAKER_FRAME_AGE_MILLIS;
        } catch (IllegalArgumentException e) {
            logger.debug("Invalid Snapmaker camera snapshot timestamp", e);
            return false;
        }
    }

    private @Nullable URI discoverCamera() {
        if (!(get("/server/webcams/list", Map.of()).get("webcams") instanceof JsonArray webcams)) {
            throw new Failure(0, "Invalid Moonraker webcam list");
        }
        for (JsonElement element : webcams) {
            JsonObject webcam = object(element);
            String snapshotUrl = string(webcam, "snapshot_url");
            if (Boolean.TRUE.equals(bool(webcam, "enabled")) && snapshotUrl != null && !snapshotUrl.isBlank()) {
                URI url = rest.cameraUrl(snapshotUrl);
                if (url != null) {
                    return url;
                }
            }
        }
        return null;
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
        return authenticated(headers -> rest.request(path, query, body, headers), body == null);
    }

    private <T> T authenticated(Function<Map<String, String>, T> request, boolean retryable) {
        Map<String, String> headers = authentication.headers();
        try {
            return request.apply(headers);
        } catch (Failure failure) {
            if (failure.status() != 401 && failure.status() != 403) {
                throw failure;
            }
            authentication.rejected(headers);
            if (!retryable) {
                throw failure;
            }
            return request.apply(authentication.headers());
        }
    }
}

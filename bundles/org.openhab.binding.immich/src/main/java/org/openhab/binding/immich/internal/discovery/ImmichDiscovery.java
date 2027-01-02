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
package org.openhab.binding.immich.internal.discovery;

import static org.openhab.binding.immich.internal.ImmichBindingConstants.DEFAULT_SERVER_PORT;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.immich.internal.api.ImmichApiClient;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonSyntaxException;

/**
 * Helpers for Immich server discovery.
 *
 * @author Zachary Christiansen - Initial contribution
 */
@NonNullByDefault
public final class ImmichDiscovery {

    public static final String WELL_KNOWN_PATH = "/.well-known/immich";
    public static final String PING_PATH = "/api/server/ping";

    private static final Pattern UNSAFE_THING_ID = Pattern.compile("[^A-Za-z0-9_-]");

    private ImmichDiscovery() {
    }

    public static String normalizeBaseUrl(String url) {
        return ImmichApiClient.trimTrailingSlash(url);
    }

    public static List<String> candidateUrlsForHint(String hint) {
        String trimmed = hint.trim();
        if (trimmed.isEmpty()) {
            return List.of();
        }
        if (startsWithHttp(trimmed)) {
            return List.of(normalizeBaseUrl(trimmed));
        }

        List<String> urls = new ArrayList<>();
        if (trimmed.contains(":") && !trimmed.startsWith("[")) {
            urls.add(normalizeBaseUrl("http://" + trimmed));
            urls.add(normalizeBaseUrl("https://" + trimmed));
        } else {
            urls.add(normalizeBaseUrl("http://" + trimmed + ":" + DEFAULT_SERVER_PORT));
            urls.add(normalizeBaseUrl("http://" + trimmed));
            urls.add(normalizeBaseUrl("https://" + trimmed));
        }
        return urls;
    }

    /**
     * Keeps letters, digits, hyphen, and underscore so the value can be used as an openHAB Thing UID segment.
     */
    public static String sanitizeThingId(String value) {
        return UNSAFE_THING_ID.matcher(value).replaceAll("_");
    }

    public static String thingIdFromUrl(String url) {
        try {
            URI uri = URI.create(url);
            String host = uri.getHost();
            String id = host != null && !host.isBlank() ? host : url;
            int port = uri.getPort();
            if (port > 0 && port != DEFAULT_SERVER_PORT) {
                id = id + "_" + port;
            }
            String sanitized = UNSAFE_THING_ID.matcher(id).replaceAll("_");
            return sanitized.isBlank() ? "immich" : sanitized;
        } catch (IllegalArgumentException e) {
            String sanitized = UNSAFE_THING_ID.matcher(url).replaceAll("_");
            return sanitized.isBlank() ? "immich" : sanitized;
        }
    }

    public static String labelForUrl(String url) {
        try {
            URI uri = URI.create(url);
            String host = uri.getHost();
            if (host == null || host.isBlank()) {
                return "Immich Server";
            }
            int port = uri.getPort();
            if (port > 0 && port != DEFAULT_SERVER_PORT) {
                return "Immich Server (" + host + ":" + port + ")";
            }
            return "Immich Server (" + host + ")";
        } catch (IllegalArgumentException e) {
            return "Immich Server";
        }
    }

    public static boolean isWellKnownResponse(String body) {
        JsonObject root = parseObject(body);
        if (root == null) {
            return false;
        }
        JsonElement api = root.get("api");
        if (api == null || !api.isJsonObject()) {
            return false;
        }
        JsonElement endpoint = api.getAsJsonObject().get("endpoint");
        return endpoint != null && endpoint.isJsonPrimitive() && !endpoint.getAsString().isBlank();
    }

    public static boolean isPingResponse(String body) {
        JsonObject root = parseObject(body);
        if (root == null) {
            return false;
        }
        JsonElement res = root.get("res");
        return res != null && res.isJsonPrimitive() && "pong".equalsIgnoreCase(res.getAsString());
    }

    private static boolean startsWithHttp(String value) {
        String lower = value.toLowerCase(Locale.ROOT);
        return lower.startsWith("http://") || lower.startsWith("https://");
    }

    private static @Nullable JsonObject parseObject(String body) {
        try {
            JsonElement root = JsonParser.parseString(body);
            if (!root.isJsonObject()) {
                return null;
            }
            return root.getAsJsonObject();
        } catch (JsonSyntaxException e) {
            return null;
        }
    }
}

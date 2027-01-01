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
package org.openhab.binding.gardena.internal;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.http.HttpFields;
import org.eclipse.jetty.util.Fields;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;

/**
 * Formats Gardena HTTP traffic for trace logging, with credentials and signed URLs redacted.
 *
 * @author Leo Siepel - Initial contribution
 */
@NonNullByDefault
final class GardenaHttpTrace {
    private static final String REDACTED = "<redacted>";
    private static final Set<String> SENSITIVE_HEADERS = Set.of("authorization", "proxy-authorization", "x-api-key",
            "cookie", "set-cookie", "location", "content-location", "link");
    private static final Set<String> SENSITIVE_JSON_FIELDS = Set.of("accesstoken", "apikey", "authorization",
            "clientid", "clientsecret", "cookie", "idtoken", "refreshtoken", "token", "url", "websocketurl", "xapikey");

    private final List<String> credentials = new ArrayList<>();

    GardenaHttpTrace(@Nullable String... credentials) {
        for (String credential : credentials) {
            if (credential != null && !credential.isEmpty()) {
                this.credentials.add(credential);
            }
        }
        this.credentials.sort(Comparator.comparingInt(String::length).reversed());
    }

    String headers(HttpFields headers) {
        return headers.stream()
                .map(field -> field.getName() + ": "
                        + (SENSITIVE_HEADERS.contains(field.getLowerCaseName()) ? REDACTED : redact(field.getValue())))
                .collect(Collectors.joining(", ", "[", "]"));
    }

    String form(Fields fields) {
        return fields.stream()
                .map(field -> field.getName() + "="
                        + ("grant_type".equals(field.getName()) ? redact(field.getValue()) : REDACTED))
                .collect(Collectors.joining("&"));
    }

    String body(@Nullable String body, boolean sensitiveEndpoint) {
        if (body == null || body.isBlank()) {
            return "(empty)";
        }
        try {
            JsonElement json = JsonParser.parseString(body);
            if (json.isJsonObject() || json.isJsonArray()) {
                return redactJson(json).toString();
            }
        } catch (JsonParseException ignored) {
            // Some HTTP errors are returned as plain text.
        }
        // A malformed token or WebSocket provisioning response can contain unrecognized credentials.
        return sensitiveEndpoint ? "(non-JSON body redacted)" : redact(body);
    }

    String redact(@Nullable String value) {
        String text = value == null ? "" : value;
        for (String credential : credentials) {
            text = text.replace(credential, REDACTED);
        }
        return text;
    }

    private JsonElement redactJson(JsonElement json) {
        if (json instanceof JsonObject object) {
            object.entrySet().forEach(entry -> {
                String name = entry.getKey().toLowerCase(Locale.ROOT).replace("_", "").replace("-", "");
                entry.setValue(SENSITIVE_JSON_FIELDS.contains(name) ? new JsonPrimitive(REDACTED)
                        : redactJson(entry.getValue()));
            });
        } else if (json instanceof JsonArray array) {
            for (int i = 0; i < array.size(); i++) {
                array.set(i, redactJson(array.get(i)));
            }
        } else if (json instanceof JsonPrimitive primitive && primitive.isString()) {
            return new JsonPrimitive(redact(primitive.getAsString()));
        }
        return json;
    }
}

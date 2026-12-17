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
package org.openhab.binding.amazonechocontrol.internal.util;

import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.http.HttpField;
import org.eclipse.jetty.http.HttpFields;
import org.eclipse.jetty.http.HttpHeader;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;

/**
 * The {@link HttpUtil} implements utility methods for HTTP requests
 *
 * @author Jan N. Klug - Initial contribution
 */
@NonNullByDefault
public class HttpUtil {
    private static final String HIDDEN = "***";

    private static final Set<String> SECRET_HEADERS = Set.of("authorization", "cookie", "csrf");
    private static final Set<String> SECRET_NAMES = Set.of("password", "email", "source_token", "access_token",
            "refresh_token", "token", "authorization_code", "code_verifier", "device_private_key", "adp_token",
            "website_cookies", "cookies", "openid.oa2.access_token", "openid.oa2.authorization_code");
    private static final Pattern SECRET_PARAMETER = Pattern.compile("(^|[?&])("
            + SECRET_NAMES.stream().map(Pattern::quote).collect(Collectors.joining("|")) + ")=[^&\\s\"'<>]*",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern AMAZON_TOKEN = Pattern.compile("\\bAt[a-z]{2}(?:\\||%7[Cc])[^\"&\\s,;\\\\]+");
    private static final Pattern COOKIE_VALUE = Pattern.compile("^([^=;]*)=[^;]*");

    private HttpUtil() {
        // prevent instantiation
    }

    /**
     * Formats headers for the log, with credential headers, cookie values and secrets in other headers hidden.
     */
    public static String logToString(HttpFields httpFields) {
        return "[" + httpFields.stream().map(field -> field.getName() + "=" + redactedValue(field))
                .collect(Collectors.joining(",")) + "]";
    }

    /**
     * Hides Amazon tokens and the values of the form fields, query parameters and JSON members that hold credentials.
     */
    static String redact(@Nullable String text) {
        if (text == null) {
            return "null";
        }
        String redacted = parseJson(text).map(json -> redactMembers(json).toString())
                .orElseGet(() -> SECRET_PARAMETER.matcher(text).replaceAll("$1$2=" + HIDDEN));
        return AMAZON_TOKEN.matcher(redacted).replaceAll(HIDDEN);
    }

    private static String redactedValue(HttpField field) {
        if (field.getHeader() == HttpHeader.SET_COOKIE) {
            return COOKIE_VALUE.matcher(field.getValue()).replaceFirst("$1=" + HIDDEN);
        }
        return SECRET_HEADERS.contains(field.getLowerCaseName()) ? HIDDEN : redact(field.getValue());
    }

    private static Optional<JsonElement> parseJson(String text) {
        String trimmed = text.strip();
        if (!trimmed.startsWith("{") && !trimmed.startsWith("[")) {
            return Optional.empty();
        }
        try {
            return Optional.of(JsonParser.parseString(trimmed));
        } catch (JsonParseException e) {
            return Optional.empty();
        }
    }

    private static JsonElement redactMembers(JsonElement element) {
        if (element instanceof JsonObject object) {
            JsonObject redacted = new JsonObject();
            object.entrySet().forEach(member -> redacted.add(member.getKey(),
                    isSecret(member.getKey()) ? new JsonPrimitive(HIDDEN) : redactMembers(member.getValue())));
            return redacted;
        }
        if (element instanceof JsonArray array) {
            JsonArray redacted = new JsonArray();
            array.forEach(item -> redacted.add(redactMembers(item)));
            return redacted;
        }
        return element;
    }

    private static boolean isSecret(String name) {
        return SECRET_NAMES.contains(name.toLowerCase(Locale.ROOT));
    }
}

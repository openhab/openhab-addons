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
package org.openhab.binding.threedprinter.internal.api.dto;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * Reads optional fields from Moonraker's extensible JSON responses.
 *
 * @author Martin Grześlowski - Initial contribution
 */
@NonNullByDefault
public final class MoonrakerJson {
    private MoonrakerJson() {
    }

    public static JsonObject object(@Nullable JsonElement value) {
        return value != null && value.isJsonObject() ? value.getAsJsonObject() : new JsonObject();
    }

    public static JsonArray array(@Nullable JsonElement value) {
        return value != null && value.isJsonArray() ? value.getAsJsonArray() : new JsonArray();
    }

    public static @Nullable JsonElement at(JsonObject json, String... path) {
        JsonElement current = json;
        for (String part : path) {
            if (current == null || !current.isJsonObject()) {
                return null;
            }
            current = current.getAsJsonObject().get(part);
        }
        return current;
    }

    public static @Nullable String string(JsonObject json, String... path) {
        JsonElement value = at(json, path);
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isString() ? value.getAsString()
                : null;
    }

    public static @Nullable Double number(JsonObject json, String... path) {
        return number(at(json, path));
    }

    public static @Nullable Double number(@Nullable JsonElement value) {
        if (value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber()) {
            double number = value.getAsDouble();
            if (Double.isFinite(number)) {
                return number;
            }
        }
        return null;
    }

    public static @Nullable Boolean bool(JsonObject json, String... path) {
        JsonElement value = at(json, path);
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isBoolean() ? value.getAsBoolean()
                : null;
    }

    public static @Nullable Double coordinate(JsonObject json, String field, int axis) {
        JsonArray values = array(json.get(field));
        return axis < values.size() ? number(values.get(axis)) : null;
    }
}

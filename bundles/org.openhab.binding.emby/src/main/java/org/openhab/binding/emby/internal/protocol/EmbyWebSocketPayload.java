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
package org.openhab.binding.emby.internal.protocol;

import java.lang.reflect.Type;
import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.emby.internal.model.EmbyPlayStateModel;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.reflect.TypeToken;

/**
 * Parses Emby websocket frames. Only {@code Sessions} payloads are a JSON array of
 * play-state objects; other message types (ServerRestarting, KeepAlive, …) must not
 * be treated as session lists.
 *
 * @author Zachary Christiansen - Initial contribution
 */
@NonNullByDefault
public final class EmbyWebSocketPayload {

    private static final Type SESSION_LIST_TYPE = new TypeToken<List<EmbyPlayStateModel>>() {
    }.getType();

    private EmbyWebSocketPayload() {
    }

    public static JsonObject parseObject(String message) {
        return JsonParser.parseString(message).getAsJsonObject();
    }

    public static String messageType(JsonObject json) {
        JsonElement type = json.get("MessageType");
        if (type == null || type.isJsonNull()) {
            return "";
        }
        return type.getAsString();
    }

    public static boolean isSessionList(String messageType) {
        return "Sessions".equals(messageType);
    }

    /**
     * @return the session list, or {@code null} if this frame is not a Sessions array
     */
    public static @Nullable List<EmbyPlayStateModel> parseSessions(JsonObject json, Gson mapper) {
        if (!isSessionList(messageType(json))) {
            return null;
        }
        JsonElement data = json.get("Data");
        if (data == null || !data.isJsonArray()) {
            return List.of();
        }
        JsonArray dataArr = data.getAsJsonArray();
        @SuppressWarnings("unchecked")
        List<EmbyPlayStateModel> states = (List<EmbyPlayStateModel>) mapper.fromJson(dataArr, SESSION_LIST_TYPE);
        return states != null ? states : List.of();
    }
}

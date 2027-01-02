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
package org.openhab.binding.ecovacs.internal.api.impl.dto.response.deviceapi.json;

import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.ecovacs.internal.api.model.CleanMode;

import com.google.gson.Gson;
import com.google.gson.JsonElement;

/**
 * State and active task type reported by GOAT mowers over either command family.
 *
 * @author Stefan Höhn - Initial contribution
 */
public class MowerStateReport {
    public @Nullable String state;
    public @Nullable Task cleanState;

    public static class Task {
        public @Nullable String motionState;
        public @Nullable String type;
        public @Nullable JsonElement content;
    }

    public @Nullable String getTaskType() {
        Task task = cleanState;
        if (task == null) {
            return null;
        }
        JsonElement content = task.content;
        if (content != null && content.isJsonObject()) {
            JsonElement type = content.getAsJsonObject().get("type");
            if (type != null && type.isJsonPrimitive() && type.getAsJsonPrimitive().isString()) {
                return type.getAsString();
            }
        }
        return task.type;
    }

    public @Nullable CleanMode getMode(Gson gson) {
        Task task = cleanState;
        String motion = task != null ? task.motionState : null;
        if ("goCharging".equals(state)) {
            return CleanMode.RETURNING;
        }
        if ("working".equals(motion)) {
            // Some GOATs omit the type in a working report.
            CleanMode mode = gson.fromJson(getTaskType(), CleanMode.class);
            return mode != null ? mode : CleanMode.AUTO;
        }
        return gson.fromJson(motion != null ? motion : state, CleanMode.class);
    }
}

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
package org.openhab.binding.ecovacs.internal.api.commands;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.ecovacs.internal.api.impl.ProtocolVersion;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * Starts or controls a GOAT mowing task using the device's mowing command family.
 *
 * @author Stefan Höhn - Initial contribution
 */
@NonNullByDefault
public class MowerCleanCommand extends AbstractNoResponseCommand {
    private final String action;
    private final boolean v2;
    private final String taskType;
    private final @Nullable String taskValue;

    public MowerCleanCommand(String action) {
        this(action, false, "auto", null);
    }

    public MowerCleanCommand(String action, boolean v2, String taskType, @Nullable String taskValue) {
        this.action = action;
        this.v2 = v2;
        this.taskType = taskType;
        this.taskValue = taskValue;
    }

    public boolean startsTask() {
        return "start".equals(action);
    }

    public String getTaskType() {
        return taskType;
    }

    @Override
    public String getName(ProtocolVersion version) {
        if (version == ProtocolVersion.XML) {
            throw new IllegalStateException("Mower commands are not supported for XML");
        }
        return v2 ? "clean_V2" : "clean";
    }

    @Override
    protected String getHeaderVersion() {
        // Legacy GOAT firmware selects the mowing payload parser by header version.
        return v2 ? super.getHeaderVersion() : "0.0.22";
    }

    @Override
    protected @Nullable JsonElement getJsonPayloadArgs(ProtocolVersion version) {
        JsonObject args = new JsonObject();
        args.addProperty("act", action);
        JsonObject content = new JsonObject();
        if (!v2 || startsTask()) {
            content.addProperty("type", taskType);
            if (taskValue != null) {
                content.addProperty("value", taskValue);
            }
        } else if ("pause".equals(action) || "stop".equals(action)) {
            content.addProperty("type", "");
        }
        args.add("content", content);
        return args;
    }
}

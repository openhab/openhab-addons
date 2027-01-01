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
import org.openhab.binding.ecovacs.internal.api.model.CleaningIntensity;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * @author Andreas Rothstein - Initial contribution
 */
@NonNullByDefault
public class SetCleaningIntensityCommand extends AbstractNoResponseCommand {
    private final CleaningIntensity intensity;

    public SetCleaningIntensityCommand(CleaningIntensity intensity) {
        this.intensity = intensity;
    }

    @Override
    public String getName(ProtocolVersion version) {
        return "setCustomAreaMode";
    }

    @Override
    protected @Nullable JsonElement getJsonPayloadArgs(ProtocolVersion version) {
        JsonObject args = new JsonObject();
        args.addProperty("sweepMode", intensity.toJsonValue());
        return args;
    }
}

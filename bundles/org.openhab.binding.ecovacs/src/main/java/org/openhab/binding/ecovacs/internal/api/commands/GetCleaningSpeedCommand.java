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
import org.openhab.binding.ecovacs.internal.api.impl.ProtocolVersion;
import org.openhab.binding.ecovacs.internal.api.impl.dto.response.portal.AbstractPortalIotCommandResponse;
import org.openhab.binding.ecovacs.internal.api.impl.dto.response.portal.PortalIotCommandJsonResponse;
import org.openhab.binding.ecovacs.internal.api.model.CleaningSpeed;
import org.openhab.binding.ecovacs.internal.api.util.DataParsingException;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * @author Andreas Rothstein - Initial contribution
 */
@NonNullByDefault
public class GetCleaningSpeedCommand extends IotDeviceCommand<CleaningSpeed> {
    @Override
    public String getName(ProtocolVersion version) {
        return "getCustomAreaMode";
    }

    @Override
    public CleaningSpeed convertResponse(AbstractPortalIotCommandResponse response, ProtocolVersion version, Gson gson)
            throws DataParsingException {
        if (!(response instanceof PortalIotCommandJsonResponse jsonResponse)) {
            throw new DataParsingException("Cleaning speed requires a JSON response");
        }
        JsonElement speed = jsonResponse.getResponsePayloadAs(gson, JsonObject.class).get("sweepMode");
        if (speed == null || !speed.isJsonPrimitive() || !speed.getAsJsonPrimitive().isNumber()) {
            throw new DataParsingException("Cleaning speed is missing in response");
        }
        try {
            return CleaningSpeed.fromJsonValue(speed.getAsInt());
        } catch (IllegalArgumentException e) {
            throw new DataParsingException(e);
        }
    }
}

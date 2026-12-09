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

import java.util.Optional;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.ecovacs.internal.api.impl.ProtocolVersion;
import org.openhab.binding.ecovacs.internal.api.impl.dto.response.portal.AbstractPortalIotCommandResponse;
import org.openhab.binding.ecovacs.internal.api.impl.dto.response.portal.PortalIotCommandJsonResponse;
import org.openhab.binding.ecovacs.internal.api.model.CleaningIntensity;
import org.openhab.binding.ecovacs.internal.api.util.DataParsingException;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * Gets the cleaning intensity. The result is empty if the device doesn't support it.
 *
 * @author Andreas Rothstein - Initial contribution
 */
@NonNullByDefault
public class GetCleaningIntensityCommand extends IotDeviceCommand<Optional<CleaningIntensity>> {
    @Override
    public String getName(ProtocolVersion version) {
        return "getCustomAreaMode";
    }

    @Override
    public Optional<CleaningIntensity> convertResponse(AbstractPortalIotCommandResponse response,
            ProtocolVersion version, Gson gson) throws DataParsingException {
        if (!(response instanceof PortalIotCommandJsonResponse jsonResponse)
                || jsonResponse.getResponseCode(gson) != 0) {
            return Optional.empty();
        }
        JsonElement value = jsonResponse.getResponsePayloadAs(gson, JsonObject.class).get("sweepMode");
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) {
            throw new DataParsingException("Cleaning intensity is missing in response");
        }
        try {
            return Optional.of(CleaningIntensity.fromJsonValue(value.getAsInt()));
        } catch (IllegalArgumentException e) {
            throw new DataParsingException(e);
        }
    }
}

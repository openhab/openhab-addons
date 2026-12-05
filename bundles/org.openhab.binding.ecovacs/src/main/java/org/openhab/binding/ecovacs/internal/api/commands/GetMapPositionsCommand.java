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
import org.openhab.binding.ecovacs.internal.api.impl.dto.response.deviceapi.json.PositionReport;
import org.openhab.binding.ecovacs.internal.api.impl.dto.response.portal.AbstractPortalIotCommandResponse;
import org.openhab.binding.ecovacs.internal.api.impl.dto.response.portal.PortalIotCommandJsonResponse;
import org.openhab.binding.ecovacs.internal.api.model.MapPositions;
import org.openhab.binding.ecovacs.internal.api.util.DataParsingException;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;

/**
 * @author Andreas Rothstein - Initial contribution
 */
@NonNullByDefault
public class GetMapPositionsCommand extends IotDeviceCommand<MapPositions> {
    public GetMapPositionsCommand() {
    }

    @Override
    public String getName(ProtocolVersion version) {
        return "getPos";
    }

    @Override
    protected @Nullable JsonElement getJsonPayloadArgs(ProtocolVersion version) {
        JsonArray args = new JsonArray();
        args.add("chargePos");
        args.add("deebotPos");
        return args;
    }

    @Override
    public MapPositions convertResponse(AbstractPortalIotCommandResponse response, ProtocolVersion version, Gson gson)
            throws DataParsingException {
        if (!(response instanceof PortalIotCommandJsonResponse jsonResponse)) {
            throw new DataParsingException("getPos requires a JSON response");
        }
        return jsonResponse.getResponsePayloadAs(gson, PositionReport.class).toPositions();
    }
}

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
import org.openhab.binding.ecovacs.internal.api.impl.dto.response.deviceapi.json.MapInfoReport;
import org.openhab.binding.ecovacs.internal.api.impl.dto.response.portal.AbstractPortalIotCommandResponse;
import org.openhab.binding.ecovacs.internal.api.impl.dto.response.portal.PortalIotCommandJsonResponse;
import org.openhab.binding.ecovacs.internal.api.model.MapLayout;
import org.openhab.binding.ecovacs.internal.api.util.DataParsingException;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * @author Andreas Rothstein - Initial contribution
 */
@NonNullByDefault
public class GetMapLayoutCommand extends IotDeviceCommand<MapLayout> {
    private final String mapId;

    public GetMapLayoutCommand(String mapId) {
        this.mapId = mapId;
    }

    @Override
    public String getName(ProtocolVersion version) {
        return "getMapInfo_V2";
    }

    @Override
    protected @Nullable JsonElement getJsonPayloadArgs(ProtocolVersion version) {
        JsonObject args = new JsonObject();
        args.addProperty("mid", mapId);
        args.addProperty("type", "0");
        return args;
    }

    @Override
    public MapLayout convertResponse(AbstractPortalIotCommandResponse response, ProtocolVersion version, Gson gson)
            throws DataParsingException {
        if (!(response instanceof PortalIotCommandJsonResponse jsonResponse)) {
            throw new DataParsingException("getMapInfo_V2 requires a JSON response");
        }
        return jsonResponse.getResponsePayloadAs(gson, MapInfoReport.class).toLayout(gson);
    }
}

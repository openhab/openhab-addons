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

import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.ecovacs.internal.api.impl.ProtocolVersion;
import org.openhab.binding.ecovacs.internal.api.impl.dto.response.deviceapi.json.MapTraceReport;
import org.openhab.binding.ecovacs.internal.api.impl.dto.response.portal.AbstractPortalIotCommandResponse;
import org.openhab.binding.ecovacs.internal.api.impl.dto.response.portal.PortalIotCommandJsonResponse;
import org.openhab.binding.ecovacs.internal.api.impl.dto.response.portal.PortalIotCommandJsonResponse.JsonResponsePayloadWrapper;
import org.openhab.binding.ecovacs.internal.api.model.MapTrace;
import org.openhab.binding.ecovacs.internal.api.util.DataParsingException;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * @author Andreas Rothstein - Initial contribution
 */
@NonNullByDefault
public class GetMapTraceCommand extends IotDeviceCommand<MapTrace> {
    private static final int POINT_COUNT = 200;
    // answer if start is not within the trace, e.g. because it's empty
    private static final int CODE_OUT_OF_RANGE = 20005;

    private final int start;

    public GetMapTraceCommand(int start) {
        this.start = start;
    }

    @Override
    public String getName(ProtocolVersion version) {
        return "getMapTrace";
    }

    @Override
    protected @Nullable JsonElement getJsonPayloadArgs(ProtocolVersion version) {
        JsonObject args = new JsonObject();
        args.addProperty("pointCount", POINT_COUNT);
        args.addProperty("traceStart", start);
        return args;
    }

    @Override
    public MapTrace convertResponse(AbstractPortalIotCommandResponse response, ProtocolVersion version, Gson gson)
            throws DataParsingException {
        if (!(response instanceof PortalIotCommandJsonResponse jsonResponse)) {
            throw new DataParsingException("getMapTrace requires a JSON response");
        }
        JsonResponsePayloadWrapper wrapper = gson.fromJson(jsonResponse.response, JsonResponsePayloadWrapper.class);
        if (wrapper != null && wrapper.body != null && wrapper.body.code == CODE_OUT_OF_RANGE) {
            return new MapTrace("", start, 0, List.of());
        }
        return jsonResponse.getResponsePayloadAs(gson, MapTraceReport.class).toTrace();
    }
}

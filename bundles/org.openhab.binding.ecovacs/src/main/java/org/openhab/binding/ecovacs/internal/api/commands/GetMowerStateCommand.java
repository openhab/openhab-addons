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
import org.openhab.binding.ecovacs.internal.api.impl.dto.response.deviceapi.json.MowerStateReport;
import org.openhab.binding.ecovacs.internal.api.impl.dto.response.portal.AbstractPortalIotCommandResponse;
import org.openhab.binding.ecovacs.internal.api.impl.dto.response.portal.PortalIotCommandJsonResponse;
import org.openhab.binding.ecovacs.internal.api.model.CleanMode;
import org.openhab.binding.ecovacs.internal.api.util.DataParsingException;

import com.google.gson.Gson;

/**
 * Gets the current mower state via 'getCleanInfo'.
 *
 * @author Stefan Höhn - Initial contribution
 */
@NonNullByDefault
public class GetMowerStateCommand extends IotDeviceCommand<GetMowerStateCommand.MowerState> {
    public record MowerState(CleanMode mode, @Nullable String taskType, boolean bareIdle) {
    }

    private final boolean v2;

    public GetMowerStateCommand(boolean v2) {
        this.v2 = v2;
    }

    @Override
    public String getName(ProtocolVersion version) {
        if (version == ProtocolVersion.XML) {
            throw new IllegalStateException("Mower commands are not supported for XML");
        }
        return v2 ? "getCleanInfo_V2" : "getCleanInfo";
    }

    @Override
    public MowerState convertResponse(AbstractPortalIotCommandResponse response, ProtocolVersion version, Gson gson)
            throws DataParsingException {
        MowerStateReport report = ((PortalIotCommandJsonResponse) response).getResponsePayloadAs(gson,
                MowerStateReport.class);
        CleanMode mode = report.getMode(gson);
        if (mode == null) {
            throw new DataParsingException("Missing or unknown mower state");
        }
        return new MowerState(mode, report.getTaskType(), mode == CleanMode.IDLE && report.cleanState == null);
    }
}

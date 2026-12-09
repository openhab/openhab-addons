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
import org.openhab.binding.ecovacs.internal.api.impl.ProtocolVersion;
import org.openhab.binding.ecovacs.internal.api.impl.dto.response.deviceapi.json.CachedMapInfoReport;
import org.openhab.binding.ecovacs.internal.api.impl.dto.response.portal.AbstractPortalIotCommandResponse;
import org.openhab.binding.ecovacs.internal.api.impl.dto.response.portal.PortalIotCommandJsonResponse;
import org.openhab.binding.ecovacs.internal.api.model.SavedMap;
import org.openhab.binding.ecovacs.internal.api.util.DataParsingException;

import com.google.gson.Gson;

/**
 * Gets the maps saved on the device. Unused map slots are skipped.
 *
 * @author Andreas Rothstein - Initial contribution
 */
@NonNullByDefault
public class GetSavedMapsCommand extends IotDeviceCommand<List<SavedMap>> {
    @Override
    public String getName(ProtocolVersion version) {
        return "getCachedMapInfo";
    }

    @Override
    public List<SavedMap> convertResponse(AbstractPortalIotCommandResponse response, ProtocolVersion version, Gson gson)
            throws DataParsingException {
        if (!(response instanceof PortalIotCommandJsonResponse jsonResponse)) {
            throw new DataParsingException("Saved maps require a JSON response");
        }
        return jsonResponse.getResponsePayloadAs(gson, CachedMapInfoReport.class).toSavedMaps();
    }
}

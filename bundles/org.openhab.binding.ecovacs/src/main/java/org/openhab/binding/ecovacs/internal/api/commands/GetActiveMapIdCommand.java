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

import java.util.Objects;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.ecovacs.internal.api.impl.ProtocolVersion;
import org.openhab.binding.ecovacs.internal.api.impl.dto.response.deviceapi.json.CachedMapInfoReport;
import org.openhab.binding.ecovacs.internal.api.impl.dto.response.portal.AbstractPortalIotCommandResponse;
import org.openhab.binding.ecovacs.internal.api.impl.dto.response.portal.PortalIotCommandJsonResponse;
import org.openhab.binding.ecovacs.internal.api.impl.dto.response.portal.PortalIotCommandXmlResponse;
import org.openhab.binding.ecovacs.internal.api.util.DataParsingException;
import org.openhab.binding.ecovacs.internal.api.util.XPathUtils;

import com.google.gson.Gson;

/**
 * @author Danny Baumann - Initial contribution
 */
@NonNullByDefault
public class GetActiveMapIdCommand extends IotDeviceCommand<String> {
    private final boolean mower;

    public GetActiveMapIdCommand() {
        this(false);
    }

    public GetActiveMapIdCommand(boolean mower) {
        this.mower = mower;
    }

    @Override
    public String getName(ProtocolVersion version) {
        return version == ProtocolVersion.XML ? "GetMapM" : "getCachedMapInfo";
    }

    @Override
    public String convertResponse(AbstractPortalIotCommandResponse response, ProtocolVersion version, Gson gson)
            throws DataParsingException {
        if (response instanceof PortalIotCommandJsonResponse jsonResponse) {
            CachedMapInfoReport resp = jsonResponse.getResponsePayloadAs(gson, CachedMapInfoReport.class);
            if (mower) {
                // A G1 can return several saved slots. Only the active, built slot can start a border job.
                var maps = resp.mapInfos;
                if (maps != null) {
                    for (var map : maps) {
                        if (map != null && map.used == 1 && map.built == 1) {
                            String id = map.mapId;
                            if (id != null && id.matches("[0-9]+") && !"0".equals(id)) {
                                return id;
                            }
                        }
                    }
                }
                return "";
            }
            return Objects.requireNonNull(
                    resp.mapInfos.stream().filter(i -> i.used != 0).map(i -> i.mapId).findFirst().orElse(""));
        } else {
            String payload = ((PortalIotCommandXmlResponse) response).getResponsePayloadXml();
            return XPathUtils.getFirstXPathMatch(payload, "//@i").getNodeValue();
        }
    }
}

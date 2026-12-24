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

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Optional;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.ecovacs.internal.api.impl.ProtocolVersion;
import org.openhab.binding.ecovacs.internal.api.impl.dto.response.portal.PortalIotCommandJsonResponse;
import org.openhab.binding.ecovacs.internal.api.impl.dto.response.portal.PortalIotCommandXmlResponse;
import org.openhab.binding.ecovacs.internal.api.model.CleaningIntensity;
import org.openhab.binding.ecovacs.internal.api.model.SavedMap;
import org.openhab.binding.ecovacs.internal.api.model.WorkMode;
import org.openhab.binding.ecovacs.internal.api.util.DataParsingException;

import com.google.gson.Gson;
import com.google.gson.JsonParser;

/**
 * Tests that queries for settings without a device capability tell missing support apart from values.
 *
 * @author Andreas Rothstein - Initial contribution
 */
@NonNullByDefault
public class SettingQueriesTest {
    private final Gson gson = new Gson();

    private PortalIotCommandJsonResponse response(String body) {
        return new PortalIotCommandJsonResponse("ok", JsonParser.parseString("{\"body\":" + body + "}"), 0, "");
    }

    @Test
    void readsValues() throws Exception {
        assertEquals(Optional.of(WorkMode.MOP_AFTER_VACUUM), new GetWorkModeCommand()
                .convertResponse(response("{\"code\":0,\"data\":{\"mode\":3}}"), ProtocolVersion.JSON_V2, gson));
        assertEquals(Optional.of(CleaningIntensity.QUICK), new GetCleaningIntensityCommand()
                .convertResponse(response("{\"code\":0,\"data\":{\"sweepMode\":2}}"), ProtocolVersion.JSON_V2, gson));
        assertEquals(Optional.of(List.of(new SavedMap("303436921", "Ground floor", true, 0))),
                new GetSavedMapsCommand().convertResponse(response(
                        "{\"code\":0,\"data\":{\"info\":[{\"built\":1,\"mid\":\"303436921\",\"name\":\"Ground floor\",\"using\":1}]}}"),
                        ProtocolVersion.JSON_V2, gson));
    }

    @Test
    void rejectsSavedMapsWithoutMapInfo() throws Exception {
        assertThrows(DataParsingException.class, () -> new GetSavedMapsCommand()
                .convertResponse(response("{\"code\":0,\"data\":{}}"), ProtocolVersion.JSON_V2, gson));
        assertEquals(Optional.of(List.of()), new GetSavedMapsCommand()
                .convertResponse(response("{\"code\":0,\"data\":{\"info\":[]}}"), ProtocolVersion.JSON_V2, gson));
    }

    @Test
    void treatsRejectionAsMissingSupport() throws Exception {
        PortalIotCommandJsonResponse rejected = response("{\"code\":20003,\"msg\":\"fail\"}");

        assertEquals(Optional.empty(), new GetWorkModeCommand().convertResponse(rejected, ProtocolVersion.JSON, gson));
        assertEquals(Optional.empty(),
                new GetCleaningIntensityCommand().convertResponse(rejected, ProtocolVersion.JSON, gson));
        assertEquals(Optional.empty(), new GetSavedMapsCommand().convertResponse(rejected, ProtocolVersion.JSON, gson));
    }

    @Test
    void treatsXmlDevicesAsMissingSupport() throws Exception {
        PortalIotCommandXmlResponse xml = new PortalIotCommandXmlResponse("ok", "<ctl ret='fail'/>", 0, "");

        assertEquals(Optional.empty(), new GetWorkModeCommand().convertResponse(xml, ProtocolVersion.XML, gson));
        assertEquals(Optional.empty(), new GetSavedMapsCommand().convertResponse(xml, ProtocolVersion.XML, gson));
    }
}

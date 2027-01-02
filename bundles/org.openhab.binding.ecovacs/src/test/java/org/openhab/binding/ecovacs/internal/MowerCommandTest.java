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
package org.openhab.binding.ecovacs.internal;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;
import org.openhab.binding.ecovacs.internal.api.commands.GetActiveMapIdCommand;
import org.openhab.binding.ecovacs.internal.api.commands.GetCuttingHeightCommand;
import org.openhab.binding.ecovacs.internal.api.commands.GetMoveUpWarningCommand;
import org.openhab.binding.ecovacs.internal.api.commands.GetProtectStateCommand;
import org.openhab.binding.ecovacs.internal.api.commands.MowerCleanCommand;
import org.openhab.binding.ecovacs.internal.api.commands.SetMoveUpWarningCommand;
import org.openhab.binding.ecovacs.internal.api.commands.SetSafeProtectCommand;
import org.openhab.binding.ecovacs.internal.api.commands.StartEdgeCutCommand;
import org.openhab.binding.ecovacs.internal.api.commands.ZoneMowingCommand;
import org.openhab.binding.ecovacs.internal.api.impl.ProtocolVersion;
import org.openhab.binding.ecovacs.internal.api.impl.dto.response.deviceapi.json.ProtectStateReport.Flags;
import org.openhab.binding.ecovacs.internal.api.impl.dto.response.portal.PortalIotCommandJsonResponse;
import org.openhab.binding.ecovacs.internal.api.util.DataParsingException;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * Tests for mower command JSON serialization.
 *
 * @author Stefan Höhn - Initial contribution
 */
class MowerCommandTest {

    private final Gson gson = new Gson();

    @Test
    void testMowerCleanCommandName() {
        MowerCleanCommand cmd = new MowerCleanCommand("start");
        assertEquals("clean", cmd.getName(ProtocolVersion.JSON_V2));
        assertEquals("clean", cmd.getName(ProtocolVersion.JSON));
    }

    @Test
    void testMowerCleanStartPayload() {
        MowerCleanCommand cmd = new MowerCleanCommand("start");
        JsonElement payload = cmd.getJsonPayload(ProtocolVersion.JSON_V2, gson);
        JsonObject header = payload.getAsJsonObject().get("header").getAsJsonObject();
        assertEquals("0.0.22", header.get("ver").getAsString());
        JsonObject body = payload.getAsJsonObject().get("body").getAsJsonObject();
        JsonObject data = body.get("data").getAsJsonObject();
        assertEquals("start", data.get("act").getAsString());
        JsonObject content = data.get("content").getAsJsonObject();
        assertEquals("auto", content.get("type").getAsString());
    }

    @Test
    void testMowerCleanPausePayload() {
        MowerCleanCommand cmd = new MowerCleanCommand("pause");
        JsonElement payload = cmd.getJsonPayload(ProtocolVersion.JSON_V2, gson);
        JsonObject body = payload.getAsJsonObject().get("body").getAsJsonObject();
        JsonObject data = body.get("data").getAsJsonObject();
        assertEquals("pause", data.get("act").getAsString());
        JsonObject content = data.get("content").getAsJsonObject();
        assertEquals("auto", content.get("type").getAsString());
    }

    @Test
    void testMowerCleanHeaderVersion() {
        MowerCleanCommand cmd = new MowerCleanCommand("stop");
        JsonElement payload = cmd.getJsonPayload(ProtocolVersion.JSON_V2, gson);
        JsonObject header = payload.getAsJsonObject().get("header").getAsJsonObject();
        assertEquals("0.0.22", header.get("ver").getAsString());
    }

    @Test
    void testG1V2CommandsUseStockV2Payloads() {
        for (String action : new String[] { "start", "pause", "resume", "stop" }) {
            MowerCleanCommand command = new MowerCleanCommand(action, true, "auto", null);
            JsonObject payload = command.getJsonPayload(ProtocolVersion.JSON_V2, gson).getAsJsonObject();
            assertEquals("clean_V2", command.getName(ProtocolVersion.JSON_V2));
            assertEquals("0.0.50", payload.getAsJsonObject("header").get("ver").getAsString());
            JsonObject data = payload.getAsJsonObject("body").getAsJsonObject("data");
            assertEquals(action, data.get("act").getAsString());
            JsonObject content = data.getAsJsonObject("content");
            if ("resume".equals(action)) {
                assertEquals(new JsonObject(), content);
            } else {
                assertEquals("start".equals(action) ? "auto" : "", content.get("type").getAsString());
            }
        }
    }

    @Test
    void testStartEdgeCutCommandPayload() {
        StartEdgeCutCommand cmd = new StartEdgeCutCommand();
        JsonElement payload = cmd.getJsonPayload(ProtocolVersion.JSON_V2, gson);
        JsonObject header = payload.getAsJsonObject().get("header").getAsJsonObject();
        assertEquals("0.0.22", header.get("ver").getAsString());
        JsonObject body = payload.getAsJsonObject().get("body").getAsJsonObject();
        JsonObject data = body.get("data").getAsJsonObject();
        assertEquals("start", data.get("act").getAsString());
        JsonObject content = data.get("content").getAsJsonObject();
        assertEquals("border", content.get("type").getAsString());
    }

    @Test
    void testZoneMowingCommandPayload() {
        ZoneMowingCommand cmd = new ZoneMowingCommand("1;2;3");
        JsonElement payload = cmd.getJsonPayload(ProtocolVersion.JSON_V2, gson);
        JsonObject header = payload.getAsJsonObject().get("header").getAsJsonObject();
        assertEquals("0.0.22", header.get("ver").getAsString());
        JsonObject body = payload.getAsJsonObject().get("body").getAsJsonObject();
        JsonObject data = body.get("data").getAsJsonObject();
        assertEquals("start", data.get("act").getAsString());
        JsonObject content = data.get("content").getAsJsonObject();
        assertEquals("spotArea", content.get("type").getAsString());
        assertEquals("1;2;3", content.get("value").getAsString());
    }

    @Test
    void testGetCuttingHeightCommandName() {
        GetCuttingHeightCommand cmd = new GetCuttingHeightCommand();
        assertEquals("getCutHeight", cmd.getName(ProtocolVersion.JSON_V2));
    }

    @Test
    void testMoveUpWarningCommandNamesMatchMowerEvent() {
        // The mower reports this setting as onMoveupWarning
        assertEquals("getMoveupWarning", new GetMoveUpWarningCommand().getName(ProtocolVersion.JSON_V2));
        assertEquals("setMoveupWarning", new SetMoveUpWarningCommand(true).getName(ProtocolVersion.JSON_V2));
    }

    @Test
    void testSetSafeProtectCommandPayload() {
        SetSafeProtectCommand cmdOn = new SetSafeProtectCommand(true);
        JsonElement payloadOn = cmdOn.getJsonPayload(ProtocolVersion.JSON_V2, gson);
        JsonObject dataOn = payloadOn.getAsJsonObject().get("body").getAsJsonObject().get("data").getAsJsonObject();
        assertEquals(1, dataOn.get("enable").getAsInt());

        SetSafeProtectCommand cmdOff = new SetSafeProtectCommand(false);
        JsonElement payloadOff = cmdOff.getJsonPayload(ProtocolVersion.JSON_V2, gson);
        JsonObject dataOff = payloadOff.getAsJsonObject().get("body").getAsJsonObject().get("data").getAsJsonObject();
        assertEquals(0, dataOff.get("enable").getAsInt());
    }

    @Test
    void testMowerCleanCommandThrowsForXml() {
        MowerCleanCommand cmd = new MowerCleanCommand("start");
        assertThrows(IllegalStateException.class, () -> cmd.getName(ProtocolVersion.XML));
    }

    @Test
    void testGetProtectStateCommandReadsFlags() throws DataParsingException {
        GetProtectStateCommand cmd = new GetProtectStateCommand();
        assertEquals("getProtectState", cmd.getName(ProtocolVersion.JSON_V2));
        assertEquals(new Flags(true, false, false),
                cmd.convertResponse(
                        iotResponse("{\"isLocked\":0,\"isPinCode\":1,\"isRainDelay\":0,\"isRainProtect\":0}"),
                        ProtocolVersion.JSON_V2, gson));
        assertEquals(new Flags(false, false, true), cmd.convertResponse(
                iotResponse("{\"isLocked\":0,\"isPinCode\":0,\"isRainDelay\":1}"), ProtocolVersion.JSON_V2, gson));
        assertEquals(new Flags(false, true, null), cmd.convertResponse(
                iotResponse("{\"isEStop\":1,\"isLocked\":1,\"isPinCode\":0}"), ProtocolVersion.JSON_V2, gson));
    }

    @Test
    void testGetProtectStateCommandKeepsMissingFlagsUnknown() throws DataParsingException {
        GetProtectStateCommand cmd = new GetProtectStateCommand();
        assertEquals(new Flags(null, null, null),
                cmd.convertResponse(iotResponse("{\"isRainProtect\":0}"), ProtocolVersion.JSON_V2, gson));
    }

    @Test
    void testG1UsesBuiltActiveMapSlot() throws DataParsingException {
        var command = new GetActiveMapIdCommand(true);
        assertEquals("getCachedMapInfo", command.getName(ProtocolVersion.JSON_V2));
        assertEquals("2049987783", command.convertResponse(iotResponse("""
                {"enable":1,"info":[{"mid":"0","using":1,"built":0},
                {"mid":"123456789","using":0,"built":1},{"mid":2049987783,"using":1,"built":1}]}
                """), ProtocolVersion.JSON_V2, gson));
        assertEquals("", command.convertResponse(iotResponse("""
                {"info":[{"mid":"123456789","using":0,"built":1},{"mid":"0","using":1,"built":0}]}
                """), ProtocolVersion.JSON_V2, gson));
    }

    @Test
    void testChecksDeviceAcknowledgementEvenWhenPortalReportsSuccess() {
        var rejection = new PortalIotCommandJsonResponse("ok", JsonParser.parseString("""
                {"body":{"code":20003,"msg":"unknow type"}}
                """), 0, "");
        assertTrue(rejection.wasSuccessful());
        assertTrue(assertThrows(DataParsingException.class, rejection::validateDeviceResult).getMessage()
                .contains("20003"));
        assertDoesNotThrow(iotResponse("{}")::validateDeviceResult);
    }

    @Test
    void acceptsDirectCuttingHeightAndConvertsValidLevels() throws DataParsingException {
        var command = new GetCuttingHeightCommand();

        assertEquals(47, command.convertResponse(iotResponse("{\"height\":47}"), ProtocolVersion.JSON_V2, gson));
        assertEquals(30, command.convertResponse(iotResponse("{\"level\":1}"), ProtocolVersion.JSON_V2, gson));
        assertEquals(75, command.convertResponse(iotResponse("{\"level\":10}"), ProtocolVersion.JSON_V2, gson));
    }

    @Test
    void rejectsMissingOrOutOfRangeCuttingHeightLevels() {
        var command = new GetCuttingHeightCommand();
        for (String data : new String[] { "{}", "{\"height\":0,\"level\":0}", "{\"level\":-1}", "{\"level\":11}" }) {
            assertThrows(DataParsingException.class,
                    () -> command.convertResponse(iotResponse(data), ProtocolVersion.JSON_V2, gson));
        }
    }

    private PortalIotCommandJsonResponse iotResponse(String data) {
        JsonElement response = JsonParser.parseString("{\"body\":{\"code\":0,\"data\":" + data + "}}");
        return new PortalIotCommandJsonResponse("ok", response, 0, "");
    }
}

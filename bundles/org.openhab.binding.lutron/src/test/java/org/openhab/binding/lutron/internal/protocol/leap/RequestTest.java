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
package org.openhab.binding.lutron.internal.protocol.leap;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * Tests for the LEAP requests built by {@link Request}.
 *
 * @author Christopher Smith - Initial contribution
 */
@NonNullByDefault
public class RequestTest {

    @Test
    public void unsubscribeRequestUsesTheLeapCommuniqueType() {
        JsonObject request = JsonParser
                .parseString(Request.request(CommuniqueType.UNSUBSCRIBEREQUEST, "/button/101/status/event"))
                .getAsJsonObject();
        assertEquals("UnsubscribeRequest", request.get("CommuniqueType").getAsString());
    }

    @Test
    public void tiltRequestSetsTheTilt() {
        JsonObject request = JsonParser.parseString(Request.goToTilt(1393, 75)).getAsJsonObject();
        assertEquals("/zone/1393/commandprocessor", request.getAsJsonObject("Header").get("Url").getAsString());
        JsonObject command = request.getAsJsonObject("Body").getAsJsonObject("Command");
        assertEquals("GoToTilt", command.get("CommandType").getAsString());
        assertEquals(75, command.getAsJsonObject("TiltParameters").get("Tilt").getAsInt());
    }

    @Test
    public void ccoLevelRequestSetsTheOutputState() {
        JsonObject closed = JsonParser.parseString(Request.goToCCOLevel(1393, true)).getAsJsonObject();
        assertEquals("/zone/1393/commandprocessor", closed.getAsJsonObject("Header").get("Url").getAsString());
        JsonObject command = closed.getAsJsonObject("Body").getAsJsonObject("Command");
        assertEquals("GoToCCOLevel", command.get("CommandType").getAsString());
        assertEquals("Closed", command.getAsJsonObject("CCOLevelParameters").get("CCOLevel").getAsString());

        JsonObject open = JsonParser.parseString(Request.goToCCOLevel(1393, false)).getAsJsonObject();
        assertEquals("Open", open.getAsJsonObject("Body").getAsJsonObject("Command")
                .getAsJsonObject("CCOLevelParameters").get("CCOLevel").getAsString());
    }

    @Test
    public void smartAwayRequestSetsTheEnabledState() {
        JsonObject enable = JsonParser.parseString(Request.setAwayStatus(true)).getAsJsonObject();
        assertEquals("UpdateRequest", enable.get("CommuniqueType").getAsString());
        assertEquals("/system/away/1/status", enable.getAsJsonObject("Header").get("Url").getAsString());
        assertEquals("Enabled",
                enable.getAsJsonObject("Body").getAsJsonObject("AwayStatus").get("EnabledState").getAsString());

        JsonObject disable = JsonParser.parseString(Request.setAwayStatus(false)).getAsJsonObject();
        assertEquals("Disabled",
                disable.getAsJsonObject("Body").getAsJsonObject("AwayStatus").get("EnabledState").getAsString());
    }
}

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

import static org.junit.jupiter.api.Assertions.*;

import java.util.Set;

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
    public void spectrumTuningRequestNestsTheColorUnderColorTuningStatus() {
        JsonObject command = command(Request.goToSpectrumTuningLevel(985, 50, Request.hsvTuning(150, 30)));
        assertEquals("GoToSpectrumTuningLevel", command.get("CommandType").getAsString());
        JsonObject parameters = command.getAsJsonObject("SpectrumTuningLevelParameters");
        assertEquals(50, parameters.get("Level").getAsInt());
        JsonObject hsv = parameters.getAsJsonObject("ColorTuningStatus").getAsJsonObject("HSVTuningLevel");
        assertEquals(150, hsv.get("Hue").getAsInt());
        assertEquals(30, hsv.get("Saturation").getAsInt());

        JsonObject levelOnly = command(Request.goToSpectrumTuningLevel(985, 20, null))
                .getAsJsonObject("SpectrumTuningLevelParameters");
        assertEquals(Set.of("Level"), levelOnly.keySet());
    }

    @Test
    public void whiteTuningRequestSetsTheColorTemperature() {
        JsonObject command = command(Request.goToWhiteTuningLevel(985, null, 2700));
        assertEquals("GoToWhiteTuningLevel", command.get("CommandType").getAsString());
        JsonObject parameters = command.getAsJsonObject("WhiteTuningLevelParameters");
        assertEquals(Set.of("WhiteTuningLevel"), parameters.keySet());
        assertEquals(2700, parameters.getAsJsonObject("WhiteTuningLevel").get("Kelvin").getAsInt());
    }

    @Test
    public void warmDimOffSendsANullCurve() {
        JsonObject on = command(Request.goToWarmDim(985, true)).getAsJsonObject("WarmDimParameters");
        assertEquals("/curve/1", on.getAsJsonObject("CurveDimming").getAsJsonObject("Curve").get("href").getAsString());

        JsonObject off = command(Request.goToWarmDim(985, false)).getAsJsonObject("WarmDimParameters");
        assertTrue(off.has("CurveDimming"));
        assertTrue(off.get("CurveDimming").isJsonNull());
    }

    private static JsonObject command(String request) {
        JsonObject json = JsonParser.parseString(request).getAsJsonObject();
        assertEquals("CreateRequest", json.get("CommuniqueType").getAsString());
        assertEquals("/zone/985/commandprocessor", json.getAsJsonObject("Header").get("Url").getAsString());
        return json.getAsJsonObject("Body").getAsJsonObject("Command");
    }

    @Test
    public void ledRequestSetsTheLedState() {
        JsonObject request = JsonParser.parseString(Request.setLedStatus(1414, true)).getAsJsonObject();
        assertEquals("UpdateRequest", request.get("CommuniqueType").getAsString());
        assertEquals("/led/1414/status", request.getAsJsonObject("Header").get("Url").getAsString());
        assertEquals("On", request.getAsJsonObject("Body").getAsJsonObject("LEDStatus").get("State").getAsString());
        assertEquals("Off", JsonParser.parseString(Request.setLedStatus(1414, false)).getAsJsonObject()
                .getAsJsonObject("Body").getAsJsonObject("LEDStatus").get("State").getAsString());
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

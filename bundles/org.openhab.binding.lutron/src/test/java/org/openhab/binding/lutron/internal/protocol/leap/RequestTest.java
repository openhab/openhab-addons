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
import java.util.stream.Stream;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.openhab.binding.lutron.internal.protocol.FanSpeedType;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * Tests for the LEAP requests built by {@link Request}.
 *
 * @author Christopher Smith - Initial contribution
 * @author Peter J Wojciechowski - Test every request builder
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

    private static JsonObject parse(String request) {
        assertFalse(request.contains("\n"), "LEAP requests are newline-delimited, so they must be a single line");
        return JsonParser.parseString(request).getAsJsonObject();
    }

    private static String url(JsonObject request) {
        return request.getAsJsonObject("Header").get("Url").getAsString();
    }

    private static JsonObject command(JsonObject request) {
        return request.getAsJsonObject("Body").getAsJsonObject("Command");
    }

    static Stream<Arguments> readAndSubscribeRequests() {
        return Stream.of( //
                Arguments.of(Request.ping(), "ReadRequest", "/server/1/status/ping"),
                Arguments.of(Request.getDevices(), "ReadRequest", "/device"),
                Arguments.of(Request.getDevices(true), "ReadRequest", "/device?where=IsThisDevice:true"),
                Arguments.of(Request.getDevices(false), "ReadRequest", "/device?where=IsThisDevice:false"),
                Arguments.of(Request.getVirtualButtons(), "ReadRequest", "/virtualbutton"),
                Arguments.of(Request.getButtonGroups(), "ReadRequest", "/buttongroup"),
                Arguments.of(Request.getProject(), "ReadRequest", "/project"),
                Arguments.of(Request.getAreas(), "ReadRequest", "/area"),
                Arguments.of(Request.getOccupancyGroups(), "ReadRequest", "/occupancygroup"),
                Arguments.of(Request.getZoneStatus(14), "ReadRequest", "/zone/14/status"),
                Arguments.of(Request.getOccupancyGroupStatus(), "ReadRequest", "/occupancygroup/status"),
                Arguments.of(Request.getZoneStatuses(), "ReadRequest",
                        "/zone/status/expanded?where=Zone.ControlType:\"Dimmed\"|\"Switched\"|\"CCO\"|\"Shade\""),
                Arguments.of(Request.subscribeButtonStatus(101), "SubscribeRequest", "/button/101/status/event"),
                Arguments.of(Request.subscribeOccupancyGroupStatus(), "SubscribeRequest", "/occupancygroup/status"),
                Arguments.of(Request.subscribeZoneStatus(), "SubscribeRequest", "/zone/status"),
                Arguments.of(Request.subscribeAreaStatus(), "SubscribeRequest", "/area/status"));
    }

    @ParameterizedTest
    @MethodSource("readAndSubscribeRequests")
    public void readAndSubscribeRequestsHaveTypeAndUrl(String request, String communiqueType, String url) {
        JsonObject json = parse(request);
        assertEquals(communiqueType, json.get("CommuniqueType").getAsString());
        assertEquals(url, url(json));
        assertFalse(json.has("Body"), "read and subscribe requests carry no body");
    }

    @Test
    public void goToLevel() {
        JsonObject json = parse(Request.goToLevel(3, 75));
        assertEquals("CreateRequest", json.get("CommuniqueType").getAsString());
        assertEquals("/zone/3/commandprocessor", url(json));
        JsonObject command = command(json);
        assertEquals("GoToLevel", command.get("CommandType").getAsString());
        JsonArray parameters = command.getAsJsonArray("Parameter");
        assertEquals(1, parameters.size());
        assertEquals("Level", parameters.get(0).getAsJsonObject().get("Type").getAsString());
        assertEquals(75, parameters.get(0).getAsJsonObject().get("Value").getAsInt());
    }

    @Test
    public void goToDimmedLevelWithFadeOnly() {
        JsonObject parameters = command(parse(Request.goToDimmedLevel(3, 20, "00:00:04")))
                .getAsJsonObject("DimmedLevelParameters");
        assertEquals(20, parameters.get("Level").getAsInt());
        assertEquals("00:00:04", parameters.get("FadeTime").getAsString());
        assertFalse(parameters.has("DelayTime"));
    }

    @Test
    public void goToDimmedLevelWithFadeAndDelay() {
        JsonObject command = command(parse(Request.goToDimmedLevel(3, 20, "00:00:04", "00:01:00")));
        assertEquals("GoToDimmedLevel", command.get("CommandType").getAsString());
        JsonObject parameters = command.getAsJsonObject("DimmedLevelParameters");
        assertEquals("00:01:00", parameters.get("DelayTime").getAsString());
    }

    @Test
    public void goToFanSpeedUsesTheLeapName() {
        JsonObject command = command(parse(Request.goToFanSpeed(8, FanSpeedType.MEDIUMHIGH)));
        assertEquals("GoToFanSpeed", command.get("CommandType").getAsString());
        assertEquals("MediumHigh", command.getAsJsonObject("FanSpeedParameters").get("FanSpeed").getAsString());
    }

    @Test
    public void buttonVirtualButtonAndZoneCommands() {
        JsonObject button = parse(Request.buttonCommand(101, CommandType.PRESSANDHOLD));
        assertEquals("/button/101/commandprocessor", url(button));
        assertEquals("PressAndHold", command(button).get("CommandType").getAsString());

        JsonObject virtualButton = parse(Request.virtualButtonCommand(5, CommandType.PRESSANDRELEASE));
        assertEquals("/virtualbutton/5/commandprocessor", url(virtualButton));
        assertEquals("PressAndRelease", command(virtualButton).get("CommandType").getAsString());

        JsonObject zone = parse(Request.zoneCommand(9, CommandType.STOP));
        assertEquals("/zone/9/commandprocessor", url(zone));
        assertEquals("Stop", command(zone).get("CommandType").getAsString());
    }

    @Test
    public void urlWithQuotesIsEscaped() {
        // The expanded zone status query contains quotes, which must survive JSON encoding
        String request = Request.getZoneStatuses();
        assertTrue(request.contains("\\\"Dimmed\\\""), request);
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

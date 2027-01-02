/*
 * Copyright (c) 2010-2027 Contributors to the openHAB project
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

import java.util.UUID;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.lutron.internal.protocol.FanSpeedType;
import org.openhab.binding.lutron.internal.protocol.leap.dto.LeapRequest;

import com.google.gson.Gson;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;

/**
 * Contains static methods for constructing LEAP messages
 *
 * @author Bob Adair - Initial contribution
 */
@NonNullByDefault
public class Request {
    public static final String BUTTON_GROUP_URL = "/buttongroup";
    public static final String DEVICE_STATUS_TAG_PREFIX = "openhab-device-status-";
    public static final String DEVICE_URL = "/device";
    public static final String THIS_DEVICE_URL = "/device?where=IsThisDevice:true";
    public static final String OTHER_DEVICES_URL = "/device?where=IsThisDevice:false";

    public static String goToLevel(int zone, int value) {
        String request = """
                {"CommuniqueType": "CreateRequest",\
                "Header": {"Url": "/zone/%d/commandprocessor"},\
                "Body": {\
                "Command": {\
                "CommandType": "GoToLevel",\
                "Parameter": [{"Type": "Level", "Value": %d}]}}}\
                """;
        return String.format(request, zone, value);
    }

    /** fadeTime must be in the format hh:mm:ss **/
    public static String goToDimmedLevel(int zone, int value, String fadeTime) {
        String request = """
                {"CommuniqueType": "CreateRequest",\
                "Header": {"Url": "/zone/%d/commandprocessor"},"Body": {"Command": {\
                "CommandType": "GoToDimmedLevel",\
                "DimmedLevelParameters": {"Level": %d, "FadeTime": "%s"}}}}\
                """;
        return String.format(request, zone, value, fadeTime);
    }

    /** fadeTime and delayTime must be in the format hh:mm:ss **/
    public static String goToDimmedLevel(int zone, int value, String fadeTime, String delayTime) {
        String request = """
                {"CommuniqueType": "CreateRequest",\
                "Header": {"Url": "/zone/%d/commandprocessor"},"Body": {"Command": {\
                "CommandType": "GoToDimmedLevel",\
                "DimmedLevelParameters": {"Level": %d, "FadeTime": "%s", "DelayTime": "%s"}}}}\
                """;
        return String.format(request, zone, value, fadeTime, delayTime);
    }

    public static String goToFanSpeed(int zone, FanSpeedType fanSpeed) {
        String request = """
                {"CommuniqueType": "CreateRequest",\
                "Header": {"Url": "/zone/%d/commandprocessor"},\
                "Body": {\
                "Command": {"CommandType": "GoToFanSpeed",\
                "FanSpeedParameters": {"FanSpeed": "%s"}}}}\
                """;
        return String.format(request, zone, fanSpeed.leapValue());
    }

    public static String buttonCommand(int button, CommandType command) {
        String request = """
                {"CommuniqueType": "CreateRequest",\
                "Header": {"Url": "/button/%d/commandprocessor"},\
                "Body": {"Command": {"CommandType": "%s"}}}\
                """;
        return String.format(request, button, command.toString());
    }

    public static String virtualButtonCommand(int virtualbutton, CommandType command) {
        String request = """
                {"CommuniqueType": "CreateRequest",\
                "Header": {"Url": "/virtualbutton/%d/commandprocessor"},\
                "Body": {"Command": {"CommandType": "%s"}}}\
                """;
        return String.format(request, virtualbutton, command.toString());
    }

    public static String zoneCommand(int zone, CommandType commandType) {
        String request = """
                {"CommuniqueType": "CreateRequest",\
                "Header": {"Url": "/zone/%d/commandprocessor"},\
                "Body": {\
                "Command": {\
                "CommandType": "%s"}}}\
                """;
        return String.format(request, zone, commandType.toString());
    }

    public static String request(CommuniqueType cType, String url) {
        LeapRequest leapRequest = new LeapRequest();
        leapRequest.communiqueType = cType.toString();
        leapRequest.header = new LeapRequest.Header();
        leapRequest.header.url = url;

        Gson gson = new Gson();
        return gson.toJson(leapRequest);
    }

    /**
     * Builds a read request for the next page of a paged response. The paging object is sent back as the bridge
     * returned it, and the tag lets the reply be recognized as a continuation.
     */
    public static String nextPage(String url, JsonObject paging, String clientTag) {
        LeapRequest leapRequest = new LeapRequest();
        leapRequest.communiqueType = CommuniqueType.READREQUEST.toString();
        leapRequest.header = new LeapRequest.Header();
        leapRequest.header.url = url;
        leapRequest.header.clientTag = clientTag;
        leapRequest.header.paging = paging;

        return new Gson().toJson(leapRequest);
    }

    public static String ping() {
        return request(CommuniqueType.READREQUEST, "/server/1/status/ping");
    }

    public static String getDevices() {
        return getDevices("");
    }

    public static String getDevices(boolean thisDevice) {
        return request(CommuniqueType.READREQUEST, thisDevice ? THIS_DEVICE_URL : OTHER_DEVICES_URL);
    }

    public static String getDevices(String predicate) {
        String url = DEVICE_URL;
        if (!predicate.isEmpty()) {
            url = String.format("%s?%s", url, predicate);
        }

        return request(CommuniqueType.READREQUEST, url);
    }

    public static String getVirtualButtons() {
        return request(CommuniqueType.READREQUEST, "/virtualbutton");
    }

    public static String getButtonGroups() {
        return request(CommuniqueType.READREQUEST, BUTTON_GROUP_URL);
    }

    public static String getProject() {
        return request(CommuniqueType.READREQUEST, "/project");
    }

    public static String getAreas() {
        return request(CommuniqueType.READREQUEST, "/area");
    }

    public static String getOccupancyGroups() {
        return request(CommuniqueType.READREQUEST, "/occupancygroup");
    }

    public static String getZoneStatus(int zone) {
        return request(CommuniqueType.READREQUEST, String.format("/zone/%d/status", zone));
    }

    public static String getZoneStatuses() {
        return request(CommuniqueType.READREQUEST,
                "/zone/status/expanded?where=Zone.ControlType:\"Dimmed\"|\"Switched\"|\"CCO\"|\"Shade\"");
    }

    public static String getOccupancyGroupStatus() {
        return request(CommuniqueType.READREQUEST, "/occupancygroup/status");
    }

    public static String getExpandedButtonGroups(int device) {
        return request(CommuniqueType.READREQUEST, String.format("/device/%d/buttongroup/expanded", device));
    }

    public static String subscribeLedStatus(int led) {
        return request(CommuniqueType.SUBSCRIBEREQUEST, String.format("/led/%d/status", led));
    }

    public static String getLedStatus(int led) {
        return request(CommuniqueType.READREQUEST, String.format("/led/%d/status", led));
    }

    public static String setLedStatus(int led, boolean on) {
        String request = """
                {"CommuniqueType": "UpdateRequest",\
                "Header": {"Url": "/led/%d/status"},\
                "Body": {"LEDStatus": {"State": "%s"}}}\
                """;
        return String.format(request, led, on ? "On" : "Off");
    }

    public static String subscribeButtonStatus(int button) {
        return request(CommuniqueType.SUBSCRIBEREQUEST, String.format("/button/%d/status/event", button));
    }

    public static String subscribeOccupancyGroupStatus() {
        return request(CommuniqueType.SUBSCRIBEREQUEST, "/occupancygroup/status");
    }

    public static String subscribeZoneStatus() {
        return request(CommuniqueType.SUBSCRIBEREQUEST, "/zone/status");
    }

    public static String getAreaStatuses() {
        return request(CommuniqueType.READREQUEST, "/area/status");
    }

    public static String subscribeAreaStatus() {
        return request(CommuniqueType.SUBSCRIBEREQUEST, "/area/status");
    }

    /**
     * Sets the level, the color or warm dim of a SpectrumTune or ColorTune zone, such as a Ketra lamp.
     *
     * @param colorTuningStatus one of {@link #hsvTuning}, {@link #kelvinTuning} or {@link #warmDimTuning}
     */
    public static String goToSpectrumTuningLevel(int zone, @Nullable Integer level,
            @Nullable JsonObject colorTuningStatus) {
        JsonObject parameters = new JsonObject();
        if (level != null) {
            parameters.addProperty("Level", level);
        }
        if (colorTuningStatus != null) {
            parameters.add("ColorTuningStatus", colorTuningStatus);
        }
        return zoneCommand(zone, "GoToSpectrumTuningLevel", "SpectrumTuningLevelParameters", parameters);
    }

    /**
     * Sets the level or the color temperature of a WhiteTune zone, such as Lumaris tape light.
     */
    public static String goToWhiteTuningLevel(int zone, @Nullable Integer level, @Nullable Integer kelvin) {
        JsonObject parameters = kelvin == null ? new JsonObject() : kelvinTuning(kelvin);
        if (level != null) {
            parameters.addProperty("Level", level);
        }
        return zoneCommand(zone, "GoToWhiteTuningLevel", "WhiteTuningLevelParameters", parameters);
    }

    /**
     * Turns warm dim of a WhiteTune zone on or off.
     */
    public static String goToWarmDim(int zone, boolean enabled) {
        return zoneCommand(zone, "GoToWarmDim", "WarmDimParameters", warmDimTuning(enabled));
    }

    public static JsonObject hsvTuning(int hue, int saturation) {
        JsonObject hsv = new JsonObject();
        hsv.addProperty("Hue", hue);
        hsv.addProperty("Saturation", saturation);
        JsonObject tuning = new JsonObject();
        tuning.add("HSVTuningLevel", hsv);
        return tuning;
    }

    public static JsonObject kelvinTuning(int kelvin) {
        JsonObject white = new JsonObject();
        white.addProperty("Kelvin", kelvin);
        JsonObject tuning = new JsonObject();
        tuning.add("WhiteTuningLevel", white);
        return tuning;
    }

    public static JsonObject warmDimTuning(boolean enabled) {
        JsonObject tuning = new JsonObject();
        if (enabled) {
            // The warm dim curve; pylutron-caseta sends the same href, and a null curve turns warm dim off
            JsonObject href = new JsonObject();
            href.addProperty("href", "/curve/1");
            JsonObject curve = new JsonObject();
            curve.add("Curve", href);
            tuning.add("CurveDimming", curve);
        } else {
            tuning.add("CurveDimming", JsonNull.INSTANCE);
        }
        return tuning;
    }

    private static String zoneCommand(int zone, String commandType, String parametersName, JsonObject parameters) {
        JsonObject command = new JsonObject();
        command.addProperty("CommandType", commandType);
        command.add(parametersName, parameters);
        JsonObject body = new JsonObject();
        body.add("Command", command);
        JsonObject header = new JsonObject();
        header.addProperty("Url", String.format("/zone/%d/commandprocessor", zone));
        JsonObject request = new JsonObject();
        request.addProperty("CommuniqueType", "CreateRequest");
        request.add("Header", header);
        request.add("Body", body);
        // JsonElement.toString() keeps null members, which turn warm dim off
        return request.toString();
    }

    public static String goToTilt(int zone, int tilt) {
        String request = """
                {"CommuniqueType": "CreateRequest",\
                "Header": {"Url": "/zone/%d/commandprocessor"},\
                "Body": {"Command": {"CommandType": "GoToTilt",\
                "TiltParameters": {"Tilt": %d}}}}\
                """;
        return String.format(request, zone, tilt);
    }

    public static String goToCCOLevel(int zone, boolean closed) {
        String request = """
                {"CommuniqueType": "CreateRequest",\
                "Header": {"Url": "/zone/%d/commandprocessor"},\
                "Body": {"Command": {"CommandType": "GoToCCOLevel",\
                "CCOLevelParameters": {"CCOLevel": "%s"}}}}\
                """;
        return String.format(request, zone, closed ? "Closed" : "Open");
    }

    public static String getAssociatedZones(int area) {
        return request(CommuniqueType.READREQUEST, String.format("/area/%d/associatedzone", area));
    }

    public static String getAwayStatus() {
        return request(CommuniqueType.READREQUEST, "/system/away/1/status");
    }

    public static String subscribeAwayStatus() {
        return request(CommuniqueType.SUBSCRIBEREQUEST, "/system/away/1/status");
    }

    public static String setAwayStatus(boolean enabled) {
        String request = """
                {"CommuniqueType": "UpdateRequest",\
                "Header": {"Url": "/system/away/1/status"},\
                "Body": {"AwayStatus": {"EnabledState": "%s"}}}\
                """;
        return String.format(request, enabled ? "Enabled" : "Disabled");
    }

    /**
     * Reads the status of every device. The tag marks the response as the complete list, because the bridge sends
     * pushes for a subscription to /device/status in the same form but with only the devices that changed.
     */
    public static String getDeviceStatuses() {
        LeapRequest leapRequest = new LeapRequest();
        leapRequest.communiqueType = CommuniqueType.READREQUEST.toString();
        leapRequest.header = new LeapRequest.Header();
        leapRequest.header.url = "/device/status";
        // A tag must not be used twice on a connection, so each read gets its own
        leapRequest.header.clientTag = DEVICE_STATUS_TAG_PREFIX + UUID.randomUUID();
        return new Gson().toJson(leapRequest);
    }

    public static String subscribeDeviceStatus() {
        return request(CommuniqueType.SUBSCRIBEREQUEST, "/device/status");
    }
}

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
package org.openhab.binding.tplinksmarthome.internal;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;

/**
 * Translates the Kasa (IOT) JSON commands that the device classes send into TP-Link's SMART JSON, and the SMART
 * answers back into Kasa JSON. Newer hardware revisions of the EP25, HS200 and HS220 only speak SMART. Only the
 * commands of plugs, switches and dimmers are translated.
 * <p>
 * Field mapping, in Kasa JSON terms:
 * <ul>
 * <li>{@code system.get_sysinfo} reads {@code get_device_info} and {@code get_led_info}.</li>
 * <li>{@code emeter.get_realtime} reads {@code get_emeter_data} and {@code get_energy_usage}. SMART devices report no
 * lifetime energy total, and older firmware reports no voltage or current, so those fields are left out.</li>
 * <li>{@code system.set_relay_state} and {@code smartlife.iot.dimmer.set_switch_state} set {@code device_on}.</li>
 * <li>{@code smartlife.iot.dimmer.set_brightness} sets {@code brightness}.</li>
 * <li>{@code system.set_led_off} sets the LED rule to {@code never} or {@code always}.</li>
 * </ul>
 *
 * @author Christopher Smith - Initial contribution
 */
@NonNullByDefault
class SmartCommands {

    private static final String SYSTEM = "system";
    private static final String DIMMER = "smartlife.iot.dimmer";
    private static final String EMETER = "emeter";
    private static final String GET_DEVICE_INFO = "get_device_info";
    private static final String GET_LED_INFO = "get_led_info";
    private static final String GET_EMETER_DATA = "get_emeter_data";
    private static final String GET_ENERGY_USAGE = "get_energy_usage";
    private static final String SET_DEVICE_INFO = "set_device_info";

    /**
     * Sends a SMART request and returns the device's answer.
     */
    @FunctionalInterface
    interface Exchange {
        String exchange(String request) throws IOException;
    }

    private final String terminalUuid;

    SmartCommands() {
        String uuid;
        try {
            uuid = Base64.getEncoder().encodeToString(MessageDigest.getInstance("MD5")
                    .digest(UUID.randomUUID().toString().getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            // Every Java runtime has to provide MD5
            throw new IllegalStateException(e);
        }
        terminalUuid = uuid;
    }

    /**
     * @param command Kasa JSON command
     * @param device sends SMART requests to the device
     * @return the device's answer in Kasa JSON
     * @throws IOException if the command has no SMART equivalent, the device reports an error, or communication fails
     */
    String send(String command, Exchange device) throws IOException {
        final JsonObject iot = parseObject(command, "command");
        if (iot.has("context")) {
            throw new IOException("Commands for child outlets have no SMART equivalent: " + command);
        }
        final JsonObject system = object(iot, SYSTEM);
        final JsonObject dimmer = object(iot, DIMMER);
        final JsonObject response = new JsonObject();
        if (system.has("get_sysinfo")) {
            readState(iot.has(EMETER), device, response);
        } else if (system.get("set_relay_state") instanceof JsonObject relay) {
            setDeviceOn(relay, device);
            response.add(SYSTEM, okResponse("set_relay_state"));
        } else if (dimmer.get("set_switch_state") instanceof JsonObject state) {
            setDeviceOn(state, device);
            response.add(DIMMER, okResponse("set_switch_state"));
        } else if (dimmer.get("set_brightness") instanceof JsonObject brightness) {
            final JsonObject params = new JsonObject();
            params.addProperty("brightness", integer(brightness, "brightness"));
            call(device, SET_DEVICE_INFO, params);
            response.add(DIMMER, okResponse("set_brightness"));
        } else if (system.get("set_led_off") instanceof JsonObject ledOff) {
            // The device expects the whole LED configuration back, with only the rule changed
            final JsonObject led = call(device, GET_LED_INFO, null);
            led.addProperty("led_rule", integer(ledOff, "off") == 1 ? "never" : "always");
            call(device, "set_led_info", led);
            response.add(SYSTEM, okResponse("set_led_off"));
        } else {
            throw new IOException("Command has no SMART equivalent: " + command);
        }
        return response.toString();
    }

    private void readState(boolean withEnergy, Exchange device, JsonObject response) throws IOException {
        final List<String> methods = new ArrayList<>(List.of(GET_DEVICE_INFO, GET_LED_INFO));
        if (withEnergy) {
            methods.add(GET_EMETER_DATA);
            methods.add(GET_ENERGY_USAGE);
        }
        final Map<String, JsonObject> results = callAll(device, methods);
        final JsonObject info = results.get(GET_DEVICE_INFO);
        if (info == null) {
            throw new IOException("The device didn't answer " + GET_DEVICE_INFO);
        }
        final JsonObject sysinfo = new JsonObject();
        sysinfo.addProperty("err_code", 0);
        copy(info, "model", sysinfo, "model");
        copy(info, "hw_ver", sysinfo, "hw_ver");
        copy(info, "fw_ver", sysinfo, "sw_ver");
        copy(info, "device_id", sysinfo, "deviceId");
        copy(info, "hw_id", sysinfo, "hwId");
        copy(info, "oem_id", sysinfo, "oemId");
        copy(info, "fw_id", sysinfo, "fwId");
        copy(info, "type", sysinfo, "type");
        copy(info, "rssi", sysinfo, "rssi");
        copy(info, "on_time", sysinfo, "on_time");
        copy(info, "brightness", sysinfo, "brightness");
        final String mac = string(info, "mac");
        if (!mac.isEmpty()) {
            sysinfo.addProperty("mac", mac.replace('-', ':'));
        }
        final String nickname = string(info, "nickname");
        if (!nickname.isEmpty()) {
            try {
                sysinfo.addProperty("alias", new String(Base64.getDecoder().decode(nickname), StandardCharsets.UTF_8));
            } catch (IllegalArgumentException e) {
                sysinfo.addProperty("alias", nickname);
            }
        }
        // The Kasa JSON has no way to say the state is unknown, so an answer without it isn't usable
        final Boolean deviceOn = bool(info, "device_on");
        if (deviceOn == null) {
            throw new IOException("The device didn't report whether it's on");
        }
        sysinfo.addProperty("relay_state", deviceOn ? 1 : 0);
        final JsonObject led = results.get(GET_LED_INFO);
        final Boolean ledOn = led == null ? null : bool(led, "led_status");
        if (ledOn != null) {
            sysinfo.addProperty("led_off", ledOn ? 0 : 1);
        }
        final JsonObject getSysinfo = new JsonObject();
        getSysinfo.add("get_sysinfo", sysinfo);
        response.add(SYSTEM, getSysinfo);

        if (withEnergy) {
            final JsonObject realtime = new JsonObject();
            realtime.addProperty("err_code", 0);
            final JsonObject emeter = results.get(GET_EMETER_DATA);
            final JsonObject usage = results.get(GET_ENERGY_USAGE);
            if (emeter != null && emeter.has("power_mw")) {
                copy(emeter, "power_mw", realtime, "power_mw");
            } else if (usage != null) {
                copy(usage, "current_power", realtime, "power_mw");
            }
            if (emeter != null) {
                copy(emeter, "voltage_mv", realtime, "voltage_mv");
                copy(emeter, "current_ma", realtime, "current_ma");
            }
            final JsonObject getRealtime = new JsonObject();
            getRealtime.add("get_realtime", realtime);
            response.add(EMETER, getRealtime);
        }
    }

    private void setDeviceOn(JsonObject state, Exchange device) throws IOException {
        final JsonObject params = new JsonObject();
        params.addProperty("device_on", integer(state, "state") == 1);
        call(device, SET_DEVICE_INFO, params);
    }

    /**
     * @return the result of a single request
     * @throws IOException if the device reports an error
     */
    JsonObject call(Exchange device, String method, @Nullable JsonObject params) throws IOException {
        final JsonObject reply = parseObject(device.exchange(request(method, params).toString()), method);
        checkError(reply, method);
        return reply.get("result") instanceof JsonObject result ? result : new JsonObject();
    }

    /**
     * Sends the requests in one {@code multipleRequest}.
     *
     * @return the result of each request the device answered without an error. Optional modules that a firmware
     *         doesn't have answer with an error and are left out.
     */
    Map<String, JsonObject> callAll(Exchange device, List<String> methods) throws IOException {
        final JsonArray requests = new JsonArray();
        for (String method : methods) {
            final JsonObject request = new JsonObject();
            request.addProperty("method", method);
            requests.add(request);
        }
        final JsonObject params = new JsonObject();
        params.add("requests", requests);
        final JsonObject reply = parseObject(device.exchange(request("multipleRequest", params).toString()),
                "multipleRequest");
        checkError(reply, "multipleRequest");
        final Map<String, JsonObject> results = new HashMap<>();
        if (reply.get("result") instanceof JsonObject result
                && result.get("responses") instanceof JsonArray responses) {
            for (JsonElement element : responses) {
                if (element instanceof JsonObject answer && errorCode(answer) instanceof Integer code && code == 0
                        && answer.get("result") instanceof JsonObject answerResult) {
                    results.put(string(answer, "method"), answerResult);
                }
            }
        }
        return results;
    }

    private JsonObject request(String method, @Nullable JsonObject params) {
        final JsonObject request = new JsonObject();
        request.addProperty("method", method);
        if (params != null) {
            request.add("params", params);
        }
        request.addProperty("request_time_milis", System.currentTimeMillis());
        request.addProperty("terminal_uuid", terminalUuid);
        return request;
    }

    private static void checkError(JsonObject reply, String method) throws IOException {
        final Integer errorCode = errorCode(reply);
        if (errorCode == null) {
            throw new IOException("The device answered " + method + " without a valid error code");
        }
        if (errorCode != 0) {
            throw new IOException("The device answered " + method + " with error " + errorCode);
        }
    }

    /**
     * Every SMART answer carries an integer error code, so an answer without one isn't a success.
     *
     * @return the error code, or null if it is missing or not an integer
     */
    private static @Nullable Integer errorCode(JsonObject answer) {
        if (answer.get("error_code") instanceof JsonPrimitive value && value.isNumber()) {
            try {
                return value.getAsBigDecimal().intValueExact();
            } catch (ArithmeticException | NumberFormatException e) {
                return null;
            }
        }
        return null;
    }

    private static JsonObject okResponse(String command) {
        final JsonObject error = new JsonObject();
        error.addProperty("err_code", 0);
        final JsonObject module = new JsonObject();
        module.add(command, error);
        return module;
    }

    private static JsonObject parseObject(String json, String what) throws IOException {
        try {
            final JsonElement element = JsonParser.parseString(json);
            if (element.isJsonObject()) {
                return element.getAsJsonObject();
            }
        } catch (JsonParseException e) {
            throw new IOException("Invalid JSON for " + what, e);
        }
        throw new IOException("Invalid JSON for " + what);
    }

    private static JsonObject object(JsonObject parent, String member) {
        return parent.get(member) instanceof JsonObject child ? child : new JsonObject();
    }

    private static void copy(JsonObject from, String fromMember, JsonObject to, String toMember) {
        final JsonElement value = from.get(fromMember);
        if (value != null && value.isJsonPrimitive()) {
            to.add(toMember, value);
        }
    }

    private static String string(JsonObject object, String member) {
        final JsonElement value = object.get(member);
        return value != null && value.isJsonPrimitive() ? value.getAsString() : "";
    }

    /**
     * @return the value, or null if it is missing or not a JSON boolean
     */
    private static @Nullable Boolean bool(JsonObject object, String member) {
        return object.get(member) instanceof JsonPrimitive value && value.isBoolean() ? value.getAsBoolean() : null;
    }

    private static int integer(JsonObject object, String member) {
        final JsonElement value = object.get(member);
        try {
            return value != null && value.isJsonPrimitive() ? value.getAsInt() : 0;
        } catch (NumberFormatException e) {
            return Integer.MIN_VALUE;
        }
    }
}

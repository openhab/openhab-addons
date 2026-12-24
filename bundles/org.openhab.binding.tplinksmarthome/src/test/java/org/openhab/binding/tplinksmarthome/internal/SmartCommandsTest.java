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

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.Test;
import org.openhab.binding.tplinksmarthome.internal.device.DeviceState;
import org.openhab.binding.tplinksmarthome.internal.model.Realtime;
import org.openhab.binding.tplinksmarthome.internal.model.Sysinfo;
import org.openhab.core.library.types.OnOffType;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * Tests for {@link SmartCommands}. The SMART answers are written by hand in the shape of an EP25 hardware 2.6 and an
 * HS220 hardware 3.26, with made-up values.
 *
 * @author Christopher Smith - Initial contribution
 */
@NonNullByDefault
public class SmartCommandsTest {

    private static final String DEVICE_INFO = """
            {"device_id":"80060000000000000000000000000000000000AB","fw_ver":"1.0.3 Build 230705 Rel.140531",
            "hw_ver":"2.6","type":"SMART.KASAPLUG","model":"EP25","mac":"00-11-22-33-44-55","hw_id":"HWID",
            "fw_id":"FWID","oem_id":"OEMID","device_on":true,"on_time":321,"nickname":"RGVjayBQbHVn","rssi":-52,
            "signal_level":3,"brightness":40}""";
    private static final String LED_INFO = """
            {"led_rule":"always","led_status":true,"night_mode":{"night_mode_type":"unset","start_time":0,
            "end_time":0}}""";
    private static final String EMETER_DATA = """
            {"power_mw":26219,"voltage_mv":119357,"current_ma":306,"energy_wh":28}""";
    private static final String ENERGY_USAGE = """
            {"current_power":12000,"today_energy":29,"month_energy":910}""";

    private final SmartCommands smartCommands = new SmartCommands();
    private final Map<String, String> results = new HashMap<>();
    private final List<JsonObject> sent = new ArrayList<>();

    /**
     * Answers each request with the result stored for its method, or with error -1 if there is none.
     */
    private String device(String request) {
        final JsonObject json = JsonParser.parseString(request).getAsJsonObject();
        sent.add(json);
        final String method = json.get("method").getAsString();
        if (!"multipleRequest".equals(method)) {
            return answer(method).toString();
        }
        final JsonArray responses = new JsonArray();
        for (JsonElement inner : json.getAsJsonObject("params").getAsJsonArray("requests")) {
            final String innerMethod = inner.getAsJsonObject().get("method").getAsString();
            final JsonObject response = answer(innerMethod);
            response.addProperty("method", innerMethod);
            responses.add(response);
        }
        final JsonObject result = new JsonObject();
        result.add("responses", responses);
        final JsonObject reply = new JsonObject();
        reply.addProperty("error_code", 0);
        reply.add("result", result);
        return reply.toString();
    }

    private JsonObject answer(String method) {
        final JsonObject answer = new JsonObject();
        final String result = results.get(method);
        if (result == null) {
            answer.addProperty("error_code", -1);
        } else {
            answer.addProperty("error_code", 0);
            answer.add("result", JsonParser.parseString(result));
        }
        return answer;
    }

    private String send(String command) throws IOException {
        return smartCommands.send(command, this::device);
    }

    @Test
    public void testMapsDeviceInfoToSysinfo() throws IOException {
        results.put("get_device_info", DEVICE_INFO);
        results.put("get_led_info", LED_INFO);

        final Sysinfo sysinfo = new DeviceState(send(Commands.getSysinfo())).getSysinfo();

        assertEquals(OnOffType.ON, sysinfo.getRelayState());
        assertEquals("Deck Plug", sysinfo.getAlias());
        assertEquals("00:11:22:33:44:55", sysinfo.getMac());
        assertEquals("1.0.3 Build 230705 Rel.140531", sysinfo.getSwVer());
        assertEquals("2.6", sysinfo.getHwVer());
        assertEquals("EP25", sysinfo.getModel());
        assertEquals("80060000000000000000000000000000000000AB", sysinfo.getDeviceId());
        assertEquals("HWID", sysinfo.getHwId());
        assertEquals("OEMID", sysinfo.getOemId());
        assertEquals("SMART.KASAPLUG", sysinfo.getType());
        assertEquals(-52, sysinfo.getRssi());
        assertEquals(321, sysinfo.getOnTime());
        assertEquals(40, sysinfo.getBrightness());
        assertEquals(OnOffType.ON, sysinfo.getLedOff());
        assertEquals(List.of("get_device_info", "get_led_info"), innerMethods(sent.getFirst()));
    }

    @Test
    public void testReportsLedOffWhenTheLedIsOff() throws IOException {
        results.put("get_device_info", DEVICE_INFO);
        results.put("get_led_info", LED_INFO.replace("\"led_status\":true", "\"led_status\":false"));

        assertEquals(OnOffType.OFF, new DeviceState(send(Commands.getSysinfo())).getSysinfo().getLedOff());
    }

    @Test
    public void testMapsEmeterData() throws IOException {
        results.put("get_device_info", DEVICE_INFO);
        results.put("get_emeter_data", EMETER_DATA);
        results.put("get_energy_usage", ENERGY_USAGE);

        final Realtime realtime = new DeviceState(send(Commands.getRealtimeAndSysinfo())).getRealtime();

        assertEquals(26.219, value(realtime.getPower()), 0.0001);
        assertEquals(119.357, value(realtime.getVoltage()), 0.0001);
        assertEquals(0.306, value(realtime.getCurrent()), 0.0001);
        assertNull(realtime.getTotal(), "SMART devices report no lifetime energy total");
    }

    @Test
    public void testUsesEnergyUsageOnFirmwareWithoutEmeterData() throws IOException {
        results.put("get_device_info", DEVICE_INFO);
        results.put("get_energy_usage", ENERGY_USAGE);

        final Realtime realtime = new DeviceState(send(Commands.getRealtimeAndSysinfo())).getRealtime();

        assertEquals(12.0, value(realtime.getPower()), 0.0001);
        assertNull(realtime.getVoltage());
        assertNull(realtime.getCurrent());
    }

    @Test
    public void testSetsRelayState() throws IOException {
        results.put("set_device_info", "{}");

        final String response = send(new Commands().setRelayState(OnOffType.OFF, null));

        assertEquals(0, Objects.requireNonNull(new Commands().setRelayStateResponse(response)).getErrorResponse()
                .getErrorCode());
        assertEquals("set_device_info", sent.getFirst().get("method").getAsString());
        assertFalse(sent.getFirst().getAsJsonObject("params").get("device_on").getAsBoolean());
    }

    @Test
    public void testSetsDimmerSwitchStateAndBrightness() throws IOException {
        results.put("set_device_info", "{}");
        final Commands commands = new Commands();

        assertEquals(0,
                Objects.requireNonNull(commands.setSwitchStateResponse(send(commands.setSwitchState(OnOffType.ON))))
                        .getErrorResponse().getErrorCode());
        assertEquals(0,
                Objects.requireNonNull(commands.setDimmerBrightnessResponse(send(commands.setDimmerBrightness(55))))
                        .getErrorResponse().getErrorCode());

        assertTrue(sent.get(0).getAsJsonObject("params").get("device_on").getAsBoolean());
        assertEquals(55, sent.get(1).getAsJsonObject("params").get("brightness").getAsInt());
    }

    @Test
    public void testSetsLedRuleAndKeepsTheRestOfTheLedConfiguration() throws IOException {
        results.put("get_led_info", LED_INFO);
        results.put("set_led_info", "{}");

        send(new Commands().setLedOn(OnOffType.OFF, null));

        assertEquals("set_led_info", sent.get(1).get("method").getAsString());
        final JsonObject params = sent.get(1).getAsJsonObject("params");
        assertEquals("never", params.get("led_rule").getAsString());
        assertTrue(params.has("night_mode"));
    }

    @Test
    public void testReportsDeviceErrors() {
        IOException e = assertThrows(IOException.class, () -> send(new Commands().setRelayState(OnOffType.ON, null)));
        assertTrue(String.valueOf(e.getMessage()).contains("-1"), e.getMessage());
    }

    @Test
    public void testFailsWhenTheDeviceDoesNotReportWhetherItIsOn() {
        results.put("get_device_info", DEVICE_INFO.replace("\"device_on\":true,", ""));

        assertThrows(IOException.class, () -> send(Commands.getSysinfo()));
    }

    @Test
    public void testFailsWhenTheSwitchStateIsNoBoolean() {
        for (String state : List.of("null", "{}", "[]", "\"true\"", "\"on\"", "1")) {
            results.put("get_device_info", DEVICE_INFO.replace("\"device_on\":true", "\"device_on\":" + state));

            assertThrows(IOException.class, () -> send(Commands.getSysinfo()), state);
        }
    }

    @Test
    public void testTreatsALedStatusThatIsNoBooleanAsMissing() throws IOException {
        results.put("get_device_info", DEVICE_INFO);
        final OnOffType missing = new DeviceState(send(Commands.getSysinfo())).getSysinfo().getLedOff();

        for (String status : List.of("null", "{}", "[]", "\"true\"", "\"on\"", "1")) {
            results.put("get_led_info", LED_INFO.replace("\"led_status\":true", "\"led_status\":" + status));

            assertEquals(missing, new DeviceState(send(Commands.getSysinfo())).getSysinfo().getLedOff(), status);
        }
    }

    @Test
    public void testAnswerWithoutErrorCodeIsNoSuccess() {
        assertThrows(IOException.class,
                () -> smartCommands.send(new Commands().setRelayState(OnOffType.ON, null), request -> "{}"));
    }

    @Test
    public void testAnswerWithMalformedErrorCodeIsNoSuccess() {
        for (String errorCode : List.of("null", "{}", "[]", "\"0\"", "0.5")) {
            assertThrows(IOException.class, () -> smartCommands.send(new Commands().setRelayState(OnOffType.ON, null),
                    request -> "{\"error_code\":" + errorCode + "}"), errorCode);
        }
    }

    @Test
    public void testResultWithMalformedErrorCodeIsNoSuccess() {
        for (String errorCode : List.of("null", "{}", "[]", "\"0\"", "0.5")) {
            final String answer = """
                    {"error_code":0,"result":{"responses":[{"method":"get_device_info","error_code":%s,
                    "result":%s}]}}""".formatted(errorCode, DEVICE_INFO);
            assertThrows(IOException.class, () -> smartCommands.send(Commands.getSysinfo(), request -> answer),
                    errorCode);
        }
    }

    @Test
    public void testFailsWhenTheDeviceDoesNotAnswerDeviceInfo() {
        assertThrows(IOException.class, () -> send(Commands.getSysinfo()));
    }

    @Test
    public void testRejectsCommandsWithoutSmartEquivalent() {
        assertThrows(IOException.class, () -> send(Commands.getRealtimeWithContext("child")));
        assertThrows(IOException.class, () -> send(new Commands().setTransitionLightState(OnOffType.ON, 0)));
        assertTrue(sent.isEmpty());
    }

    @Test
    public void testSendsTheSameTerminalUuidWithEveryRequest() throws IOException {
        results.put("set_device_info", "{}");
        send(new Commands().setRelayState(OnOffType.ON, null));
        send(new Commands().setRelayState(OnOffType.OFF, null));

        assertEquals(sent.get(0).get("terminal_uuid"), sent.get(1).get("terminal_uuid"));
    }

    private static double value(@Nullable Double value) {
        assertNotNull(value);
        return Objects.requireNonNull(value);
    }

    private static List<String> innerMethods(JsonObject multipleRequest) {
        final List<String> methods = new ArrayList<>();
        multipleRequest.getAsJsonObject("params").getAsJsonArray("requests")
                .forEach(request -> methods.add(request.getAsJsonObject().get("method").getAsString()));
        return methods;
    }
}

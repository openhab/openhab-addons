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
package org.openhab.binding.tplinksmarthome.internal.device;

import static org.junit.jupiter.api.Assertions.*;
import static org.openhab.binding.tplinksmarthome.internal.ChannelUIDConstants.*;

import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.openhab.binding.tplinksmarthome.internal.model.ModelTestUtil;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.types.UnDefType;

import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * Tests for {@link MotionSwitchDevice} class.
 *
 * @author Christopher Smith - Initial contribution
 */
@NonNullByDefault
public class MotionSwitchDeviceTest extends DeviceTestBase<MotionSwitchDevice> {

    private static final AtomicLong NOW = new AtomicLong();

    public MotionSwitchDeviceTest() throws IOException {
        super(new MotionSwitchDevice(NOW::get), "ks200m_get_sensors_response");
    }

    /**
     * Reads the device state as a poll does, with the given value of the motion sensor.
     */
    private DeviceState poll(final int motionValue) throws IOException {
        final DeviceState state = new DeviceState(
                ModelTestUtil.readJson("ks200m_get_sensors_response").replace("2028", String.valueOf(motionValue)));
        device.refreshedDeviceState(state);
        return state;
    }

    private void advance(final Duration duration) {
        NOW.addAndGet(duration.toNanos());
    }

    @ParameterizedTest
    @CsvSource({ "2028,OFF", "1992,OFF", "2034,OFF", "2497,ON", "1525,ON", "2290,ON", "1843,OFF", "1842,ON", "2252,OFF",
            "2253,ON" })
    public void testMotion(final int motionValue, final OnOffType expected) throws IOException {
        assertEquals(expected, device.updateChannel(CHANNEL_UID_MOTION, poll(motionValue)));
    }

    @Test
    public void testMotionStaysOnUntilHoldTimeEnds() throws IOException {
        assertEquals(OnOffType.ON, device.updateChannel(CHANNEL_UID_MOTION, poll(2497)));

        advance(MotionSwitchDevice.MOTION_HOLD_TIME.minusMillis(1));
        assertEquals(OnOffType.ON, device.updateChannel(CHANNEL_UID_MOTION, poll(2028)));

        advance(Duration.ofMillis(1));
        assertEquals(OnOffType.OFF, device.updateChannel(CHANNEL_UID_MOTION, poll(2028)));
    }

    @Test
    public void testNewMotionExtendsHoldTime() throws IOException {
        poll(2497);
        advance(Duration.ofSeconds(8));
        poll(1525);
        advance(Duration.ofSeconds(8));

        assertEquals(OnOffType.ON, device.updateChannel(CHANNEL_UID_MOTION, poll(2028)));
    }

    @Test
    public void testMotionIsUndefWhenSensorIsDisabled() throws IOException {
        poll(2497);
        final DeviceState disabled = new DeviceState(
                ModelTestUtil.readJson("ks200m_get_sensors_response").replaceFirst("\"enable\":\\s*1", "\"enable\":0"));

        assertEquals(UnDefType.UNDEF, device.updateChannel(CHANNEL_UID_MOTION, disabled));
    }

    @Test
    public void testMotionEndsWhenSensorIsDisabled() throws IOException {
        poll(2497);
        device.refreshedDeviceState(new DeviceState(ModelTestUtil.readJson("ks200m_get_sensors_response")
                .replaceFirst("\"enable\":\\s*1", "\"enable\":0")));
        advance(Duration.ofSeconds(1));

        assertEquals(OnOffType.OFF, device.updateChannel(CHANNEL_UID_MOTION, poll(2028)));
    }

    @Test
    public void testHoldTimeSpansOverflowOfTheTimer() throws IOException {
        NOW.set(Long.MAX_VALUE);
        poll(2497);

        advance(MotionSwitchDevice.MOTION_HOLD_TIME.minusNanos(1));
        assertEquals(OnOffType.ON, device.updateChannel(CHANNEL_UID_MOTION, poll(2028)));

        advance(Duration.ofNanos(1));
        assertEquals(OnOffType.OFF, device.updateChannel(CHANNEL_UID_MOTION, poll(2028)));
    }

    @Test
    public void testUpdateCommandReadsSwitchAndSensors() {
        final JsonObject command = JsonParser.parseString(device.getUpdateCommand()).getAsJsonObject();

        assertTrue(command.getAsJsonObject("system").has("get_sysinfo"));
        assertTrue(command.getAsJsonObject("smartlife.iot.PIR").has("get_config"));
        assertTrue(command.getAsJsonObject("smartlife.iot.PIR").has("get_adc_value"));
        assertTrue(command.getAsJsonObject("smartlife.iot.LAS").has("get_current_brt"));
    }

    @Test
    public void testHandleCommandMotionEnabled() throws IOException {
        assertInput("ks200m_set_motion_enabled_off");
        setSocketReturnAssert("ks200m_set_motion_enabled_response");
        assertTrue(device.handleCommand(CHANNEL_UID_MOTION_ENABLED, OnOffType.OFF));
    }

    @Test
    public void testHandleCommandMotionEnabledReportsMissingSensor() throws IOException {
        setSocketReturnAssert("ks200m_set_motion_enabled_unsupported");
        assertThrows(IOException.class, () -> device.handleCommand(CHANNEL_UID_MOTION_ENABLED, OnOffType.OFF));
    }

    @Test
    public void testHandleCommandSwitch() throws IOException {
        assertInput("plug_set_relay_state_on");
        setSocketReturnAssert("plug_set_relay_state_on");
        assertTrue(device.handleCommand(CHANNEL_UID_SWITCH, OnOffType.ON));
    }

    @Test
    public void testHandleCommandLightLevelIsNotSupported() throws IOException {
        assertFalse(device.handleCommand(CHANNEL_UID_LIGHT_LEVEL, OnOffType.ON));
    }

    @Test
    public void testUpdateChannels() {
        assertEquals(OnOffType.ON, device.updateChannel(CHANNEL_UID_SWITCH, deviceState));
        assertEquals(OnOffType.ON, device.updateChannel(CHANNEL_UID_MOTION_ENABLED, deviceState));
        assertEquals(new DecimalType(13), device.updateChannel(CHANNEL_UID_LIGHT_LEVEL, deviceState));
    }

    @Test
    public void testUpdateChannelMotionDisabled() throws IOException {
        final DeviceState disabled = new DeviceState(
                ModelTestUtil.readJson("ks200m_get_sensors_response").replaceFirst("\"enable\":\\s*1", "\"enable\":0"));

        assertEquals(OnOffType.OFF, device.updateChannel(CHANNEL_UID_MOTION_ENABLED, disabled));
    }

    @Test
    public void testSensorsWithoutValuesAreUndef() throws IOException {
        final DeviceState noSensors = new DeviceState(ModelTestUtil.readJson("ks200m_get_sysinfo_response"));

        assertEquals(OnOffType.ON, device.updateChannel(CHANNEL_UID_SWITCH, noSensors));
        assertEquals(UnDefType.UNDEF, device.updateChannel(CHANNEL_UID_MOTION, noSensors));
        assertEquals(UnDefType.UNDEF, device.updateChannel(CHANNEL_UID_MOTION_ENABLED, noSensors));
        assertEquals(UnDefType.UNDEF, device.updateChannel(CHANNEL_UID_LIGHT_LEVEL, noSensors));
    }

    @ParameterizedTest
    @ValueSource(strings = { "smartlife.iot.PIR", "get_config", "get_adc_value" })
    public void testNullMotionSensorOnlyAffectsItsChannels(final String nullObject) throws IOException {
        final DeviceState state = stateWithNull(nullObject);
        device.refreshedDeviceState(state);

        assertEquals(UnDefType.UNDEF, device.updateChannel(CHANNEL_UID_MOTION, state));
        assertEquals("get_adc_value".equals(nullObject) ? OnOffType.ON : UnDefType.UNDEF,
                device.updateChannel(CHANNEL_UID_MOTION_ENABLED, state));
        assertEquals(new DecimalType(13), device.updateChannel(CHANNEL_UID_LIGHT_LEVEL, state));
        assertEquals(OnOffType.ON, device.updateChannel(CHANNEL_UID_SWITCH, state));
    }

    @ParameterizedTest
    @ValueSource(strings = { "smartlife.iot.LAS", "get_current_brt" })
    public void testNullLightSensorOnlyAffectsItsChannel(final String nullObject) throws IOException {
        final DeviceState state = stateWithNull(nullObject);
        device.refreshedDeviceState(state);

        assertEquals(UnDefType.UNDEF, device.updateChannel(CHANNEL_UID_LIGHT_LEVEL, state));
        assertEquals(OnOffType.OFF, device.updateChannel(CHANNEL_UID_MOTION, state));
        assertEquals(OnOffType.ON, device.updateChannel(CHANNEL_UID_MOTION_ENABLED, state));
        assertEquals(OnOffType.ON, device.updateChannel(CHANNEL_UID_SWITCH, state));
    }

    /**
     * Returns the device state in which the sensor module or response with the given name is an explicit null.
     */
    private static DeviceState stateWithNull(final String name) throws IOException {
        final JsonObject json = JsonParser.parseString(ModelTestUtil.readJson("ks200m_get_sensors_response"))
                .getAsJsonObject();
        if (json.has(name)) {
            json.add(name, JsonNull.INSTANCE);
        } else {
            json.entrySet().stream().map(module -> module.getValue().getAsJsonObject())
                    .filter(module -> module.has(name)).forEach(module -> module.add(name, JsonNull.INSTANCE));
        }
        return new DeviceState(json.toString());
    }
}

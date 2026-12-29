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

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.tplinksmarthome.internal.model.ModelTestUtil;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.unit.Units;
import org.openhab.core.types.UnDefType;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * Tests for {@link MotionSwitchDevice} class.
 *
 * @author Christopher Smith - Initial contribution
 */
@NonNullByDefault
public class MotionSwitchDeviceTest extends DeviceTestBase<MotionSwitchDevice> {

    public MotionSwitchDeviceTest() throws IOException {
        super(new MotionSwitchDevice(), "ks200m_get_sensors_response");
    }

    @Test
    public void testUpdateCommandReadsSwitchAndSensors() {
        final JsonObject command = JsonParser.parseString(device.getUpdateCommand()).getAsJsonObject();

        assertTrue(command.getAsJsonObject("system").has("get_sysinfo"));
        assertTrue(command.getAsJsonObject("smartlife.iot.PIR").has("get_config"));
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
        assertEquals(new QuantityType<>(13, Units.PERCENT), device.updateChannel(CHANNEL_UID_LIGHT_LEVEL, deviceState));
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
        assertEquals(UnDefType.UNDEF, device.updateChannel(CHANNEL_UID_MOTION_ENABLED, noSensors));
        assertEquals(UnDefType.UNDEF, device.updateChannel(CHANNEL_UID_LIGHT_LEVEL, noSensors));
    }
}

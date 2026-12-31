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
package org.openhab.binding.shelly.internal.handler;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.openhab.binding.shelly.internal.ShellyBindingConstants.*;
import static org.openhab.binding.shelly.internal.ShellyDevices.THING_TYPE_SHELLYPLUSFLOOD;
import static org.openhab.binding.shelly.internal.api2.Shelly2ApiJsonDTO.SHELLY2_FLOOD_ALARMMODE_RAIN;
import static org.openhab.binding.shelly.internal.util.ShellyUtils.mkChannelId;

import java.lang.reflect.Field;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.openhab.binding.shelly.internal.api.ShellyDeviceProfile;
import org.openhab.binding.shelly.internal.handler.ShellyBaseHandler.AlarmReport;
import org.openhab.binding.shelly.internal.handler.ShellyThingInterface.AlarmSource;
import org.openhab.binding.shelly.internal.util.ShellyChannelCache;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.types.UnDefType;
import org.slf4j.LoggerFactory;

/**
 * Tests that an alarm reported as event, as wakeup reason and with the status triggers once, while separate alarms
 * are kept.
 *
 * @author Markus Michels - Initial contribution
 */
@NonNullByDefault({})
class ShellyBaseHandlerAlarmReportTest {
    private static final String FLOOD = mkChannelId(CHANNEL_GROUP_SENSOR, CHANNEL_SENSOR_FLOOD);
    private static final String SMOKE = mkChannelId(CHANNEL_GROUP_SENSOR, CHANNEL_SENSOR_SMOKE);
    private static final String SENSOR_ERROR = mkChannelId(CHANNEL_GROUP_SENSOR, CHANNEL_SENSOR_ERROR);

    private ShellyBaseHandler handler;

    @BeforeEach
    void setUp() throws Exception {
        handler = mock(ShellyBaseHandler.class, CALLS_REAL_METHODS);
        setField("logger", LoggerFactory.getLogger(ShellyBaseHandler.class));
        setField("lastWakeupReason", new AtomicReference<>(""));
        setField("lastAlarmReport", new AtomicReference<>());
        setField("alarmStates", new ConcurrentHashMap<>());
        doReturn(UnDefType.NULL).when(handler).getChannelValue(anyString(), anyString());
        doReturn(true).when(handler).updateChannel(anyString(), anyString(), any());
        doNothing().when(handler).postEvent(anyString(), anyBoolean());
    }

    @ParameterizedTest
    @ValueSource(strings = { ALARM_TYPE_ALARM, ALARM_TYPE_ALARM_TEST })
    void wakeupReasonBeforeEventTriggersOnce(String alarm) {
        handler.updateWakeupReason(List.of(alarm.toLowerCase(Locale.ROOT)));
        handler.reportAlarm(alarm, AlarmSource.EVENT);

        verify(handler, times(1)).postEvent(alarm, true);
    }

    @ParameterizedTest
    @ValueSource(strings = { ALARM_TYPE_ALARM, ALARM_TYPE_ALARM_TEST })
    void eventBeforeWakeupReasonTriggersOnce(String alarm) {
        handler.reportAlarm(alarm, AlarmSource.EVENT);
        handler.updateWakeupReason(List.of(alarm.toLowerCase(Locale.ROOT)));

        verify(handler, times(1)).postEvent(alarm, true);
    }

    @Test
    void eventAfterMatchedReportsIsNewAlarm() {
        handler.updateWakeupReason(List.of("alarm_test"));
        handler.reportAlarm(ALARM_TYPE_ALARM_TEST, AlarmSource.EVENT);
        handler.reportAlarm(ALARM_TYPE_ALARM_TEST, AlarmSource.EVENT);

        verify(handler, times(2)).postEvent(ALARM_TYPE_ALARM_TEST, true);
    }

    @Test
    void repeatedEventsAreSeparateAlarms() {
        handler.reportAlarm(ALARM_TYPE_ALARM, AlarmSource.EVENT);
        handler.reportAlarm(ALARM_TYPE_ALARM, AlarmSource.EVENT);

        verify(handler, times(2)).postEvent(ALARM_TYPE_ALARM, true);
    }

    @Test
    void alarmAfterAlarmTestIsNotSuppressed() {
        handler.updateWakeupReason(List.of("alarm_test"));
        handler.reportAlarm(ALARM_TYPE_ALARM, AlarmSource.EVENT);

        verify(handler).postEvent(ALARM_TYPE_ALARM_TEST, true);
        verify(handler).postEvent(ALARM_TYPE_ALARM, true);
    }

    @Test
    void alarmAfterClearIsNotSuppressed() {
        handler.updateWakeupReason(List.of("alarm"));
        handler.clearAlarm();
        handler.reportAlarm(ALARM_TYPE_ALARM, AlarmSource.EVENT);

        verify(handler, times(2)).postEvent(ALARM_TYPE_ALARM, true);
    }

    @Test
    void reportsFromThreeSourcesTriggerOnce() {
        handler.reportAlarm(ALARM_TYPE_ALARM, AlarmSource.EVENT);
        handler.reportAlarm(ALARM_TYPE_ALARM, AlarmSource.WAKEUP);
        handler.reportAlarm(ALARM_TYPE_ALARM, AlarmSource.STATUS);

        verify(handler, times(1)).postEvent(ALARM_TYPE_ALARM, true);
    }

    @Test
    void reportsAreOnlyMatchedWithinWindow() {
        AlarmReport wakeup = new AlarmReport(ALARM_TYPE_ALARM, EnumSet.of(AlarmSource.WAKEUP), 1000);

        assertTrue(wakeup.isSameAlarm(ALARM_TYPE_ALARM, AlarmSource.EVENT,
                1000 + ShellyBaseHandler.ALARM_REPORT_WINDOW_SEC));
        assertFalse(wakeup.isSameAlarm(ALARM_TYPE_ALARM, AlarmSource.EVENT,
                1001 + ShellyBaseHandler.ALARM_REPORT_WINDOW_SEC));
    }

    @Test
    void gen2FloodStatusTriggersFloodAlarm() throws Exception {
        setProfile(true);
        handler.updateChannel(FLOOD, OnOffType.OFF, false);
        handler.updateChannel(FLOOD, OnOffType.ON, false);

        verify(handler).postEvent(ALARM_TYPE_FLOOD, true);
    }

    @Test
    void gen2FloodEventAndStatusTriggerOnce() throws Exception {
        setProfile(true);
        handler.updateChannel(FLOOD, OnOffType.OFF, false);
        handler.reportAlarm(ALARM_TYPE_FLOOD, AlarmSource.EVENT);
        handler.updateChannel(FLOOD, OnOffType.ON, false);

        verify(handler, times(1)).postEvent(ALARM_TYPE_FLOOD, true);
    }

    @Test
    void gen1FloodTriggersEveryAlarm() throws Exception {
        setProfile(false);
        handler.updateChannel(FLOOD, OnOffType.OFF, false);
        handler.updateWakeupReason(List.of("alarm"));
        handler.updateChannel(FLOOD, OnOffType.ON, false);
        handler.updateChannel(FLOOD, OnOffType.OFF, false);
        // the wakeup reason stays "alarm", only the status reports the second alarm
        handler.updateWakeupReason(List.of("alarm"));
        handler.updateChannel(FLOOD, OnOffType.ON, false);

        verify(handler, times(2)).postEvent(ALARM_TYPE_ALARM, true);
    }

    @Test
    void gen2FloodWakeupAndStatusTriggerOnce() throws Exception {
        setProfile(true);
        handler.updateChannel(FLOOD, OnOffType.OFF, false);
        handler.updateWakeupReason(List.of("alarm"));
        handler.updateChannel(FLOOD, OnOffType.ON, false);

        verify(handler).postEvent(ALARM_TYPE_ALARM, true);
        verify(handler, never()).postEvent(ALARM_TYPE_FLOOD, true);
    }

    @Test
    void gen1FloodInRainModeDoesNotTrigger() throws Exception {
        ShellyDeviceProfile profile = setProfile(false);
        profile.settings.rainSensor = true;
        handler.updateChannel(FLOOD, OnOffType.OFF, false);
        handler.updateChannel(FLOOD, OnOffType.ON, false);

        verify(handler, never()).postEvent(anyString(), anyBoolean());
    }

    @Test
    void gen2FloodInRainModeDoesNotTrigger() throws Exception {
        ShellyDeviceProfile profile = setProfile(true);
        profile.floodAlarmMode = SHELLY2_FLOOD_ALARMMODE_RAIN;
        handler.updateChannel(FLOOD, OnOffType.OFF, false);
        handler.updateChannel(FLOOD, OnOffType.ON, false);

        verify(handler, never()).postEvent(anyString(), anyBoolean());
    }

    @ParameterizedTest
    @ValueSource(booleans = { true, false })
    void firstAlarmAfterRestartTriggers(boolean gen2) throws Exception {
        setProfile(gen2);
        handler.updateChannel(FLOOD, OnOffType.ON, false);

        verify(handler).postEvent(gen2 ? ALARM_TYPE_FLOOD : ALARM_TYPE_ALARM, true);
    }

    @Test
    void reinitializationDoesNotRepeatActiveAlarm() throws Exception {
        setProfile(true);
        handler.updateChannel(FLOOD, OnOffType.ON, false);
        setField("cache", new ShellyChannelCache(handler));
        handler.updateChannel(FLOOD, OnOffType.ON, false);

        verify(handler, times(1)).postEvent(ALARM_TYPE_FLOOD, true);
    }

    @Test
    void statusOffEndsReportedAlarm() throws Exception {
        setProfile(false);
        handler.updateChannel(SMOKE, OnOffType.ON, false);
        handler.updateChannel(SMOKE, OnOffType.OFF, false);
        handler.reportAlarm(ALARM_TYPE_ALARM, AlarmSource.EVENT);

        verify(handler, times(2)).postEvent(ALARM_TYPE_ALARM, true);
    }

    @Test
    void clearedSensorErrorKeepsReportedFlood() throws Exception {
        setProfile(true);
        handler.updateChannel(SENSOR_ERROR, new StringType("cable_unplugged"), false);
        handler.reportAlarm(ALARM_TYPE_FLOOD, AlarmSource.EVENT);
        handler.updateChannel(SENSOR_ERROR, StringType.EMPTY, false);
        handler.updateChannel(FLOOD, OnOffType.ON, false);

        verify(handler, times(1)).postEvent(ALARM_TYPE_FLOOD, true);
    }

    @Test
    void sensorErrorFromStatusTriggersOncePerFault() throws Exception {
        setProfile(true);
        StringType error = new StringType("cable_unplugged");
        handler.updateChannel(SENSOR_ERROR, error, false);
        handler.updateChannel(SENSOR_ERROR, error, false);
        verify(handler, times(1)).postEvent(ALARM_TYPE_SENSOR_ERROR, true);

        handler.updateChannel(SENSOR_ERROR, StringType.EMPTY, false);
        handler.updateChannel(SENSOR_ERROR, error, false);
        verify(handler, times(2)).postEvent(ALARM_TYPE_SENSOR_ERROR, true);
    }

    @Test
    void sensorErrorOfGen1DeviceDoesNotTrigger() throws Exception {
        setProfile(false);
        handler.updateChannel(SENSOR_ERROR, new StringType("1"), false);

        verify(handler, never()).postEvent(anyString(), anyBoolean());
    }

    private ShellyDeviceProfile setProfile(boolean gen2) throws Exception {
        ShellyDeviceProfile profile = new ShellyDeviceProfile(THING_TYPE_SHELLYPLUSFLOOD);
        profile.isGen2 = gen2;
        setField("profile", profile);
        setField("cache", new ShellyChannelCache(handler));
        doNothing().when(handler).publishState(anyString(), any());
        return profile;
    }

    private void setField(String fieldName, Object value) throws Exception {
        Field f = ShellyBaseHandler.class.getDeclaredField(fieldName);
        f.setAccessible(true);
        f.set(handler, value);
    }
}

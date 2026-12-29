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

import java.lang.reflect.Field;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicReference;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.openhab.binding.shelly.internal.handler.ShellyBaseHandler.AlarmReport;
import org.openhab.core.types.UnDefType;
import org.slf4j.LoggerFactory;

/**
 * Tests that an alarm reported as event and as wakeup reason triggers once, while separate alarms are kept.
 *
 * @author Markus Michels - Initial contribution
 */
@NonNullByDefault({})
class ShellyBaseHandlerAlarmReportTest {
    private ShellyBaseHandler handler;

    @BeforeEach
    void setUp() throws Exception {
        handler = mock(ShellyBaseHandler.class, CALLS_REAL_METHODS);
        setField("logger", LoggerFactory.getLogger(ShellyBaseHandler.class));
        setField("lastWakeupReason", new AtomicReference<>(""));
        setField("lastAlarmReport", new AtomicReference<>());
        doReturn(UnDefType.NULL).when(handler).getChannelValue(anyString(), anyString());
        doReturn(true).when(handler).updateChannel(anyString(), anyString(), any());
        doNothing().when(handler).postEvent(anyString(), anyBoolean());
    }

    @ParameterizedTest
    @ValueSource(strings = { ALARM_TYPE_ALARM, ALARM_TYPE_ALARM_TEST })
    void wakeupReasonBeforeEventTriggersOnce(String alarm) {
        handler.updateWakeupReason(List.of(alarm.toLowerCase(Locale.ROOT)));
        handler.reportAlarm(alarm, false);

        verify(handler, times(1)).postEvent(alarm, true);
    }

    @ParameterizedTest
    @ValueSource(strings = { ALARM_TYPE_ALARM, ALARM_TYPE_ALARM_TEST })
    void eventBeforeWakeupReasonTriggersOnce(String alarm) {
        handler.reportAlarm(alarm, false);
        handler.updateWakeupReason(List.of(alarm.toLowerCase(Locale.ROOT)));

        verify(handler, times(1)).postEvent(alarm, true);
    }

    @Test
    void eventAfterMatchedReportsIsNewAlarm() {
        handler.updateWakeupReason(List.of("alarm_test"));
        handler.reportAlarm(ALARM_TYPE_ALARM_TEST, false);
        handler.reportAlarm(ALARM_TYPE_ALARM_TEST, false);

        verify(handler, times(2)).postEvent(ALARM_TYPE_ALARM_TEST, true);
    }

    @Test
    void repeatedEventsAreSeparateAlarms() {
        handler.reportAlarm(ALARM_TYPE_ALARM, false);
        handler.reportAlarm(ALARM_TYPE_ALARM, false);

        verify(handler, times(2)).postEvent(ALARM_TYPE_ALARM, true);
    }

    @Test
    void alarmAfterAlarmTestIsNotSuppressed() {
        handler.updateWakeupReason(List.of("alarm_test"));
        handler.reportAlarm(ALARM_TYPE_ALARM, false);

        verify(handler).postEvent(ALARM_TYPE_ALARM_TEST, true);
        verify(handler).postEvent(ALARM_TYPE_ALARM, true);
    }

    @Test
    void reportsAreOnlyMatchedWithinWindow() {
        AlarmReport wakeup = new AlarmReport(ALARM_TYPE_ALARM, true, 1000);

        assertTrue(new AlarmReport(ALARM_TYPE_ALARM, false, 1000 + ShellyBaseHandler.ALARM_REPORT_WINDOW_SEC)
                .isSameAlarm(wakeup));
        assertFalse(new AlarmReport(ALARM_TYPE_ALARM, false, 1001 + ShellyBaseHandler.ALARM_REPORT_WINDOW_SEC)
                .isSameAlarm(wakeup));
    }

    private void setField(String fieldName, Object value) throws Exception {
        Field f = ShellyBaseHandler.class.getDeclaredField(fieldName);
        f.setAccessible(true);
        f.set(handler, value);
    }
}

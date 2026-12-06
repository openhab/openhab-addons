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
package org.openhab.binding.viessmann.internal.handler;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.viessmann.internal.ViessmannDynamicStateDescriptionProvider;
import org.openhab.binding.viessmann.internal.dto.features.FeatureDataDTO;
import org.openhab.binding.viessmann.internal.dto.features.FeatureProperties;
import org.openhab.binding.viessmann.internal.handler.DeviceHandler.AdditionalProperty;
import org.openhab.core.i18n.LocaleProvider;
import org.openhab.core.i18n.TranslationProvider;
import org.openhab.core.items.ManagedItemProvider;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.link.ItemChannelLinkRegistry;

import com.google.gson.Gson;
import com.google.gson.JsonObject;

/**
 * Tests for {@link DeviceHandler}.
 *
 * @author Ronny Grun - Initial contribution
 */
@NonNullByDefault
public class DeviceHandlerTest {

    private static final String DEVICE_SERIAL_PROPERTIES = """
            {
              "value": {
                "type": "string",
                "value": "7956286403665124"
              },
              "vin": {
                "type": "VinEntry",
                "value": {
                  "uid": null,
                  "profile": null
                }
              },
              "materialId": {
                "type": "MaterialIdEntry",
                "value": {
                  "uid": null,
                  "profile": null
                }
              },
              "measurements": {
                "type": "MeasurementEntries",
                "value": [1, 2]
              }
            }
            """;

    @Test
    public void handlesSwitchOnValueWithoutSwitchOffValue() {
        Thing thing = mock(Thing.class);
        when(thing.getUID()).thenReturn(new ThingUID("viessmann:device:test"));
        LocaleProvider localeProvider = mock(LocaleProvider.class);
        when(localeProvider.getLocale()).thenReturn(Locale.ROOT);
        TranslationProvider translations = mock(TranslationProvider.class);
        when(translations.getText(isNull(), anyString(), anyString(), eq(Locale.ROOT)))
                .thenAnswer(call -> call.getArgument(2));
        DeviceHandler handler = new DeviceHandler(thing, mock(ViessmannDynamicStateDescriptionProvider.class),
                mock(ItemChannelLinkRegistry.class), mock(ManagedItemProvider.class), translations, localeProvider);
        FeatureDataDTO feature = Objects.requireNonNull(new Gson().fromJson("""
                {
                  "deviceId": "0",
                  "feature": "heating.example",
                  "properties": {
                    "switchOnValue": {"type": "number", "value": 20, "unit": "celsius"}
                  }
                }
                """, FeatureDataDTO.class));

        assertDoesNotThrow(() -> handler.handleUpdate(feature));
        verify(thing).getChannel("heating-example#switch-on-value");
    }

    @Test
    public void testUnsupportedSerialPropertiesAreSkipped() {
        FeatureProperties properties = Objects
                .requireNonNull(new Gson().fromJson(DEVICE_SERIAL_PROPERTIES, FeatureProperties.class));

        AdditionalProperty vin = DeviceHandler.resolveAdditionalProperty(properties, "vin");
        AdditionalProperty materialId = DeviceHandler.resolveAdditionalProperty(properties, "materialId");
        AdditionalProperty measurements = DeviceHandler.resolveAdditionalProperty(properties, "measurements");

        assertNull(vin);
        assertNull(materialId);

        assertNotNull(measurements);
        assertEquals("MeasurementEntries", measurements.type());
        assertEquals("[1,2]", measurements.value());
    }

    private static final String STATUS_MESSAGE_PROPERTIES = """
            {
              "errorEntries": {
                "type": "array",
                "value": [
                  { "errorCode": "S.125", "busAddress": "1", "priority": "status", "audiences": ["IS-SUPPLIER"] },
                  { "errorCode": "S.131", "busAddress": "1", "priority": "status", "audiences": [] }
                ]
              }
            }
            """;

    @Test
    public void testStatusMessageCodesAreJoined() {
        FeatureProperties properties = Objects
                .requireNonNull(new Gson().fromJson(STATUS_MESSAGE_PROPERTIES, FeatureProperties.class));

        assertTrue(properties.getUsedEntries().contains("errorEntries"));
        assertEquals("S.125,S.131", DeviceHandler.joinErrorCodes(properties.errorEntries));
    }

    @Test
    public void testNoStatusMessagesGiveEmptyCodeList() {
        assertEquals("", DeviceHandler.joinErrorCodes(null));
    }

    private static final String HOLIDAY = "heating-operating-programs-holiday";

    private static Map<String, String> includedHolidayDates() {
        Map<String, String> included = new HashMap<>();
        included.put(HOLIDAY + "#start", "2026-12-24");
        included.put(HOLIDAY + "#end", "2026-12-31");
        return included;
    }

    private static Map<String, String> pendingHolidayDates() {
        Map<String, String> pending = new HashMap<>();
        pending.put(HOLIDAY + "#start", "2026-12-24");
        pending.put(HOLIDAY + "#end", "2026-12-31");
        pending.put("heating-operating-programs-holidayAtHome#start", "2027-01-05");
        return pending;
    }

    @Test
    public void testPendingHolidayDatesAreReleasedAfterSuccessfulActivation() {
        Map<String, String> pending = pendingHolidayDates();

        DeviceHandler.releasePendingHolidayDates(pending, includedHolidayDates(), true, true);

        assertFalse(pending.containsKey(HOLIDAY + "#start"));
        assertFalse(pending.containsKey(HOLIDAY + "#end"));
        // other programs are not affected
        assertEquals("2027-01-05", pending.get("heating-operating-programs-holidayAtHome#start"));
    }

    @Test
    public void testPendingHolidayDatesAreKeptWhenActivationFails() {
        Map<String, String> pending = pendingHolidayDates();

        DeviceHandler.releasePendingHolidayDates(pending, includedHolidayDates(), true, false);

        assertEquals("2026-12-24", pending.get(HOLIDAY + "#start"));
        assertEquals("2026-12-31", pending.get(HOLIDAY + "#end"));
    }

    private static final Map<String, String> SCHEDULE_PROPS = Map.of("startType", "string", "endType", "string");

    @Test
    public void testScheduleRequestPrefersPendingDatesOverCachedPoll() {
        // a poll overlapping the edit cached the old start date again
        Map<String, String> stored = Map.of(HOLIDAY + "#start", "2026-12-03", HOLIDAY + "#end", "2026-12-06");
        Map<String, String> pending = new HashMap<>(Map.of(HOLIDAY + "#start", "2026-12-24"));
        Map<String, String> included = new HashMap<>();

        JsonObject json = DeviceHandler.buildMultiParamJson(SCHEDULE_PROPS, HOLIDAY, new String[] { "start", "end" },
                pending, stored::get, included);

        assertEquals("2026-12-24", json.get("start").getAsString());
        assertEquals("2026-12-06", json.get("end").getAsString());
        // only the pending value that went into the request is reported as included
        assertEquals(Map.of(HOLIDAY + "#start", "2026-12-24"), included);
    }

    @Test
    public void testDateEditedAgainDuringRequestStaysPending() {
        Map<String, String> pending = new HashMap<>(Map.of(HOLIDAY + "#start", "2026-12-24"));
        Map<String, String> included = new HashMap<>();
        DeviceHandler.buildMultiParamJson(SCHEDULE_PROPS, HOLIDAY, new String[] { "start", "end" }, pending,
                key -> null, included);

        // the user picks another start date while the schedule request is on its way
        pending.put(HOLIDAY + "#start", "2026-12-26");
        DeviceHandler.releasePendingHolidayDates(pending, included, true, true);

        assertEquals("2026-12-26", pending.get(HOLIDAY + "#start"));
    }

    @Test
    public void testNewerEndDateStaysPendingAfterChangeEndDate() {
        Map<String, String> pending = new HashMap<>(Map.of(HOLIDAY + "#end", "2027-01-02"));

        // the accepted request contained 2026-12-31, the user has entered 2027-01-02 since
        DeviceHandler.updatePendingEndDate(pending, HOLIDAY + "#end", "2026-12-31", true);

        assertEquals("2027-01-02", pending.get(HOLIDAY + "#end"));
    }

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 6);

    @Test
    public void testRejectedEndDateUpdateKeepsActiveProgramActive() {
        // changeEndDate was rejected while the program is running: the edit stays pending ...
        Map<String, String> pending = new HashMap<>();
        DeviceHandler.updatePendingEndDate(pending, HOLIDAY + "#end", "2026-12-31", false);
        assertEquals("2026-12-31", pending.get(HOLIDAY + "#end"));

        // ... but nothing was unscheduled, so #active follows the end date the API confirmed
        assertTrue(DeviceHandler.holidayActiveState(false, LocalDate.of(2026, 12, 7), TODAY));
    }

    @Test
    public void testProgramUnscheduledForEditIsInactiveUntilActivated() {
        assertFalse(DeviceHandler.holidayActiveState(true, LocalDate.of(2026, 12, 7), TODAY));
    }

    @Test
    public void testHolidayActiveStateFollowsConfirmedEndDate() {
        // the end date is the last day of the program
        assertTrue(DeviceHandler.holidayActiveState(false, TODAY, TODAY));
        // scheduled for later
        assertTrue(DeviceHandler.holidayActiveState(false, LocalDate.of(2027, 1, 10), TODAY));
        assertFalse(DeviceHandler.holidayActiveState(false, LocalDate.of(2026, 12, 5), TODAY));
        // not scheduled: the API reports no dates
        assertFalse(DeviceHandler.holidayActiveState(false, null, TODAY));
    }

    @Test
    public void testProgramIdOfHolidayChannel() {
        assertEquals(HOLIDAY, DeviceHandler.programId(HOLIDAY + "#end"));
        assertEquals(HOLIDAY, DeviceHandler.programId(HOLIDAY));
    }

    private static final String COMMANDS = "https://api.example/features/heating.operating.programs.holiday/commands/";

    @Test
    public void testEndDateOfActiveProgramUsesChangeEndDate() {
        assertTrue(DeviceHandler.useChangeEndDate("end", COMMANDS + "changeEndDate", "true", false));
        // the last OnOff command is stored as ON
        assertTrue(DeviceHandler.useChangeEndDate("end", COMMANDS + "changeEndDate", "ON", false));
    }

    @Test
    public void testInactiveProgramDoesNotUseChangeEndDate() {
        assertFalse(DeviceHandler.useChangeEndDate("end", COMMANDS + "changeEndDate", "false", false));
        assertFalse(DeviceHandler.useChangeEndDate("end", COMMANDS + "changeEndDate", "OFF", false));
        assertFalse(DeviceHandler.useChangeEndDate("end", COMMANDS + "changeEndDate", null, false));
    }

    @Test
    public void testStartDateChangeDoesNotUseChangeEndDate() {
        assertFalse(DeviceHandler.useChangeEndDate("start", COMMANDS + "changeEndDate", "true", false));
        // end date together with a pending start date: both go through the schedule command
        assertFalse(DeviceHandler.useChangeEndDate("end", COMMANDS + "changeEndDate", "true", true));
    }

    @Test
    public void testFeatureWithoutChangeEndDateUsesSchedule() {
        // holidayAtHome offers only schedule and unschedule
        assertFalse(DeviceHandler.useChangeEndDate("end", null, "true", false));
        assertFalse(DeviceHandler.useChangeEndDate("end", "", "true", false));
    }

    @Test
    public void testFailedChangeEndDateKeepsPendingValue() {
        Map<String, String> pending = new HashMap<>();

        DeviceHandler.updatePendingEndDate(pending, HOLIDAY + "#end", "2026-12-31", false);
        assertEquals("2026-12-31", pending.get(HOLIDAY + "#end"));

        DeviceHandler.updatePendingEndDate(pending, HOLIDAY + "#end", "2026-12-31", true);
        assertFalse(pending.containsKey(HOLIDAY + "#end"));
    }

    @Test
    public void testUnscheduleUriIsDerivedFromScheduleCommand() {
        // the command resolved for the end channel can be changeEndDate, which must not be sent as unschedule
        assertEquals(COMMANDS + "unschedule",
                DeviceHandler.unscheduleUri(COMMANDS + "schedule", COMMANDS + "changeEndDate"));
        assertEquals(COMMANDS + "unschedule", DeviceHandler.unscheduleUri(null, COMMANDS + "schedule"));
    }

    @Test
    public void testHolidayRefreshIsScheduledOnceWhilePending() {
        ScheduledThreadPoolExecutor executor = new ScheduledThreadPoolExecutor(1);
        try {
            Runnable refresh = () -> {
            };
            ScheduledFuture<?> first = DeviceHandler.scheduleRefreshOnce(null, executor, refresh);
            ScheduledFuture<?> second = DeviceHandler.scheduleRefreshOnce(first, executor, refresh);

            assertSame(first, second);
            assertEquals(1, executor.getQueue().size());
            assertEquals(DeviceHandler.HOLIDAY_REFRESH_DELAY_SECONDS, first.getDelay(TimeUnit.SECONDS), 1);
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    public void testHolidayRefreshIsScheduledAgainAfterPreviousOneFinished() {
        ScheduledThreadPoolExecutor executor = new ScheduledThreadPoolExecutor(1);
        try {
            Runnable refresh = () -> {
            };
            ScheduledFuture<?> first = DeviceHandler.scheduleRefreshOnce(null, executor, refresh);
            first.cancel(false);
            ScheduledFuture<?> second = DeviceHandler.scheduleRefreshOnce(first, executor, refresh);

            assertNotSame(first, second);
            assertFalse(second.isDone());
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    public void testPendingHolidayDatesAreKeptOnUnschedule() {
        Map<String, String> pending = pendingHolidayDates();

        DeviceHandler.releasePendingHolidayDates(pending, includedHolidayDates(), false, true);
        DeviceHandler.releasePendingHolidayDates(pending, includedHolidayDates(), false, false);

        assertEquals("2026-12-24", pending.get(HOLIDAY + "#start"));
        assertEquals("2026-12-31", pending.get(HOLIDAY + "#end"));
    }
}

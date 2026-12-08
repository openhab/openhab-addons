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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.viessmann.internal.ViessmannDynamicStateDescriptionProvider;
import org.openhab.binding.viessmann.internal.dto.features.FeatureDataDTO;
import org.openhab.binding.viessmann.internal.dto.features.FeatureProperties;
import org.openhab.binding.viessmann.internal.handler.DeviceHandler.AdditionalProperty;
import org.openhab.binding.viessmann.internal.handler.DeviceHandler.PendingChargeState;
import org.openhab.core.i18n.LocaleProvider;
import org.openhab.core.i18n.TranslationProvider;
import org.openhab.core.items.ManagedItemProvider;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingTypeUID;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.thing.binding.builder.ChannelBuilder;
import org.openhab.core.thing.binding.builder.ThingBuilder;
import org.openhab.core.thing.link.ItemChannelLinkRegistry;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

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
    public void keepsOneTimeChargeSwitchUntilTheCloudConfirmsIt() throws Exception {
        ThingTypeUID type = new ThingTypeUID("viessmann:device");
        ThingUID bridgeUid = new ThingUID("viessmann:gateway:test");
        ThingUID deviceUid = new ThingUID("viessmann:device:test");
        ChannelUID active = new ChannelUID(deviceUid, "heating-dhw-one-time-charge#active");
        ChannelUID status = new ChannelUID(deviceUid, "heating-dhw-one-time-charge#status");
        Thing thing = ThingBuilder.create(type, deviceUid).withBridge(bridgeUid).withChannels(
                ChannelBuilder.create(active, "Switch")
                        .withProperties(Map.of("feature", "heating.dhw.oneTimeCharge", "command", "activate,deactivate",
                                "channelType", "boolean", "activateUri", "on", "deactivateUri", "off"))
                        .build(),
                ChannelBuilder.create(status, "Switch").build()).build();

        LocaleProvider locale = mock(LocaleProvider.class);
        when(locale.getLocale()).thenReturn(Locale.ROOT);
        TranslationProvider translations = mock(TranslationProvider.class);
        when(translations.getText(isNull(), anyString(), anyString(), eq(Locale.ROOT)))
                .thenAnswer(call -> call.getArgument(2));
        DeviceHandler handler = new DeviceHandler(thing, mock(ViessmannDynamicStateDescriptionProvider.class),
                mock(ItemChannelLinkRegistry.class), mock(ManagedItemProvider.class), translations, locale);
        ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        Bridge bridge = mock(Bridge.class);
        ViessmannGatewayHandler gateway = mock(ViessmannGatewayHandler.class);
        when(callback.getBridge(bridgeUid)).thenReturn(bridge);
        when(bridge.getHandler()).thenReturn(gateway);
        when(callback.createChannelBuilder(any(), any()))
                .thenAnswer(call -> ChannelBuilder.create(call.<ChannelUID> getArgument(0), "Switch"));
        when(gateway.setData(eq("on"), anyString())).thenReturn(true);
        when(gateway.setData(eq("off"), anyString())).thenReturn(true);
        handler.setCallback(callback);

        try {
            handler.handleCommand(active, OnOffType.ON);
            handler.handleUpdate(chargeFeature(false));
            verify(callback, never()).stateUpdated(active, OnOffType.OFF);
            verify(callback).stateUpdated(status, OnOffType.OFF);

            handler.handleUpdate(chargeFeature(true));
            verify(callback).stateUpdated(active, OnOffType.ON);

            handler.handleCommand(active, OnOffType.ON);
            handler.handleCommand(active, OnOffType.OFF);
            handler.handleUpdate(chargeFeature(true));
            verify(callback, times(1)).stateUpdated(active, OnOffType.ON);

            handler.handleUpdate(chargeFeature(false));
            verify(callback).stateUpdated(active, OnOffType.OFF);

            when(gateway.setData(eq("on"), anyString())).thenReturn(false);
            handler.handleCommand(active, OnOffType.ON);
            handler.handleUpdate(chargeFeature(false));
            verify(callback, times(2)).stateUpdated(active, OnOffType.OFF);
            verify(gateway, times(3)).setData(eq("on"), anyString());
            verify(gateway).setData(eq("off"), anyString());

            clearInvocations(callback);
            when(gateway.setData(eq("on"), anyString())).thenAnswer(call -> {
                handler.handleUpdate(chargeFeature(true));
                verify(callback).stateUpdated(active, OnOffType.ON);
                return true;
            });
            handler.handleCommand(active, OnOffType.ON);
            handler.handleUpdate(chargeFeature(false));
            verify(callback).stateUpdated(active, OnOffType.OFF);
        } finally {
            handler.dispose();
        }
    }

    @Test
    public void acceptsTheCloudStateOnceTheConfirmationWindowExpires() {
        PendingChargeState pending = new PendingChargeState(OnOffType.ON, 30);
        assertTrue(pending.shouldHold(OnOffType.OFF, 29));
        assertFalse(pending.shouldHold(OnOffType.OFF, 30));
        assertFalse(pending.shouldHold(OnOffType.ON, 29));
    }

    private static FeatureDataDTO chargeFeature(boolean active) {
        return Objects.requireNonNull(new Gson().fromJson("""
                {
                    "deviceId": "0",
                    "feature": "heating.dhw.oneTimeCharge",
                    "commands": {
                        "activate": {"name": "activate", "uri": "on", "isExecutable": true},
                        "deactivate": {"name": "deactivate", "uri": "off", "isExecutable": true}
                    },
                    "properties": {"active": {"type": "boolean", "value": %s}}
                }
                """.formatted(active), FeatureDataDTO.class));
    }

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

    @Test
    public void testAdditionalPropertyWithNullValueIsSkipped() {
        FeatureProperties properties = Objects.requireNonNull(new Gson().fromJson("""
                {
                  "gaugeScaleLimit": {"type": "any", "value": null},
                  "errorThreshold": {"type": "number", "value": 3.5, "unit": "bar"}
                }
                """, FeatureProperties.class));

        assertNull(DeviceHandler.resolveAdditionalProperty(properties, "gaugeScaleLimit"));

        AdditionalProperty errorThreshold = DeviceHandler.resolveAdditionalProperty(properties, "errorThreshold");
        assertNotNull(errorThreshold);
        assertEquals("number", errorThreshold.type());
        assertEquals("3.5", errorThreshold.value());
        assertEquals("bar", errorThreshold.unit());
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

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 6);

    @Test
    public void testPendingDatesWithoutUnscheduleKeepProgramActive() {
        // a rejected schedule request keeps the dates pending without unscheduling anything:
        // #active follows the end date the API confirmed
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

    @Test
    public void testScheduleStartInThePastBecomesToday() {
        String param = DeviceHandler.validateHolidaySchedule("{\"start\":\"2026-12-01\",\"end\":\"2026-12-10\"}",
                TODAY);

        JsonObject json = JsonParser.parseString(Objects.requireNonNull(param)).getAsJsonObject();
        assertEquals("2026-12-06", json.get("start").getAsString());
        assertEquals("2026-12-10", json.get("end").getAsString());
    }

    @Test
    public void testScheduleWithEndBeforeStartIsNotSent() {
        assertNull(DeviceHandler.validateHolidaySchedule("{\"start\":\"2026-12-10\",\"end\":\"2026-12-08\"}", TODAY));
        // an end date in the past is before the start date, which became today
        assertNull(DeviceHandler.validateHolidaySchedule("{\"start\":\"2026-12-01\",\"end\":\"2026-12-05\"}", TODAY));
    }

    @Test
    public void testValidScheduleIsSentUnchanged() {
        JsonObject json = JsonParser
                .parseString(Objects.requireNonNull(DeviceHandler
                        .validateHolidaySchedule("{\"start\":\"2026-12-06\",\"end\":\"2026-12-06\"}", TODAY)))
                .getAsJsonObject();
        // a single-day program (sameDayAllowed)
        assertEquals("2026-12-06", json.get("start").getAsString());
        assertEquals("2026-12-06", json.get("end").getAsString());
    }

    @Test
    public void testHolidayRefreshSeriesRunsAtTenThirtyAndSixtySeconds() {
        assertEquals(10L, DeviceHandler.nextHolidayRefreshDelay(0));
        assertEquals(20L, DeviceHandler.nextHolidayRefreshDelay(1));
        assertEquals(30L, DeviceHandler.nextHolidayRefreshDelay(2));
        assertNull(DeviceHandler.nextHolidayRefreshDelay(3));
    }

    @Test
    public void testHolidayRefreshStopsOnceTheApiReportsTheSchedule() {
        DeviceHandler.HolidayExpectation scheduled = new DeviceHandler.HolidayExpectation(HOLIDAY, true, "2026-12-06",
                "2026-12-10");

        assertTrue(DeviceHandler.holidayConfirmed(scheduled, "2026-12-06", "2026-12-10", true));
        // not yet reported, old dates, or not active yet: refresh again
        assertFalse(DeviceHandler.holidayConfirmed(scheduled, "2026-12-06", "2026-12-10", null));
        assertFalse(DeviceHandler.holidayConfirmed(scheduled, "2026-12-03", "2026-12-07", true));
        assertFalse(DeviceHandler.holidayConfirmed(scheduled, "2026-12-06", "2026-12-10", false));
    }

    @Test
    public void testHolidayRefreshStopsOnceTheApiReportsTheCancellation() {
        DeviceHandler.HolidayExpectation cancelled = new DeviceHandler.HolidayExpectation(HOLIDAY, false, null, null);

        assertTrue(DeviceHandler.holidayConfirmed(cancelled, null, null, false));
        assertFalse(DeviceHandler.holidayConfirmed(cancelled, "2026-12-06", "2026-12-10", true));
    }

    private static final String COMMANDS = "https://api.example/features/heating.operating.programs.holiday/commands/";

    @Test
    public void testUnscheduleUriIsDerivedFromScheduleCommand() {
        // the command resolved for the end channel can be changeEndDate, which must not be sent as unschedule
        assertEquals(COMMANDS + "unschedule",
                DeviceHandler.unscheduleUri(COMMANDS + "schedule", COMMANDS + "changeEndDate"));
        assertEquals(COMMANDS + "unschedule", DeviceHandler.unscheduleUri(null, COMMANDS + "schedule"));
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

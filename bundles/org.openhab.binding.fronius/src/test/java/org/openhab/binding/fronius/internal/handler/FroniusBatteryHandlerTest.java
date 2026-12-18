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
package org.openhab.binding.fronius.internal.handler;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.fronius.internal.FroniusBindingConstants;
import org.openhab.binding.fronius.internal.api.FroniusConfigApiClient;
import org.openhab.binding.fronius.internal.api.FroniusHttpUtil;
import org.openhab.binding.fronius.internal.api.dto.inverter.batterycontrol.ScheduleType;
import org.openhab.binding.fronius.internal.api.dto.inverter.batterycontrol.TimeOfUseRecord;
import org.openhab.binding.fronius.internal.api.dto.inverter.batterycontrol.TimeOfUseRecords;
import org.openhab.binding.fronius.internal.api.dto.inverter.batterycontrol.TimeTableRecord;
import org.openhab.binding.fronius.internal.api.dto.inverter.batterycontrol.WeekdaysRecord;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.unit.Units;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.thing.binding.builder.ChannelBuilder;
import org.openhab.core.thing.binding.builder.ThingBuilder;
import org.openhab.core.types.RefreshType;
import org.openhab.core.types.UnDefType;

/**
 * Tests for {@link FroniusBatteryHandler}.
 *
 * @author Christian Jonak-Möchel - Initial contribution
 */
@NonNullByDefault
class FroniusBatteryHandlerTest {
    private static final ZoneId ZONE = ZoneId.of("Europe/Vienna");
    private static final WeekdaysRecord ALL_WEEK = new WeekdaysRecord(true, true, true, true, true, true, true);
    private static final ChannelUID MAX_CHARGE_POWER = new ChannelUID(
            "fronius:battery:mybridge:mybattery:" + FroniusBindingConstants.BATTERY_MAX_CHARGE_POWER_CHANNEL);
    private static final TimeOfUseRecords UNTIL_NOON = timeOfUse("10:00", "12:00");

    private static TimeOfUseRecords timeOfUse(String start, String end) {
        return new TimeOfUseRecords(new TimeOfUseRecord[] {
                new TimeOfUseRecord(true, 1000, ScheduleType.CHARGE_MAX, new TimeTableRecord(start, end), ALL_WEEK) });
    }

    private static ZonedDateTime at(int hour, int minute, int second) {
        return ZonedDateTime.of(2026, 10, 18, hour, minute, second, 0, ZONE);
    }

    @Test
    void entryIsInEffectFromItsStartTime() {
        assertEquals(UnDefType.UNDEF,
                FroniusBatteryHandler.effectiveLimit(UNTIL_NOON, ScheduleType.CHARGE_MAX, at(9, 59, 59)));
        assertEquals(new QuantityType<>(1000, Units.WATT),
                FroniusBatteryHandler.effectiveLimit(UNTIL_NOON, ScheduleType.CHARGE_MAX, at(10, 0, 0)));
    }

    @Test
    void entryIsInEffectUntilButExcludingItsEndTime() {
        assertEquals(new QuantityType<>(1000, Units.WATT),
                FroniusBatteryHandler.effectiveLimit(UNTIL_NOON, ScheduleType.CHARGE_MAX, at(11, 59, 59)));
        assertEquals(UnDefType.UNDEF,
                FroniusBatteryHandler.effectiveLimit(UNTIL_NOON, ScheduleType.CHARGE_MAX, at(12, 0, 0)));
    }

    @Test
    void entryEndingAt2359IsNotInEffectDuringTheLastMinuteOfTheDay() {
        assertEquals(UnDefType.UNDEF, FroniusBatteryHandler.effectiveLimit(timeOfUse("00:00", "23:59"),
                ScheduleType.CHARGE_MAX, at(23, 59, 30)));
    }

    @Test
    void entriesWithAnInvalidTimeAreIgnored() {
        // the inverter web UI saves "NaN:NaN" as end time when 24:00 is entered, and the inverter ignores such entries
        TimeOfUseRecords records = new TimeOfUseRecords(new TimeOfUseRecord[] {
                new TimeOfUseRecord(true, 500, ScheduleType.CHARGE_MAX, new TimeTableRecord("00:00", "NaN:NaN"),
                        ALL_WEEK),
                new TimeOfUseRecord(true, 1000, ScheduleType.CHARGE_MAX, new TimeTableRecord("10:00", "12:00"),
                        ALL_WEEK) });

        assertEquals(new QuantityType<>(1000, Units.WATT),
                FroniusBatteryHandler.effectiveLimit(records, ScheduleType.CHARGE_MAX, at(11, 0, 0)));
    }

    @Test
    void refreshDoesNotPublishLimitsAfterTheCredentialsWereRemoved() throws Exception {
        assertNothingIsPublishedAfterTheCredentialsWereRemoved(
                handler -> handler.handleCommand(MAX_CHARGE_POWER, RefreshType.REFRESH));
    }

    @Test
    void pollingDoesNotPublishLimitsAfterTheCredentialsWereRemoved() throws Exception {
        assertNothingIsPublishedAfterTheCredentialsWereRemoved(FroniusBatteryHandler::updateChannels);
    }

    /**
     * Removes the credentials from the bridge while the limits are evaluated, i.e. between reading and publishing them.
     */
    private void assertNothingIsPublishedAfterTheCredentialsWereRemoved(Consumer<FroniusBatteryHandler> publish)
            throws Exception {
        FroniusHttpUtil httpUtil = mock(FroniusHttpUtil.class);
        when(httpUtil.executeUrl(any(), any(), anyInt())).thenReturn("{\"swrevisions\":{\"GEN24\":\"1.41.10-1\"}}");
        FroniusConfigApiClient configApiClient = mock(FroniusConfigApiClient.class);
        when(configApiClient.executeRequest(any(), any(), any(), any())).thenReturn("{\"timeofuse\":[]}");
        FroniusBridgeHandler bridgeHandler = mock(FroniusBridgeHandler.class);
        when(bridgeHandler.getHttpUtil()).thenReturn(httpUtil);
        when(bridgeHandler.getConfigApiClient()).thenReturn(configApiClient);
        Configuration bridgeConfig = new Configuration(
                Map.of("hostname", "fronius", "username", "customer", "password", "secret"));
        Bridge bridge = mock(Bridge.class);
        when(bridge.getHandler()).thenReturn(bridgeHandler);
        when(bridge.getConfiguration()).thenReturn(bridgeConfig);
        when(bridge.getStatus()).thenReturn(ThingStatus.ONLINE);

        List<String> events = Collections.synchronizedList(new ArrayList<>());
        ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        when(callback.getBridge(any())).thenReturn(bridge);
        when(callback.isChannelLinked(any())).thenReturn(true);
        doAnswer(invocation -> events.add("published")).when(callback).stateUpdated(any(), any());

        Thing thing = ThingBuilder.create(FroniusBindingConstants.THING_TYPE_BATTERY, MAX_CHARGE_POWER.getThingUID())
                .withBridge(new ThingUID("fronius:bridge:mybridge"))
                .withChannel(ChannelBuilder.create(MAX_CHARGE_POWER).build())
                .withConfiguration(new Configuration(Map.of("batterySettingsRefreshInterval", 0))).build();
        AtomicBoolean removeCredentials = new AtomicBoolean();
        Thread[] removal = new Thread[1];
        FroniusBatteryHandler handler = new FroniusBatteryHandler(thing, () -> {
            if (removeCredentials.getAndSet(false)) {
                removal[0].start();
                try {
                    // the removal has to wait for the limits being published, so this is expected to time out
                    removal[0].join(500);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            return ZONE;
        });
        removal[0] = new Thread(() -> {
            bridgeConfig.remove("password");
            handler.handleBridgeConfigurationUpdate(Map.of());
            events.add("credentials removed");
        });
        removal[0].setDaemon(true);
        handler.setCallback(callback);
        handler.initialize();
        handler.handleCommand(MAX_CHARGE_POWER, RefreshType.REFRESH);

        removeCredentials.set(true);
        publish.accept(handler);
        removal[0].join(10000);

        assertTrue(events.contains("published"));
        assertEquals("credentials removed", events.getLast());
    }
}

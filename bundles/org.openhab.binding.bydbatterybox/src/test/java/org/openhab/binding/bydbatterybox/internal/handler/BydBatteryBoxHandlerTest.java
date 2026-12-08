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
package org.openhab.binding.bydbatterybox.internal.handler;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.openhab.binding.bydbatterybox.internal.BydBatteryBoxBindingConstants.*;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.openhab.binding.bydbatterybox.internal.BydBatteryBoxConfiguration;
import org.openhab.binding.bydbatterybox.internal.FakeBattery;
import org.openhab.binding.bydbatterybox.internal.Fixtures;
import org.openhab.binding.bydbatterybox.internal.dto.EventRecord;
import org.openhab.binding.bydbatterybox.internal.protocol.BydClient;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.i18n.LocaleProvider;
import org.openhab.core.i18n.TimeZoneProvider;
import org.openhab.core.i18n.TranslationProvider;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.library.unit.Units;
import org.openhab.core.test.storage.VolatileStorageService;
import org.openhab.core.thing.Channel;
import org.openhab.core.thing.ChannelGroupUID;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.thing.binding.builder.ChannelBuilder;
import org.openhab.core.thing.binding.builder.ThingBuilder;
import org.openhab.core.thing.type.ChannelDefinitionBuilder;
import org.openhab.core.thing.type.ChannelGroupTypeBuilder;
import org.openhab.core.thing.type.ChannelGroupTypeRegistry;
import org.openhab.core.thing.type.ChannelGroupTypeUID;
import org.openhab.core.thing.type.ChannelTypeUID;
import org.openhab.core.types.RefreshType;
import org.openhab.core.types.State;
import org.openhab.core.types.TimeSeries;
import org.osgi.framework.Bundle;

/**
 * Tests {@link BydBatteryBoxHandler} against a {@link FakeBattery}.
 *
 * @author Michael Weger - Initial contribution
 */
@NonNullByDefault
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@Timeout(value = 30, unit = TimeUnit.SECONDS)
class BydBatteryBoxHandlerTest {

    private static final long FIRST_CYCLE_TIMEOUT_MILLIS = 15_000;

    private @Mock @NonNullByDefault({}) ThingHandlerCallback callback;
    private @Mock @NonNullByDefault({}) TranslationProvider i18nProvider;
    private @Mock @NonNullByDefault({}) LocaleProvider localeProvider;
    private @Mock @NonNullByDefault({}) TimeZoneProvider timeZoneProvider;
    private @Mock @NonNullByDefault({}) ChannelGroupTypeRegistry channelGroupTypeRegistry;
    private @Mock @NonNullByDefault({}) Bundle bundle;

    private @Nullable BydBatteryBoxHandler handler;
    private @Nullable FakeBattery battery;

    @AfterEach
    void tearDown() throws Exception {
        BydBatteryBoxHandler localHandler = handler;
        if (localHandler != null) {
            localHandler.dispose();
        }
        FakeBattery localBattery = battery;
        if (localBattery != null) {
            localBattery.close();
        }
    }

    private BydBatteryBoxHandler createHandler(int port) {
        return createHandler(port, List.of());
    }

    private BydBatteryBoxHandler createHandler(int port, List<Channel> channels) {
        // only the status cycle: cell details and event logs are covered by the protocol tests
        return createHandler(port, channels, Map.of("detailInterval", BigDecimal.ZERO));
    }

    private BydBatteryBoxHandler createHandler(int port, List<Channel> channels, Map<String, Object> parameters) {
        // the handler waits for real only for its first cycle, not between requests or before a retry
        return createHandler(port, channels, parameters, millis -> {
        });
    }

    private BydBatteryBoxHandler createHandler(int port, List<Channel> channels, Map<String, Object> parameters,
            BydClient.Sleeper sleeper) {
        Map<String, Object> properties = new HashMap<>(Map.of("hostname", "127.0.0.1", "port", BigDecimal.valueOf(port),
                "refreshInterval", BigDecimal.valueOf(30), "eventLogInterval", BigDecimal.ZERO, "connectionTimeout",
                BigDecimal.valueOf(2)));
        properties.putAll(parameters);
        Thing thing = ThingBuilder.create(THING_TYPE_HV_PREMIUM, "test")
                .withConfiguration(new Configuration(properties)).withChannels(channels).build();
        BydBatteryBoxHandler localHandler = new BydBatteryBoxHandler(thing, i18nProvider, localeProvider,
                timeZoneProvider, channelGroupTypeRegistry, bundle, new VolatileStorageService().getStorage(BINDING_ID),
                sleeper);
        localHandler.setCallback(callback);
        handler = localHandler;
        return localHandler;
    }

    /**
     * Identity and status, then the cell details of both towers of the HVS with 2 towers of 5 modules each. The status
     * reply is the one of the HVS 7.7, because it was not captured on the 2-tower system.
     */
    private static byte[][] twoTowerDetailReplies(boolean secondPass) {
        List<byte[]> replies = new ArrayList<>(List.of(Fixtures.frame("hvs2x5-identity"), Fixtures.frame("status")));
        for (int tower = 1; tower <= 2; tower++) {
            String prefix = "hvs2x5-t" + tower;
            replies.addAll(List.of(Fixtures.frame("measurement-start-echo"), Fixtures.frame("measurement-state-ready"),
                    Fixtures.frame(prefix + "-measurement-1"), Fixtures.frame(prefix + "-measurement-2"),
                    Fixtures.frame(prefix + "-measurement-3"), Fixtures.frame(prefix + "-measurement-4")));
            if (secondPass) {
                replies.addAll(List.of(Fixtures.frame("second-pass-echo"), Fixtures.frame("measurement-start-echo"),
                        Fixtures.frame("measurement-state-ready"), Fixtures.frame(prefix + "-second-pass-1"),
                        Fixtures.frame(prefix + "-second-pass-2")));
            }
        }
        return replies.toArray(byte[][]::new);
    }

    private void verifyState(ChannelUID channel, String expected) {
        verify(callback, timeout(FIRST_CYCLE_TIMEOUT_MILLIS)).stateUpdated(eq(channel),
                argThat(state -> expected.equals(state.toString())));
    }

    @Test
    void detailCycleOfTwoTowersWithExtendedCells() throws Exception {
        FakeBattery localBattery = FakeBattery.start(64, twoTowerDetailReplies(true));
        battery = localBattery;
        BydBatteryBoxHandler localHandler = createHandler(localBattery.port(), List.of(),
                Map.of("detailInterval", BigDecimal.valueOf(600), "readExtendedCells", true));
        ThingUID thingUID = localHandler.getThing().getUID();

        localHandler.initialize();

        verify(callback, timeout(FIRST_CYCLE_TIMEOUT_MILLIS))
                .stateUpdated(eq(new ChannelUID(thingUID, GROUP_DIAGNOSTICS, CHANNEL_LAST_DETAIL_UPDATE)), any());
        verifyState(new ChannelUID(thingUID, "tower-1-module-1", "cell-voltage-01"), "3207 mV");
        verifyState(new ChannelUID(thingUID, "tower-1-module-5", "cell-voltage-01"), "3203 mV");
        verifyState(new ChannelUID(thingUID, "tower-2-module-5", "cell-voltage-32"), "3205 mV");
        verifyState(new ChannelUID(thingUID, "tower-2-module-5", "cell-temperature-12"), "14 °C");
        verifyState(new ChannelUID(thingUID, "tower-2", "state-of-charge"), "15.8 %");
        // with the second pass, the balancing flags of module 5 are known as well
        verifyState(new ChannelUID(thingUID, "tower-2-module-5", CHANNEL_BALANCING_CELLS), "0");
        assertEquals(2 + 2 * 11, localBattery.requests().size());
    }

    @Test
    void detailCycleOfTwoTowersWithoutExtendedCells() throws Exception {
        FakeBattery localBattery = FakeBattery.start(64, twoTowerDetailReplies(false));
        battery = localBattery;
        BydBatteryBoxHandler localHandler = createHandler(localBattery.port(), List.of(),
                Map.of("detailInterval", BigDecimal.valueOf(600)));
        ThingUID thingUID = localHandler.getThing().getUID();

        localHandler.initialize();

        verify(callback, timeout(FIRST_CYCLE_TIMEOUT_MILLIS))
                .stateUpdated(eq(new ChannelUID(thingUID, GROUP_DIAGNOSTICS, CHANNEL_LAST_DETAIL_UPDATE)), any());
        verifyState(new ChannelUID(thingUID, "tower-2-module-4", "cell-voltage-32"), "3205 mV");
        verifyState(new ChannelUID(thingUID, "tower-2-module-5", "cell-voltage-01"), "UNDEF");
        verifyState(new ChannelUID(thingUID, "tower-2-module-5", "voltage"), "UNDEF");
        // the temperatures of module 5 are part of the first pass
        verifyState(new ChannelUID(thingUID, "tower-2-module-5", "cell-temperature-12"), "14 °C");
        verifyState(new ChannelUID(thingUID, "tower-1", CHANNEL_EFFICIENCY), "87.8 %");
        verifyState(new ChannelUID(thingUID, "tower-1", CHANNEL_AVERAGE_CELL_TEMPERATURE), "14.3 °C");
        verifyState(new ChannelUID(thingUID, "tower-2-module-4", CHANNEL_BALANCING_CELLS), "0");
        verifyState(new ChannelUID(thingUID, "tower-1", CHANNEL_POWER), "0 W");
        // positions within module 2 (cells 33..64, sensors 13..24), not within the tower
        verifyState(new ChannelUID(thingUID, "tower-1-module-2", CHANNEL_MAX_CELL_VOLTAGE_CELL), "25");
        verifyState(new ChannelUID(thingUID, "tower-1-module-2", CHANNEL_MIN_CELL_VOLTAGE_CELL), "2");
        verifyState(new ChannelUID(thingUID, "tower-1-module-2", CHANNEL_MAX_CELL_TEMPERATURE), "15 °C");
        verifyState(new ChannelUID(thingUID, "tower-1-module-2", CHANNEL_MAX_CELL_TEMPERATURE_SENSOR), "1");
        verifyState(new ChannelUID(thingUID, "tower-1-module-2", CHANNEL_MIN_CELL_TEMPERATURE), "14 °C");
        verifyState(new ChannelUID(thingUID, "tower-1-module-2", CHANNEL_MIN_CELL_TEMPERATURE_SENSOR), "2");
        verifyState(new ChannelUID(thingUID, "tower-1-module-2", CHANNEL_AVERAGE_CELL_TEMPERATURE), "14.2 °C");
        verifyState(new ChannelUID(thingUID, "tower-2-module-5", CHANNEL_BALANCING_CELL_NUMBERS), "UNDEF");
        verifyState(new ChannelUID(thingUID, "tower-2-module-5", CHANNEL_BALANCING_CELLS), "UNDEF");
        assertEquals(2 + 2 * 6, localBattery.requests().size());
    }

    @Test
    void balancingCellsAreCountedPerModule() throws Exception {
        byte[][] replies = twoTowerDetailReplies(false);
        // tower 1, chunk 1: balancing flag word 2 (payload bytes 16..17, frame bytes 21..22) = 0x0001, i.e. cell 33,
        // the first cell of module 2
        replies[4] = Fixtures.frameWithByte("hvs2x5-t1-measurement-1", 22, 0x01);
        FakeBattery localBattery = FakeBattery.start(64, replies);
        battery = localBattery;
        BydBatteryBoxHandler localHandler = createHandler(localBattery.port(), List.of(),
                Map.of("detailInterval", BigDecimal.valueOf(600)));
        ThingUID thingUID = localHandler.getThing().getUID();

        localHandler.initialize();

        verifyState(new ChannelUID(thingUID, "tower-1", CHANNEL_BALANCING_CELLS), "1");
        verifyState(new ChannelUID(thingUID, "tower-1-module-1", CHANNEL_BALANCING_CELLS), "0");
        verifyState(new ChannelUID(thingUID, "tower-1-module-2", CHANNEL_BALANCING_CELLS), "1");
        verifyState(new ChannelUID(thingUID, "tower-1-module-1", CHANNEL_BALANCING_CELL_NUMBERS), "None");
        verifyState(new ChannelUID(thingUID, "tower-1-module-2", CHANNEL_BALANCING_CELL_NUMBERS), "1");
    }

    @Test
    void eventLogRequestsAreAtLeastTheMinimumSpacingApart() {
        Instant now = Instant.parse("2026-11-22T12:00:00Z");
        Instant minSpacingAgo = now.minus(BydBatteryBoxHandler.MIN_EVENT_LOG_SPACING);

        assertTrue(BydBatteryBoxHandler.isEventLogDue(null, null, 600, 60, now));
        // a configured interval shorter than the minimum spacing is stretched to it
        assertFalse(BydBatteryBoxHandler.isEventLogDue(now.minusSeconds(60), now.minusSeconds(60), 30, 30, now));
        assertTrue(BydBatteryBoxHandler.isEventLogDue(minSpacingAgo, minSpacingAgo, 30, 30, now));
        // after a failed read, the next attempt waits for the minimum spacing as well
        assertFalse(BydBatteryBoxHandler.isEventLogDue(now.minusSeconds(700), now.minusSeconds(20), 600, 60, now));
        assertTrue(BydBatteryBoxHandler.isEventLogDue(now.minusSeconds(700), minSpacingAgo, 600, 60, now));
        assertFalse(BydBatteryBoxHandler.isEventLogDue(null, null, 0, 60, now));
        // a restart starts the spacing over: the battery does not know that openHAB is a new instance
        assertFalse(BydBatteryBoxHandler.isEventLogDue(null, now, 600, 60, now));
        assertTrue(BydBatteryBoxHandler.isEventLogDue(null, minSpacingAgo, 600, 60, now));
    }

    @Test
    void capacityIsCalculatedFromTopologyAndHealth() throws Exception {
        FakeBattery localBattery = FakeBattery.start(64, twoTowerDetailReplies(false));
        battery = localBattery;
        BydBatteryBoxHandler localHandler = createHandler(localBattery.port(), List.of(),
                Map.of("detailInterval", BigDecimal.valueOf(600)));
        ThingUID thingUID = localHandler.getThing().getUID();

        localHandler.initialize();

        // 2 towers with 5 HVS modules of 2.56 kWh; system SoH 94 %, SoC 6 %; tower SoH 95 % and 98 %
        verifyState(new ChannelUID(thingUID, GROUP_STATUS, CHANNEL_USABLE_CAPACITY), "24.06 kWh");
        verifyState(new ChannelUID(thingUID, GROUP_STATUS, CHANNEL_STORED_ENERGY), "1.44 kWh");
        verifyState(new ChannelUID(thingUID, "tower-1", CHANNEL_USABLE_CAPACITY), "12.16 kWh");
        verifyState(new ChannelUID(thingUID, "tower-2", CHANNEL_USABLE_CAPACITY), "12.54 kWh");
        // tower SoC 12.0 % and 15.8 %
        verifyState(new ChannelUID(thingUID, "tower-1", CHANNEL_STORED_ENERGY), "1.46 kWh");
        verifyState(new ChannelUID(thingUID, "tower-2", CHANNEL_STORED_ENERGY), "1.98 kWh");
        assertEquals("25.6 kWh", localHandler.getThing().getProperties().get(PROPERTY_NOMINAL_CAPACITY));
        assertEquals("Three-phase (1)", localHandler.getThing().getProperties().get(PROPERTY_PHASE));
        assertEquals("On Grid (1)", localHandler.getThing().getProperties().get(PROPERTY_APPLICATION));
        assertEquals("SMA STP 5.0-10.0 SE HV (19)",
                localHandler.getThing().getProperties().get(PROPERTY_INVERTER_TYPE));
    }

    private Map<String, String> propertiesOf(byte[] identity) throws Exception {
        FakeBattery localBattery = FakeBattery.start(64, identity, Fixtures.frame("status"));
        battery = localBattery;
        BydBatteryBoxHandler localHandler = createHandler(localBattery.port());

        localHandler.initialize();
        verify(callback, timeout(FIRST_CYCLE_TIMEOUT_MILLIS)).statusUpdated(any(),
                argThat(info -> info.getStatus() == ThingStatus.ONLINE));
        return localHandler.getThing().getProperties();
    }

    @Test
    void knownSettingsAreShownByName() throws Exception {
        Map<String, String> properties = propertiesOf(Fixtures.frame("identity"));

        assertEquals("Fronius HV (0)", properties.get(PROPERTY_INVERTER_TYPE));
        // the test system was configured as off grid and single-phase at capture time
        assertEquals("Off Grid (0)", properties.get(PROPERTY_APPLICATION));
        assertEquals("Single-phase (0)", properties.get(PROPERTY_PHASE));
    }

    @Test
    void unknownInverterIsShownAsNumber() throws Exception {
        // identity byte 35 is the inverter setting; 40 is not in the list
        assertEquals("40", propertiesOf(Fixtures.frameWithByte("identity", 35, 40)).get(PROPERTY_INVERTER_TYPE));
    }

    @Test
    void unknownApplicationIsShownAsNumber() throws Exception {
        // identity byte 38 is the application setting
        assertEquals("3", propertiesOf(Fixtures.frameWithByte("identity", 38, 3)).get(PROPERTY_APPLICATION));
    }

    @Test
    void unknownPhaseIsShownAsNumber() throws Exception {
        // identity byte 39 is the phase setting
        assertEquals("2", propertiesOf(Fixtures.frameWithByte("identity", 39, 2)).get(PROPERTY_PHASE));
    }

    @Test
    void capacityIsUndefinedForAnUnknownBatteryType() throws Exception {
        // identity byte 37 is the module type; 0 is HVL, whose module capacity is not known
        FakeBattery localBattery = FakeBattery.start(64, Fixtures.frameWithByte("identity", 37, 0),
                Fixtures.frame("status"));
        battery = localBattery;
        BydBatteryBoxHandler localHandler = createHandler(localBattery.port());
        ThingUID thingUID = localHandler.getThing().getUID();

        localHandler.initialize();

        verifyState(new ChannelUID(thingUID, GROUP_STATUS, CHANNEL_USABLE_CAPACITY), "UNDEF");
        verifyState(new ChannelUID(thingUID, GROUP_STATUS, CHANNEL_STORED_ENERGY), "UNDEF");
        assertEquals(null, localHandler.getThing().getProperties().get(PROPERTY_NOMINAL_CAPACITY));
    }

    @Test
    void refreshRepublishesTheLastState() throws Exception {
        FakeBattery localBattery = FakeBattery.start(64, Fixtures.frame("identity"), Fixtures.frame("status"));
        battery = localBattery;
        BydBatteryBoxHandler localHandler = createHandler(localBattery.port());
        ChannelUID stateOfCharge = new ChannelUID(localHandler.getThing().getUID(), GROUP_STATUS,
                CHANNEL_STATE_OF_CHARGE);
        QuantityType<?> expected = new QuantityType<>(6, Units.PERCENT);

        localHandler.initialize();
        verify(callback, timeout(FIRST_CYCLE_TIMEOUT_MILLIS)).statusUpdated(any(),
                argThat(info -> info.getStatus() == ThingStatus.ONLINE));
        verify(callback, times(1)).stateUpdated(stateOfCharge, expected);

        localHandler.handleCommand(stateOfCharge, RefreshType.REFRESH);
        verify(callback, times(2)).stateUpdated(stateOfCharge, expected);
    }

    @Test
    void channelsAreReducedToTheReportedTopology() throws Exception {
        FakeBattery localBattery = FakeBattery.start(64, Fixtures.frame("identity"), Fixtures.frame("status"));
        battery = localBattery;
        ThingUID thingUID = new ThingUID(THING_TYPE_HV_PREMIUM, "test");
        // the channels of a tower and of a module the battery does not report, a channel an earlier version named
        // differently, and a status channel that is missing although the group type describes it
        List<Channel> channels = Stream
                .of("status#voltage", "tower-1#voltage", "tower-2#voltage", "tower-1-module-3#cell-voltage-32",
                        "tower-1-module-4#cell-voltage-01", "events#event-text")
                .map(id -> ChannelBuilder.create(new ChannelUID(thingUID, id)).build()).toList();
        // a reduced set of channels per group type is enough to show which ones are added and removed
        describeGroups(
                Map.of(GROUP_TYPE_STATUS, List.of("voltage", "state-of-charge"), GROUP_TYPE_EVENTS,
                        List.of("event-details"), GROUP_TYPE_DIAGNOSTICS, List.of(), GROUP_TYPE_TOWER,
                        List.of("voltage"), GROUP_TYPE_MODULE, List.of("cell-voltage-01", "cell-voltage-32")),
                Set.of());
        BydBatteryBoxHandler localHandler = createHandler(localBattery.port(), channels);

        localHandler.initialize();

        Set<String> expected = new HashSet<>(
                Set.of("status#voltage", "status#state-of-charge", "events#event-details", "tower-1#voltage"));
        for (int module = 1; module <= 3; module++) {
            expected.add("tower-1-module-" + module + "#cell-voltage-01");
            expected.add("tower-1-module-" + module + "#cell-voltage-32");
        }
        verify(callback, timeout(FIRST_CYCLE_TIMEOUT_MILLIS).atLeastOnce()).thingUpdated(argThat(thing -> expected
                .equals(thing.getChannels().stream().map(c -> c.getUID().getId()).collect(Collectors.toSet()))));
    }

    /**
     * openHAB reports that the channel types of a binding that was just installed can take over two minutes to
     * appear, and leaves a channel whose type it does not hold out of the builders without saying so. Such a channel
     * must not count as one an earlier version left behind, because removing it would take its item links with it.
     */
    @Test
    void channelWhoseTypeIsNotRegisteredYetIsKept() throws Exception {
        FakeBattery localBattery = FakeBattery.start(64, Fixtures.frame("identity"), Fixtures.frame("status"));
        battery = localBattery;
        ThingUID thingUID = new ThingUID(THING_TYPE_HV_PREMIUM, "test");
        List<Channel> channels = Stream.of("events#last-event", "events#event-text")
                .map(id -> ChannelBuilder.create(new ChannelUID(thingUID, id)).build()).toList();
        describeGroups(
                Map.of(GROUP_TYPE_STATUS, List.of(), GROUP_TYPE_EVENTS, List.of("last-event", "event-details"),
                        GROUP_TYPE_DIAGNOSTICS, List.of(), GROUP_TYPE_TOWER, List.of(), GROUP_TYPE_MODULE, List.of()),
                Set.of("last-event", "event-details"));
        BydBatteryBoxHandler localHandler = createHandler(localBattery.port(), channels);

        localHandler.initialize();

        // only the channel the group type does not describe is removed; the two whose type is missing are untouched
        verify(callback, timeout(FIRST_CYCLE_TIMEOUT_MILLIS).atLeastOnce())
                .thingUpdated(argThat(thing -> Set.of("events#last-event").equals(
                        thing.getChannels().stream().map(c -> c.getUID().getId()).collect(Collectors.toSet()))));
    }

    /**
     * Stubs the channel group type registry and the builders the framework derives from it.
     *
     * @param described the channels every group type describes
     * @param withoutChannelType channels whose channel type the registry does not hold, which openHAB silently
     *            leaves out of the builders
     */
    private void describeGroups(Map<ChannelGroupTypeUID, List<String>> described, Set<String> withoutChannelType) {
        when(channelGroupTypeRegistry.getChannelGroupType(any())).thenAnswer(invocation -> {
            ChannelGroupTypeUID uid = invocation.getArgument(0);
            List<String> ids = described.get(uid);
            return ids == null ? null
                    : ChannelGroupTypeBuilder.instance(uid, uid.getId())
                            .withChannelDefinitions(ids.stream().map(
                                    id -> new ChannelDefinitionBuilder(id, new ChannelTypeUID(BINDING_ID, id)).build())
                                    .toList())
                            .build();
        });
        when(callback.createChannelBuilders(any(), any())).thenAnswer(invocation -> {
            ChannelGroupUID group = invocation.getArgument(0);
            List<String> ids = described.getOrDefault(invocation.getArgument(1), List.of());
            return ids.stream().filter(id -> !withoutChannelType.contains(id))
                    .map(id -> ChannelBuilder.create(new ChannelUID(group, id))).toList();
        });
    }

    @Test
    void refreshBeforeTheFirstReadingPublishesNothing() {
        BydBatteryBoxHandler localHandler = createHandler(1);
        ChannelUID stateOfCharge = new ChannelUID(localHandler.getThing().getUID(), GROUP_STATUS,
                CHANNEL_STATE_OF_CHARGE);

        localHandler.handleCommand(stateOfCharge, RefreshType.REFRESH);

        verify(callback, never()).stateUpdated(any(), any());
    }

    @Test
    void lastEventIsPublishedBeforeTheEventTriggers() {
        BydBatteryBoxHandler localHandler = createHandler(1);
        ThingUID thingUID = localHandler.getThing().getUID();
        EventRecord older = new EventRecord(EventRecord.UNIT_BMU, 32, LocalDateTime.of(2026, 11, 16, 7, 42, 2),
                new byte[23]);
        EventRecord newer = new EventRecord(1, 38, LocalDateTime.of(2026, 11, 16, 7, 42, 4), new byte[23]);
        ChannelUID lastEvent = new ChannelUID(thingUID, GROUP_EVENTS, CHANNEL_LAST_EVENT);
        ChannelUID lastEventTime = new ChannelUID(thingUID, GROUP_EVENTS, CHANNEL_LAST_EVENT_TIME);
        ChannelUID event = new ChannelUID(thingUID, GROUP_EVENTS, CHANNEL_EVENT);
        ChannelUID eventDetails = new ChannelUID(thingUID, GROUP_EVENTS, CHANNEL_EVENT_DETAILS);
        when(timeZoneProvider.getTimeZone()).thenReturn(ZoneOffset.UTC);

        localHandler.publishEvents(List.of(older, newer), List.of(older, newer), newer, Duration.ZERO);

        InOrder inOrder = inOrder(callback);
        inOrder.verify(callback).stateUpdated(eq(lastEvent), argThat(state -> state.toString().startsWith("BMS 1: ")));
        inOrder.verify(callback).stateUpdated(eq(lastEventTime), any());
        inOrder.verify(callback).channelTriggered(any(), eq(event), eq("BMU:32"));
        inOrder.verify(callback).channelTriggered(any(), eq(eventDetails),
                startsWith("{\"time\":\"2026-11-16T07:42:02Z\",\"id\":\"BMU:32\""));
        inOrder.verify(callback).channelTriggered(any(), eq(event), eq("BMS1:38"));
        inOrder.verify(callback).channelTriggered(any(), eq(eventDetails),
                startsWith("{\"time\":\"2026-11-16T07:42:04Z\",\"id\":\"BMS1:38\""));
    }

    @Test
    void eventDetailsCarryTheCorrectedTimeAndTheRecordedValues() {
        BydBatteryBoxHandler localHandler = createHandler(1);
        // data of a record of an HVS 7.7 with SoC 8 %; the battery clock is 16 min ahead, openHAB runs in CET. The
        // translation provider is a mock, so the event name is the fallback text
        EventRecord stopCharging = new EventRecord(1, 5, LocalDateTime.of(2026, 11, 16, 14, 44, 14),
                HexFormat.of().parseHex("000000000000000018085e170c1d0cffff9b0c7d0c1b17"));
        ChannelUID lastEvent = new ChannelUID(localHandler.getThing().getUID(), GROUP_EVENTS, CHANNEL_LAST_EVENT);
        ChannelUID eventDetails = new ChannelUID(localHandler.getThing().getUID(), GROUP_EVENTS, CHANNEL_EVENT_DETAILS);
        when(timeZoneProvider.getTimeZone()).thenReturn(ZoneId.of("Europe/Berlin"));

        localHandler.publishEvents(List.of(stopCharging), List.of(stopCharging), stopCharging, Duration.ofMinutes(16));

        verify(callback).stateUpdated(lastEvent, new StringType("BMS 1: Event 5"));
        verify(callback).channelTriggered(any(), eq(eventDetails),
                eq("{\"time\":\"2026-11-16T15:28:14+01:00\",\"id\":\"BMS1:5\",\"unit\":\"BMS\","
                        + "\"tower\":1,\"code\":5,\"event\":\"Event 5\",\"soc\":8,\"soh\":94,\"voltage\":309.5,"
                        + "\"current\":-0.1,\"text\":\"BMS 1: Event 5 (SoC 8 %, 309.5 V, -0.1 A)\"}"));
    }

    @Test
    void historyIsPublishedAsATimeSeriesPerUnit() {
        BydBatteryBoxHandler localHandler = createHandler(2);
        ThingUID thingUID = localHandler.getThing().getUID();
        // a change of the system status from pre-charge (7) to active (3), and one entry of each tower
        EventRecord stateChange = new EventRecord(EventRecord.UNIT_BMU, 32, LocalDateTime.of(2026, 11, 16, 7, 42, 2),
                HexFormat.of().parseHex("0307" + "ff".repeat(21)));
        EventRecord tower1 = new EventRecord(1, 4, LocalDateTime.of(2026, 11, 16, 7, 42, 3), new byte[23]);
        EventRecord tower2 = new EventRecord(2, 5, LocalDateTime.of(2026, 11, 16, 7, 42, 4), new byte[23]);
        when(timeZoneProvider.getTimeZone()).thenReturn(ZoneOffset.UTC);

        localHandler.publishEvents(List.of(), List.of(stateChange, tower1, tower2), tower2, Duration.ZERO);

        assertEquals(new DecimalType(32), series(thingUID, GROUP_EVENTS, CHANNEL_BMU_EVENT, "2026-11-16T07:42:02Z"));
        assertEquals(new DecimalType(3), series(thingUID, GROUP_EVENTS, CHANNEL_SYSTEM_STATE, "2026-11-16T07:42:02Z"));
        assertEquals(new DecimalType(4), series(thingUID, "tower-1", CHANNEL_TOWER_EVENT, "2026-11-16T07:42:03Z"));
        assertEquals(new DecimalType(5), series(thingUID, "tower-2", CHANNEL_TOWER_EVENT, "2026-11-16T07:42:04Z"));
        // the merged text channel carries every entry of every unit
        assertEquals(3, timeSeries(new ChannelUID(thingUID, GROUP_EVENTS, CHANNEL_LAST_EVENT)).size());
        // the channels also show the newest value of the history, so they are current without persistence
        verify(callback).stateUpdated(new ChannelUID(thingUID, GROUP_EVENTS, CHANNEL_SYSTEM_STATE), new DecimalType(3));
        verify(callback).stateUpdated(new ChannelUID(thingUID, "tower-2", CHANNEL_TOWER_EVENT), new DecimalType(5));
    }

    /**
     * The offset of the battery clock is measured against the current time, so it carries a different fraction of a
     * second on every reading. An entry that is read again has to keep its time, or a persistence service stores it
     * next to the value it already holds instead of over it.
     */
    @Test
    void anEntryKeepsItsTimeWhenTheOffsetJitters() {
        BydBatteryBoxHandler localHandler = createHandler(1);
        ThingUID thingUID = localHandler.getThing().getUID();
        EventRecord entry = new EventRecord(1, 4, LocalDateTime.of(2026, 12, 3, 22, 7, 39), new byte[23]);
        ChannelUID event = new ChannelUID(thingUID, "tower-1", CHANNEL_TOWER_EVENT);
        when(timeZoneProvider.getTimeZone()).thenReturn(ZoneOffset.UTC);

        // the same entry read in three cycles, each with its own measurement of the same offset of about 12 s
        BydBatteryBoxHandler.PollContext context = pollContext();
        for (Duration measured : List.of(Duration.ofMillis(11_588), Duration.ofMillis(12_140),
                Duration.ofMillis(12_448))) {
            context.measuredOffset = measured;
            localHandler.publishEvents(List.of(), List.of(entry), entry, localHandler.eventOffset(context));
        }

        assertEquals(List.of("2026-12-03T22:07:27Z", "2026-12-03T22:07:27Z", "2026-12-03T22:07:27Z"),
                timeSeriesCaptor(event).stream().map(s -> s.getBegin().toString()).toList());
    }

    /**
     * The correction is pinned on the first measurement and kept, so that a battery whose clock is set or drifts
     * does not move the entries that were already published: a reading that recovers a history publishes every
     * entry of the log again, and an entry at another time is stored next to the one already held, not over it.
     */
    @Test
    void theClockOffsetIsPinnedOnceAndKept() {
        BydBatteryBoxHandler localHandler = createHandler(1);
        BydBatteryBoxHandler.PollContext context = pollContext();

        context.measuredOffset = Duration.ofMillis(11_588);
        assertEquals(Duration.ofSeconds(12), localHandler.eventOffset(context));

        // the next measurement of the same clock rounds the other way, and a clock that was set moves it for good
        context.measuredOffset = Duration.ofMillis(12_448);
        assertEquals(Duration.ofSeconds(12), localHandler.eventOffset(context));
        context.measuredOffset = Duration.ofMinutes(15);
        assertEquals(Duration.ofSeconds(12), localHandler.eventOffset(context));
    }

    /** A battery that reports no clock leaves the times of its entries as they are, instead of pinning a guess. */
    @Test
    void noClockMeansNoCorrectionAndNothingPinned() {
        BydBatteryBoxHandler localHandler = createHandler(1);
        BydBatteryBoxHandler.PollContext context = pollContext();

        assertEquals(Duration.ZERO, localHandler.eventOffset(context));
        assertNull(context.pinnedOffset);
    }

    private static BydBatteryBoxHandler.PollContext pollContext() {
        return new BydBatteryBoxHandler.PollContext(0, new BydBatteryBoxConfiguration(), Instant.now());
    }

    /**
     * The battery logs whole seconds, so several entries can carry the same time. A time series keeps one entry per
     * timestamp, so they have to be kept apart to survive, and in the order the battery logged them in.
     */
    @Test
    void entriesOfTheSameSecondAreAllPublishedInOrder() {
        BydBatteryBoxHandler localHandler = createHandler(1);
        ThingUID thingUID = localHandler.getThing().getUID();
        LocalDateTime second = LocalDateTime.of(2026, 12, 3, 22, 7, 39);
        EventRecord stop = new EventRecord(1, 5, second, new byte[23]);
        EventRecord start = new EventRecord(1, 4, second, new byte[23]);
        EventRecord later = new EventRecord(1, 7, second.plusSeconds(1), new byte[23]);
        ChannelUID event = new ChannelUID(thingUID, "tower-1", CHANNEL_TOWER_EVENT);
        when(timeZoneProvider.getTimeZone()).thenReturn(ZoneOffset.UTC);

        localHandler.publishEvents(List.of(), List.of(stop, start, later), later, Duration.ZERO);

        assertEquals(List.of("2026-12-03T22:07:39Z=5", "2026-12-03T22:07:39.001Z=4", "2026-12-03T22:07:40Z=7"),
                timeSeries(event).stream().map(e -> e.timestamp() + "=" + e.state()).toList());
    }

    @Test
    void noHistoryIsPublishedWithoutEntries() {
        BydBatteryBoxHandler localHandler = createHandler(1);
        EventRecord newest = new EventRecord(1, 5, LocalDateTime.of(2026, 11, 16, 7, 42, 4), new byte[23]);
        when(timeZoneProvider.getTimeZone()).thenReturn(ZoneOffset.UTC);

        localHandler.publishEvents(List.of(), List.of(), newest, Duration.ZERO);

        verify(callback, never()).sendTimeSeries(any(), any());
    }

    /** @return the state of the time series sent for the channel at the given time */
    private @Nullable State series(ThingUID thingUID, String group, String channel, String time) {
        return timeSeries(new ChannelUID(thingUID, group, channel)).stream()
                .filter(e -> e.timestamp().equals(Instant.parse(time))).map(TimeSeries.Entry::state).findFirst()
                .orElse(null);
    }

    private List<TimeSeries.Entry> timeSeries(ChannelUID channelUID) {
        return timeSeriesCaptor(channelUID).getLast().getStates().toList();
    }

    /** @return every series published for the channel, in the order they were published */
    private List<TimeSeries> timeSeriesCaptor(ChannelUID channelUID) {
        ArgumentCaptor<TimeSeries> captor = ArgumentCaptor.forClass(TimeSeries.class);
        verify(callback, atLeastOnce()).sendTimeSeries(eq(channelUID), captor.capture());
        return captor.getAllValues();
    }

    @Test
    void busyBatteryGoesOfflineWithCommunicationError() throws Exception {
        FakeBattery localBattery = FakeBattery.start(64, FakeBattery.CLOSE);
        battery = localBattery;
        BydBatteryBoxHandler localHandler = createHandler(localBattery.port());

        localHandler.initialize();

        verify(callback, timeout(FIRST_CYCLE_TIMEOUT_MILLIS)).statusUpdated(any(), argThat(
                info -> info.getStatus() == ThingStatus.OFFLINE && "@text/offline.busy".equals(info.getDescription())));
    }

    @Test
    void shortOutageIsBridgedByOneRetry() throws Exception {
        int port = freePort();
        List<Long> sleeps = new CopyOnWriteArrayList<>();
        // the battery is unreachable at first and answers again when the handler retries
        BydBatteryBoxHandler localHandler = createHandler(port, List.of(), Map.of("detailInterval", BigDecimal.ZERO),
                millis -> {
                    // the client also waits between requests
                    if (millis != BydBatteryBoxHandler.RETRY_DELAY_MILLIS) {
                        return;
                    }
                    sleeps.add(millis);
                    try {
                        battery = FakeBattery.startOnPort(port, 64, Fixtures.frame("identity"),
                                Fixtures.frame("status"));
                    } catch (IOException e) {
                        throw new UncheckedIOException(e);
                    }
                });

        localHandler.initialize();

        verify(callback, timeout(FIRST_CYCLE_TIMEOUT_MILLIS)).statusUpdated(any(),
                argThat(info -> info.getStatus() == ThingStatus.ONLINE));
        verify(callback, never()).statusUpdated(any(), argThat(info -> info.getStatus() == ThingStatus.OFFLINE));
        assertEquals(List.of(BydBatteryBoxHandler.RETRY_DELAY_MILLIS), sleeps);
    }

    @Test
    void unreachableBatteryGoesOfflineAfterOneRetry() throws Exception {
        int port = freePort();
        List<Long> sleeps = new CopyOnWriteArrayList<>();
        BydBatteryBoxHandler localHandler = createHandler(port, List.of(), Map.of("detailInterval", BigDecimal.ZERO),
                sleeps::add);

        localHandler.initialize();

        verify(callback, timeout(FIRST_CYCLE_TIMEOUT_MILLIS)).statusUpdated(any(),
                argThat(info -> info.getStatus() == ThingStatus.OFFLINE
                        && "@text/offline.unreachable".equals(info.getDescription())));
        assertEquals(List.of(BydBatteryBoxHandler.RETRY_DELAY_MILLIS), sleeps);
    }

    private static int freePort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            return socket.getLocalPort();
        }
    }
}

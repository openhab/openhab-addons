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
package org.openhab.binding.sma.internal;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.openhab.binding.modbus.handler.ModbusEndpointThingHandler;
import org.openhab.binding.sma.internal.SmaChannel.Format;
import org.openhab.binding.sma.internal.SmaChannel.Register;
import org.openhab.binding.sma.internal.SmaChannelDetector.ProbeResult;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.io.transport.modbus.AsyncModbusFailure;
import org.openhab.core.io.transport.modbus.AsyncModbusReadResult;
import org.openhab.core.io.transport.modbus.ModbusCommunicationInterface;
import org.openhab.core.io.transport.modbus.ModbusFailureCallback;
import org.openhab.core.io.transport.modbus.ModbusReadCallback;
import org.openhab.core.io.transport.modbus.ModbusReadRequestBlueprint;
import org.openhab.core.io.transport.modbus.ModbusRegisterArray;
import org.openhab.core.io.transport.modbus.ModbusWriteCallback;
import org.openhab.core.io.transport.modbus.ModbusWriteRequestBlueprint;
import org.openhab.core.io.transport.modbus.PollTask;
import org.openhab.core.io.transport.modbus.endpoint.ModbusSlaveEndpoint;
import org.openhab.core.io.transport.modbus.endpoint.ModbusTCPSlaveEndpoint;
import org.openhab.core.io.transport.modbus.exception.ModbusSlaveErrorResponseException;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.unit.Units;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.Channel;
import org.openhab.core.thing.ChannelGroupUID;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.ThingTypeUID;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.BridgeHandler;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.thing.binding.builder.ChannelBuilder;
import org.openhab.core.thing.binding.builder.ThingBuilder;
import org.openhab.core.types.RefreshType;
import org.openhab.core.types.State;
import org.openhab.core.types.UnDefType;
import org.slf4j.LoggerFactory;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

/**
 * Tests for {@link SmaInverterHandler} against a simulated device: the register contents are derived from the
 * probe results of two real devices ({@link SmaProbeFixtures}); measured values and the serial number are made up.
 * Modbus callbacks run synchronously, regular polls are triggered by the test.
 *
 * @author Christian Schreiner - Initial contribution
 */
@NonNullByDefault
@SuppressWarnings("null") // Mockito and parts of the openHAB core API are not designed with null annotations in mind
class SmaInverterHandlerTest {

    private static final ThingUID BRIDGE_UID = new ThingUID("modbus", "tcp", "sma");

    private final List<SmaInverterHandler> handlers = new ArrayList<>();

    @AfterEach
    void disposeHandlers() {
        handlers.forEach(SmaInverterHandler::dispose);
    }

    @Test
    void hybridInverterInOperation() {
        FakeDevice device = new FakeDevice(SmaProbeFixtures.STP_SE);
        Setup s = setup("hybrid-inverter", device);

        assertEquals(77, s.thing().getChannels().size(), "channels after detection");
        assertTrue(hasChannel(s, "energy", "pv-total-yield"));
        assertTrue(hasChannel(s, "meter", "grid-voltage-l1"));
        assertTrue(hasChannel(s, "battery", "bms-charged-energy"));
        assertFalse(hasChannel(s, "energy", "operating-time"), "operating time 0: not supported");
        assertTrue(hasChannel(s, "dc-b", "power"));
        assertFalse(hasChannel(s, "dc-c", "power"), "DC input C does not exist");
        assertEquals("STP10.0-3SE-40", s.thing().getProperties().get(Thing.PROPERTY_MODEL_ID));
        assertEquals("4.8.39.R", s.thing().getProperties().get(Thing.PROPERTY_FIRMWARE_VERSION));
        assertEquals("Hybrid inverter", s.thing().getProperties().get(SmaBindingConstants.PROPERTY_DEVICE_CLASS));

        device.tickAll();

        verify(s.callback(), atLeastOnce()).statusUpdated(eq(s.thing()),
                argThat(info -> info.getStatus() == ThingStatus.ONLINE));
        assertEquals(new QuantityType<>(new BigDecimal(103), Units.WATT), s.state("ac", "active-power"));
        assertEquals(new QuantityType<>(new BigDecimal(53), Units.PERCENT), s.state("battery", "state-of-charge"));
        assertEquals(new QuantityType<>(new BigDecimal(7949556), Units.WATT_HOUR),
                s.state("battery", "bms-charged-energy"));
    }

    @Test
    void zeroActivePowerCountsAsInOperation() {
        Map<Integer, ProbeResult> probes = new HashMap<>(SmaProbeFixtures.STP_3AV);
        probes.put(30775, ProbeResult.ZERO);
        FakeDevice device = new FakeDevice(probes);
        Setup s = setup("inverter", device);

        assertEquals(44, s.thing().getChannels().size(), "relay closed and 0 W: in operation, nothing pending");
        assertFalse(hasChannel(s, "dc-c", "voltage"));
    }

    @Test
    void readsUseSmaAddressesAndFunctionCodes() {
        FakeDevice device = new FakeDevice(SmaProbeFixtures.STP_SE);
        setup("hybrid-inverter", device);
        device.submitted.clear(); // detection
        device.tickAll();

        Set<String> requests = device.submitted.stream().map(p -> p.request().getFunctionCode() + " "
                + p.request().getReference() + "+" + p.request().getDataLength()).collect(Collectors.toSet());
        assertTrue(requests.contains("READ_INPUT_REGISTERS 30769+100"), requests.toString());
        assertTrue(requests.contains("READ_MULTIPLE_REGISTERS 40029+2"), requests.toString());
        assertTrue(device.submitted.stream().allMatch(p -> p.request().getUnitID() == 3));
    }

    @Test
    void notInOperationKeepsChannelsPendingUntilFeedingIn() {
        FakeDevice device = new FakeDevice(SmaProbeFixtures.STP_3AV);
        device.set(30217, 311); // grid relay open
        Setup s = setup("inverter", device);

        assertEquals(57, s.thing().getChannels().size(), "44 active + 13 pending (DC C–F, run status)");
        assertTrue(hasChannel(s, "dc-c", "voltage"));
        assertFalse(hasChannel(s, "meter", "grid-draw-power"), "permanent channels are decided at once");

        device.tickAll();
        assertEquals(57, s.thing().getChannels().size(), "still not in operation");

        device.set(30217, 51); // grid relay closed
        device.tickAll();

        assertEquals(44, s.thing().getChannels().size(), "pending channels decided");
        assertFalse(hasChannel(s, "dc-c", "voltage"));
        assertTrue(hasChannel(s, "dc-b", "voltage"));
    }

    @Test
    void runStatusIsDecidedWhenFeedingIn() {
        // hybrid inverter initialized before it feeds in, battery empty: no run status yet
        Map<Integer, ProbeResult> probes = new HashMap<>(SmaProbeFixtures.STP_SE);
        probes.put(33003, ProbeResult.NAN);
        FakeDevice device = new FakeDevice(probes);
        device.set(30217, 311); // grid relay open
        Setup s = setup("hybrid-inverter", device);
        device.scheduler.runDelayed(); // channels without a definite answer are read again, still before feeding in

        assertTrue(hasChannel(s, "status", "run-status"), "waits for the inverter to feed in");

        device.set(30217, 51); // grid relay closed
        device.set(33003, 235); // parallel grid operation
        device.tickAll();
        device.tickAll();

        assertEquals(77, s.thing().getChannels().size(), "pending channels decided");
        assertEquals(new DecimalType(235), s.state("status", "run-status"));
    }

    @Test
    void unreachableDeviceGoesOffline() {
        FakeDevice device = new FakeDevice(SmaProbeFixtures.STP_SE);
        device.reachable = false;
        Setup s = setup("hybrid-inverter", device);

        verify(s.callback()).statusUpdated(eq(s.thing()),
                argThat(info -> info.getStatus() == ThingStatus.OFFLINE
                        && info.getStatusDetail() == ThingStatusDetail.COMMUNICATION_ERROR
                        && "@text/offline.communication-error [\"Connection refused\"]".equals(info.getDescription())));
        assertFalse(device.scheduler.polling(), "no polling before the detection succeeded");
    }

    @Test
    void rejectedRegisterIsTreatedLikeNan() {
        Map<Integer, ProbeResult> probes = new HashMap<>(SmaProbeFixtures.STP_SE);
        FakeDevice device = new FakeDevice(probes);
        device.rejected.add(31497); // reactive power, new address: Modbus exception → old address 30805 is NaN too
        Setup s = setup("hybrid-inverter", device);

        assertFalse(hasChannel(s, "ac", "reactive-power"));
        assertEquals(76, s.thing().getChannels().size());
    }

    @Test
    void refreshDoesNotReadCurrentBlocksAgain() {
        FakeDevice device = new FakeDevice(SmaProbeFixtures.STP_SE);
        Setup s = setup("hybrid-inverter", device);
        device.tickAll();
        int before = device.oneTimePolls;

        s.handler().handleCommand(new ChannelUID(s.thing().getUID(), "ac", "active-power"), RefreshType.REFRESH);

        assertEquals(before, device.oneTimePolls);
    }

    @Test
    void invalidConfigurationIsRejected() {
        for (Map<String, Object> config : List.<Map<String, Object>> of(Map.of("refresh", 9), Map.of("slowRefresh", 9),
                Map.of("maxTries", 0), Map.of("mppTrackers", -1), Map.of("mppTrackers", 7))) {
            FakeDevice device = new FakeDevice(SmaProbeFixtures.STP_SE);
            Setup s = setup("hybrid-inverter", device, config);

            verify(s.callback(), description(config.toString())).statusUpdated(eq(s.thing()),
                    argThat(info -> info.getStatusDetail() == ThingStatusDetail.CONFIGURATION_ERROR));
            assertEquals(0, device.oneTimePolls, config.toString());
        }
    }

    @Test
    void nanPowerIsZeroOnlyWhileNotFeedingIn() {
        FakeDevice device = new FakeDevice(SmaProbeFixtures.STP_3AV);
        Setup s = setup("inverter", device);
        device.set(30773, 0x80000000L); // DC power A: NaN while the inverter feeds in
        device.tickAll();
        assertEquals(UnDefType.UNDEF, s.state("dc-a", "power"), "NaN while feeding in is not reported as 0 W");

        device.set(30217, 311); // grid relay open
        device.set(30775, 0x80000000L); // AC power NaN: the inverter stopped feeding in
        device.set(30783, 0xFFFFFFFFL); // AC voltage L1 NaN
        device.tickAll();
        assertEquals(new QuantityType<>(BigDecimal.ZERO, Units.WATT), s.state("dc-a", "power"));
        assertEquals(new QuantityType<>(BigDecimal.ZERO, Units.WATT), s.state("ac", "active-power"));
        assertEquals(UnDefType.UNDEF, s.state("ac", "voltage-l1"), "measurements other than power stay UNDEF");
    }

    @Test
    void answersOfReplacedPollsAreIgnored() {
        FakeDevice device = new FakeDevice(SmaProbeFixtures.STP_3AV);
        device.set(30217, 311); // grid relay open
        Setup s = setup("inverter", device);
        device.submitted.clear(); // detection
        device.tickAll();
        List<FakePoll> oldPolls = new ArrayList<>(device.submitted); // reads of the first read plan

        device.set(30217, 51); // grid relay closed: the pending decision replaces the read plan
        device.tickAll();
        assertEquals(44, s.thing().getChannels().size(), "pending channels decided");
        device.tickAll();
        assertEquals(ThingStatus.ONLINE, s.thing().getStatus());
        // unregistering a regular poll interrupts it, the poll loop is stopped without interruption
        assertTrue(device.regularPolls.isEmpty());
        assertFalse(device.scheduler.interrupted());

        // requests of the replaced plan that answer late, e.g. with a connection failure
        clearInvocations(s.callback());
        device.reachable = false;
        oldPolls.forEach(p -> device.answer(p.request(), p.resultCallback(), p.failureCallback()));

        assertEquals(ThingStatus.ONLINE, s.thing().getStatus());
        verify(s.callback(), never()).statusUpdated(any(), any());
    }

    @Test
    void transientNanIsReadAgain() {
        FakeDevice device = new FakeDevice(SmaProbeFixtures.STP_SE);
        device.set(30845, 0xFFFFFFFFL); // state of charge, indicator of the battery group: NaN at initialization
        Setup s = setup("hybrid-inverter", device);
        device.tickAll();
        assertFalse(hasChannel(s, "battery", "state-of-charge"));

        device.set(30845, 53);
        device.scheduler.runDelayed();

        assertTrue(hasChannel(s, "battery", "state-of-charge"), "read again after slowRefresh");
        assertEquals(77, s.thing().getChannels().size());
        device.tickAll();
        assertEquals(new QuantityType<>(53, Units.PERCENT), s.state("battery", "state-of-charge"));
    }

    @Test
    void recheckWhileNotFeedingInReportsChannelsAsWaiting() {
        ch.qos.logback.classic.Logger log = // NOPMD UseSLF4J: needs the logback appender API
                (ch.qos.logback.classic.Logger) LoggerFactory.getLogger(SmaInverterHandler.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        Level previousLevel = log.getLevel();
        log.setLevel(Level.INFO);
        appender.start();
        log.addAppender(appender);
        try {
            FakeDevice device = new FakeDevice(SmaProbeFixtures.STP_SE);
            device.set(30217, 311); // grid relay open: DC C–F and the derating reason wait for the inverter
            Setup s = setup("hybrid-inverter", device);
            device.set(30217, 51);
            device.tickAll(); // feeds in: the pending channels are removed and read again after slowRefresh
            assertEquals(77, s.thing().getChannels().size());

            device.set(30217, 311); // stops feeding in before they are read again, e.g. at dawn
            device.tickAll();
            device.scheduler.runDelayed();

            List<String> messages = appender.list.stream().filter(e -> e.getLevel() == Level.INFO)
                    .map(ILoggingEvent::getFormattedMessage).toList();
            assertTrue(messages.stream().noneMatch(m -> m.contains("supported after reading them again")),
                    messages.toString());
            assertTrue(
                    messages.stream().anyMatch(
                            m -> m.contains("waiting for the inverter to feed in again") && m.contains("dc-c#power")),
                    messages.toString());

            device.set(30217, 51); // feeds in again: decided once more
            device.tickAll();
            assertEquals(77, s.thing().getChannels().size());
        } finally {
            log.detachAppender(appender);
            log.setLevel(previousLevel);
            appender.stop();
        }
    }

    @Test
    void unsupportedChannelsAreReadAgainOnlyOnce() {
        FakeDevice device = new FakeDevice(SmaProbeFixtures.STP_3AV);
        Setup s = setup("inverter", device);
        assertEquals(1, device.scheduler.delayedJobs(), "one recheck for all channels without a definite answer");
        device.tickAll(); // the inverter feeds in: DC C–F are not deferred again

        device.scheduler.runDelayed();

        assertEquals(44, s.thing().getChannels().size());
        assertEquals(0, device.scheduler.delayedJobs(), "no further recheck in this initialization");
    }

    @Test
    void communicationLossAndRecovery() {
        FakeDevice device = new FakeDevice(SmaProbeFixtures.STP_SE);
        Setup s = setup("hybrid-inverter", device);
        device.tickAll();
        assertEquals(ThingStatus.ONLINE, s.thing().getStatus());

        device.reachable = false;
        device.tickAll();
        assertEquals(ThingStatus.OFFLINE, s.thing().getStatus());
        assertEquals(ThingStatusDetail.COMMUNICATION_ERROR, s.thing().getStatusInfo().getStatusDetail());
        assertTrue(device.scheduler.polling(), "the poll loop keeps running while the inverter is unreachable");

        device.reachable = true;
        device.scheduler.runDelayed();
        assertEquals(ThingStatus.ONLINE, s.thing().getStatus(), "back online with the next answer");
    }

    @Test
    void connectionLossSendsOneRequestPerAttempt() {
        FakeDevice device = new FakeDevice(SmaProbeFixtures.STP_SE);
        Setup s = setup("hybrid-inverter", device);
        device.scheduler.runDelayed(); // recheck of channels without a definite answer
        device.tickAll(); // the recheck replaced the read plan
        assertEquals(0, device.scheduler.delayedJobs());
        int base = device.blockReads();
        device.tickAll();
        int blocks = device.blockReads() - base;
        assertTrue(blocks > 5, "the test needs several blocks: " + blocks);
        device.tickAll();
        assertEquals(base + 2 * blocks, device.blockReads(), "every block once per cycle");
        base += 2 * blocks;

        device.reachable = false;
        device.tickAll();
        assertEquals(base + 1, device.blockReads(), "the first failure ends the cycle");
        int lost = device.oneTimePolls;
        device.tickAll();
        device.tickAll();
        s.handler().handleCommand(new ChannelUID(s.thing().getUID(), "ac", "active-power"), RefreshType.REFRESH);
        assertEquals(lost, device.oneTimePolls, "no further requests (nameplate included) before the reconnect job");
        base += 1;

        List<Long> delays = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            delays.add(device.scheduler.lastDelaySeconds);
            device.scheduler.runDelayed();
        }
        assertEquals(List.of(15L, 30L, 60L, 120L, 240L, 300L), delays, "growing delay, at most 5 min");
        assertEquals(base + 6, device.blockReads(), "one request per attempt");

        device.reachable = true;
        device.scheduler.runDelayed();
        assertEquals(base + 6 + blocks, device.blockReads(), "the first answer reads all blocks");
        assertEquals(ThingStatus.ONLINE, s.thing().getStatus());
        assertEquals(0, device.scheduler.delayedJobs());

        device.reachable = false;
        device.tickAll();
        assertEquals(15L, device.scheduler.lastDelaySeconds, "the delay starts again after a recovery");
    }

    @Test
    void unreachableDeviceIsRetriedWithGrowingDelay() {
        FakeDevice device = new FakeDevice(SmaProbeFixtures.STP_SE);
        device.reachable = false;
        Setup s = setup("hybrid-inverter", device);

        List<Long> delays = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            delays.add(device.scheduler.lastDelaySeconds);
            device.scheduler.runDelayed();
        }
        assertEquals(List.of(60L, 120L, 240L, 300L), delays);
        assertEquals(5, device.oneTimePolls, "one nameplate request per attempt");

        device.reachable = true;
        device.scheduler.runDelayed();
        assertEquals(77, s.thing().getChannels().size());
        assertTrue(device.scheduler.polling());
    }

    @Test
    void requestsAreSentOneAfterTheOther() {
        FakeDevice device = new FakeDevice(SmaProbeFixtures.STP_SE);
        Setup s = setup("hybrid-inverter", device);
        int base = device.blockReads();
        device.tickAll();
        int blocks = device.blockReads() - base;

        device.hang = true; // the next request does not answer yet
        device.tickAll();
        device.tickAll();
        assertEquals(base + blocks + 1, device.blockReads(), "no second request while one is in flight");

        device.hang = false;
        device.release(); // the transport ends the request without calling back
        int before = device.blockReads();
        device.tickAll();
        assertTrue(device.blockReads() - before >= blocks, "a request that ended without an answer does not block");
        assertEquals(ThingStatus.ONLINE, s.thing().getStatus());
    }

    @Test
    void bridgeBackOnlineWaitsForData() {
        FakeDevice device = new FakeDevice(SmaProbeFixtures.STP_SE);
        Setup s = setup("hybrid-inverter", device);
        device.tickAll();

        s.handler().bridgeStatusChanged(new ThingStatusInfo(ThingStatus.OFFLINE, ThingStatusDetail.NONE, null));
        assertEquals(ThingStatusDetail.BRIDGE_OFFLINE, s.thing().getStatusInfo().getStatusDetail());

        s.handler().bridgeStatusChanged(new ThingStatusInfo(ThingStatus.ONLINE, ThingStatusDetail.NONE, null));
        assertEquals(ThingStatus.UNKNOWN, s.thing().getStatus(), "not ONLINE before data arrives");

        device.tickAll();
        assertEquals(ThingStatus.ONLINE, s.thing().getStatus());
    }

    @Test
    void reconnectsAfterTheBridgeHadNoConnection() {
        FakeDevice device = new FakeDevice(SmaProbeFixtures.STP_SE);
        Setup s = setup("hybrid-inverter", device);
        device.scheduler.runDelayed(); // recheck of channels without a definite answer
        device.tickAll();
        device.reachable = false;
        device.tickAll();
        assertEquals(ThingStatusDetail.COMMUNICATION_ERROR, s.thing().getStatusInfo().getStatusDetail());

        // the bridge gets an invalid configuration: it closes its connection, but the Thing is not initialized again
        when(s.endpoint().getCommunicationInterface()).thenReturn(null);
        s.handler().bridgeStatusChanged(new ThingStatusInfo(ThingStatus.OFFLINE, ThingStatusDetail.NONE, null));
        device.scheduler.runDelayed();
        device.scheduler.runDelayed();
        assertEquals(1, device.scheduler.delayedJobs(), "goes on trying without a connection of the bridge");
        assertEquals(ThingStatusDetail.BRIDGE_OFFLINE, s.thing().getStatusInfo().getStatusDetail());

        when(s.endpoint().getCommunicationInterface()).thenReturn(device);
        s.handler().bridgeStatusChanged(new ThingStatusInfo(ThingStatus.ONLINE, ThingStatusDetail.NONE, null));
        device.scheduler.runDelayed();
        assertEquals(ThingStatusDetail.COMMUNICATION_ERROR, s.thing().getStatusInfo().getStatusDetail(),
                "the bridge is back, the inverter still does not answer");

        device.reachable = true;
        device.scheduler.runDelayed();
        assertEquals(ThingStatus.ONLINE, s.thing().getStatus());
    }

    @Test
    void answersAfterDisposeAreIgnored() {
        FakeDevice device = new FakeDevice(SmaProbeFixtures.STP_SE);
        Setup s = setup("hybrid-inverter", device);
        device.tickAll();
        List<FakePoll> polls = new ArrayList<>(device.submitted);

        s.handler().dispose();
        assertFalse(device.scheduler.polling(), "dispose stops the poll loop");
        clearInvocations(s.callback());
        polls.forEach(p -> device.answer(p.request(), p.resultCallback(), p.failureCallback()));
        device.reachable = false;
        polls.forEach(p -> device.answer(p.request(), p.resultCallback(), p.failureCallback()));

        verify(s.callback(), never()).stateUpdated(any(), any());
        verify(s.callback(), never()).statusUpdated(any(), any());
        verify(s.callback(), never()).thingUpdated(any());
    }

    // ---------------------------------------------------------------------------------------------------------

    private record Setup(SmaInverterHandler handler, ThingHandlerCallback callback, Map<ChannelUID, State> states,
            Thing[] current, ModbusEndpointThingHandler endpoint) {

        Thing thing() {
            return current[0];
        }

        @Nullable
        State state(String group, String channel) {
            return states.get(new ChannelUID(thing().getUID(), group, channel));
        }
    }

    private static boolean hasChannel(Setup s, String group, String channel) {
        ChannelUID uid = new ChannelUID(s.thing().getUID(), group, channel);
        return s.thing().getChannels().stream().anyMatch(c -> c.getUID().equals(uid));
    }

    private Setup setup(String thingType, FakeDevice device) {
        return setup(thingType, device, Map.of());
    }

    private Setup setup(String thingType, FakeDevice device, Map<String, Object> config) {
        ThingTypeUID typeUID = new ThingTypeUID(SmaBindingConstants.BINDING_ID, thingType);
        ThingUID thingUID = new ThingUID(typeUID, BRIDGE_UID, "inverter");
        List<Channel> channels = SmaChannelDetector.declaredChannels(thingType).stream()
                .map(c -> ChannelBuilder.create(new ChannelUID(thingUID, c.getGroupId(), c.getChannelId())).build())
                .toList();
        Map<String, Object> configuration = new HashMap<>(Map.of("refresh", 15, "slowRefresh", 60, "maxTries", 1));
        configuration.putAll(config);
        Thing thing = ThingBuilder.create(typeUID, thingUID).withBridge(BRIDGE_UID).withChannels(channels)
                .withConfiguration(new Configuration(configuration)).build();

        ModbusEndpointThingHandler endpoint = mock(ModbusEndpointThingHandler.class,
                withSettings().extraInterfaces(BridgeHandler.class));
        when(endpoint.getCommunicationInterface()).thenReturn(device);
        try {
            when(endpoint.getSlaveId()).thenReturn(3);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        Bridge bridge = mock(Bridge.class);
        when(bridge.getUID()).thenReturn(BRIDGE_UID);
        when(bridge.getHandler()).thenReturn((BridgeHandler) endpoint);

        Thing[] current = { thing };
        Map<ChannelUID, State> states = new HashMap<>();
        ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        when(callback.getBridge(BRIDGE_UID)).thenReturn(bridge);
        when(callback.createChannelBuilders(any(), any())).thenAnswer(inv -> {
            ChannelGroupUID group = inv.getArgument(0);
            return Arrays.stream(SmaChannel.values()).filter(c -> c.getGroupId().equals(group.getId()))
                    .map(c -> ChannelBuilder.create(new ChannelUID(group, c.getChannelId()))).toList();
        });
        doAnswer(inv -> {
            current[0] = inv.getArgument(0);
            return null;
        }).when(callback).thingUpdated(any());
        doAnswer(inv -> {
            current[0].setStatusInfo(inv.getArgument(1, ThingStatusInfo.class));
            return null;
        }).when(callback).statusUpdated(any(), any());
        doAnswer(inv -> {
            states.put(inv.getArgument(0), inv.getArgument(1));
            return null;
        }).when(callback).stateUpdated(any(), any());

        SmaInverterHandler handler = new SmaInverterHandler(thing, device.scheduler.executor);
        handler.setCallback(callback);
        handlers.add(handler);
        handler.initialize();
        return new Setup(handler, callback, states, current, endpoint);
    }

    /** Device whose registers follow the probe results; callbacks run synchronously. */
    private static class FakeDevice implements ModbusCommunicationInterface {

        private final Map<Integer, Integer> words = new HashMap<>();
        final Set<Integer> rejected = new HashSet<>();
        /** Stays empty: the handler runs its own poll loop. */
        final List<FakePoll> regularPolls = new ArrayList<>();
        /** Every one-time poll, to answer it again later. */
        final List<FakePoll> submitted = new ArrayList<>();
        final ManualScheduler scheduler = new ManualScheduler();
        boolean reachable = true;
        /** Whether requests stay in flight without an answer until {@link #release()}. */
        boolean hang;
        private final List<CompletableFuture<Boolean>> hanging = new ArrayList<>();
        int oneTimePolls;

        FakeDevice(Map<Integer, ProbeResult> probes) {
            Map<Integer, Register> registers = new HashMap<>();
            for (SmaChannel channel : SmaChannel.values()) {
                channel.getCandidates().forEach(r -> registers.put(r.address(), r));
            }
            registers.forEach((address, register) -> {
                ProbeResult result = probes.getOrDefault(address, ProbeResult.NAN);
                long value = register.format() == Format.TAGLIST ? 307 : result == ProbeResult.ZERO ? 0 : 1;
                if (result == ProbeResult.NAN) {
                    setRaw(register, nan(register));
                } else {
                    setRaw(register, java.math.BigInteger.valueOf(value));
                }
                if (result == ProbeResult.EXCEPTION) {
                    rejected.add(address);
                }
            });
            // nameplate and a few measured values (made up, plausible)
            set(30051, 8009);
            set(30053, 19051);
            set(30055, 461);
            set(30057, 0x12345678);
            set(30059, 0x04082704);
            if (probes.get(30217) == ProbeResult.VALUE) {
                set(30217, 51);
            }
            if (probes.get(30775) == ProbeResult.VALUE) {
                set(30775, 103);
            }
            if (probes.get(30845) == ProbeResult.VALUE) {
                set(30845, 53);
            }
            if (probes.get(34661) == ProbeResult.VALUE) {
                set64(34661, 7949556);
            }
        }

        private static java.math.BigInteger nan(Register register) {
            int bits = register.type().getBits();
            if (register.type().name().startsWith("INT")) {
                return java.math.BigInteger.ONE.shiftLeft(bits - 1);
            }
            if (register.format() == Format.TAGLIST) {
                return java.math.BigInteger.valueOf(SmaValueDecoder.NAN_STATUS);
            }
            return java.math.BigInteger.ONE.shiftLeft(bits).subtract(java.math.BigInteger.ONE);
        }

        private void setRaw(Register register, java.math.BigInteger raw) {
            for (int i = 0; i < register.count(); i++) {
                int shift = 16 * (register.count() - 1 - i);
                words.put(register.address() + i, raw.shiftRight(shift).intValue() & 0xFFFF);
            }
        }

        /** Sets a 32-bit register (two words). */
        void set(int address, long value) {
            words.put(address, (int) (value >> 16) & 0xFFFF);
            words.put(address + 1, (int) value & 0xFFFF);
        }

        /** Sets a 64-bit register (four words). */
        void set64(int address, long value) {
            set(address, value >>> 32);
            set(address + 2, value);
        }

        private void answer(ModbusReadRequestBlueprint request, ModbusReadCallback result,
                ModbusFailureCallback<ModbusReadRequestBlueprint> failure) {
            if (!reachable) {
                failure.handle(new AsyncModbusFailure<>(request, new Exception("Connection refused")));
                return;
            }
            int start = request.getReference();
            int length = request.getDataLength();
            for (int a = start; a < start + length; a++) {
                if (rejected.contains(a)) {
                    failure.handle(new AsyncModbusFailure<>(request, new IllegalAddress()));
                    return;
                }
            }
            int[] values = new int[length];
            for (int i = 0; i < length; i++) {
                values[i] = words.getOrDefault(start + i, 0xFFFF);
            }
            result.handle(new AsyncModbusReadResult(request, new ModbusRegisterArray(values)));
        }

        /** Runs every job of the poll loop once. */
        void tickAll() {
            scheduler.runPeriodic();
        }

        @Override
        public ModbusSlaveEndpoint getEndpoint() {
            return new ModbusTCPSlaveEndpoint("192.0.2.1", 502, false);
        }

        @Override
        public Future<?> submitOneTimePoll(ModbusReadRequestBlueprint request, ModbusReadCallback resultCallback,
                ModbusFailureCallback<ModbusReadRequestBlueprint> failureCallback) {
            oneTimePolls++;
            submitted.add(new FakePoll(request, resultCallback, failureCallback, getEndpoint()));
            if (hang) {
                CompletableFuture<Boolean> future = new CompletableFuture<>();
                hanging.add(future);
                return future;
            }
            answer(request, resultCallback, failureCallback);
            return CompletableFuture.completedFuture(null);
        }

        /** Requests other than the nameplate, which the hourly nameplate job reads on its own. */
        int blockReads() {
            return (int) submitted.stream()
                    .filter(p -> p.request().getReference() != SmaBindingConstants.REG_NAMEPLATE_START).count();
        }

        /** Ends the hanging requests without an answer. */
        void release() {
            hanging.forEach(f -> f.complete(true));
            hanging.clear();
        }

        @Override
        public PollTask registerRegularPoll(ModbusReadRequestBlueprint request, long pollPeriodMillis,
                long initialDelayMillis, ModbusReadCallback resultCallback,
                ModbusFailureCallback<ModbusReadRequestBlueprint> failureCallback) {
            FakePoll poll = new FakePoll(request, resultCallback, failureCallback, getEndpoint());
            regularPolls.add(poll);
            return poll;
        }

        @Override
        public boolean unregisterRegularPoll(PollTask task) {
            return regularPolls.remove(task);
        }

        @Override
        public Future<?> submitOneTimeWrite(ModbusWriteRequestBlueprint request, ModbusWriteCallback resultCallback,
                ModbusFailureCallback<ModbusWriteRequestBlueprint> failureCallback) {
            throw new UnsupportedOperationException("the binding is read only");
        }

        @Override
        public void close() {
        }
    }

    private record FakePoll(ModbusReadRequestBlueprint request, ModbusReadCallback resultCallback,
            ModbusFailureCallback<ModbusReadRequestBlueprint> failureCallback,
            ModbusSlaveEndpoint endpoint) implements PollTask {

        @Override
        public ModbusReadRequestBlueprint getRequest() {
            return request;
        }

        @Override
        public ModbusReadCallback getResultCallback() {
            return resultCallback;
        }

        @Override
        public ModbusFailureCallback<ModbusReadRequestBlueprint> getFailureCallback() {
            return failureCallback;
        }

        @Override
        public ModbusSlaveEndpoint getEndpoint() {
            return endpoint;
        }
    }

    /** Scheduler whose periodic jobs run only when the test asks for it; delayed jobs (retries) never run. */
    private static class ManualScheduler {
        final ScheduledExecutorService executor = mock(ScheduledExecutorService.class);
        private final List<Job> periodic = new ArrayList<>();
        private final List<Job> delayed = new ArrayList<>();
        /** Delay of the last delayed job, in seconds. */
        long lastDelaySeconds;

        ManualScheduler() {
            doAnswer(inv -> add(periodic, inv.getArgument(0))).when(executor).scheduleWithFixedDelay(any(), anyLong(),
                    anyLong(), any());
            doAnswer(inv -> {
                lastDelaySeconds = inv.getArgument(2, TimeUnit.class).toSeconds(inv.getArgument(1, Long.class));
                return add(delayed, inv.getArgument(0));
            }).when(executor).schedule(any(Runnable.class), anyLong(), any());
        }

        private ScheduledFuture<?> add(List<Job> jobs, Runnable task) {
            Job job = new Job(task);
            jobs.add(job);
            return job.future;
        }

        void runPeriodic() {
            for (Job job : new ArrayList<>(periodic)) {
                if (!job.cancelled) {
                    job.task.run();
                }
            }
        }

        /** Runs the delayed jobs scheduled so far (retry, recheck) once. */
        void runDelayed() {
            List<Job> jobs = new ArrayList<>(delayed);
            delayed.clear();
            jobs.stream().filter(job -> !job.cancelled).forEach(job -> job.task.run());
        }

        long delayedJobs() {
            return delayed.stream().filter(job -> !job.cancelled).count();
        }

        boolean polling() {
            return periodic.stream().anyMatch(job -> !job.cancelled);
        }

        boolean interrupted() {
            return periodic.stream().anyMatch(job -> job.interrupted);
        }
    }

    private static class Job {
        final Runnable task;
        final ScheduledFuture<?> future = mock(ScheduledFuture.class);
        boolean cancelled;
        boolean interrupted;

        Job(Runnable task) {
            this.task = task;
            when(future.cancel(anyBoolean())).thenAnswer(inv -> {
                cancelled = true;
                interrupted |= inv.getArgument(0, Boolean.class);
                return true;
            });
        }
    }

    /** Modbus exception 2, illegal data address. */
    private static class IllegalAddress extends ModbusSlaveErrorResponseException {
        private static final long serialVersionUID = 1L;

        @Override
        public int getExceptionCode() {
            return ILLEGAL_DATA_ACCESS;
        }

        @Override
        public @Nullable String getMessage() {
            return "Illegal data address";
        }
    }
}

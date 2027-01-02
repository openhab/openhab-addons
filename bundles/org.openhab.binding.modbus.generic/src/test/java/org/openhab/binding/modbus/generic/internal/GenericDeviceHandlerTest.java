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
package org.openhab.binding.modbus.generic.internal;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.math.BigDecimal;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Future;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.config.core.validation.ConfigValidationException;
import org.openhab.core.io.transport.modbus.AsyncModbusFailure;
import org.openhab.core.io.transport.modbus.AsyncModbusReadResult;
import org.openhab.core.io.transport.modbus.AsyncModbusWriteResult;
import org.openhab.core.io.transport.modbus.BitArray;
import org.openhab.core.io.transport.modbus.ModbusFailureCallback;
import org.openhab.core.io.transport.modbus.ModbusReadCallback;
import org.openhab.core.io.transport.modbus.ModbusReadFunctionCode;
import org.openhab.core.io.transport.modbus.ModbusReadRequestBlueprint;
import org.openhab.core.io.transport.modbus.ModbusRegisterArray;
import org.openhab.core.io.transport.modbus.ModbusResponse;
import org.openhab.core.io.transport.modbus.ModbusWriteCallback;
import org.openhab.core.io.transport.modbus.ModbusWriteFunctionCode;
import org.openhab.core.io.transport.modbus.ModbusWriteRegisterRequestBlueprint;
import org.openhab.core.io.transport.modbus.ModbusWriteRequestBlueprint;
import org.openhab.core.io.transport.modbus.PollTask;
import org.openhab.core.io.transport.modbus.exception.ModbusSlaveErrorResponseException;
import org.openhab.core.io.transport.modbus.exception.ModbusSlaveIOException;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.OpenClosedType;
import org.openhab.core.library.types.PercentType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.types.UpDownType;
import org.openhab.core.library.unit.SIUnits;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.Channel;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.thing.binding.builder.ChannelBuilder;
import org.openhab.core.thing.binding.builder.ThingBuilder;
import org.openhab.core.thing.type.ChannelTypeUID;
import org.openhab.core.types.RefreshType;
import org.openhab.core.types.State;
import org.openhab.core.types.StateDescriptionFragment;
import org.openhab.core.types.UnDefType;

/**
 * Tests the handler against a recorded Modbus interface: planning, decoding, status, write modes and
 * the lifecycle.
 *
 * @author Robert Danzmayr - Initial contribution
 */
@NonNullByDefault
class GenericDeviceHandlerTest {

    private static final ThingUID THING_UID = new ThingUID(GenericBindingConstants.THING_TYPE_GENERIC, "test");
    private static final long TIMEOUT_MS = 5000;
    /** Longer than the handler waits for more link changes. */
    private static final long REPLAN_MS = 2500;

    record Poll(ModbusReadRequestBlueprint request, ModbusReadCallback callback,
            ModbusFailureCallback<ModbusReadRequestBlueprint> failure) {
    }

    record Write(ModbusWriteRequestBlueprint request, ModbusWriteCallback callback,
            ModbusFailureCallback<ModbusWriteRequestBlueprint> failure) {
        int address() {
            return request.getReference();
        }

        int register(int index) {
            return ((ModbusWriteRegisterRequestBlueprint) request).getRegisters().getRegister(index);
        }

        void succeed() {
            callback.handle(new AsyncModbusWriteResult(request, mock(ModbusResponse.class)));
        }
    }

    /** Handler that records the Modbus requests instead of sending them to a bridge. */
    static class RecordingHandler extends GenericDeviceHandler {
        final Map<Integer, Long> periods = new ConcurrentHashMap<>();
        final List<Poll> polls = new CopyOnWriteArrayList<>();
        final List<Poll> unregistered = new CopyOnWriteArrayList<>();
        final List<Poll> oneTimePolls = new CopyOnWriteArrayList<>();
        final List<Write> writes = new CopyOnWriteArrayList<>();
        final Map<PollTask, Poll> tasks = new ConcurrentHashMap<>();

        RecordingHandler(Thing thing) {
            super(thing, new GenericStateDescriptionProvider());
        }

        @Override
        public int getSlaveId() {
            return 1;
        }

        @Override
        public PollTask registerRegularPoll(ModbusReadRequestBlueprint request, long pollPeriodMillis,
                long initialDelayMillis, ModbusReadCallback resultCallback,
                ModbusFailureCallback<ModbusReadRequestBlueprint> failureCallback) {
            periods.put(request.getReference(), pollPeriodMillis);
            assertTrue(initialDelayMillis > 0, "core can drop a poll that starts at once");
            Poll poll = new Poll(request, resultCallback, failureCallback);
            polls.add(poll);
            PollTask task = mock(PollTask.class);
            tasks.put(task, poll);
            return task;
        }

        @Override
        public boolean unregisterRegularPoll(PollTask task) {
            Poll poll = tasks.remove(task);
            if (poll == null) {
                return false;
            }
            polls.remove(poll);
            unregistered.add(poll);
            return true;
        }

        @Override
        public Future<?> submitOneTimePoll(ModbusReadRequestBlueprint request, ModbusReadCallback resultCallback,
                ModbusFailureCallback<ModbusReadRequestBlueprint> failureCallback) {
            oneTimePolls.add(new Poll(request, resultCallback, failureCallback));
            return new CompletableFuture<>();
        }

        @Override
        public Future<?> submitOneTimeWrite(ModbusWriteRequestBlueprint request, ModbusWriteCallback resultCallback,
                ModbusFailureCallback<ModbusWriteRequestBlueprint> failureCallback) {
            writes.add(new Write(request, resultCallback, failureCallback));
            return new CompletableFuture<>();
        }

        @Override
        public void dispose() {
            super.dispose();
            // the base class unregisters the polls at the bridge, which does not exist here
            unregistered.addAll(polls);
            polls.clear();
        }
    }

    private final ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
    private @Nullable RecordingHandler handler;

    @AfterEach
    void tearDown() {
        RecordingHandler h = handler;
        if (h != null) {
            h.dispose();
        }
    }

    private static Channel channel(String id, String kind, Map<String, Object> config) {
        String itemType = kind.substring(0, 1).toUpperCase(Locale.ROOT) + kind.substring(1);
        return ChannelBuilder.create(new ChannelUID(THING_UID, id), itemType)
                .withType(new ChannelTypeUID("modbus", kind)).withConfiguration(new Configuration(config)).build();
    }

    private RecordingHandler start(Map<String, Object> thingConfig, Channel... channels) {
        return start(thing(thingConfig, channels));
    }

    private static Thing thing(Map<String, Object> thingConfig, Channel... channels) {
        return ThingBuilder.create(GenericBindingConstants.THING_TYPE_GENERIC, THING_UID)
                .withConfiguration(new Configuration(thingConfig)).withChannels(channels).build();
    }

    private RecordingHandler start(Thing thing) {
        RecordingHandler h = new RecordingHandler(thing);
        handler = h;
        when(callback.isChannelLinked(any())).thenReturn(true);
        connect(h);
        return h;
    }

    private void connect(RecordingHandler h) {
        doAnswer(inv -> {
            inv.<Thing> getArgument(0).setStatusInfo(inv.getArgument(1));
            return null;
        }).when(callback).statusUpdated(any(), any());
        h.setCallback(callback);
        h.modbusInitialize();
    }

    private static AsyncModbusReadResult registers(ModbusReadRequestBlueprint request, int... values) {
        return new AsyncModbusReadResult(request, new ModbusRegisterArray(values));
    }

    @Test
    void mergesNeighboursIntoOneRequestAndDecodes() {
        RecordingHandler h = start(Map.of(),
                channel("soc", "number", Map.of("address", 100, "dataType", "uint16", "unit", "%")),
                channel("temp", "number",
                        Map.of("address", 101, "dataType", "int16", "scale", new BigDecimal("0.1"), "unit", "°C")));

        assertEquals(1, h.polls.size());
        Poll poll = h.polls.getFirst();
        assertEquals(ModbusReadFunctionCode.READ_MULTIPLE_REGISTERS, poll.request().getFunctionCode());
        assertEquals(100, poll.request().getReference());
        assertEquals(2, poll.request().getDataLength());

        poll.callback().handle(registers(poll.request(), 55, 0xFFF6));

        verify(callback).stateUpdated(eq(new ChannelUID(THING_UID, "soc")), eq(QuantityType.valueOf("55 %")));
        verify(callback).stateUpdated(eq(new ChannelUID(THING_UID, "temp")),
                eq(new QuantityType<>(new BigDecimal("-1"), SIUnits.CELSIUS)));
        assertEquals(ThingStatus.ONLINE, h.getThing().getStatus());
    }

    @Test
    void registersFractionalSecondsAsMilliseconds() {
        RecordingHandler h = start(Map.of("scanInterval", new BigDecimal("0.125")),
                channel("normal", "number", Map.of("address", 1)),
                channel("fast", "number", Map.of("address", 2, "scanInterval", new BigDecimal("0.010"))),
                channel("tooFast", "number", Map.of("address", 3, "scanInterval", new BigDecimal("0.009"))),
                channel("fraction", "number", Map.of("address", 4, "scanInterval", new BigDecimal("0.0109"))));
        assertEquals(3, h.polls.size());
        assertEquals(125L, h.periods.get(1));
        assertEquals(10L, h.periods.get(2));
        assertEquals(10L, h.periods.get(4));
        assertFalse(h.periods.containsKey(3));
    }

    @Test
    void pollsLinkedChannelsOnly() {
        Channel linked = channel("a", "number", Map.of("address", 10));
        Channel unlinked = channel("b", "number", Map.of("address", 20));
        when(callback.isChannelLinked(unlinked.getUID())).thenReturn(false);
        Thing thing = ThingBuilder.create(GenericBindingConstants.THING_TYPE_GENERIC, THING_UID)
                .withChannels(linked, unlinked).build();
        RecordingHandler h = new RecordingHandler(thing);
        handler = h;
        when(callback.isChannelLinked(linked.getUID())).thenReturn(true);
        h.setCallback(callback);
        h.modbusInitialize();

        assertEquals(1, h.polls.size());
        assertEquals(10, h.polls.getFirst().request().getReference());
    }

    @Test
    void readsFirmwareBytesAndLowWordFirstCounterInOneRequest() {
        RecordingHandler h = start(Map.of("scanInterval", 5, "addressing", 0),
                channel("minor", "number", Map.of("address", 100, "dataType", "uint8")),
                channel("major", "number", Map.of("address", 100, "dataType", "uint8", "swap", "byte")),
                channel("pulses", "number", Map.of("address", 101, "dataType", "uint32", "swap", "word")));
        assertEquals(1, h.polls.size());
        Poll poll = h.polls.getFirst();
        assertEquals(ModbusReadFunctionCode.READ_MULTIPLE_REGISTERS, poll.request().getFunctionCode());
        assertEquals(100, poll.request().getReference());
        assertEquals(3, poll.request().getDataLength());
        poll.callback().handle(registers(poll.request(), 0x1234, 2, 1));
        verifyPosted("major", 18, 1);
        verifyPosted("minor", 52, 1);
        verifyPosted("pulses", 65538, 1);
        assertTrue(h.writes.isEmpty());
    }

    @Test
    void invalidChannelIsReportedAndOthersArePolled() {
        RecordingHandler h = start(Map.of(), channel("good", "number", Map.of("address", 1)),
                channel("bad", "number", Map.of("dataType", "int16")));

        assertEquals(1, h.polls.size());
        Poll poll = h.polls.getFirst();
        poll.callback().handle(registers(poll.request(), 1));
        ThingStatusInfo status = h.getThing().getStatusInfo();
        assertEquals(ThingStatus.ONLINE, status.getStatus());
        assertTrue(String.valueOf(status.getDescription()).contains("bad: address missing"));
    }

    @Test
    void wrongOptionsAreReportedByName() {
        RecordingHandler h = start(Map.of(), channel("a", "number", Map.of("address", 1, "dataType", "int17")),
                channel("b", "string", Map.of("address", 1, "dataType", "string", "count", 126)));
        ThingStatusInfo status = h.getThing().getStatusInfo();
        assertEquals(ThingStatus.OFFLINE, status.getStatus());
        assertEquals(ThingStatusDetail.CONFIGURATION_ERROR, status.getStatusDetail());
        assertTrue(String.valueOf(status.getDescription()).contains("a: unknown dataType int17"));
        assertTrue(String.valueOf(status.getDescription()).contains("b: count is above 125"));
    }

    @Test
    void wrongThingOptionTakesTheThingOffline() {
        RecordingHandler h = start(Map.of("blocks", "automatic"), channel("a", "number", Map.of("address", 1)));
        assertEquals(ThingStatusDetail.CONFIGURATION_ERROR, h.getThing().getStatusInfo().getStatusDetail());
        assertTrue(h.polls.isEmpty());
    }

    @Test
    void onChangeSkipsValuesTheRegisterAlreadyHolds() {
        RecordingHandler h = start(Map.of(),
                channel("a", "number", Map.of("address", 200, "dataType", "uint16", "write", "on-change")));
        command(h, "a", "7");
        answerRead(h, 0, 7);
        assertTrue(h.writes.isEmpty());

        command(h, "a", "7");
        answerRead(h, 1, 0);
        Write write = h.writes.getFirst();
        assertEquals(ModbusWriteFunctionCode.WRITE_SINGLE_REGISTER, write.request().getFunctionCode());
        assertEquals(200, write.address());
        assertEquals(7, write.register(0));
    }

    @Test
    void onChangeWritesARegisterThatCannotBeRead() {
        RecordingHandler h = start(Map.of(),
                channel("a", "number", Map.of("address", 200, "dataType", "uint16", "write", "on-change")));
        command(h, "a", "7");
        fail(h.oneTimePolls.getFirst(), new ModbusSlaveIOException());
        assertEquals(7, h.writes.getFirst().register(0));
    }

    @Test
    void onChangeOfACoil() {
        RecordingHandler h = start(Map.of(),
                channel("coil", "switch", Map.of("address", 3, "inputType", "coil", "write", "on-change")));
        BitArray on = new BitArray(true);
        command(h, "coil", "ON");
        Poll read = h.oneTimePolls.getFirst();
        assertEquals(ModbusReadFunctionCode.READ_COILS, read.request().getFunctionCode());
        read.callback().handle(new AsyncModbusReadResult(read.request(), on));
        assertTrue(h.writes.isEmpty());

        command(h, "coil", "OFF");
        read = h.oneTimePolls.get(1);
        read.callback().handle(new AsyncModbusReadResult(read.request(), on));
        assertEquals(ModbusWriteFunctionCode.WRITE_COIL, h.writes.getFirst().request().getFunctionCode());
    }

    @Test
    void alwaysWritesScaledQuantity() {
        RecordingHandler h = start(Map.of(), channel("power", "number", Map.of("address", 300, "dataType", "int32",
                "scale", new BigDecimal("0.1"), "unit", "W", "write", "always")));

        h.handleCommand(new ChannelUID(THING_UID, "power"), QuantityType.valueOf("-0.1 kW"));
        Write write = h.writes.getFirst();
        ModbusWriteRegisterRequestBlueprint request = (ModbusWriteRegisterRequestBlueprint) write.request();
        assertEquals(ModbusWriteFunctionCode.WRITE_MULTIPLE_REGISTERS, request.getFunctionCode());
        assertEquals(0xFFFF, request.getRegisters().getRegister(0));
        assertEquals(0xFC18, request.getRegisters().getRegister(1));

        write.succeed();
        assertTrue(h.oneTimePolls.isEmpty());
    }

    @Test
    void rejectsCommandsOutsideTheLimits() {
        RecordingHandler h = start(Map.of(), channel("setpoint", "number", Map.of("address", 400, "scale",
                new BigDecimal("0.1"), "unit", "°C", "min", 10, "max", new BigDecimal("30.5"), "write", "always")));
        ChannelUID uid = new ChannelUID(THING_UID, "setpoint");
        h.handleCommand(uid, QuantityType.valueOf("80 °C"));
        h.handleCommand(uid, QuantityType.valueOf("9.9 °C"));
        h.handleCommand(uid, QuantityType.valueOf("100 °F"));
        assertTrue(h.writes.isEmpty());

        h.handleCommand(uid, QuantityType.valueOf("30.5 °C"));
        h.handleCommand(uid, QuantityType.valueOf("50 °F"));
        h.writes.getFirst().succeed();
        waitFor(() -> h.writes.size() == 2);
        assertEquals(305, h.writes.getFirst().register(0));
        assertEquals(100, h.writes.get(1).register(0));
    }

    @Test
    void roundsCommandsToTheStep() {
        RecordingHandler h = start(Map.of(),
                channel("setpoint", "number", Map.of("address", 400, "scale", new BigDecimal("0.1"), "unit", "°C",
                        "min", 10, "max", 30, "step", new BigDecimal("0.5"), "write", "always")));
        ChannelUID uid = new ChannelUID(THING_UID, "setpoint");
        h.handleCommand(uid, QuantityType.valueOf("21.3 °C"));
        h.handleCommand(uid, QuantityType.valueOf("30.2 °C"));
        h.writes.getFirst().succeed();
        waitFor(() -> h.writes.size() == 2);
        assertEquals(215, h.writes.getFirst().register(0));
        assertEquals(300, h.writes.get(1).register(0));
    }

    @Test
    void stepCountsFromMinValue() {
        RegisterConfig rc = new RegisterConfig();
        rc.step = new BigDecimal("5");
        rc.min = new BigDecimal("2");
        assertEquals(new BigDecimal("12"), ChannelValues.roundToStep(rc, new BigDecimal("13.4")));
        rc.min = null;
        assertEquals(0, new BigDecimal("15").compareTo(ChannelValues.roundToStep(rc, new BigDecimal("13.4"))));
        StateDescriptionFragment fragment = ChannelValues.stateDescription(rc);
        assertNotNull(fragment);
        assertEquals(new BigDecimal("5"), fragment.getStep());
        assertNull(fragment.getMinimum());
        assertNull(ChannelValues.stateDescription(new RegisterConfig()));
    }

    @Test
    void rejectsAStepBelowZero() {
        RecordingHandler h = start(Map.of(), channel("a", "number", Map.of("address", 1, "step", -1)));
        String description = String.valueOf(h.getThing().getStatusInfo().getDescription());
        assertTrue(description.contains("step must be above 0"), description);
    }

    private static void command(RecordingHandler h, String channel, String command) {
        h.handleCommand(new ChannelUID(THING_UID, channel), switch (command) {
            case "ON", "OFF" -> OnOffType.valueOf(command);
            case "UP", "DOWN" -> UpDownType.valueOf(command);
            default -> new DecimalType(command);
        });
    }

    /** Answers the read that precedes the write of a few bits. */
    private static void answerRead(RecordingHandler h, int index, int... values) {
        Poll read = h.oneTimePolls.get(index);
        read.callback().handle(registers(read.request(), values));
    }

    @Test
    void readsBitRanges() {
        RecordingHandler h = start(Map.of(),
                channel("mode", "number", Map.of("address", 10, "bit", 12, "bitLength", 4)),
                channel("minute", "number", Map.of("address", 10, "bit", 0, "bitLength", 8)),
                channel("alarm", "contact", Map.of("address", 10, "bit", 11)),
                channel("top", "switch", Map.of("address", 10, "bit", 15)));
        Poll poll = h.polls.getFirst();
        poll.callback().handle(registers(poll.request(), 0xA83B));

        verify(callback).stateUpdated(eq(new ChannelUID(THING_UID, "mode")), eq(new DecimalType(10)));
        verify(callback).stateUpdated(eq(new ChannelUID(THING_UID, "minute")), eq(new DecimalType(59)));
        verify(callback).stateUpdated(eq(new ChannelUID(THING_UID, "alarm")), eq(OpenClosedType.OPEN));
        verify(callback).stateUpdated(eq(new ChannelUID(THING_UID, "top")), eq(OnOffType.ON));
    }

    @Test
    void writingBitsKeepsTheOthers() {
        RecordingHandler h = start(Map.of(),
                channel("reset", "switch", Map.of("address", 10, "bit", 0, "write", "always")),
                channel("mode", "number", Map.of("address", 10, "bit", 12, "bitLength", 4, "write", "always")));

        command(h, "reset", "ON");
        assertTrue(h.writes.isEmpty());
        assertEquals(10, h.oneTimePolls.getFirst().request().getReference());
        answerRead(h, 0, 0x3AB0);
        assertEquals(ModbusWriteFunctionCode.WRITE_SINGLE_REGISTER, h.writes.getFirst().request().getFunctionCode());
        assertEquals(0x3AB1, h.writes.getFirst().register(0));
        h.writes.getFirst().succeed();

        command(h, "mode", "5");
        answerRead(h, 1, 0x3AB1);
        assertEquals(0x5AB1, h.writes.get(1).register(0));
        h.writes.get(1).succeed();

        command(h, "mode", "16");
        assertEquals(2, h.oneTimePolls.size());
        assertEquals(2, h.writes.size());
    }

    @Test
    void writesOfOneRegisterDoNotOvertakeEachOther() {
        RecordingHandler h = start(Map.of(),
                channel("bit0", "switch", Map.of("address", 10, "bit", 0, "write", "always")),
                channel("bit1", "switch", Map.of("address", 10, "bit", 1, "write", "always")),
                channel("whole", "number", Map.of("address", 10, "dataType", "uint16", "write", "always")));
        command(h, "bit0", "ON");
        command(h, "bit1", "ON");
        command(h, "whole", "8");

        assertEquals(1, h.oneTimePolls.size());
        answerRead(h, 0, 0);
        assertEquals(1, h.oneTimePolls.size());
        assertEquals(1, h.writes.getFirst().register(0));
        h.writes.getFirst().succeed();

        assertEquals(1, h.writes.size());
        answerRead(h, 1, 1);
        assertEquals(3, h.writes.get(1).register(0));
        h.writes.get(1).succeed();

        assertEquals(8, h.writes.get(2).register(0));
    }

    @Test
    void failedReadWritesNothingAndLetsTheNextWritePass() {
        RecordingHandler h = start(Map.of(),
                channel("bit", "switch", Map.of("address", 10, "bit", 0, "write", "always")),
                channel("other", "number", Map.of("address", 11, "write", "always")));
        command(h, "bit", "ON");
        command(h, "other", "7");
        assertTrue(h.writes.isEmpty());

        fail(h.oneTimePolls.getFirst(), new ModbusSlaveIOException());

        assertEquals(1, h.writes.size());
        assertEquals(11, h.writes.getFirst().address());
    }

    @Test
    void unexpectedAnswerWritesNothingAndLetsTheNextWritePass() {
        RecordingHandler h = start(Map.of(),
                channel("bit", "switch", Map.of("address", 10, "bit", 0, "write", "always")),
                channel("other", "number", Map.of("address", 11, "write", "always")));
        command(h, "bit", "ON");
        command(h, "other", "7");

        Poll read = h.oneTimePolls.getFirst();
        read.callback().handle(new AsyncModbusReadResult(read.request(), new BitArray(true)));

        assertEquals(1, h.writes.size());
        assertEquals(11, h.writes.getFirst().address());
    }

    @Test
    void onChangeComparesBitsWithTheRegisterReadJustBefore() {
        RecordingHandler h = start(Map.of(),
                channel("bit", "switch", Map.of("address", 10, "bit", 2, "write", "on-change")));
        command(h, "bit", "ON");
        answerRead(h, 0, 0x0004);
        assertTrue(h.writes.isEmpty());

        command(h, "bit", "ON");
        answerRead(h, 1, 0x0000);
        assertEquals(4, h.writes.getFirst().register(0));
    }

    @Test
    void eightBitValuesKeepTheOtherHalfOfTheRegister() {
        RecordingHandler h = start(Map.of(),
                channel("low", "number", Map.of("address", 10, "dataType", "int8", "write", "always")), channel("high",
                        "number", Map.of("address", 10, "dataType", "uint8", "swap", "byte", "write", "always")));
        command(h, "low", "-2");
        answerRead(h, 0, 0x1234);
        assertEquals(0x12FE, h.writes.getFirst().register(0));
        h.writes.getFirst().succeed();

        command(h, "high", "200");
        answerRead(h, 1, 0x12FE);
        assertEquals(0xC8FE, h.writes.get(1).register(0));
    }

    @Test
    void bitsOfSwappedDoubleRegister() {
        RecordingHandler h = start(Map.of(), channel("bit17", "switch",
                Map.of("address", 10, "dataType", "uint32", "swap", "word", "bit", 17, "write", "always")));
        command(h, "bit17", "ON");
        answerRead(h, 0, 0x1111, 0x8000);

        Write write = h.writes.getFirst();
        assertEquals(ModbusWriteFunctionCode.WRITE_MULTIPLE_REGISTERS, write.request().getFunctionCode());
        assertEquals(0x1111, write.register(0));
        assertEquals(0x8002, write.register(1));
    }

    @Test
    void bitsOutsideOfTheValueAreReported() {
        RecordingHandler h = start(Map.of(), channel("good", "number", Map.of("address", 1)),
                channel("wide", "number", Map.of("address", 2, "bit", 12, "bitLength", 5)),
                channel("float", "switch", Map.of("address", 3, "dataType", "float32", "bit", 1)));
        Poll poll = h.polls.getFirst();
        poll.callback().handle(registers(poll.request(), 1));

        String description = String.valueOf(h.getThing().getStatusInfo().getDescription());
        assertTrue(description.contains("wide: bit 12 with bitLength 5 is outside of int16"), description);
        assertTrue(description.contains("float: bit needs an integer dataType"), description);
    }

    @Test
    void shortResponseDoesNotInventMissingRegisters() {
        RecordingHandler h = start(Map.of(), channel("single", "number", Map.of("address", 10)),
                channel("pair", "number", Map.of("address", 11, "dataType", "uint32")));
        Poll poll = h.polls.getFirst();
        assertEquals(3, poll.request().getDataLength());
        poll.callback().handle(registers(poll.request(), 7, 42));
        verify(callback).stateUpdated(eq(new ChannelUID(THING_UID, "single")), eq(new DecimalType(7)));
        verify(callback).stateUpdated(eq(new ChannelUID(THING_UID, "pair")), eq(UnDefType.UNDEF));
    }

    @Test
    void nanValueIsComparedWithTheOwnBits() {
        RecordingHandler h = start(Map.of(),
                channel("low", "number", Map.of("address", 1, "dataType", "int8", "nanValue", "-128")),
                channel("mode", "number", Map.of("address", 1, "bit", 12, "bitLength", 4, "nanValue", "15")),
                channel("whole", "number", Map.of("address", 1, "dataType", "uint16", "nanValue", "0x80")));
        Poll poll = h.polls.getFirst();
        poll.callback().handle(registers(poll.request(), 0xF180));

        verify(callback).stateUpdated(eq(new ChannelUID(THING_UID, "low")), eq(UnDefType.UNDEF));
        verify(callback).stateUpdated(eq(new ChannelUID(THING_UID, "mode")), eq(UnDefType.UNDEF));
        verify(callback).stateUpdated(eq(new ChannelUID(THING_UID, "whole")), eq(new DecimalType(0xF180)));
    }

    @Test
    void nanValueWiderThanTheBitsIsComparedWithTheRegister() {
        RecordingHandler h = start(Map.of(),
                channel("stage1", "contact", Map.of("address", 1, "bit", 12, "nanValue", "0x8000")),
                channel("stage2", "contact", Map.of("address", 2, "bit", 12, "nanValue", "0x8000")),
                channel("top", "contact", Map.of("address", 3, "bit", 15, "nanValue", "0x8000")));
        Poll poll = h.polls.getFirst();
        poll.callback().handle(registers(poll.request(), 0x8000, 0x9000, 0x8000));

        verify(callback).stateUpdated(eq(new ChannelUID(THING_UID, "stage1")), eq(UnDefType.UNDEF));
        verify(callback).stateUpdated(eq(new ChannelUID(THING_UID, "stage2")), eq(OpenClosedType.OPEN));
        verify(callback).stateUpdated(eq(new ChannelUID(THING_UID, "top")), eq(UnDefType.UNDEF));
    }

    @Test
    void nanValueTakesSeveralValues() {
        RecordingHandler h = start(Map.of(), channel("a", "number", Map.of("address", 1, "nanValue", "0x8000, 0x9000")),
                channel("b", "number", Map.of("address", 2, "nanValue", "0x8000, 0x9000")),
                channel("c", "number", Map.of("address", 3, "nanValue", "0x8000, 0x9000")));
        Poll poll = h.polls.getFirst();
        poll.callback().handle(registers(poll.request(), 0x8000, 0x9000, 215));

        verify(callback).stateUpdated(eq(new ChannelUID(THING_UID, "a")), eq(UnDefType.UNDEF));
        verify(callback).stateUpdated(eq(new ChannelUID(THING_UID, "b")), eq(UnDefType.UNDEF));
        verify(callback).stateUpdated(eq(new ChannelUID(THING_UID, "c")), eq(new DecimalType(215)));
    }

    @Test
    void waitsForTheBridge() {
        Bridge bridge = mock(Bridge.class);
        when(bridge.getStatus()).thenReturn(ThingStatus.OFFLINE);
        ThingUID bridgeUID = new ThingUID("modbus:tcp:bridge");
        when(callback.getBridge(bridgeUID)).thenReturn(bridge);
        Thing thing = ThingBuilder.create(GenericBindingConstants.THING_TYPE_GENERIC, THING_UID).withBridge(bridgeUID)
                .withChannels(channel("a", "number", Map.of("address", 1))).build();
        RecordingHandler h = start(thing);

        assertEquals(ThingStatusDetail.BRIDGE_OFFLINE, h.getThing().getStatusInfo().getStatusDetail());
        assertTrue(h.polls.isEmpty());
    }

    @Test
    void invalidChannelDoesNotTakeAThingWithoutLinksOffline() {
        when(callback.isChannelLinked(any())).thenReturn(false);
        RecordingHandler h = new RecordingHandler(
                thing(Map.of(), channel("good", "number", Map.of("address", 1)), channel("bad", "number", Map.of())));
        handler = h;
        connect(h);
        assertEquals(ThingStatus.ONLINE, h.getThing().getStatus());
        assertTrue(String.valueOf(h.getThing().getStatusInfo().getDescription()).contains("bad: address missing"));
    }

    @Test
    void itemTypesAreAppliedOnce() {
        RecordingHandler h = start(Map.of(),
                untyped("power", "Number:Power", Map.of("address", 1, "unit", "W", "nanValue", 32768)));
        assertEquals("modbus:number", channelType(h, "power"));
        List<Channel> channels = h.getThing().getChannels();
        h.dispose();
        h.modbusInitialize();
        assertSame(channels.getFirst(), h.getThing().getChannels().getFirst());
    }

    @Test
    void dimmerAndRollershutterArePercentages() {
        RecordingHandler h = start(Map.of(),
                channel("dimmer", "dimmer",
                        Map.of("address", 1, "dataType", "uint8", "scale", new BigDecimal("0.5"), "write", "always")),
                channel("shutter", "rollershutter", Map.of("address", 2, "write", "always")));
        Poll poll = h.polls.getFirst();
        poll.callback().handle(registers(poll.request(), 150, 101));
        verify(callback).stateUpdated(eq(new ChannelUID(THING_UID, "dimmer")), eq(new PercentType(75)));
        verify(callback).stateUpdated(eq(new ChannelUID(THING_UID, "shutter")), eq(UnDefType.UNDEF));

        command(h, "shutter", "DOWN");
        assertEquals(100, h.writes.getLast().register(0));
        h.writes.getLast().succeed();
        command(h, "shutter", "UP");
        assertEquals(0, h.writes.getLast().register(0));
        h.writes.getLast().succeed();
        command(h, "dimmer", "ON");
        answerRead(h, 0, 0);
        assertEquals(200, h.writes.getLast().register(0));
    }

    @Test
    void pollIntervals() {
        RecordingHandler h = start(Map.of("scanInterval", 0),
                channel("fast", "number", Map.of("address", 1, "scanInterval", new BigDecimal("0.5"))),
                channel("onRequest", "number", Map.of("address", 2)),
                channel("wrong", "number", Map.of("address", 3, "scanInterval", new BigDecimal("0.001"))));
        assertEquals(1, h.polls.size());
        assertEquals(1, h.polls.getFirst().request().getDataLength());
        assertEquals("block1=holding 1+1 @0.5s [fast]",
                h.getThing().getProperties().get(GenericBindingConstants.PROPERTY_BLOCKS));

        // the first value, then one for every request
        assertEquals(1, h.oneTimePolls.size());
        h.handleCommand(new ChannelUID(THING_UID, "onRequest"), RefreshType.REFRESH);
        assertEquals(List.of(2, 2), h.oneTimePolls.stream().map(p -> p.request().getReference()).toList());
        Poll poll = h.polls.getFirst();
        poll.callback().handle(registers(poll.request(), 1));
        String description = String.valueOf(h.getThing().getStatusInfo().getDescription());
        assertTrue(description.contains("wrong: scanInterval must be 0 or at least 0.01"), description);
    }

    @Test
    void namedBlockIncludesGapsEvenWhenAutomaticGroupingIsOff() {
        RecordingHandler h = start(Map.of("blocks", "off", "maxGap", 0, "maxBlockRegisters", 2),
                channel("speed", "number", Map.of("address", 10, "block", "motor")),
                channel("demand", "number", Map.of("address", 11, "write", "only")),
                channel("load", "number", Map.of("address", 12, "block", "motor")));

        assertEquals(1, h.polls.size());
        Poll poll = pollAt(h, 10);
        assertEquals(3, poll.request().getDataLength());
        poll.callback().handle(registers(poll.request(), 50, 60, 70));
        verifyPosted("speed", 50, 1);
        verifyPosted("load", 70, 1);
        verify(callback, never()).stateUpdated(eq(new ChannelUID(THING_UID, "demand")), any());
    }

    @Test
    void convertsUnitsBeforeLimitsAndInverseScaling() {
        RecordingHandler h = start(Map.of(),
                untyped("power", "Number:Power", Map.of("address", 12, "unit", "W", "write", "always", "scale",
                        new BigDecimal("0.1"), "offset", new BigDecimal("10"), "max", 1100, "dataType", "uint16")));
        ChannelUID uid = new ChannelUID(THING_UID, "power");
        h.handleCommand(uid, QuantityType.valueOf("1 kW"));
        assertEquals(9900, h.writes.getFirst().register(0));
        h.writes.getFirst().succeed();
        h.handleCommand(uid, QuantityType.valueOf("1.2 kW"));
        h.handleCommand(uid, QuantityType.valueOf("1 kWh"));
        assertEquals(1, h.writes.size());
        Poll read = h.polls.getFirst();
        read.callback().handle(registers(read.request(), 9900));
        verify(callback).stateUpdated(eq(uid), eq(QuantityType.valueOf("1000 W")));
    }

    @Test
    void distinguishesDimensionlessQuantitiesFromPercentageControls() {
        RecordingHandler h = start(Map.of(), untyped("soc", "Number:Dimensionless", Map.of("address", 10, "unit", "%")),
                untyped("light", "Dimmer", Map.of("address", 11, "write", "always")),
                untyped("blind", "Rollershutter", Map.of("address", 12, "write", "always")));
        assertEquals("Number:Dimensionless", acceptedItemType(h, "soc"));
        assertEquals("modbus:number", channelType(h, "soc"));
        assertEquals("modbus:dimmer", channelType(h, "light"));
        assertEquals("modbus:rollershutter", channelType(h, "blind"));
        Poll read = h.polls.getFirst();
        read.callback().handle(registers(read.request(), 50, 50, 50));
        var state = org.mockito.ArgumentCaptor.forClass(State.class);
        verify(callback).stateUpdated(eq(new ChannelUID(THING_UID, "soc")), state.capture());
        assertTrue(state.getValue() instanceof QuantityType<?>);
        assertEquals(QuantityType.valueOf("50 %"), state.getValue());
        for (String id : List.of("light", "blind")) {
            verify(callback).stateUpdated(eq(new ChannelUID(THING_UID, id)), state.capture());
            assertTrue(state.getValue() instanceof PercentType);
            assertEquals(new PercentType(50), state.getValue());
        }
    }

    @Test
    void resolvedChannelTypesSurviveHandlerRecreation() {
        RecordingHandler initial = start(Map.of(), untyped("power", "Number:Power", Map.of("address", 1, "unit", "W")),
                untyped("lamp", "Dimmer", Map.of("address", 2)),
                untyped("blind", "Rollershutter", Map.of("address", 3)),
                untyped("door", "Contact", Map.of("address", 4, "inputType", "discrete_input")),
                untyped("status", "String", Map.of("address", 5)), untyped("pump", "Switch", Map.of("address", 6)));
        Thing resolved = initial.getThing();
        initial.dispose();
        RecordingHandler restored = start(resolved);
        assertEquals("Number:Power", acceptedItemType(restored, "power"));
        assertEquals("modbus:number", channelType(restored, "power"));
        for (var entry : Map
                .of("lamp", "Dimmer", "blind", "Rollershutter", "door", "Contact", "status", "String", "pump", "Switch")
                .entrySet()) {
            assertEquals(entry.getValue(), acceptedItemType(restored, entry.getKey()));
            assertEquals("modbus:" + entry.getValue().toLowerCase(Locale.ROOT), channelType(restored, entry.getKey()));
        }
    }

    @Test
    void thingWithWriteOnlyChannelsIsOnline() {
        RecordingHandler h = start(Map.of(), channel("a", "switch", Map.of("address", 1, "write", "only")));
        assertTrue(h.polls.isEmpty());
        h.handleCommand(new ChannelUID(THING_UID, "a"), RefreshType.REFRESH);
        assertTrue(h.oneTimePolls.isEmpty());
        command(h, "a", "ON");
        assertEquals(1, h.writes.getFirst().register(0));
        h.writes.getFirst().succeed();
        assertEquals(ThingStatus.ONLINE, h.getThing().getStatus());
        assertNull(h.getThing().getStatusInfo().getDescription());
    }

    @Test
    void repeatsUnchangedValues() {
        RecordingHandler h = start(Map.of("updateUnchangedInterval", 0), channel("a", "number", Map.of("address", 1)));
        Poll poll = h.polls.getFirst();
        poll.callback().handle(registers(poll.request(), 1));
        poll.callback().handle(registers(poll.request(), 1));
        verify(callback, times(2)).stateUpdated(eq(new ChannelUID(THING_UID, "a")), eq(new DecimalType(1)));
        h.dispose();

        h = start(Map.of(), channel("b", "number", Map.of("address", 1)));
        poll = h.polls.getFirst();
        poll.callback().handle(registers(poll.request(), 1));
        poll.callback().handle(registers(poll.request(), 1));
        verify(callback, times(1)).stateUpdated(eq(new ChannelUID(THING_UID, "b")), eq(new DecimalType(1)));
    }

    private void verifyPosted(String id, int value, int times) {
        verify(callback, times(times)).stateUpdated(eq(new ChannelUID(THING_UID, id)), eq(new DecimalType(value)));
    }

    @Test
    void failedCommandPostsTheLastValueAgain() {
        RecordingHandler h = start(Map.of(),
                channel("mode", "number", Map.of("address", 1, "bit", 12, "bitLength", 2, "write", "always")),
                channel("value", "number", Map.of("address", 2, "write", "always")));
        command(h, "mode", "5");
        verify(callback, never()).stateUpdated(any(), any(State.class));

        Poll poll = h.polls.getFirst();
        poll.callback().handle(registers(poll.request(), 0x2000, 7));
        command(h, "mode", "5");
        verifyPosted("mode", 2, 2);

        command(h, "mode", "3");
        fail(h.oneTimePolls.getFirst(), new ModbusSlaveIOException());
        verifyPosted("mode", 2, 3);

        command(h, "value", "9");
        Write write = h.writes.getFirst();
        verifyPosted("value", 7, 1);
        write.failure().handle(new AsyncModbusFailure<>(write.request(), new ModbusSlaveIOException()));
        verifyPosted("value", 7, 2);
    }

    @Test
    void firstPollAfterACommandPostsAnUnchangedValue() {
        RecordingHandler h = start(Map.of(), channel("value", "number", Map.of("address", 1, "write", "always")),
                channel("readOnly", "number", Map.of("address", 2)));
        Poll poll = h.polls.getFirst();
        poll.callback().handle(registers(poll.request(), 7, 8));
        command(h, "value", "9");
        h.writes.getFirst().succeed();
        command(h, "readOnly", "9");
        for (int i = 0; i < 2; i++) {
            poll.callback().handle(registers(poll.request(), 7, 8));
        }
        verifyPosted("value", 7, 2);
        verifyPosted("readOnly", 8, 2);
    }

    @Test
    void functionsForSeveralAndTriesOfWrites() {
        RecordingHandler h = start(Map.of("writeMultiple", true, "maxTries", 3, "writeMaxTries", 1),
                channel("register", "number", Map.of("address", 1, "write", "always")),
                channel("coil", "switch", Map.of("address", 1, "inputType", "coil", "write", "always")));
        command(h, "register", "1");
        h.writes.getLast().succeed();
        command(h, "coil", "ON");
        assertEquals(
                List.of(ModbusWriteFunctionCode.WRITE_MULTIPLE_REGISTERS, ModbusWriteFunctionCode.WRITE_MULTIPLE_COILS),
                h.writes.stream().map(w -> w.request().getFunctionCode()).toList());
        assertEquals(1, h.writes.getFirst().request().getMaxTries());
        assertEquals(3, h.polls.getFirst().request().getMaxTries());
    }

    @Test
    void readOnlyChannelIgnoresCommandsAndRefreshReadsOnce() {
        RecordingHandler h = start(Map.of(), channel("a", "number", Map.of("address", 5)));

        h.handleCommand(new ChannelUID(THING_UID, "a"), new DecimalType(1));
        assertTrue(h.writes.isEmpty());

        h.handleCommand(new ChannelUID(THING_UID, "a"), RefreshType.REFRESH);
        assertEquals(1, h.oneTimePolls.size());
        Poll refresh = h.oneTimePolls.getFirst();
        refresh.callback().handle(registers(refresh.request(), 3));
        verify(callback).stateUpdated(eq(new ChannelUID(THING_UID, "a")), eq(new DecimalType(3)));
    }

    @Test
    void resultsArrivingAfterDisposeAreIgnored() {
        RecordingHandler h = start(Map.of(), channel("a", "number", Map.of("address", 5)));
        Poll poll = h.polls.getFirst();
        h.dispose();
        handler = null;

        poll.callback().handle(registers(poll.request(), 3));
        verify(callback, never()).stateUpdated(any(), any(State.class));
    }

    @Test
    void staleAcknowledgementAndFailureCannotUpdateReinitializedChannel() {
        RecordingHandler h = start(Map.of(), channel("a", "number", Map.of("address", 10, "write", "always")));
        command(h, "a", "7");
        Write success = h.writes.getFirst();
        h.dispose();
        h.modbusInitialize();
        command(h, "a", "8");
        Write failure = h.writes.getLast();
        h.dispose();
        h.modbusInitialize();
        Poll poll = h.polls.getFirst();
        poll.callback().handle(registers(poll.request(), 9));
        command(h, "a", "10");
        command(h, "a", "11");

        success.succeed();
        failure.failure().handle(new AsyncModbusFailure<>(failure.request(), new ModbusSlaveIOException()));
        verifyPosted("a", 9, 1);
        assertEquals(3, h.writes.size());
        h.writes.getLast().succeed();
        assertEquals(11, h.writes.getLast().register(0));
    }

    @Test
    void replacingAChannelDropsItsPendingReadsAndWritesButKeepsOtherCommands() {
        Channel a = channel("a", "switch", Map.of("address", 10, "bit", 2, "write", "always"));
        RecordingHandler h = start(Map.of(), a, channel("b", "number", Map.of("address", 30, "write", "always")));
        h.handleCommand(a.getUID(), RefreshType.REFRESH);
        command(h, "a", "ON");
        command(h, "a", "OFF");
        command(h, "b", "12");
        assertEquals(2, h.oneTimePolls.size());
        a.getConfiguration().put("address", 20);
        h.channelLinked(a.getUID());
        waitFor(() -> h.polls.stream().anyMatch(p -> p.request().getReference() == 20));

        answerRead(h, 0, 0x40);
        verify(callback, never()).stateUpdated(eq(a.getUID()), any());
        answerRead(h, 1, 0x40);
        assertEquals(2, h.oneTimePolls.size());
        assertEquals(List.of(30), h.writes.stream().map(Write::address).toList());
        h.writes.getFirst().succeed();
        command(h, "a", "ON");
        assertEquals(20, h.oneTimePolls.getLast().request().getReference());
        answerRead(h, 2, 0x40);
        assertEquals(0x44, h.writes.getLast().register(0));
    }

    @Test
    void reinitializeDoesNotDuplicatePolls() {
        RecordingHandler h = start(Map.of(), channel("a", "number", Map.of("address", 5)));
        h.dispose();
        h.modbusInitialize();

        assertEquals(1, h.unregistered.size());
        assertEquals(1, h.polls.size());
    }

    /** Saving an items file reports every link of the file as removed and added. */
    @Test
    void sameLinksKeepThePollsRunning() throws InterruptedException {
        RecordingHandler h = start(Map.of(), channel("a", "number", Map.of("address", 1)),
                channel("b", "number", Map.of("address", 100)));
        List<Poll> before = List.copyOf(h.polls);
        assertEquals(2, before.size());

        for (String id : List.of("a", "b")) {
            h.channelUnlinked(new ChannelUID(THING_UID, id));
            h.channelLinked(new ChannelUID(THING_UID, id));
        }
        Thread.sleep(REPLAN_MS);

        assertEquals(before, h.polls);
        assertTrue(h.unregistered.isEmpty());
        Poll poll = before.getFirst();
        poll.callback().handle(registers(poll.request(), 7));
        verifyPosted("a", 7, 1);
    }

    @Test
    void renumberingAnAutomaticBlockKeepsItsScheduleAndCallbacks() {
        RecordingHandler h = start(Map.of(), channel("early", "number", Map.of("address", 1)),
                channel("late", "number", Map.of("address", 100)));
        Poll late = pollAt(h, 100);
        ChannelUID early = new ChannelUID(THING_UID, "early");
        when(callback.isChannelLinked(early)).thenReturn(false);
        h.channelUnlinked(early);

        waitFor(() -> "block1=holding 100+1 @30s [late]"
                .equals(h.getThing().getProperties().get(GenericBindingConstants.PROPERTY_BLOCKS)));
        assertSame(late, pollAt(h, 100));
        assertEquals(1, h.unregistered.size());
        late.callback().handle(registers(late.request(), 7));
        verifyPosted("late", 7, 1);
    }

    @Test
    void unlinkingStopsOnlyThePollOfTheChannel() {
        // one block name with two intervals makes two blocks
        Thing thing = thing(Map.of(), channel("a", "number", Map.of("address", 1, "block", "x", "scanInterval", 5)),
                channel("b", "number", Map.of("address", 2, "block", "x", "scanInterval", 60)));
        RecordingHandler h = new RecordingHandler(thing) {
            @Override
            public boolean unregisterRegularPoll(PollTask task) {
                Poll poll = tasks.get(task);
                // a request that is being sent is interrupted
                if (poll != null) {
                    fail(poll, new ModbusSlaveIOException());
                }
                return super.unregisterRegularPoll(task);
            }
        };
        handler = h;
        ChannelUID a = new ChannelUID(THING_UID, "a");
        ChannelUID b = new ChannelUID(THING_UID, "b");
        when(callback.isChannelLinked(any())).thenReturn(true);
        connect(h);
        List<Poll> before = List.copyOf(h.polls);

        when(callback.isChannelLinked(any())).thenReturn(false);
        when(callback.isChannelLinked(a)).thenReturn(true);
        h.channelUnlinked(b);

        waitFor(() -> !h.unregistered.isEmpty());
        assertEquals(List.of(2), h.unregistered.stream().map(p -> p.request().getReference()).toList());
        assertEquals(1, h.polls.size());
        assertTrue(before.contains(h.polls.getFirst()));
    }

    @Test
    void newItemGetsTheLastValue() throws InterruptedException {
        RecordingHandler h = start(Map.of(), channel("a", "number", Map.of("address", 1)));
        ChannelUID a = new ChannelUID(THING_UID, "a");
        Poll poll = h.polls.getFirst();
        poll.callback().handle(registers(poll.request(), 7));
        h.channelLinked(a);
        verify(callback, timeout(TIMEOUT_MS).times(2)).stateUpdated(eq(a), eq(new DecimalType(7)));

        // the value of a channel without links gets old
        when(callback.isChannelLinked(a)).thenReturn(false);
        h.channelUnlinked(a);
        when(callback.isChannelLinked(a)).thenReturn(true);
        h.channelLinked(a);
        Thread.sleep(REPLAN_MS);
        verifyPosted("a", 7, 2);
    }

    @Test
    void staysUnknownUntilTheDeviceAnswers() {
        RecordingHandler h = start(Map.of(), channel("a", "number", Map.of("address", 5)));
        assertEquals(ThingStatus.UNKNOWN, h.getThing().getStatus());

        Poll poll = h.polls.getFirst();
        poll.callback().handle(registers(poll.request(), 3));
        assertEquals(ThingStatus.ONLINE, h.getThing().getStatus());
    }

    @Test
    void rejectedSingleChannelTakesTheThingOffline() {
        RecordingHandler h = start(Map.of(), channel("a", "number", Map.of("address", 5)));
        ModbusSlaveErrorResponseException error = mock(ModbusSlaveErrorResponseException.class);
        when(error.getExceptionCode()).thenReturn(ModbusSlaveErrorResponseException.ILLEGAL_DATA_ACCESS);
        fail(h.polls.getFirst(), error);
        assertEquals(ThingStatus.OFFLINE, h.getThing().getStatus());
    }

    @Test
    void unreachableDeviceGoesOfflineAndKeepsItsBlocks() {
        RecordingHandler h = start(Map.of(), channel("a", "number", Map.of("address", 1)),
                channel("b", "number", Map.of("address", 2)), channel("c", "number", Map.of("address", 3)),
                channel("d", "number", Map.of("address", 4)));
        Poll poll = h.polls.getFirst();
        poll.callback().handle(registers(poll.request(), 1, 2, 3, 4));

        for (int i = 0; i < 10; i++) {
            fail(poll, new ModbusSlaveIOException());
        }

        assertEquals(ThingStatus.OFFLINE, h.getThing().getStatus());
        assertEquals(List.of(poll), h.polls);
    }

    @Test
    void readsTheBlocksAgainWhenTheDeviceIsBack() {
        RecordingHandler h = start(Map.of(), channel("fast", "number", Map.of("address", 1)),
                channel("slow", "number", Map.of("inputType", "input", "address", 2, "scanInterval", 3600)));
        Poll fast = pollAt(h, 1);
        Poll slow = pollAt(h, 2);
        fast.callback().handle(registers(fast.request(), 1));
        slow.callback().handle(registers(slow.request(), 2));
        for (int i = 0; i < 3; i++) {
            fail(fast, new ModbusSlaveIOException());
            fail(slow, new ModbusSlaveIOException());
        }
        assertEquals(ThingStatus.OFFLINE, h.getThing().getStatus());
        verify(callback).stateUpdated(eq(new ChannelUID(THING_UID, "slow")), eq(UnDefType.UNDEF));
        int before = h.oneTimePolls.size();

        fast.callback().handle(registers(fast.request(), 1));
        assertEquals(ThingStatus.ONLINE, h.getThing().getStatus());
        assertEquals(before + 1, h.oneTimePolls.size());
        Poll again = h.oneTimePolls.getLast();
        assertEquals(slow.request().getFunctionCode(), again.request().getFunctionCode());
        again.callback().handle(registers(again.request(), 3));
        verify(callback).stateUpdated(eq(new ChannelUID(THING_UID, "slow")), eq(new DecimalType(3)));
        assertEquals(before + 1, h.oneTimePolls.size());
    }

    private static Poll pollAt(RecordingHandler h, int address) {
        return h.polls.stream().filter(p -> p.request().getReference() == address).findFirst().orElseThrow();
    }

    @Test
    void oneBadBlockDoesNotTakeTheThingOffline() {
        RecordingHandler h = start(Map.of(), channel("good", "number", Map.of("address", 1, "scanInterval", 60)),
                channel("bad", "number", Map.of("address", 1000)));
        Poll good = pollAt(h, 1);
        Poll bad = pollAt(h, 1000);
        good.callback().handle(registers(good.request(), 1));
        bad.callback().handle(registers(bad.request(), 2));
        for (int i = 0; i < 3; i++) {
            fail(bad, new ModbusSlaveIOException());
        }
        assertEquals(ThingStatus.ONLINE, h.getThing().getStatus());
        assertNotNull(h.getThing().getStatusInfo().getDescription());
        verify(callback).stateUpdated(eq(new ChannelUID(THING_UID, "bad")), eq(UnDefType.UNDEF));
        verify(callback, never()).stateUpdated(eq(new ChannelUID(THING_UID, "good")), eq(UnDefType.UNDEF));
    }

    @Test
    void goesOfflineWhenAllBlocksFail() {
        RecordingHandler h = start(Map.of(), channel("a", "number", Map.of("address", 1)),
                channel("b", "number", Map.of("address", 1000)));
        for (int i = 0; i < 3; i++) {
            fail(pollAt(h, 1), new ModbusSlaveIOException());
        }
        assertEquals(ThingStatus.ONLINE, h.getThing().getStatus());
        for (int i = 0; i < 3; i++) {
            fail(pollAt(h, 1000), new ModbusSlaveIOException());
        }
        assertEquals(ThingStatus.OFFLINE, h.getThing().getStatus());
        assertEquals(ThingStatusDetail.COMMUNICATION_ERROR, h.getThing().getStatusInfo().getStatusDetail());
        verify(callback).stateUpdated(eq(new ChannelUID(THING_UID, "a")), eq(UnDefType.UNDEF));
        verify(callback).stateUpdated(eq(new ChannelUID(THING_UID, "b")), eq(UnDefType.UNDEF));
        assertTrue(h.oneTimePolls.isEmpty());
    }

    /**
     * Core strips the unit of a command if the channel accepts a plain Number, so that "2.5 kW" would be written to a
     * register in W as 2.5.
     */
    @Test
    void channelWithUnitAcceptsItemsOfItsDimension() {
        RecordingHandler h = start(Map.of(),
                channel("power", "number", Map.of("address", 1, "unit", "W", "write", "always")),
                channel("plain", "number", Map.of("address", 2)), channel("enable", "switch", Map.of("address", 3)));

        assertEquals("Number:Power", acceptedItemType(h, "power"));
        assertEquals("Number", acceptedItemType(h, "plain"));
        assertEquals("Switch", acceptedItemType(h, "enable"));
    }

    /** This is how a channel arrives that a file declares with itemType and itemDimension. */
    private static Channel untyped(String id, String itemType, Map<String, Object> config) {
        return ChannelBuilder.create(new ChannelUID(THING_UID, id), itemType)
                .withConfiguration(new Configuration(config)).build();
    }

    @Test
    void channelsDeclaredByItemTypeGetTheirChannelType() {
        RecordingHandler h = start(Map.of(), untyped("power", "Number:Power", Map.of("address", 1, "unit", "kW")),
                untyped("count", "Number", Map.of("address", 2)), untyped("pump", "Switch", Map.of("address", 3)),
                untyped("energy", "Number:Energy", Map.of("address", 4, "unit", "kW")),
                untyped("temperature", "Number:Temperature", Map.of("address", 5)),
                untyped("color", "Color", Map.of("address", 6)));

        assertEquals("modbus:number", channelType(h, "power"));
        assertEquals("Number:Power", acceptedItemType(h, "power"));
        assertEquals("modbus:number", channelType(h, "count"));
        assertEquals("modbus:switch", channelType(h, "pump"));

        assertEquals(1, h.polls.size());
        Poll poll = h.polls.getFirst();
        assertEquals(3, poll.request().getDataLength());
        poll.callback().handle(registers(poll.request(), 1, 2, 3));
        String description = String.valueOf(h.getThing().getStatusInfo().getDescription());
        assertTrue(description.contains("energy: unit does not match item type Number:Energy"), description);
        assertTrue(description.contains("temperature: unit does not match item type Number:Temperature"), description);
        assertTrue(description.contains("color: unsupported item type Color"), description);
    }

    /** Core rejects the whole update of a Thing if a parameter of one channel is invalid. */
    @Test
    void invalidParameterSkipsOnlyItsChannel() {
        ConfigValidationException error = mock(ConfigValidationException.class);
        when(error.getValidationMessages()).thenReturn(Map.of("address", "too large"));
        doThrow(error).when(callback).validateConfigurationParameters(
                argThat((Channel c) -> "bad".equals(c.getUID().getId()) && c.getChannelTypeUID() != null), any());
        RecordingHandler h = start(Map.of(), untyped("bad", "Number", Map.of("address", 99999)),
                untyped("good", "Number", Map.of("address", 1, "nanValue", 32768)));

        assertEquals("modbus:number", channelType(h, "good"));
        Poll poll = h.polls.getFirst();
        poll.callback().handle(registers(poll.request(), 0x8000));
        verify(callback).stateUpdated(eq(new ChannelUID(THING_UID, "good")), eq(UnDefType.UNDEF));
        String description = String.valueOf(h.getThing().getStatusInfo().getDescription());
        assertTrue(description.contains("bad: {address=too large}"), description);
    }

    private static String channelType(RecordingHandler h, String id) {
        return String.valueOf(Objects.requireNonNull(h.getThing().getChannel(id)).getChannelTypeUID());
    }

    private static @Nullable String acceptedItemType(RecordingHandler h, String id) {
        return Objects.requireNonNull(h.getThing().getChannel(id)).getAcceptedItemType();
    }

    private static void fail(Poll poll, Exception cause) {
        poll.failure().handle(new AsyncModbusFailure<>(poll.request(), cause));
    }

    private static void waitFor(java.util.function.BooleanSupplier condition) {
        long end = System.currentTimeMillis() + TIMEOUT_MS;
        while (!condition.getAsBoolean()) {
            if (System.currentTimeMillis() > end) {
                Assertions.fail("condition not met within " + TIMEOUT_MS + " ms");
            }
            Thread.onSpinWait();
        }
    }
}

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
package org.openhab.binding.modbus.stiebeleltron.internal.handler;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.openhab.binding.modbus.stiebeleltron.internal.StiebelEltronBindingConstants.*;
import static org.openhab.core.library.unit.SIUnits.CELSIUS;
import static org.openhab.core.library.unit.Units.*;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.openhab.binding.modbus.handler.ModbusEndpointThingHandler;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.io.transport.modbus.AsyncModbusReadResult;
import org.openhab.core.io.transport.modbus.ModbusCommunicationInterface;
import org.openhab.core.io.transport.modbus.ModbusReadCallback;
import org.openhab.core.io.transport.modbus.ModbusReadFunctionCode;
import org.openhab.core.io.transport.modbus.ModbusReadRequestBlueprint;
import org.openhab.core.io.transport.modbus.ModbusRegisterArray;
import org.openhab.core.io.transport.modbus.ModbusWriteRegisterRequestBlueprint;
import org.openhab.core.io.transport.modbus.PollTask;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.BridgeHandler;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.types.Command;
import org.openhab.core.types.RefreshType;
import org.openhab.core.types.State;
import org.openhab.core.types.UnDefType;

/**
 * Runs the {@link StiebelEltronHandlerAllWpm} against an in-memory register map. Register numbers are the 1-based
 * addresses of the Stiebel Eltron "Modbus TCP/IP" software documentation (321798-44755-9770).
 *
 * @author Andreas Berger - Initial contribution
 */
@NonNullByDefault
@SuppressWarnings("null") // Mockito and parts of the openHAB core API are not designed with null annotations in mind
public class StiebelEltronHandlerAllWpmTest {

    private static final ThingUID BRIDGE_UID = new ThingUID("modbus", "tcp", "isg");
    private static final ThingUID THING_UID = new ThingUID(THING_TYPE_STIEBELELTRON_HEATPUMP_ALLWPM, BRIDGE_UID, "wpm");
    private static final int MAX_REGISTERS_PER_READ = 125;
    private static final int UNAVAILABLE = 0x8000;

    private record Poll(ModbusReadRequestBlueprint request, ModbusReadCallback callback, PollTask task) {
    }

    private final Map<Integer, Integer> inputRegisters = new HashMap<>();
    private final Map<Integer, Integer> holdingRegisters = new HashMap<>();
    private final Map<Integer, Integer> writtenRegisters = new HashMap<>();
    private final List<Poll> polls = new ArrayList<>();
    private final Map<ChannelUID, State> states = new HashMap<>();
    private final ModbusCommunicationInterface comms = mock(ModbusCommunicationInterface.class);

    @BeforeEach
    public void setUp() {
        // Every energy register holds its own number, so a value tells which register it was read from
        for (int register = 3501; register <= 3655; register++) {
            inputRegisters.put(register, register);
        }
        when(comms.registerRegularPoll(any(), anyLong(), anyLong(), any(), any())).thenAnswer(invocation -> {
            ModbusReadRequestBlueprint request = invocation.getArgument(0);
            PollTask task = mock(PollTask.class);
            when(task.getRequest()).thenReturn(request);
            polls.add(new Poll(request, invocation.getArgument(3), task));
            return task;
        });
        when(comms.submitOneTimeWrite(any(), any(), any())).thenAnswer(invocation -> {
            ModbusWriteRegisterRequestBlueprint request = invocation.getArgument(0);
            ModbusRegisterArray data = request.getRegisters();
            for (int i = 0; i < data.size(); i++) {
                writtenRegisters.put(request.getReference() + 1 + i, data.getRegister(i));
            }
            return null;
        });
    }

    @Test
    public void firstHeatPumpEnergyIsReadFromDocumentedRegisters() {
        startAndPoll(1);

        assertEnergy("hp1-production-heat-today", 3523);
        assertEnergy("hp1-production-nhz-water-total", 3532 * 1000 + 3531);
        assertEnergy("hp1-consumption-heat-today", 3533);
        assertRuntime("hp1-cp1-heating-runtime", 3539);
        assertRuntime("hp1-cooling-runtime", 3545);
    }

    @Test
    public void firstHeatPumpReheatingRuntimesArePublished() {
        startAndPoll(1);

        assertRuntime("hp1-nhz1-runtime", 3546);
        assertRuntime("hp1-nhz2-runtime", 3547);
        assertRuntime("hp1-nhz12-runtime", 3548);
    }

    @Test
    public void unavailableReheatingRuntimesAreReportedAsNull() {
        inputRegisters.put(3546, UNAVAILABLE);

        startAndPoll(1);

        assertEquals(UnDefType.NULL, energyState("hp1-nhz1-runtime"));
        assertEquals(UnDefType.NULL, energyState("hp1-nhz2-runtime"));
        assertEquals(UnDefType.NULL, energyState("hp1-nhz12-runtime"));
    }

    /** A heat pump with a single compressor, as reported by a WPM 3 */
    @Test
    public void runtimesOfMissingSecondCompressorAreReportedAsNull() {
        for (int register : new int[] { 3540, 3541, 3543, 3544 }) {
            inputRegisters.put(register, UNAVAILABLE);
        }

        startAndPoll(1);

        assertRuntime("hp1-cp1-heating-runtime", 3539);
        assertEquals(UnDefType.NULL, energyState("hp1-cp2-heating-runtime"));
        assertEquals(UnDefType.NULL, energyState("hp1-cp12-heating-runtime"));
        assertRuntime("hp1-cp1-hotwater-runtime", 3542);
        assertEquals(UnDefType.NULL, energyState("hp1-cp2-hotwater-runtime"));
        assertEquals(UnDefType.NULL, energyState("hp1-cp12-hotwater-runtime"));
    }

    @ParameterizedTest
    @ValueSource(ints = { 2, 3, 4, 5, 6 })
    public void additionalHeatPumpEnergyIsReadFromDocumentedRegisters(int heatPump) {
        int first = 3549 + (heatPump - 2) * 19;

        startAndPoll(heatPump);

        String prefix = "hp" + heatPump;
        assertEnergy(prefix + "-production-heat-today", first);
        assertEnergy(prefix + "-production-heat-total", (first + 2) * 1000 + first + 1);
        assertEnergy(prefix + "-production-water-today", first + 3);
        assertEnergy(prefix + "-production-water-total", (first + 5) * 1000 + first + 4);
        assertEnergy(prefix + "-consumption-heat-today", first + 6);
        assertEnergy(prefix + "-consumption-heat-total", (first + 8) * 1000 + first + 7);
        assertEnergy(prefix + "-consumption-water-today", first + 9);
        assertEnergy(prefix + "-consumption-water-total", (first + 11) * 1000 + first + 10);
        assertRuntime(prefix + "-cp1-heating-runtime", first + 12);
        assertRuntime(prefix + "-cp2-heating-runtime", first + 13);
        assertRuntime(prefix + "-cp12-heating-runtime", first + 14);
        assertRuntime(prefix + "-cp1-hotwater-runtime", first + 15);
        assertRuntime(prefix + "-cp2-hotwater-runtime", first + 16);
        assertRuntime(prefix + "-cp12-hotwater-runtime", first + 17);
        assertRuntime(prefix + "-cooling-runtime", first + 18);
    }

    @Test
    public void reheatingValuesOfAdditionalHeatPumpsAreReportedAsNull() {
        startAndPoll(2);

        for (String channel : List.of("production-nhz-heat-total", "production-nhz-water-total", "nhz1-runtime",
                "nhz2-runtime", "nhz12-runtime")) {
            assertEquals(UnDefType.NULL, energyState("hp2-" + channel), channel);
        }
    }

    @ParameterizedTest
    @ValueSource(ints = { 0, 1, 2, 3, 4, 5, 6 })
    public void noReadExceedsTheModbusLimit(int heatPumpCount) {
        startAndPoll(heatPumpCount);

        for (Poll poll : polls) {
            assertTrue(poll.request().getDataLength() <= MAX_REGISTERS_PER_READ, poll.request().toString());
        }
    }

    @Test
    public void refreshOfEnergyChannelPollsAllHeatPumps() {
        StiebelEltronHandlerAllWpm handler = startAndPoll(6);
        List<Integer> refreshed = new ArrayList<>();
        when(comms.submitOneTimePoll(any(), any(), any())).thenAnswer(invocation -> {
            ModbusReadRequestBlueprint request = invocation.getArgument(0);
            for (int i = 1; i <= request.getDataLength(); i++) {
                refreshed.add(request.getReference() + i);
            }
            return null;
        });

        handler.handleCommand(channel(GROUP_ENERGY_RUNTIME_INFO_ALLWPM, "hp6-cooling-runtime"), RefreshType.REFRESH);

        assertTrue(refreshed.containsAll(List.of(3501, 3548, 3549, 3643)), refreshed.toString());
    }

    @Test
    public void disposeUnregistersAllPolls() {
        StiebelEltronHandlerAllWpm handler = startAndPoll(6);

        handler.dispose();

        for (Poll poll : polls) {
            verify(comms).unregisterRegularPoll(poll.task());
        }
    }

    @Test
    public void coolingHysteresisIsPublishedAsTemperatureDifference() {
        holdingRegisters.put(1515, 20);
        holdingRegisters.put(1516, 250);
        holdingRegisters.put(1518, 30);

        startAndPoll(0);

        assertEquals(new QuantityType<>(2, KELVIN),
                states.get(channel(GROUP_SYSTEM_PARAMETER_ALLWPM, CHANNEL_AREA_COOLING_FLOW_TEMPERATURE_HYSTERESIS)));
        assertEquals(new QuantityType<>(3, KELVIN),
                states.get(channel(GROUP_SYSTEM_PARAMETER_ALLWPM, CHANNEL_FAN_COOLING_FLOW_TEMPERATURE_HYSTERESIS)));
    }

    @Test
    public void heatingDualModeTemperatureIsWritten() {
        assertWritten(CHANNEL_HEATING_DUAL_MODE_TEMPERATURE, new QuantityType<>(-5, CELSIUS), 1509, 0x10000 - 50);
    }

    @Test
    public void fixedValueOperationIsWritten() {
        assertWritten(CHANNEL_FIXED_VALUE_OPERATION, new QuantityType<>(45, CELSIUS), 1508, 450);
    }

    @Test
    public void fixedValueOperationIsSwitchedOffWithZero() {
        assertWritten(CHANNEL_FIXED_VALUE_OPERATION, new QuantityType<>(0, CELSIUS), 1508, 0x9000);
    }

    @Test
    public void areaCoolingHysteresisIsWritten() {
        assertWritten(CHANNEL_AREA_COOLING_FLOW_TEMPERATURE_HYSTERESIS, new QuantityType<>(2, KELVIN), 1515, 20);
    }

    @Test
    public void fanCoolingHysteresisInKelvinIsWrittenAsDifference() {
        assertWritten(CHANNEL_FAN_COOLING_FLOW_TEMPERATURE_HYSTERESIS, new QuantityType<>(2, KELVIN), 1518, 20);
    }

    @Test
    public void fanCoolingHysteresisInCelsiusIsWrittenAsDifference() {
        assertWritten(CHANNEL_FAN_COOLING_FLOW_TEMPERATURE_HYSTERESIS, new QuantityType<>(2, CELSIUS), 1518, 20);
    }

    @Test
    public void hysteresisWithoutUnitIsWritten() {
        assertWritten(CHANNEL_FAN_COOLING_FLOW_TEMPERATURE_HYSTERESIS, new DecimalType(2), 1518, 20);
    }

    private void assertWritten(String channelId, Command command, int register, int value) {
        startAndPoll(0).handleCommand(channel(GROUP_SYSTEM_PARAMETER_ALLWPM, channelId), command);

        assertEquals(Map.of(register, value), writtenRegisters);
    }

    private void assertEnergy(String channelId, int kiloWattHours) {
        assertEquals(new QuantityType<>(kiloWattHours, KILOWATT_HOUR), energyState(channelId), channelId);
    }

    private void assertRuntime(String channelId, int hours) {
        assertEquals(new QuantityType<>(hours, HOUR), energyState(channelId), channelId);
    }

    private @Nullable State energyState(String channelId) {
        return states.get(channel(GROUP_ENERGY_RUNTIME_INFO_ALLWPM, channelId));
    }

    private static ChannelUID channel(String groupId, String channelId) {
        return new ChannelUID(THING_UID, groupId, channelId);
    }

    /**
     * Starts a handler and answers each of its regular polls once.
     */
    private StiebelEltronHandlerAllWpm startAndPoll(int heatPumpCount) {
        StiebelEltronHandlerAllWpm handler = new StiebelEltronHandlerAllWpm(thing(heatPumpCount));
        handler.setCallback(callback());
        handler.initialize();
        for (Poll poll : polls) {
            poll.callback().handle(new AsyncModbusReadResult(poll.request(), read(poll.request())));
        }
        return handler;
    }

    private ModbusRegisterArray read(ModbusReadRequestBlueprint request) {
        Map<Integer, Integer> registers = request.getFunctionCode() == ModbusReadFunctionCode.READ_INPUT_REGISTERS
                ? inputRegisters
                : holdingRegisters;
        int[] data = new int[request.getDataLength()];
        for (int i = 0; i < data.length; i++) {
            data[i] = registers.getOrDefault(request.getReference() + 1 + i, 0);
        }
        return new ModbusRegisterArray(data);
    }

    private static Thing thing(int heatPumpCount) {
        Thing thing = mock(Thing.class);
        when(thing.getUID()).thenReturn(THING_UID);
        when(thing.getThingTypeUID()).thenReturn(THING_TYPE_STIEBELELTRON_HEATPUMP_ALLWPM);
        when(thing.getBridgeUID()).thenReturn(BRIDGE_UID);
        when(thing.getStatus()).thenReturn(ThingStatus.ONLINE);
        when(thing.getStatusInfo()).thenReturn(new ThingStatusInfo(ThingStatus.ONLINE, ThingStatusDetail.NONE, null));
        when(thing.getConfiguration())
                .thenReturn(new Configuration(Map.of("heatpumpCount", BigDecimal.valueOf(heatPumpCount))));
        return thing;
    }

    private ThingHandlerCallback callback() {
        BridgeHandler endpoint = mock(BridgeHandler.class,
                withSettings().extraInterfaces(ModbusEndpointThingHandler.class));
        when(((ModbusEndpointThingHandler) endpoint).getCommunicationInterface()).thenReturn(comms);
        Bridge bridge = mock(Bridge.class);
        when(bridge.getStatus()).thenReturn(ThingStatus.ONLINE);
        when(bridge.getHandler()).thenReturn(endpoint);

        ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        when(callback.getBridge(BRIDGE_UID)).thenReturn(bridge);
        doAnswer(invocation -> states.put(invocation.getArgument(0), invocation.getArgument(1))).when(callback)
                .stateUpdated(any(), any());
        return callback;
    }
}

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
package org.openhab.binding.solarman.internal.updater;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyByte;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

import org.eclipse.jdt.annotation.NonNull;
import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.openhab.binding.solarman.internal.defmodel.Lookup;
import org.openhab.binding.solarman.internal.defmodel.ParameterItem;
import org.openhab.binding.solarman.internal.defmodel.Request;
import org.openhab.binding.solarman.internal.defmodel.Validation;
import org.openhab.binding.solarman.internal.modbus.SolarmanLoggerConnection;
import org.openhab.binding.solarman.internal.modbus.SolarmanLoggerConnector;
import org.openhab.binding.solarman.internal.modbus.SolarmanProtocol;
import org.openhab.binding.solarman.internal.modbus.exception.SolarmanException;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.library.unit.Units;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.types.State;

/**
 * Tests for {@link SolarmanRegisterUpdater}.
 *
 * @author Oleksandr Mishchuk - Initial contribution
 */
@NonNullByDefault
class SolarmanRegisterUpdaterTest {
    private static final int TIME_REGISTER = 0x0094;
    private static final ChannelUID TIME_CHANNEL = new ChannelUID("solarman:logger:test:tou:time1");
    private static final int SOC_REGISTER = 0x0102;
    private static final ChannelUID SOC_CHANNEL = new ChannelUID("solarman:logger:test:tou:soc1");
    private static final int UNBOUNDED_REGISTER = 0x00F0;
    private static final ChannelUID UNBOUNDED_CHANNEL = new ChannelUID("solarman:logger:test:static:power");
    private static final int POWER_REGISTER = 0x0098;
    private static final ChannelUID POWER_CHANNEL = new ChannelUID("solarman:logger:test:tou:power1");
    private static final int MODE_REGISTER = 0x00AC;
    private static final ChannelUID MODE_CHANNEL = new ChannelUID("solarman:logger:test:tou:mode1");
    private static final int INT32_REGISTER = 0x1187;
    // least significant word first (as read by SolarmanChannelUpdater)
    private static final ChannelUID INT32_LOW_FIRST_CHANNEL = new ChannelUID("solarman:logger:test:custom:int32a");
    // most significant word first in the inverter, registers listed in descending order
    private static final ChannelUID INT32_HIGH_FIRST_CHANNEL = new ChannelUID("solarman:logger:test:custom:int32b");
    private static final ChannelUID GAP_CHANNEL = new ChannelUID("solarman:logger:test:custom:gap");
    private static final ChannelUID RAW_CHANNEL = new ChannelUID("solarman:logger:test:custom:raw");
    private static final ChannelUID INT16_CHANNEL = new ChannelUID("solarman:logger:test:custom:int16");
    private static final ChannelUID STRING_ASCENDING_CHANNEL = new ChannelUID("solarman:logger:test:custom:stringa");
    private static final ChannelUID STRING_DESCENDING_CHANNEL = new ChannelUID("solarman:logger:test:custom:stringd");

    private final SolarmanLoggerConnector connector = (@NonNull SolarmanLoggerConnector) mock(
            SolarmanLoggerConnector.class);
    private final SolarmanLoggerConnection connection = (@NonNull SolarmanLoggerConnection) mock(
            SolarmanLoggerConnection.class);
    private final SolarmanProtocol protocol = (@NonNull SolarmanProtocol) mock(SolarmanProtocol.class);

    private SolarmanRegisterUpdater updater = createUpdater();

    @BeforeEach
    void setUp() throws SolarmanException {
        when(connector.createConnection()).thenReturn(connection);
        when(connection.isConnected()).thenReturn(true);
        configureProtocol(protocol);
        updater = createUpdater();
    }

    private void configureProtocol(SolarmanProtocol protocol) throws SolarmanException {
        Map<Integer, byte[]> device = new HashMap<>();
        when(protocol.readRegisters(any(), anyByte(), anyInt(), anyInt())).thenAnswer(invocation -> {
            int first = invocation.getArgument(2);
            int last = invocation.getArgument(3);
            Map<Integer, byte[]> snapshot = new HashMap<>();
            for (int address = first; address <= last; address++) {
                snapshot.put(address, device.getOrDefault(address, toBytes(0)));
            }
            return snapshot;
        });
        when(protocol.writeRegisters(any(), anyInt(), any())).thenAnswer(invocation -> {
            int first = invocation.getArgument(1);
            byte[] data = invocation.getArgument(2);
            for (int i = 0; i < data.length; i += 2) {
                device.put(first + i / 2, new byte[] { data[i], data[i + 1] });
            }
            return true;
        });
    }

    @ParameterizedTest
    @CsvSource({ "00:00, 0", "00:01, 1", "09:30, 930", "19:59, 1959", "20:00, 2000", "23:59, 2359" })
    void validTimeIsWritten(String time, int expected) throws SolarmanException {
        updater.updateLoggerRegisters(TIME_CHANNEL, new StringType(time));

        byte[] data = new byte[] { (byte) (expected >> 8), (byte) expected };
        verify(protocol).writeRegisters(eq(connection), eq(TIME_REGISTER), eq(data));
    }

    @ParameterizedTest
    @ValueSource(strings = { "24:00", "9:30", "12:60", "1200", "00", "12:00:00", " 12:00" })
    void invalidTimeIsRejected(String time) throws SolarmanException {
        updater.updateLoggerRegisters(TIME_CHANNEL, new StringType(time));

        verify(protocol, never()).writeRegisters(any(), anyInt(), any());
    }

    @ParameterizedTest
    @ValueSource(strings = { "0", "65", "100" })
    void valueWithinValidationIsWritten(String value) throws SolarmanException {
        updater.updateLoggerRegisters(SOC_CHANNEL, new DecimalType(value));

        verify(protocol).writeRegisters(eq(connection), eq(SOC_REGISTER), eq(toBytes(Integer.parseInt(value))));
    }

    @ParameterizedTest
    @ValueSource(strings = { "-5", "-0.5", "100.5", "101", "65536" })
    void valueOutsideValidationIsRejected(String value) throws SolarmanException {
        updater.updateLoggerRegisters(SOC_CHANNEL, new DecimalType(value));

        verify(protocol, never()).writeRegisters(any(), anyInt(), any());
    }

    @ParameterizedTest
    @ValueSource(ints = { 101, -5 })
    void quantityOutsideValidationIsRejected(int value) throws SolarmanException {
        updater.updateLoggerRegisters(SOC_CHANNEL, new QuantityType<>(value, Units.PERCENT));

        verify(protocol, never()).writeRegisters(any(), anyInt(), any());
    }

    @ParameterizedTest
    @CsvSource({ "0, 0", "3000, 300", "12000, 1200" })
    void scaledValueIsValidatedInChannelUnits(int watts, int raw) throws SolarmanException {
        updater.updateLoggerRegisters(POWER_CHANNEL, new DecimalType(watts));

        verify(protocol).writeRegisters(eq(connection), eq(POWER_REGISTER), eq(toBytes(raw)));
    }

    @ParameterizedTest
    @ValueSource(ints = { 12010, 20000 })
    void scaledValueOutsideValidationIsRejected(int watts) throws SolarmanException {
        updater.updateLoggerRegisters(POWER_CHANNEL, new DecimalType(watts));

        verify(protocol, never()).writeRegisters(any(), anyInt(), any());
    }

    @ParameterizedTest
    @ValueSource(strings = { "0", "5000", "65535" })
    void emptyValidationDoesNotLimitValue(String value) throws SolarmanException {
        updater.updateLoggerRegisters(UNBOUNDED_CHANNEL, new DecimalType(value));

        verify(protocol).writeRegisters(eq(connection), eq(UNBOUNDED_REGISTER), eq(toBytes(Integer.parseInt(value))));
    }

    @ParameterizedTest
    @CsvSource({ "Charge disabled, 0", "Grid charge, 1" })
    void lookupKeyWithinValidationIsWritten(String mode, int key) throws SolarmanException {
        updater.updateLoggerRegisters(MODE_CHANNEL, new StringType(mode));

        verify(protocol).writeRegisters(eq(connection), eq(MODE_REGISTER), eq(toBytes(key)));
    }

    @ParameterizedTest
    @ValueSource(strings = { "Generator charge" })
    void lookupKeyOutsideValidationIsRejected(String mode) throws SolarmanException {
        updater.updateLoggerRegisters(MODE_CHANNEL, new StringType(mode));

        verify(protocol, never()).writeRegisters(any(), anyInt(), any());
    }

    @ParameterizedTest
    @CsvSource({ "5000, 0x13880000", "-1000, 0xFC18FFFF", "70000, 0x11700001" })
    void int32IsWrittenLeastSignificantWordFirstForAscendingRegisters(int value, String expected)
            throws SolarmanException {
        updater.updateLoggerRegisters(INT32_LOW_FIRST_CHANNEL, new DecimalType(value));

        verify(protocol).writeRegisters(eq(connection), eq(INT32_REGISTER), eq(hex(expected)));
    }

    @ParameterizedTest
    @CsvSource({ "5000, 0x00001388", "-1000, 0xFFFFFC18", "70000, 0x00011170" })
    void int32IsWrittenMostSignificantWordFirstForDescendingRegisters(int value, String expected)
            throws SolarmanException {
        updater.updateLoggerRegisters(INT32_HIGH_FIRST_CHANNEL, new DecimalType(value));

        verify(protocol).writeRegisters(eq(connection), eq(INT32_REGISTER), eq(hex(expected)));
    }

    @ParameterizedTest
    @ValueSource(ints = { 0, 1 })
    void channelWithNonConsecutiveRegistersIsNotWritable(int value) throws SolarmanException {
        updater.updateLoggerRegisters(GAP_CHANNEL, new DecimalType(value));

        verify(protocol, never()).writeRegisters(any(), anyInt(), any());
    }

    @ParameterizedTest
    @CsvSource(delimiter = ';', value = { "[0x0000,0x1388,0x0000,0x0000,0x0000,0x0000]; 0x000000000000000013880000",
            "0x0000, 0x1388, 0x0000, 0x0000, 0x0000, 0x0000; 0x000000000000000013880000",
            "[0,5000,65535,64536,1,2]; 0x00020001FC18FFFF13880000", "[-1,0,0,0,0,0]; 0x00000000000000000000FFFF" })
    void rawValueIsWrittenInOneRequest(String command, String expected) throws SolarmanException {
        updater.updateLoggerRegisters(RAW_CHANNEL, new StringType(command));

        verify(protocol).writeRegisters(eq(connection), eq(INT32_REGISTER), eq(hex(expected)));
    }

    @ParameterizedTest
    @ValueSource(strings = { "[0x0000,0x1388]", "[0,0,0,0,0,0,0]", "[0,0,0,0,0,x]", "[0,0,0,0,0,0x10000]",
            "[0,0,0,0,0,-32769]", "" })
    void invalidRawValueIsRejected(String command) throws SolarmanException {
        updater.updateLoggerRegisters(RAW_CHANNEL, new StringType(command));

        verify(protocol, never()).writeRegisters(any(), anyInt(), any());
    }

    @ParameterizedTest
    @CsvSource({ "ABCD, 0x41424344", "AB, 0x4142", "ABC, 0x41424300" })
    void stringIsWrittenFromFirstRegisterForAscendingRegisters(String value, String expected) throws SolarmanException {
        updater.updateLoggerRegisters(STRING_ASCENDING_CHANNEL, new StringType(value));

        verify(protocol).writeRegisters(eq(connection), eq(INT32_REGISTER), eq(hex(expected)));
    }

    @ParameterizedTest
    @CsvSource({ "ABCD, 0x1187, 0x43444142", "AB, 0x1188, 0x4142", "ABCDEF, 0x1187, 0x43444142" })
    void stringIsWrittenFromFirstRegisterDownwardsForDescendingRegisters(String value, int register, String expected)
            throws SolarmanException {
        updater.updateLoggerRegisters(STRING_DESCENDING_CHANNEL, new StringType(value));

        verify(protocol).writeRegisters(eq(connection), eq(register), eq(hex(expected)));
    }

    @Test
    void emptyStringIsNotWritten() throws SolarmanException {
        updater.updateLoggerRegisters(STRING_ASCENDING_CHANNEL, new StringType(""));
        updater.updateLoggerRegisters(STRING_DESCENDING_CHANNEL, new StringType(""));

        verify(protocol, never()).writeRegisters(any(), anyInt(), any());
    }

    @ParameterizedTest
    @ValueSource(ints = { 0, 1, -1, 5000, -1000, 50000, -50000, 70000, -70000, 32767, -32768, Integer.MAX_VALUE,
            Integer.MIN_VALUE })
    void int32RoundTrips(int value) throws SolarmanException {
        assertEquals(new DecimalType(value), roundTrip(INT32_LOW_FIRST_CHANNEL, new DecimalType(value)));
        assertEquals(new DecimalType(value), roundTrip(INT32_HIGH_FIRST_CHANNEL, new DecimalType(value)));
    }

    @ParameterizedTest
    @ValueSource(ints = { 0, 1, -1, 1000, -1000, 32767, -32768 })
    void int16RoundTrips(int value) throws SolarmanException {
        assertEquals(new DecimalType(value), roundTrip(INT16_CHANNEL, new DecimalType(value)));
    }

    @ParameterizedTest
    @ValueSource(strings = { "ABCD", "WXYZ" })
    void stringRoundTrips(String value) throws SolarmanException {
        assertEquals(new StringType(value), roundTrip(STRING_ASCENDING_CHANNEL, new StringType(value)));
        assertEquals(new StringType(value), roundTrip(STRING_DESCENDING_CHANNEL, new StringType(value)));
    }

    /**
     * Writes the command, feeds the written registers back to {@link SolarmanChannelUpdater} and returns the state
     * read from them.
     */
    private State roundTrip(ChannelUID channelUID, org.openhab.core.types.Command command) throws SolarmanException {
        final SolarmanProtocol roundTripProtocol = (@NonNull SolarmanProtocol) mock(SolarmanProtocol.class);
        configureProtocol(roundTripProtocol);
        final Map<ParameterItem, ChannelUID> mapping = createMapping();
        new SolarmanRegisterUpdater(mapping, connector, roundTripProtocol).updateLoggerRegisters(channelUID, command);

        final ArgumentCaptor<Integer> register = ArgumentCaptor.forClass(Integer.class);
        final ArgumentCaptor<byte[]> data = ArgumentCaptor.forClass(byte[].class);
        verify(roundTripProtocol).writeRegisters(eq(connection), register.capture(), data.capture());
        final Map<Integer, byte[]> registers = new HashMap<>();
        final byte[] written = data.getValue();
        for (int i = 0; i < written.length / 2; i++) {
            registers.put(register.getValue() + i, new byte[] { written[2 * i], written[2 * i + 1] });
        }
        when(roundTripProtocol.readRegisters(any(), anyByte(), anyInt(), anyInt())).thenReturn(registers);

        final Map<ChannelUID, State> states = new HashMap<>();
        final Map<ParameterItem, ChannelUID> channel = new HashMap<>();
        mapping.forEach((item, uid) -> {
            if (uid.equals(channelUID)) {
                channel.put(item, uid);
            }
        });
        new SolarmanChannelUpdater(states::put).fetchDataFromLogger(List.of(new Request(0x03, 0, 0xFFFF)), connector,
                roundTripProtocol, channel);
        final State state = states.get(channelUID);
        assertEquals(true, state != null, "no state read for " + channelUID);
        return (@NonNull State) state;
    }

    private static byte[] hex(String value) {
        return HexFormat.of().parseHex(value.substring(2));
    }

    private static byte[] toBytes(int value) {
        return new byte[] { (byte) (value >> 8), (byte) value };
    }

    private SolarmanRegisterUpdater createUpdater() {
        return new SolarmanRegisterUpdater(createMapping(), connector, protocol);
    }

    private static Map<ParameterItem, ChannelUID> createMapping() {
        ParameterItem time = createItem("Time 1", 9, TIME_REGISTER, null);
        ParameterItem soc = createItem("SOC 1", 1, SOC_REGISTER, createValidation(0, 100));
        soc.setUom("%");
        // Static channels are built with an empty Validation, which must not restrict writes
        ParameterItem unbounded = createItem("Power", 1, UNBOUNDED_REGISTER, new Validation());
        // Validation is expressed in channel units (W), the register holds W / 10
        ParameterItem power = createItem("Power 1", 1, POWER_REGISTER, createValidation(0, 12000));
        power.setScale(BigDecimal.TEN);
        ParameterItem mode = createItem("Mode 1", 1, MODE_REGISTER, createValidation(0, 1));
        mode.setLookup(List.of(createLookup(0, "Charge disabled"), createLookup(1, "Grid charge"),
                createLookup(2, "Generator charge")));
        ParameterItem int32LowFirst = createItem("Int32 low first", 4, List.of(INT32_REGISTER, INT32_REGISTER + 1),
                null);
        ParameterItem int32HighFirst = createItem("Int32 high first", 4, List.of(INT32_REGISTER + 1, INT32_REGISTER),
                null);
        ParameterItem gap = createItem("Gap", 4, List.of(INT32_REGISTER, INT32_REGISTER + 2), null);
        ParameterItem raw = createItem("Raw", 6, List.of(INT32_REGISTER, INT32_REGISTER + 1, INT32_REGISTER + 2,
                INT32_REGISTER + 3, INT32_REGISTER + 4, INT32_REGISTER + 5), null);
        ParameterItem int16 = createItem("Int16", 2, INT32_REGISTER, null);
        ParameterItem stringAscending = createItem("String ascending", 5, List.of(INT32_REGISTER, INT32_REGISTER + 1),
                null);
        ParameterItem stringDescending = createItem("String descending", 5, List.of(INT32_REGISTER + 1, INT32_REGISTER),
                null);
        final Map<ParameterItem, ChannelUID> mapping = new HashMap<>();
        mapping.put(time, TIME_CHANNEL);
        mapping.put(soc, SOC_CHANNEL);
        mapping.put(unbounded, UNBOUNDED_CHANNEL);
        mapping.put(power, POWER_CHANNEL);
        mapping.put(mode, MODE_CHANNEL);
        mapping.put(int32LowFirst, INT32_LOW_FIRST_CHANNEL);
        mapping.put(int32HighFirst, INT32_HIGH_FIRST_CHANNEL);
        mapping.put(gap, GAP_CHANNEL);
        mapping.put(raw, RAW_CHANNEL);
        mapping.put(int16, INT16_CHANNEL);
        mapping.put(stringAscending, STRING_ASCENDING_CHANNEL);
        mapping.put(stringDescending, STRING_DESCENDING_CHANNEL);
        return mapping;
    }

    private static ParameterItem createItem(String name, int rule, int register, @Nullable Validation validation) {
        return createItem(name, rule, List.of(register), validation);
    }

    private static ParameterItem createItem(String name, int rule, List<Integer> registers,
            @Nullable Validation validation) {
        ParameterItem item = new ParameterItem();
        item.setName(name);
        item.setRule(rule);
        item.setIsReadOnly(false);
        item.setRegisters(registers);
        if (validation != null) {
            item.setValidation(validation);
        }
        return item;
    }

    private static Validation createValidation(int min, int max) {
        Validation validation = new Validation();
        validation.setMin(BigDecimal.valueOf(min));
        validation.setMax(BigDecimal.valueOf(max));
        return validation;
    }

    private static Lookup createLookup(int key, String value) {
        Lookup lookup = new Lookup();
        lookup.setKey(key);
        lookup.setValue(value);
        return lookup;
    }
}

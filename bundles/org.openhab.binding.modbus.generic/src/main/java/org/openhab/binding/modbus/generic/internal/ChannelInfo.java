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

import static org.openhab.binding.modbus.generic.internal.GenericBindingConstants.*;

import java.math.BigDecimal;
import java.util.Locale;
import java.util.Map;

import javax.measure.Unit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.modbus.generic.internal.ValueCodec.BitField;
import org.openhab.binding.modbus.generic.internal.ValueCodec.DataType;
import org.openhab.binding.modbus.generic.internal.ValueCodec.Swap;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.io.transport.modbus.ModbusReadFunctionCode;
import org.openhab.core.thing.Channel;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.type.ChannelTypeUID;
import org.openhab.core.types.util.UnitUtils;

/**
 * Channel configuration after validation and defaulting.
 *
 * @param properties snapshot of the channel configuration, used to retain unchanged channels during a re-plan
 * @param start protocol address, i.e. the configured address minus {@link DeviceConfig#addressing}
 * @param length number of registers, or bits for coils and discrete inputs
 * @param bits the configured part of the value, or null for the whole value
 * @param intervalMs 0 if the channel is not polled
 * @author Robert Danzmayr - Initial contribution
 */
@NonNullByDefault
record ChannelInfo(ChannelUID uid, Kind kind, Map<String, Object> properties, RegisterConfig cfg, String inputType,
        int start, int length, DataType type, Swap swap, @Nullable BitField bits, long intervalMs,
        @Nullable Unit<?> unit, WriteMode writeMode) {

    private static final long MIN_INTERVAL_MS = 10;

    /** The part of the registers that belongs to this channel, or null if it fills them. */
    @Nullable
    BitField ownBits() {
        BitField configured = bits;
        if (configured == null && (type == DataType.INT8 || type == DataType.UINT8)) {
            return new BitField(0, 8);
        }
        return configured;
    }

    enum Kind {
        NUMBER,
        SWITCH,
        CONTACT,
        DIMMER,
        ROLLERSHUTTER,
        STRING;

        static Kind of(@Nullable ChannelTypeUID type) {
            if (type == null || !BINDING_ID.equals(type.getBindingId())) {
                throw new IllegalArgumentException("unsupported channel type " + type);
            }
            try {
                return valueOf(type.getId().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("unsupported channel type " + type, e);
            }
        }
    }

    enum WriteMode {
        NEVER,
        ALWAYS,
        ON_CHANGE,
        /** Like ALWAYS, and the channel never gets a state from the device. */
        ONLY;

        static WriteMode parse(String text) {
            return RegisterConfig.parseOption(WriteMode.class, "write", text);
        }
    }

    /**
     * Validates a channel configuration and fills in the Thing defaults.
     *
     * @throws IllegalArgumentException if the configuration is invalid
     */
    static ChannelInfo resolve(Channel ch, DeviceConfig cfg, @Nullable ChannelInfo previous) {
        Kind kind = Kind.of(ch.getChannelTypeUID());
        Map<String, Object> properties = ch.getConfiguration().getProperties();
        if (previous != null && previous.kind == kind && previous.properties.equals(properties)) {
            return previous;
        }
        RegisterConfig rc = new Configuration(properties).as(RegisterConfig.class);
        Integer address = rc.address;
        if (address == null) {
            throw new IllegalArgumentException("address missing");
        }
        String inputType = rc.inputType.trim().toLowerCase(Locale.ROOT);
        functionCode(inputType);
        int start = address - cfg.addressing;
        if (start < 0) {
            throw new IllegalArgumentException("address below " + cfg.addressing);
        }
        DataType type = DataType.parse(rc.dataType);
        int length = BlockPlanner.isBitType(inputType) ? 1 : ValueCodec.registerCount(type, rc.count);
        String swap = rc.swap;
        BigDecimal interval = rc.scanInterval;
        long intervalMs = millis(interval != null ? interval : cfg.scanInterval);
        if (intervalMs < MIN_INTERVAL_MS && (interval != null ? interval : cfg.scanInterval).signum() != 0) {
            throw new IllegalArgumentException("scanInterval must be 0 or at least 0.01");
        }
        WriteMode writeMode = WriteMode.parse(rc.write);
        Unit<?> unit = null;
        String unitText = rc.unit;
        if (unitText != null && !unitText.isBlank()) {
            unit = UnitUtils.parseUnit(unitText.trim());
            if (unit == null) {
                throw new IllegalArgumentException("unknown unit " + unitText);
            }
        }
        BigDecimal step = rc.step;
        if (step != null && step.signum() <= 0) {
            throw new IllegalArgumentException("step must be above 0");
        }
        BigDecimal min = rc.min;
        BigDecimal max = rc.max;
        if (min != null && max != null && min.compareTo(max) > 0) {
            throw new IllegalArgumentException("min is above max");
        }
        BitField bits = BlockPlanner.isBitType(inputType) ? null
                : bitField(type, "bit", rc.bit, "bitLength", rc.bitLength);
        if (writeMode != WriteMode.NEVER && !"holding".equals(inputType) && !"coil".equals(inputType)) {
            throw new IllegalArgumentException("write needs inputType holding or coil");
        }
        return new ChannelInfo(ch.getUID(), kind, properties, rc, inputType, start, length, type,
                Swap.parse(swap != null && !swap.isBlank() ? swap : cfg.swap), bits,
                writeMode == WriteMode.ONLY ? 0 : intervalMs, unit, writeMode);
    }

    static long millis(BigDecimal seconds) {
        return seconds.movePointRight(3).longValue();
    }

    private static @Nullable BitField bitField(DataType type, String name, @Nullable Integer bit, String lengthName,
            int length) {
        if (bit == null) {
            if (length != 1) {
                throw new IllegalArgumentException(lengthName + " needs " + name);
            }
            return null;
        }
        if (type.addressableBits() == 0) {
            throw new IllegalArgumentException(name + " needs an integer dataType");
        }
        if (bit < 0 || length < 1 || bit > type.addressableBits() - length) {
            throw new IllegalArgumentException(name + " " + bit + " with " + lengthName + " " + length
                    + " is outside of " + type.name().toLowerCase(Locale.ROOT));
        }
        return new BitField(bit, length);
    }

    static ModbusReadFunctionCode functionCode(String inputType) {
        return switch (inputType) {
            case "holding" -> ModbusReadFunctionCode.READ_MULTIPLE_REGISTERS;
            case "input" -> ModbusReadFunctionCode.READ_INPUT_REGISTERS;
            case "coil" -> ModbusReadFunctionCode.READ_COILS;
            case "discrete_input" -> ModbusReadFunctionCode.READ_INPUT_DISCRETES;
            default -> throw new IllegalArgumentException("unknown inputType " + inputType);
        };
    }
}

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

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;
import java.util.Arrays;
import java.util.Objects;

import javax.measure.Unit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.modbus.generic.internal.ChannelInfo.Kind;
import org.openhab.binding.modbus.generic.internal.ValueCodec.BitField;
import org.openhab.binding.modbus.generic.internal.ValueCodec.DataType;
import org.openhab.core.io.transport.modbus.AsyncModbusReadResult;
import org.openhab.core.io.transport.modbus.BitArray;
import org.openhab.core.io.transport.modbus.ModbusRegisterArray;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.OpenClosedType;
import org.openhab.core.library.types.PercentType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.library.types.UpDownType;
import org.openhab.core.types.Command;
import org.openhab.core.types.State;
import org.openhab.core.types.StateDescriptionFragment;
import org.openhab.core.types.StateDescriptionFragmentBuilder;
import org.openhab.core.types.UnDefType;

/**
 * Converts between read results, states and commands of one channel.
 *
 * @author Robert Danzmayr - Initial contribution
 */
@NonNullByDefault
final class ChannelValues {

    private ChannelValues() {
    }

    /**
     * Extracts one channel's value from a read result and converts it into a state.
     *
     * @param blockStart start address of the request, to find the channel's offset in the result
     */
    static State decode(ChannelInfo ci, int blockStart, AsyncModbusReadResult result) {
        RegisterConfig rc = ci.cfg();
        BigDecimal rawValue;
        BitArray coils = result.getBits().orElse(null);
        if (coils != null) {
            rawValue = coils.getBit(ci.start() - blockStart) ? BigDecimal.ONE : BigDecimal.ZERO;
        } else {
            byte[] b = valueBytes(ci, blockStart, result);
            String nan = rc.nanValue;
            if (nan != null && !nan.isBlank() && isNan(b, ci.ownBits(), nan.split(","))) {
                return UnDefType.UNDEF;
            }
            if (ci.type() == DataType.STRING) {
                return new StringType(ValueCodec.decodeString(b));
            }
            BitField bits = ci.bits();
            rawValue = bits != null ? new BigDecimal(ValueCodec.decodeBits(b, bits))
                    : ValueCodec.decodeRaw(b, ci.type());
        }
        BigDecimal value = ValueCodec.scale(rawValue, rc.scale, rc.offset, rc.precision);
        Unit<?> unit = ci.unit();
        return switch (ci.kind()) {
            case SWITCH -> OnOffType.from(rawValue.signum() != 0);
            case CONTACT -> rawValue.signum() != 0 ? OpenClosedType.OPEN : OpenClosedType.CLOSED;
            case DIMMER, ROLLERSHUTTER -> new PercentType(value);
            case STRING -> new StringType(value.toPlainString());
            case NUMBER -> unit != null ? new QuantityType<>(value, unit) : new DecimalType(value);
        };
    }

    /**
     * Compares one value of {@code nanValue} with the part of the registers that the channel uses. A value that does
     * not fit into that part, e.g. {@code 0x8000} for a single bit, is compared with all registers of the channel
     * instead, because devices mark a register that has no value as a whole.
     */
    private static boolean isNan(byte[] b, @Nullable BitField part, String[] nans) {
        for (String nan : nans) {
            if (!nan.isBlank() && isNan(b, part, nan)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isNan(byte[] b, @Nullable BitField part, String nan) {
        BitField whole = new BitField(0, b.length * 8);
        BitField used = part != null ? part : whole;
        BigInteger expected = ValueCodec.parseNan(nan, used.length());
        if (expected.bitLength() > used.length()) {
            used = whole;
            expected = ValueCodec.parseNan(nan, whole.length());
        }
        return ValueCodec.decodeBits(b, used).equals(expected);
    }

    /** Cuts the registers of a channel out of a read result, in big-endian order. */
    static byte[] valueBytes(ChannelInfo ci, int resultStart, AsyncModbusReadResult result) {
        ModbusRegisterArray regs = result.getRegisters()
                .orElseThrow(() -> new IllegalArgumentException("result without registers"));
        int off = ci.start() - resultStart;
        byte[] bytes = regs.getBytes();
        // Arrays.copyOfRange would silently pad the end of a truncated value with zeroes.
        Objects.checkFromIndexSize(off, ci.length(), bytes.length / 2);
        return ValueCodec.applySwap(Arrays.copyOfRange(bytes, off * 2, (off + ci.length()) * 2), ci.swap());
    }

    /** Applies unit conversion and inverse scaling. */
    static BigDecimal toRaw(ChannelInfo ci, Command command) {
        RegisterConfig rc = ci.cfg();
        if (command instanceof OnOffType onOff && ci.kind() != Kind.DIMMER) {
            return onOff == OnOffType.ON ? BigDecimal.ONE : BigDecimal.ZERO;
        }
        return ValueCodec.unscale(commandValue(ci, command), rc.scale, rc.offset);
    }

    /** The value of a command in the unit of the channel, rounded to the step and checked against the limits. */
    static BigDecimal commandValue(ChannelInfo ci, Command command) {
        RegisterConfig rc = ci.cfg();
        BigDecimal value;
        Unit<?> unit = ci.unit();
        if (command instanceof QuantityType<?> quantity) {
            value = (unit != null ? toUnit(quantity, unit) : quantity).toBigDecimal();
        } else if (command instanceof DecimalType decimal) {
            value = decimal.toBigDecimal();
        } else if (command instanceof State state && (command instanceof OnOffType || command instanceof UpDownType)
                && state.as(PercentType.class) instanceof PercentType percent) {
            value = percent.toBigDecimal();
        } else {
            throw new IllegalArgumentException("unsupported command type " + command.getClass().getSimpleName());
        }
        value = roundToStep(rc, value);
        checkLimits(rc, value);
        return value;
    }

    /** Rounds a value to the nearest multiple of {@code step}, counted from {@code min} or 0. */
    static BigDecimal roundToStep(RegisterConfig rc, BigDecimal value) {
        BigDecimal step = rc.step;
        if (step == null) {
            return value;
        }
        BigDecimal base = Objects.requireNonNullElse(rc.min, BigDecimal.ZERO);
        BigDecimal steps = value.subtract(base).divide(step, 0, RoundingMode.HALF_UP);
        return base.add(steps.multiply(step)).stripTrailingZeros();
    }

    /** The limits and step for the UI, or null if the channel has none. */
    static @Nullable StateDescriptionFragment stateDescription(RegisterConfig rc) {
        if (rc.min == null && rc.max == null && rc.step == null) {
            return null;
        }
        StateDescriptionFragmentBuilder builder = StateDescriptionFragmentBuilder.create();
        BigDecimal min = rc.min;
        if (min != null) {
            builder.withMinimum(min);
        }
        BigDecimal max = rc.max;
        if (max != null) {
            builder.withMaximum(max);
        }
        BigDecimal step = rc.step;
        if (step != null) {
            builder.withStep(step);
        }
        return builder.build();
    }

    /** Rejects a value outside {@code min} and {@code max}. */
    static void checkLimits(RegisterConfig rc, BigDecimal value) {
        BigDecimal min = rc.min;
        BigDecimal max = rc.max;
        if (min != null && value.compareTo(min) < 0) {
            throw new IllegalArgumentException(value.toPlainString() + " is below min " + min.toPlainString());
        }
        if (max != null && value.compareTo(max) > 0) {
            throw new IllegalArgumentException(value.toPlainString() + " is above max " + max.toPlainString());
        }
    }

    @SuppressWarnings("rawtypes")
    private static QuantityType<?> toUnit(QuantityType<?> quantity, Unit<?> unit) {
        QuantityType<?> converted = quantity.toUnit((Unit) unit);
        if (converted == null) {
            throw new IllegalArgumentException("unit " + quantity.getUnit() + " is not compatible with " + unit);
        }
        return converted;
    }
}

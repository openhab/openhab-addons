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

import static org.openhab.core.io.transport.modbus.ModbusConstants.MAX_REGISTERS_READ_COUNT;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.core.io.transport.modbus.ModbusBitUtilities;

/**
 * Converts between register contents and values. Reading applies the {@link Swap}, decodes the {@link DataType}
 * and scales with {@code value = raw * scale + offset} (the Home Assistant rule); writing runs the same steps in
 * reverse. Strings, the integer types and float32 are decoded with {@link ModbusBitUtilities} of the core Modbus
 * transport,
 * which has no float16, float64, byte swap or bit fields.
 *
 * @author Robert Danzmayr - Initial contribution
 */
@NonNullByDefault
final class ValueCodec {

    /** Supported data types with the number of registers they occupy (0 = given by {@code count}). */
    enum DataType {
        INT8(1),
        UINT8(1),
        INT16(1),
        UINT16(1),
        INT32(2),
        UINT32(2),
        INT64(4),
        UINT64(4),
        FLOAT16(1),
        FLOAT32(2),
        FLOAT64(4),
        STRING(0);

        final int registers;

        DataType(int registers) {
            this.registers = registers;
        }

        static DataType parse(String text) {
            return RegisterConfig.parseOption(DataType.class, "dataType", text);
        }

        /** Number of bits that can be addressed one by one, 0 for floating point numbers and strings. */
        int addressableBits() {
            return switch (this) {
                case INT8, UINT8 -> 8;
                case INT16, UINT16, INT32, UINT32, INT64, UINT64 -> registers * 16;
                case FLOAT16, FLOAT32, FLOAT64, STRING -> 0;
            };
        }
    }

    /**
     * Neighbouring bits of a value.
     *
     * @param offset lowest bit, 0 = least significant
     */
    record BitField(int offset, int length) {
        BigInteger mask() {
            return BigInteger.ONE.shiftLeft(length).subtract(BigInteger.ONE);
        }
    }

    /**
     * Byte order of a value. Modbus is big-endian per register; devices differ in the order of the registers of
     * multi-register values ({@code word}) and sometimes in the byte order inside a register ({@code byte}).
     */
    enum Swap {
        NONE,
        BYTE,
        WORD,
        WORD_BYTE;

        static Swap parse(@Nullable String text) {
            if (text == null || text.isBlank()) {
                return NONE;
            }
            return RegisterConfig.parseOption(Swap.class, "swap", text);
        }
    }

    private static final BigInteger UINT64_MAX = BigInteger.ONE.shiftLeft(64).subtract(BigInteger.ONE);

    private ValueCodec() {
    }

    /**
     * @param count configured register count, only used for {@link DataType#STRING}
     * @throws IllegalArgumentException if a string has no valid count
     */
    static int registerCount(DataType type, @Nullable Integer count) {
        if (type == DataType.STRING) {
            if (count == null || count < 1) {
                throw new IllegalArgumentException("dataType string needs count");
            }
            if (count > MAX_REGISTERS_READ_COUNT) {
                throw new IllegalArgumentException("count is above " + MAX_REGISTERS_READ_COUNT);
            }
            return count;
        }
        return type.registers;
    }

    /**
     * Converts the received byte order into big-endian order. The operation is its own inverse, so it is also used
     * before writing.
     */
    static byte[] applySwap(byte[] src, Swap swap) {
        byte[] b = src.clone();
        int regs = b.length / 2;
        if (swap == Swap.WORD || swap == Swap.WORD_BYTE) {
            byte[] r = new byte[b.length];
            for (int i = 0; i < regs; i++) {
                System.arraycopy(b, 2 * (regs - 1 - i), r, 2 * i, 2);
            }
            b = r;
        }
        if (swap == Swap.BYTE || swap == Swap.WORD_BYTE) {
            ByteBuffer buffer = ByteBuffer.wrap(b);
            for (int i = 0; i < regs; i++) {
                buffer.putShort(2 * i, Short.reverseBytes(buffer.getShort(2 * i)));
            }
        }
        return b;
    }

    static BigInteger rawUnsigned(byte[] valueBytes) {
        return new BigInteger(1, valueBytes);
    }

    /**
     * Parses {@code nanValue} into the unsigned bit pattern of a value of the given size, so that {@code 0x8000},
     * {@code 32768} and {@code -32768} denote the same 16-bit pattern.
     *
     * @param bits size of the value in bits
     */
    static BigInteger parseNan(String nan, int bits) {
        String s = nan.trim().toLowerCase(Locale.ROOT);
        BigInteger v = s.startsWith("0x") || s.startsWith("-0x") ? new BigInteger(s.replace("0x", ""), 16)
                : new BigInteger(s);
        if (v.signum() < 0) {
            v = v.add(BigInteger.ONE.shiftLeft(bits));
        }
        return v;
    }

    /**
     * Decodes a numeric raw value (before scaling) from big-endian bytes.
     *
     * @throws ArithmeticException for floating point NaN or infinity
     */
    static BigDecimal decodeRaw(byte[] b, DataType type) {
        return switch (type) {
            // 8-bit types use the low byte of the register
            case INT8 -> BigDecimal.valueOf(ModbusBitUtilities.extractSInt8(b, 1));
            case UINT8 -> BigDecimal.valueOf(ModbusBitUtilities.extractUInt8(b, 1));
            case INT16 -> BigDecimal.valueOf(ModbusBitUtilities.extractSInt16(b, 0));
            case UINT16 -> BigDecimal.valueOf(ModbusBitUtilities.extractUInt16(b, 0));
            case INT32 -> BigDecimal.valueOf(ModbusBitUtilities.extractSInt32(b, 0));
            case UINT32 -> BigDecimal.valueOf(ModbusBitUtilities.extractUInt32(b, 0));
            case INT64 -> BigDecimal.valueOf(ModbusBitUtilities.extractSInt64(b, 0));
            case UINT64 -> new BigDecimal(ModbusBitUtilities.extractUInt64(b, 0));
            // not in ModbusBitUtilities
            case FLOAT16 -> finite(Float.float16ToFloat(ByteBuffer.wrap(b).getShort()));
            case FLOAT32 -> finite(ModbusBitUtilities.extractFloat32(b, 0));
            case FLOAT64 -> finite(ByteBuffer.wrap(b).getDouble());
            case STRING -> throw new IllegalArgumentException("string is not numeric");
        };
    }

    private static BigDecimal finite(float f) {
        if (!Float.isFinite(f)) {
            throw new ArithmeticException("not a finite number");
        }
        return new BigDecimal(Float.toString(f));
    }

    private static BigDecimal finite(double d) {
        if (!Double.isFinite(d)) {
            throw new ArithmeticException("not a finite number");
        }
        return BigDecimal.valueOf(d);
    }

    /** Decodes ASCII text up to the first NUL byte and strips trailing spaces. */
    static String decodeString(byte[] b) {
        String text = ModbusBitUtilities.extractStringFromBytes(b, 0, b.length, StandardCharsets.US_ASCII);
        int end = text.length();
        while (end > 0 && text.charAt(end - 1) == ' ') {
            end--;
        }
        return text.substring(0, end);
    }

    /**
     * Applies {@code raw * scale + offset}. Without precision, trailing zeros are removed so that 225 * 0.1 yields
     * 22.5 and not 22.50.
     */
    static BigDecimal scale(BigDecimal raw, BigDecimal scale, BigDecimal offset, @Nullable Integer precision) {
        BigDecimal v = raw.multiply(scale).add(offset);
        if (precision != null) {
            return v.setScale(precision, RoundingMode.HALF_UP);
        }
        v = v.stripTrailingZeros();
        return v.scale() < 0 ? v.setScale(0) : v;
    }

    /** Inverse of {@link #scale} for writing. */
    static BigDecimal unscale(BigDecimal value, BigDecimal scale, BigDecimal offset) {
        return value.subtract(offset).divide(scale, 10, RoundingMode.HALF_UP);
    }

    /**
     * Encodes a raw value into big-endian register bytes (before swap).
     *
     * @throws IllegalArgumentException if the value does not fit the data type
     */
    static byte[] encodeRaw(BigDecimal raw, DataType type) {
        ByteBuffer bb = ByteBuffer.allocate(type.registers * 2);
        switch (type) {
            case INT8 -> bb.putShort(checkRange(raw, -128, 127).shortValue());
            case UINT8 -> bb.putShort(checkRange(raw, 0, 255).shortValue());
            case INT16 -> bb.putShort(checkRange(raw, Short.MIN_VALUE, Short.MAX_VALUE).shortValue());
            case UINT16 -> bb.putShort((short) checkRange(raw, 0, 0xffff).intValue());
            case INT32 -> bb.putInt(checkRange(raw, Integer.MIN_VALUE, Integer.MAX_VALUE).intValue());
            case UINT32 -> bb.putInt((int) checkRange(raw, 0, 0xffffffffL).longValue());
            case INT64 -> bb.putLong(checkRange(raw, Long.MIN_VALUE, Long.MAX_VALUE).longValue());
            case UINT64 -> bb.putLong(checkRange(raw, BigInteger.ZERO, UINT64_MAX).longValue());
            case FLOAT16 -> bb.putShort(Float.floatToFloat16(raw.floatValue()));
            case FLOAT32 -> bb.putFloat(raw.floatValue());
            case FLOAT64 -> bb.putDouble(raw.doubleValue());
            case STRING -> throw new IllegalArgumentException("writing strings is not supported");
        }
        return bb.array();
    }

    /** Extracts a bit field as an unsigned number from big-endian bytes. */
    static BigInteger decodeBits(byte[] b, BitField bits) {
        return rawUnsigned(b).shiftRight(bits.offset()).and(bits.mask());
    }

    /**
     * Converts a raw value into the content of a bit field.
     *
     * @throws IllegalArgumentException if the value does not fit
     */
    static BigInteger encodeBits(BigDecimal raw, BitField bits) {
        return checkRange(raw, BigInteger.ZERO, bits.mask());
    }

    /** Replaces a bit field in big-endian bytes and keeps all other bits. */
    static byte[] replaceBits(byte[] b, BitField bits, BigInteger content) {
        BigInteger mask = bits.mask().shiftLeft(bits.offset());
        BigInteger updated = rawUnsigned(b).andNot(mask).or(content.shiftLeft(bits.offset()).and(mask));
        byte[] result = new byte[b.length];
        for (int i = 0; i < b.length; i++) {
            result[i] = updated.shiftRight(8 * (b.length - 1 - i)).byteValue();
        }
        return result;
    }

    private static BigInteger checkRange(BigDecimal raw, long min, long max) {
        return checkRange(raw, BigInteger.valueOf(min), BigInteger.valueOf(max));
    }

    private static BigInteger checkRange(BigDecimal raw, BigInteger min, BigInteger max) {
        BigInteger r = raw.setScale(0, RoundingMode.HALF_UP).toBigInteger();
        if (r.compareTo(min) < 0 || r.compareTo(max) > 0) {
            throw new IllegalArgumentException("value " + r + " outside " + min + ".." + max);
        }
        return r;
    }

    /** Converts big-endian bytes into 16-bit register values. */
    static int[] toRegisters(byte[] b) {
        int[] r = new int[b.length / 2];
        for (int i = 0; i < r.length; i++) {
            r[i] = ((b[2 * i] & 0xff) << 8) | (b[2 * i + 1] & 0xff);
        }
        return r;
    }
}

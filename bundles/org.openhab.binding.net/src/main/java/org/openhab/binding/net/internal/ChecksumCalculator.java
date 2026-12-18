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
package org.openhab.binding.net.internal;

import java.util.Locale;
import java.util.zip.Adler32;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * Pure-Java checksum and CRC calculator supporting common embedded/network checksums (SUM, LRC, XOR, Fletcher-16,
 * Adler-32) and standard or custom Rocksoft-parameterized CRCs (8/16/32-bit).
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
public class ChecksumCalculator {

    private enum Kind {
        CRC,
        SUM_8,
        SUM_16,
        LRC_8,
        ONES_COMP_8,
        XOR_8,
        FLETCHER_16,
        ADLER_32
    }

    private record CrcParams(int width, long poly, long init, boolean refIn, boolean refOut, long xorOut) {
    }

    private final Kind kind;
    private final int byteLength;
    private final CrcParams crcParams;

    public ChecksumCalculator(String algorithm) {
        String spec = algorithm.trim();
        String upper = spec.toUpperCase(Locale.ROOT);
        if (upper.isEmpty()) {
            throw new IllegalArgumentException("Checksum algorithm must not be blank");
        }

        if (upper.startsWith("CUSTOM:")) {
            this.kind = Kind.CRC;
            this.crcParams = parseCustomCrc(spec.substring("CUSTOM:".length()));
            this.byteLength = crcParams.width() / 8;
            return;
        }

        switch (upper) {
            case "SUM-8":
                this.kind = Kind.SUM_8;
                this.byteLength = 1;
                this.crcParams = new CrcParams(8, 0, 0, false, false, 0);
                break;
            case "SUM-16":
                this.kind = Kind.SUM_16;
                this.byteLength = 2;
                this.crcParams = new CrcParams(16, 0, 0, false, false, 0);
                break;
            case "LRC-8":
                this.kind = Kind.LRC_8;
                this.byteLength = 1;
                this.crcParams = new CrcParams(8, 0, 0, false, false, 0);
                break;
            case "ONES-COMP-8":
                this.kind = Kind.ONES_COMP_8;
                this.byteLength = 1;
                this.crcParams = new CrcParams(8, 0, 0, false, false, 0);
                break;
            case "XOR-8":
                this.kind = Kind.XOR_8;
                this.byteLength = 1;
                this.crcParams = new CrcParams(8, 0, 0, false, false, 0);
                break;
            case "FLETCHER-16":
                this.kind = Kind.FLETCHER_16;
                this.byteLength = 2;
                this.crcParams = new CrcParams(16, 0, 0, false, false, 0);
                break;
            case "ADLER-32":
                this.kind = Kind.ADLER_32;
                this.byteLength = 4;
                this.crcParams = new CrcParams(32, 0, 0, false, false, 0);
                break;
            case "CRC-8":
            case "CRC-8/SMBUS":
                this.kind = Kind.CRC;
                this.byteLength = 1;
                this.crcParams = new CrcParams(8, 0x07, 0x00, false, false, 0x00);
                break;
            case "CRC-8/MAXIM":
                this.kind = Kind.CRC;
                this.byteLength = 1;
                this.crcParams = new CrcParams(8, 0x31, 0x00, true, true, 0x00);
                break;
            case "CRC-16/MODBUS":
                this.kind = Kind.CRC;
                this.byteLength = 2;
                this.crcParams = new CrcParams(16, 0x8005, 0xFFFF, true, true, 0x0000);
                break;
            case "CRC-16/CCITT-FALSE":
                this.kind = Kind.CRC;
                this.byteLength = 2;
                this.crcParams = new CrcParams(16, 0x1021, 0xFFFF, false, false, 0x0000);
                break;
            case "CRC-16/XMODEM":
                this.kind = Kind.CRC;
                this.byteLength = 2;
                this.crcParams = new CrcParams(16, 0x1021, 0x0000, false, false, 0x0000);
                break;
            case "CRC-16/ARC":
            case "CRC-16/IBM":
                this.kind = Kind.CRC;
                this.byteLength = 2;
                this.crcParams = new CrcParams(16, 0x8005, 0x0000, true, true, 0x0000);
                break;
            case "CRC-16/KERMIT":
                this.kind = Kind.CRC;
                this.byteLength = 2;
                this.crcParams = new CrcParams(16, 0x1021, 0x0000, true, true, 0x0000);
                break;
            case "CRC-16/X25":
                this.kind = Kind.CRC;
                this.byteLength = 2;
                this.crcParams = new CrcParams(16, 0x1021, 0xFFFF, true, true, 0xFFFF);
                break;
            case "CRC-32":
            case "CRC-32/ISO-HDLC":
                this.kind = Kind.CRC;
                this.byteLength = 4;
                this.crcParams = new CrcParams(32, 0x04C11DB7L, 0xFFFFFFFFL, true, true, 0xFFFFFFFFL);
                break;
            default:
                throw new IllegalArgumentException("Unsupported checksum algorithm '" + algorithm + "'");
        }
    }

    public int getByteLength() {
        return byteLength;
    }

    public long calculate(byte[] data) {
        return calculate(data, 0, data.length);
    }

    public long calculate(byte[] data, int offset, int length) {
        if (offset < 0 || length < 0 || offset + length > data.length) {
            throw new IllegalArgumentException("Invalid slice: offset=" + offset + ", length=" + length);
        }
        return switch (kind) {
            case SUM_8 -> sum(data, offset, length) & 0xFFL;
            case SUM_16 -> sum(data, offset, length) & 0xFFFFL;
            case LRC_8 -> (-sum(data, offset, length)) & 0xFFL;
            case ONES_COMP_8 -> (~sum(data, offset, length)) & 0xFFL;
            case XOR_8 -> xor(data, offset, length);
            case FLETCHER_16 -> fletcher16(data, offset, length);
            case ADLER_32 -> adler32(data, offset, length);
            case CRC -> computeCrc(data, offset, length, crcParams);
        };
    }

    /**
     * Verifies a frame's embedded checksum.
     *
     * @param frame raw frame bytes
     * @param startOffset index of first byte included in the checksum calculation
     * @param checksumOffset index of embedded checksum bytes, or {@code < 0} for the end of the frame
     * @param littleEndian {@code true} if multi-byte checksum is stored little-endian
     * @return {@code true} if the computed checksum matches the embedded checksum
     */
    public boolean verify(byte[] frame, int startOffset, int checksumOffset, boolean littleEndian) {
        int pos = checksumOffset < 0 ? frame.length - byteLength : checksumOffset;
        if (startOffset < 0 || pos < startOffset || pos + byteLength > frame.length) {
            return false;
        }
        long computed = calculate(frame, startOffset, pos - startOffset);
        long expected = readUnsigned(frame, pos, byteLength, littleEndian);
        return computed == expected;
    }

    private static long sum(byte[] data, int offset, int length) {
        long s = 0;
        for (int i = offset; i < offset + length; i++) {
            s += data[i] & 0xFF;
        }
        return s;
    }

    private static long xor(byte[] data, int offset, int length) {
        int x = 0;
        for (int i = offset; i < offset + length; i++) {
            x ^= data[i] & 0xFF;
        }
        return x & 0xFFL;
    }

    private static long fletcher16(byte[] data, int offset, int length) {
        int sum1 = 0;
        int sum2 = 0;
        for (int i = offset; i < offset + length; i++) {
            sum1 = (sum1 + (data[i] & 0xFF)) % 255;
            sum2 = (sum2 + sum1) % 255;
        }
        return ((long) sum2 << 8) | sum1;
    }

    private static long adler32(byte[] data, int offset, int length) {
        Adler32 adler = new Adler32();
        adler.update(data, offset, length);
        return adler.getValue();
    }

    private static long computeCrc(byte[] data, int offset, int length, CrcParams p) {
        int width = p.width();
        long mask = (1L << width) - 1L;
        long topBit = 1L << (width - 1);
        long crc = p.init() & mask;

        for (int i = offset; i < offset + length; i++) {
            long b = data[i] & 0xFFL;
            if (p.refIn()) {
                b = reflect(b, 8);
            }
            crc ^= b << (width - 8);
            for (int bit = 0; bit < 8; bit++) {
                if ((crc & topBit) != 0) {
                    crc = ((crc << 1) ^ p.poly()) & mask;
                } else {
                    crc = (crc << 1) & mask;
                }
            }
        }

        if (p.refOut()) {
            crc = reflect(crc, width);
        }
        return (crc ^ p.xorOut()) & mask;
    }

    private static long reflect(long value, int bits) {
        long result = 0;
        for (int i = 0; i < bits; i++) {
            if ((value & (1L << i)) != 0) {
                result |= 1L << (bits - 1 - i);
            }
        }
        return result;
    }

    private static long readUnsigned(byte[] data, int offset, int length, boolean littleEndian) {
        long val = 0;
        if (littleEndian) {
            for (int i = length - 1; i >= 0; i--) {
                val = (val << 8) | (data[offset + i] & 0xFFL);
            }
        } else {
            for (int i = 0; i < length; i++) {
                val = (val << 8) | (data[offset + i] & 0xFFL);
            }
        }
        return val;
    }

    private static CrcParams parseCustomCrc(String spec) {
        String[] parts = spec.split(",");
        if (parts.length != 6) {
            throw new IllegalArgumentException("CUSTOM CRC format must be CUSTOM:width,poly,init,refIn,refOut,xorOut");
        }
        int width = Integer.parseInt(parts[0].trim());
        if (width != 8 && width != 16 && width != 32) {
            throw new IllegalArgumentException("CUSTOM CRC width must be 8, 16, or 32");
        }
        long poly = parseNumber(parts[1]);
        long init = parseNumber(parts[2]);
        boolean refIn = Boolean.parseBoolean(parts[3].trim());
        boolean refOut = Boolean.parseBoolean(parts[4].trim());
        long xorOut = parseNumber(parts[5]);
        return new CrcParams(width, poly, init, refIn, refOut, xorOut);
    }

    private static long parseNumber(String token) {
        String t = token.trim();
        if (t.startsWith("0x") || t.startsWith("0X")) {
            return Long.parseUnsignedLong(t.substring(2), 16);
        }
        return Long.parseUnsignedLong(t);
    }
}

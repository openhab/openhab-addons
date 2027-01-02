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

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.charset.StandardCharsets;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.core.util.HexUtils;

/**
 * Unit tests for {@link ChecksumCalculator} verified against standard CRC and checksum test vectors.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
class ChecksumCalculatorTest {

    private static final byte[] CHECK_BYTES = "123456789".getBytes(StandardCharsets.US_ASCII);

    @Test
    void standardCrcTestVectors() {
        assertThat(new ChecksumCalculator("CRC-8").calculate(CHECK_BYTES), is(0xF4L));
        assertThat(new ChecksumCalculator("CRC-8/MAXIM").calculate(CHECK_BYTES), is(0xA1L));
        assertThat(new ChecksumCalculator("CRC-16/MODBUS").calculate(CHECK_BYTES), is(0x4B37L));
        assertThat(new ChecksumCalculator("CRC-16/CCITT-FALSE").calculate(CHECK_BYTES), is(0x29B1L));
        assertThat(new ChecksumCalculator("CRC-16/XMODEM").calculate(CHECK_BYTES), is(0x31C3L));
        assertThat(new ChecksumCalculator("CRC-16/ARC").calculate(CHECK_BYTES), is(0xBB3DL));
        assertThat(new ChecksumCalculator("CRC-16/KERMIT").calculate(CHECK_BYTES), is(0x2189L));
        assertThat(new ChecksumCalculator("CRC-16/X25").calculate(CHECK_BYTES), is(0x906EL));
        assertThat(new ChecksumCalculator("CRC-32").calculate(CHECK_BYTES), is(0xCBF43926L));
    }

    @Test
    void customCrcMatchesModbusVector() {
        ChecksumCalculator custom = new ChecksumCalculator("CUSTOM:16,0x8005,0xFFFF,true,true,0x0000");
        assertThat(custom.calculate(CHECK_BYTES), is(0x4B37L));
    }

    @Test
    void nonCrcChecksums() {
        byte[] sample = new byte[] { 0x01, 0x02, 0x03, 0x04 };
        assertThat(new ChecksumCalculator("SUM-8").calculate(sample), is(0x0AL));
        assertThat(new ChecksumCalculator("SUM-16").calculate(sample), is(0x000AL));
        assertThat(new ChecksumCalculator("LRC-8").calculate(sample), is(0xF6L));
        assertThat(new ChecksumCalculator("ONES-COMP-8").calculate(sample), is(0xF5L));
        assertThat(new ChecksumCalculator("XOR-8").calculate(sample), is(0x04L));
        assertThat(new ChecksumCalculator("FLETCHER-16").calculate("abcde".getBytes(StandardCharsets.US_ASCII)),
                is(0xC8F0L));
        assertThat(new ChecksumCalculator("ADLER-32").calculate("Wikipedia".getBytes(StandardCharsets.US_ASCII)),
                is(0x11E60398L));
    }

    @Test
    void verifiesFramesWithOffsetsAndEndianness() {
        // Header AA55 + "123456789" + CRC-16/MODBUS little-endian (37 4B)
        byte[] modbusFrame = HexUtils.hexToBytes("AA55313233343536373839374B");
        ChecksumCalculator modbus = new ChecksumCalculator("CRC-16/MODBUS");
        assertThat(modbus.verify(modbusFrame, 2, -1, true), is(true));
        assertThat(modbus.verify(modbusFrame, 2, -1, false), is(false));

        // Corrupt a payload byte -> fails
        modbusFrame[4] ^= 0x01;
        assertThat(modbus.verify(modbusFrame, 2, -1, true), is(false));
    }

    @Test
    void rejectsUnknownAlgorithm() {
        assertThrows(IllegalArgumentException.class, () -> new ChecksumCalculator("NO-SUCH-ALGO"));
    }
}

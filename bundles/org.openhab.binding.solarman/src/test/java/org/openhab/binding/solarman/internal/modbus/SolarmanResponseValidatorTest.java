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
package org.openhab.binding.solarman.internal.modbus;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.solarman.internal.modbus.exception.SolarmanProtocolException;

/**
 * Tests write acknowledgements and strict envelope validation with generated protocol responses.
 *
 * @author Ricardo Costa - Initial contribution
 */
@NonNullByDefault
class SolarmanResponseValidatorTest {
    @Test
    void rejectsWrongSlaveFunctionAddressCountAndCrc() throws Exception {
        byte[] valid = crc(new byte[] { 1, 16, 1, 18, 0, 1 });
        SolarmanResponseValidator.validateWrite(valid, 274, 1, true);
        assertThrows(SolarmanProtocolException.class,
                () -> SolarmanResponseValidator.validateWrite(valid, 275, 1, true));
        assertThrows(SolarmanProtocolException.class,
                () -> SolarmanResponseValidator.validateWrite(valid, 274, 2, true));
        assertThrows(SolarmanProtocolException.class,
                () -> SolarmanResponseValidator.validateWrite(crc(new byte[] { 2, 16, 1, 18, 0, 1 }), 274, 1, true));
        assertThrows(SolarmanProtocolException.class,
                () -> SolarmanResponseValidator.validateWrite(crc(new byte[] { 1, 3, 1, 18, 0, 1 }), 274, 1, true));
        valid[6] ^= 1;
        assertThrows(SolarmanProtocolException.class,
                () -> SolarmanResponseValidator.validateWrite(valid, 274, 1, true));
        assertThrows(SolarmanProtocolException.class,
                () -> SolarmanResponseValidator.validateWrite(new byte[] { 1, (byte) 0x90, 2 }, 274, 1, true));
        assertThrows(IllegalArgumentException.class,
                () -> SolarmanResponseValidator.validateWriteRequest(65535, new byte[4]));
        assertThrows(IllegalArgumentException.class,
                () -> SolarmanResponseValidator.validateWriteRequest(0, new byte[1]));
    }

    private static byte[] crc(byte[] data) {
        return ByteBuffer.allocate(data.length + 2).put(data).order(ByteOrder.LITTLE_ENDIAN)
                .putShort((short) CRC16Modbus.calculate(data)).array();
    }
}

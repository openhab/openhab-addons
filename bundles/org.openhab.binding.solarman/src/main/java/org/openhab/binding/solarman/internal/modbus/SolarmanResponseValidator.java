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

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.solarman.internal.modbus.exception.SolarmanProtocolException;

/**
 * Validates transaction identity and Modbus acknowledgements before accepting device data.
 *
 * @author Ricardo Costa - Initial contribution
 */
@NonNullByDefault
public final class SolarmanResponseValidator {
    private SolarmanResponseValidator() {
    }

    public static void validateWrite(byte[] frame, int start, int count, boolean crcRequired)
            throws SolarmanProtocolException {
        validateFunction(frame, 16, 1);
        if (frame.length < 6 || Short.toUnsignedInt(ByteBuffer.wrap(frame, 2, 2).getShort()) != start
                || Short.toUnsignedInt(ByteBuffer.wrap(frame, 4, 2).getShort()) != count) {
            throw new SolarmanProtocolException("Write acknowledgement address or count does not match the request");
        }
        validateCrc(frame, 6, crcRequired);
    }

    private static void validateFunction(byte[] frame, int function, int slaveId) throws SolarmanProtocolException {
        if (frame.length < 3 || Byte.toUnsignedInt(frame[0]) != slaveId) {
            throw new SolarmanProtocolException("Invalid Modbus slave or truncated response");
        }
        if (Byte.toUnsignedInt(frame[1]) == (function | 128)) {
            throw new SolarmanProtocolException("Modbus exception response: " + Byte.toUnsignedInt(frame[2]));
        }
        if (Byte.toUnsignedInt(frame[1]) != function) {
            throw new SolarmanProtocolException("Unexpected Modbus response function");
        }
    }

    private static void validateCrc(byte[] frame, int dataLength, boolean required) throws SolarmanProtocolException {
        if (!required && frame.length == dataLength) {
            return;
        }
        if (frame.length < dataLength + 2) {
            throw new SolarmanProtocolException("Response CRC is missing");
        }
        int received = Short
                .toUnsignedInt(ByteBuffer.wrap(frame, dataLength, 2).order(ByteOrder.LITTLE_ENDIAN).getShort());
        if (received != CRC16Modbus.calculate(Arrays.copyOf(frame, dataLength))) {
            throw new SolarmanProtocolException("Invalid Modbus response CRC");
        }
        // Some V5 firmware appends zero padding inside the envelope after the RTU CRC.
        for (int i = dataLength + 2; i < frame.length; i++) {
            if (frame[i] != 0) {
                throw new SolarmanProtocolException("Unexpected data after the Modbus response CRC");
            }
        }
    }

    public static void validateWriteRequest(int start, byte[] data) {
        if (start < 0 || start > 65535 || data.length == 0 || data.length % 2 != 0 || data.length > 246
                || start + data.length / 2 > 65536) {
            throw new IllegalArgumentException("Invalid Modbus write range or payload size");
        }
    }
}

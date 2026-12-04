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
package org.openhab.binding.nibeheatpump.internal.protocol;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.ByteBuffer;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for {@link NibeHeatPumpProtocolStates} checksum validation and 0x5C/0xC5 escape handling.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
class NibeHeatPumpProtocolStatesTest {

    private static class TestContext implements NibeHeatPumpProtocolContext {
        final ByteBuffer rxBuffer;
        final ByteBuffer msgBuffer = ByteBuffer.allocate(128);
        NibeHeatPumpProtocolStates state = NibeHeatPumpProtocolStates.WAIT_START;
        int ackCount;
        int nakCount;
        byte @Nullable [] received;

        TestContext(byte[] frame) {
            this.rxBuffer = ByteBuffer.wrap(frame);
        }

        void runToCompletion() {
            while (state.process(this)) {
                // Step state machine until rxBuffer is drained and terminal state completes
            }
        }

        @Override
        public ByteBuffer buffer() {
            return rxBuffer;
        }

        @Override
        public ByteBuffer msg() {
            return msgBuffer;
        }

        @Override
        public NibeHeatPumpProtocolStates state() {
            return state;
        }

        @Override
        public void state(@Nullable NibeHeatPumpProtocolStates state) {
            if (state != null) {
                this.state = state;
            }
        }

        @Override
        public void sendAck() {
            ackCount++;
        }

        @Override
        public void sendNak() {
            nakCount++;
        }

        @Override
        public void sendWriteMsg() {
        }

        @Override
        public void sendReadMsg() {
        }

        @Override
        public void msgReceived(byte @Nullable [] data) {
            received = data;
        }
    }

    @Test
    void acceptsValidNormalChecksum() {
        // XOR of bytes [1..4]: 0x00 ^ 0x20 ^ 0x68 ^ 0x00 = 0x48
        byte[] frame = new byte[] { 0x5C, 0x00, 0x20, 0x68, 0x00, 0x48 };
        TestContext ctx = new TestContext(frame);
        ctx.runToCompletion();

        assertEquals(1, ctx.ackCount);
        assertEquals(0, ctx.nakCount);
        assertArrayEquals(frame, ctx.received);
    }

    @Test
    void acceptsValidEscapedChecksum0x5CAs0xC5() {
        // XOR of bytes [1..4]: 0x00 ^ 0x20 ^ 0x7C ^ 0x00 = 0x5C -> escaped as 0xC5
        byte[] frame = new byte[] { 0x5C, 0x00, 0x20, 0x7C, 0x00, (byte) 0xC5 };
        TestContext ctx = new TestContext(frame);
        ctx.runToCompletion();

        assertEquals(1, ctx.ackCount);
        assertEquals(0, ctx.nakCount);
        assertArrayEquals(frame, ctx.received);
    }

    @Test
    void rejectsWhenCalculatedChecksumIs0x5CButReceivedIsNot0xC5() {
        // XOR = 0x5C, but received checksum is 0xAB -> must NAK
        byte[] frame = new byte[] { 0x5C, 0x00, 0x20, 0x7C, 0x00, (byte) 0xAB };
        TestContext ctx = new TestContext(frame);
        ctx.runToCompletion();

        assertEquals(0, ctx.ackCount);
        assertEquals(1, ctx.nakCount);
        assertNull(ctx.received);
    }

    @Test
    void rejectsWhenReceivedChecksumIs0xC5ButCalculatedIsNot0x5C() {
        // XOR = 0x48, but received checksum is 0xC5 -> must NAK
        byte[] frame = new byte[] { 0x5C, 0x00, 0x20, 0x68, 0x00, (byte) 0xC5 };
        TestContext ctx = new TestContext(frame);
        ctx.runToCompletion();

        assertEquals(0, ctx.ackCount);
        assertEquals(1, ctx.nakCount);
        assertNull(ctx.received);
    }

    @Test
    void rejectsMismatchedNonEscapeChecksum() {
        // XOR = 0x48, received = 0xCD -> must NAK
        byte[] frame = new byte[] { 0x5C, 0x00, 0x20, 0x68, 0x00, (byte) 0xCD };
        TestContext ctx = new TestContext(frame);
        ctx.runToCompletion();

        assertEquals(0, ctx.ackCount);
        assertEquals(1, ctx.nakCount);
        assertNull(ctx.received);
    }
}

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
package org.openhab.binding.nadavr.internal.connector;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.*;

import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;

/**
 * Tests for {@link NadMsgReaderThread}.
 *
 * @author Dave J Schoepel - Initial contribution
 */
@NonNullByDefault
class NadMsgReaderThreadTest {

    private static final long JOIN_TIMEOUT_MS = 2000;

    /** Returns the scripted reads in order, then -1 (end of stream) or 0 (read timeout) forever. */
    private static class FakeConnector extends NadConnector {
        private final Deque<byte[]> reads = new ArrayDeque<>();
        private final boolean endOfStream;
        final List<byte[]> messages = new CopyOnWriteArrayList<>();

        FakeConnector(boolean endOfStream, String... reads) {
            super("test-reader");
            this.endOfStream = endOfStream;
            for (String read : reads) {
                this.reads.add(read.getBytes(StandardCharsets.US_ASCII));
            }
        }

        @Override
        protected synchronized int readInput(byte[] dataBuffer) {
            if (reads.isEmpty()) {
                return endOfStream ? -1 : 0;
            }
            byte[] next = reads.removeFirst();
            // Like a socket, return no more than fits; the rest comes with the next read
            int length = Math.min(next.length, dataBuffer.length);
            System.arraycopy(next, 0, dataBuffer, 0, length);
            if (length < next.length) {
                reads.addFirst(Arrays.copyOfRange(next, length, next.length));
            }
            return length;
        }

        @Override
        public void handleIncomingMessage(byte[] incomingMessage) {
            messages.add(incomingMessage);
        }

        @Override
        public void open() {
        }

        @Override
        public void close() {
        }

        @Override
        public String getConnectionName() {
            return "test:23";
        }

        List<String> texts() {
            return messages.stream().map(m -> m == READ_ERROR ? "READ_ERROR" : new String(m, StandardCharsets.US_ASCII))
                    .toList();
        }
    }

    @Test
    void endOfStreamReportsReadErrorOnceAndStops() throws InterruptedException {
        FakeConnector connector = new FakeConnector(true, "Main.Power=On\r");
        NadMsgReaderThread reader = new NadMsgReaderThread(connector, "test-reader");
        reader.start();
        reader.join(JOIN_TIMEOUT_MS);

        assertThat(reader.isAlive(), is(false));
        assertThat(connector.texts(), contains("Main.Power=On\r", "READ_ERROR"));
    }

    @Test
    void messagesSplitAcrossReadsAreJoined() throws InterruptedException {
        FakeConnector connector = new FakeConnector(true, "Main.Power=On\rMain.Vo", "lume=-20\n");
        NadMsgReaderThread reader = new NadMsgReaderThread(connector, "test-reader");
        reader.start();
        reader.join(JOIN_TIMEOUT_MS);

        assertThat(connector.texts(), contains("Main.Power=On\r", "Main.Volume=-20\n", "READ_ERROR"));
    }

    @Test
    void crLfLineEndingGivesOneMessage() throws InterruptedException {
        FakeConnector connector = new FakeConnector(true, "Main.Power=Off\r\nZone2.Power=Off\r", "\n");
        NadMsgReaderThread reader = new NadMsgReaderThread(connector, "test-reader");
        reader.start();
        reader.join(JOIN_TIMEOUT_MS);

        assertThat(connector.texts(), contains("Main.Power=Off\r", "Zone2.Power=Off\r", "READ_ERROR"));
    }

    @Test
    void tooLongMessageIsCutOffButStillEndsAtItsTerminator() throws InterruptedException {
        String longValue = "x".repeat(NadMsgReaderThread.MAX_MESSAGE_SIZE + 10);
        FakeConnector connector = new FakeConnector(true, "Main.Model=" + longValue + "\r", "Main.Mute=Off\r");
        NadMsgReaderThread reader = new NadMsgReaderThread(connector, "test-reader");
        reader.start();
        reader.join(JOIN_TIMEOUT_MS);

        List<String> texts = connector.texts();
        assertThat(texts.get(0).length(), is(NadMsgReaderThread.MAX_MESSAGE_SIZE));
        assertThat(texts.get(1), is("Main.Mute=Off\r"));
    }

    @Test
    void interruptStopsTheReaderWithoutReadError() throws InterruptedException {
        FakeConnector connector = new FakeConnector(false, "Main.Power=On\r");
        NadMsgReaderThread reader = new NadMsgReaderThread(connector, "test-reader");
        reader.start();
        reader.interrupt();
        reader.join(JOIN_TIMEOUT_MS);

        assertThat(reader.isAlive(), is(false));
        assertThat(connector.texts(), not(hasItem("READ_ERROR")));
    }
}

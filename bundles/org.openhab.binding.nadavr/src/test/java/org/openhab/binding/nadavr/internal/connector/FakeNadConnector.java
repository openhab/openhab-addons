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

import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * A {@link NadConnector} without a device: it records the commands sent, one entry per command without the framing
 * carriage returns, and replies are played back with {@link #reply(String)}.
 *
 * @author Dave J Schoepel - Initial contribution
 */
@NonNullByDefault
public class FakeNadConnector extends NadConnector {

    private final List<String> sent = new CopyOnWriteArrayList<>();
    private final AtomicInteger opens = new AtomicInteger();

    public FakeNadConnector() {
        super("fake-connector");
    }

    private class CommandRecorder extends OutputStream {
        private final StringBuilder command = new StringBuilder();

        @Override
        public synchronized void write(int b) {
            if (b == '\r' || b == '\n') {
                if (!command.isEmpty()) {
                    sent.add(command.toString());
                    command.setLength(0);
                }
            } else {
                command.append((char) b);
            }
        }
    }

    @Override
    public void open() {
        opens.incrementAndGet();
        dataOut = new CommandRecorder();
        setConnected(true);
    }

    @Override
    public void close() {
        setConnected(false);
    }

    @Override
    public String getConnectionName() {
        return "fake:23";
    }

    /**
     * Passes a message from the device to the listeners, as the reader thread does.
     *
     * @param message message without line ending, e.g. "Main.Power=On"
     */
    public void reply(String message) {
        handleIncomingMessage((message + "\r").getBytes(StandardCharsets.US_ASCII));
    }

    /**
     * @return the commands sent so far, e.g. "Main.Model?"
     */
    public List<String> sent() {
        return List.copyOf(sent);
    }

    /**
     * @return how often the connection was opened
     */
    public int opens() {
        return opens.get();
    }
}

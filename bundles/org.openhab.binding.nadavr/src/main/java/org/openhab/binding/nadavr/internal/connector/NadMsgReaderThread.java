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

import java.io.InterruptedIOException;
import java.util.Arrays;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.nadavr.internal.NadException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The {@link NadMsgReaderThread} reads messages from the NAD device in a dedicated thread. Each message ends with a
 * carriage return or line feed, which is passed on with the message.
 *
 * @author Dave J Schoepel - Initial contribution
 */
@NonNullByDefault
public class NadMsgReaderThread extends Thread {

    private static final int READ_BUFFER_SIZE = 32;
    static final int MAX_MESSAGE_SIZE = 128;

    private final Logger logger = LoggerFactory.getLogger(NadMsgReaderThread.class);

    private final NadConnector connector;

    public NadMsgReaderThread(NadConnector connector, String threadName) {
        super(threadName);
        this.connector = connector;
    }

    @Override
    public void run() {
        logger.debug("Data listener started");
        byte[] readDataBuffer = new byte[READ_BUFFER_SIZE];
        byte[] dataBuffer = new byte[MAX_MESSAGE_SIZE];
        int index = 0;
        try {
            while (!isInterrupted()) {
                int len = connector.readInput(readDataBuffer);
                if (len < 0) {
                    throw new NadException("The connection was closed by the device");
                }
                for (int i = 0; i < len; i++) {
                    byte data = readDataBuffer[i];
                    // A longer message is cut off, but still ends at its terminator
                    if (index < MAX_MESSAGE_SIZE) {
                        dataBuffer[index++] = data;
                    }
                    if (data == '\n' || data == '\r') {
                        // A terminator on its own is the second half of a CR LF pair, not a message
                        if (index > 1) {
                            connector.handleIncomingMessage(Arrays.copyOf(dataBuffer, index));
                        }
                        index = 0;
                    }
                }
            }
        } catch (InterruptedIOException e) {
            interrupt();
        } catch (NadException e) {
            // A read that fails because the connection is being closed is not a connection error
            if (!isInterrupted()) {
                logger.debug("Reading from the NAD device failed: {}", e.getMessage());
                connector.handleIncomingMessage(NadConnector.READ_ERROR);
            }
        }
        logger.debug("Data listener stopped");
    }
}

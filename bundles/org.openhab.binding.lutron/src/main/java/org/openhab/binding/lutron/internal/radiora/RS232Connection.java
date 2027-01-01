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
package org.openhab.binding.lutron.internal.radiora;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.TooManyListenersException;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.lutron.internal.radiora.protocol.RadioRAFeedback;
import org.openhab.core.io.transport.serial.PortInUseException;
import org.openhab.core.io.transport.serial.SerialPort;
import org.openhab.core.io.transport.serial.SerialPortEvent;
import org.openhab.core.io.transport.serial.SerialPortEventListener;
import org.openhab.core.io.transport.serial.SerialPortIdentifier;
import org.openhab.core.io.transport.serial.SerialPortManager;
import org.openhab.core.io.transport.serial.UnsupportedCommOperationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * RS232 connection to the RadioRA Classic system.
 *
 * @author Jeff Lauterbach - Initial Contribution
 *
 */
@NonNullByDefault
public class RS232Connection implements RadioRAConnection, SerialPortEventListener {

    /** Longest line kept while waiting for its end. RadioRA feedback lines are much shorter. */
    private static final int MAX_LINE_LENGTH = 256;

    private final Logger logger = LoggerFactory.getLogger(RS232Connection.class);

    // Only the serial driver's event thread reads input, so these need no locking
    private final StringBuilder partialLine = new StringBuilder();
    private boolean discardingLine;

    protected SerialPortManager serialPortManager;
    protected @Nullable SerialPort serialPort;

    protected @Nullable BufferedReader inputReader;

    protected @Nullable RadioRAFeedbackListener listener;
    protected RS232MessageParser parser = new RS232MessageParser();

    public RS232Connection(SerialPortManager serialPortManager) {
        this.serialPortManager = serialPortManager;
    }

    @Override
    public void open(String portName, int baud) throws RadioRAConnectionException {
        SerialPortIdentifier portIdentifier = serialPortManager.getIdentifier(portName);
        if (portIdentifier == null) {
            throw new RadioRAConnectionException(String.format("Port not found", portName));
        }

        try {
            SerialPort serialPort = portIdentifier.open("openhab", 5000);
            this.serialPort = serialPort;
            serialPort.notifyOnDataAvailable(true);
            serialPort.setSerialPortParams(baud, SerialPort.DATABITS_8, SerialPort.STOPBITS_1, SerialPort.PARITY_NONE);
            // A reconnect reuses this connection, and the old port's partial line is not part of the new input
            partialLine.setLength(0);
            discardingLine = false;
            serialPort.addEventListener(this);
            // The protocol is ASCII. In UTF-8 a stray byte from line noise can announce a longer character, and the
            // decoder would then wait for the rest of it although ready() returned true.
            inputReader = new BufferedReader(
                    new InputStreamReader(serialPort.getInputStream(), StandardCharsets.US_ASCII));
        } catch (PortInUseException e) {
            throw new RadioRAConnectionException(String.format("Port %s already in use", portIdentifier.getName()));
        } catch (UnsupportedCommOperationException e) {
            throw new RadioRAConnectionException("Error initializing - Failed to set serial port params");
        } catch (TooManyListenersException e) {
            throw new RadioRAConnectionException("Error initializing - Failed to add event listener");
        } catch (IOException e) {
            throw new RadioRAConnectionException("Error initializing - Failed to get input stream");
        }
    }

    @Override
    public void write(String command) {
        logger.debug("Writing to serial port: {}", command);
        SerialPort serialPort = this.serialPort;

        try {
            if (serialPort != null) {
                OutputStream outputStream = serialPort.getOutputStream();
                if (outputStream != null) {
                    outputStream.write(command.getBytes());
                } else {
                    logger.debug("Cannot write to serial port. outputStream is null.");
                }
            } else {
                logger.debug("Cannot write to serial port. serialPort is null.");
            }
        } catch (IOException e) {
            logger.debug("An error occurred writing to serial port", e);
        }
    }

    @Override
    public void disconnect() {
        SerialPort serialPort = this.serialPort;
        if (serialPort != null) {
            serialPort.close();
        }
    }

    private void handleMessage(String message) {
        try {
            logger.debug("Msg Received: {}", message);
            RadioRAFeedback feedback = parser.parse(message);

            if (feedback != null) {
                logger.debug("Msg Parsed as {}", feedback.getClass().getName());
                RadioRAFeedbackListener listener = this.listener;
                if (listener != null) {
                    listener.handleRadioRAFeedback(feedback);
                } else {
                    logger.debug("Cannot handle feedback message. Listener is null.");
                }
            }
            logger.debug("Finished handling feedback");
        } catch (RuntimeException e) {
            // Keeps the serial driver's event thread running and the rest of the burst handled. Malformed input is
            // dropped by the parser, so reaching this means a bug in a handler.
            logger.warn("Error while handling RS232 message [{}]", message, e);
        }
    }

    /**
     * Collects received characters into lines and handles each line once its CR or LF arrives. A partial line waits
     * for the rest, so a line cut short, for example at the end of the stream, is never handled.
     */
    private void receive(char[] buffer, int count) {
        for (int i = 0; i < count; i++) {
            char c = buffer[i];
            if (c == '\r' || c == '\n') {
                if (!discardingLine && !partialLine.isEmpty()) {
                    handleMessage(partialLine.toString());
                }
                partialLine.setLength(0);
                discardingLine = false;
            } else if (!discardingLine) {
                partialLine.append(c);
                if (partialLine.length() > MAX_LINE_LENGTH) {
                    // Noise without a line end; the rest of it up to the next line end is dropped too
                    logger.debug("Discarding RS232 input longer than {} characters without a line end",
                            MAX_LINE_LENGTH);
                    partialLine.setLength(0);
                    discardingLine = true;
                }
            }
        }
    }

    @Override
    public void serialEvent(SerialPortEvent ev) {
        switch (ev.getEventType()) {
            case SerialPortEvent.DATA_AVAILABLE:
                BufferedReader inputReader = this.inputReader;
                try {
                    if (inputReader == null || !inputReader.ready()) {
                        logger.debug("Serial Data Available but input reader not ready");
                        return;
                    }

                    // ready() only promises that the next read will not block, and readLine() would wait for the end
                    // of a partial line, so read what has arrived and handle only lines that are complete. No further
                    // event comes for data already buffered, so read all of it.
                    char[] buffer = new char[MAX_LINE_LENGTH];
                    while (inputReader.ready()) {
                        int count = inputReader.read(buffer);
                        if (count < 0) {
                            break;
                        }
                        receive(buffer, count);
                    }
                } catch (IOException e) {
                    logger.debug("IOException occurred", e);
                }
                break;
            default:
                logger.debug("Unhandled SerialPortEvent raised [{}]", ev.getEventType());
                break;
        }
    }

    @Override
    public void setListener(RadioRAFeedbackListener listener) {
        this.listener = listener;
    }
}

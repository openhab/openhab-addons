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

import static org.openhab.binding.nadavr.internal.NadAvrBindingConstants.NAD_EQUALS_OPERATOR;
import static org.openhab.binding.nadavr.internal.NadAvrBindingConstants.NAD_QUERY;

import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

import javax.measure.Unit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.nadavr.internal.NadException;
import org.openhab.binding.nadavr.internal.nadcp.NadCommand;
import org.openhab.binding.nadavr.internal.nadcp.NadCommand.Prefix;
import org.openhab.binding.nadavr.internal.nadcp.NadMessage;
import org.openhab.binding.nadavr.internal.nadcp.NadProtocol;
import org.openhab.binding.nadavr.internal.nadcp.NadUnsupportedCommandTypeException;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.IncreaseDecreaseType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.PercentType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.library.unit.MetricPrefix;
import org.openhab.core.library.unit.Units;
import org.openhab.core.types.Command;
import org.openhab.core.types.RefreshType;
import org.openhab.core.util.HexUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The {@link NadConnector} abstract class for communicating with an NAD AV Receiver device.
 *
 * @author Dave J Schoepel - Initial contribution
 */
@NonNullByDefault
public abstract class NadConnector {

    private final Logger logger = LoggerFactory.getLogger(NadConnector.class);

    private static final BigDecimal VOLUME_RANGE = new BigDecimal("118");
    private static final BigDecimal VOLUME_DB_MIN = new BigDecimal("-99");
    private static final BigDecimal ONE_HUNDRED = new BigDecimal("100");

    public static final byte[] READ_ERROR = "read_error".getBytes(StandardCharsets.US_ASCII);

    private static final long READER_STOP_TIMEOUT_MS = 2000;

    /** The output stream */
    protected @Nullable OutputStream dataOut;

    /** The input stream */
    protected @Nullable InputStream dataIn;

    /** True if the connection is established, false if not */
    private volatile boolean connected;

    /**
     * True once the device answered the model query with the model of the thing. Until then only the model query is
     * sent, so that no command reaches a different device that answers at the configured address.
     */
    private volatile boolean verified;

    /** When the last message arrived from the device, from {@link System#nanoTime()} */
    private volatile long lastMessageNanos = System.nanoTime();

    protected String msgReaderThreadName;
    private @Nullable Thread msgReaderThread;

    private final List<NadEventListener> listeners = new CopyOnWriteArrayList<>();

    /**
     * Constructor for NAD device IP connection
     *
     * @param msgReaderThreadName - name to be assigned to connection thread
     */
    public NadConnector(String msgReaderThreadName) {
        this.msgReaderThreadName = msgReaderThreadName;
    }

    /**
     * Mehtod to get whether the connection is established or not
     *
     * @return true if the connection is established
     */
    public boolean isConnected() {
        return connected;
    }

    /**
     * Method to set whether the connection is established or not
     *
     * @param connected true if the connection is established
     */
    protected void setConnected(boolean connected) {
        if (connected) {
            // A new connection starts the wait for the first message
            lastMessageNanos = System.nanoTime();
        }
        // Every connection must be verified again: the address may now belong to another device
        verified = false;
        this.connected = connected;
    }

    /**
     * @return true if the device was verified on the current connection
     */
    public boolean isVerified() {
        return verified;
    }

    /**
     * Marks the device on the current connection as verified, which allows all commands to be sent.
     */
    public void setVerified() {
        verified = connected;
    }

    /**
     * @return the "Main.Model?" query, the only message sent before the device is verified
     */
    public static NadMessage modelQuery() {
        return new NadMessage.MessageBuilder().prefix(Prefix.Main.toString())
                .variable(NadCommand.MODEL_QUERY.getVariable()).operator(NAD_QUERY).value("").build();
    }

    /**
     * @return the whole seconds since the last message arrived from the device, or since the connection was opened
     */
    public long getSecondsSinceLastMessage() {
        return TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - lastMessageNanos);
    }

    /**
     * Method to set the thread that handles the feedback messages
     *
     * @param readerThread - the thread
     */
    protected void setMsgReaderThread(Thread readerThread) {
        this.msgReaderThread = readerThread;
    }

    /**
     * Method to open the connection with the NAD device
     *
     * @throws NadException - In case of any problem, provide a description for troubleshooting
     */
    public abstract void open() throws NadException;

    /**
     * Method to close the connection with the NAD device
     */
    public abstract void close();

    /**
     * @return a name for the connection in log messages, such as the address and port
     */
    public abstract String getConnectionName();

    /**
     * Method to ensure the connection is properly closed, stop the thread that handles the feedback messages and close
     * the opened input and output streams.
     */
    protected void cleanup() {
        Thread readerThread = this.msgReaderThread;
        if (readerThread != null) {
            readerThread.interrupt();
            // A read error closes the connection from the reader thread itself, which must not wait for itself
            if (!readerThread.equals(Thread.currentThread())) {
                try {
                    readerThread.join(READER_STOP_TIMEOUT_MS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            this.msgReaderThread = null;
        }
        OutputStream dataOut = this.dataOut;
        if (dataOut != null) {
            try {
                dataOut.close();
            } catch (IOException e) {
            }
            this.dataOut = null;
        }
        InputStream dataIn = this.dataIn;
        if (dataIn != null) {
            try {
                dataIn.close();
            } catch (IOException e) {
            }
            this.dataIn = null;
        }
    }

    /**
     * Reads some number of bytes from the input stream and stores them into the buffer array b. The number of bytes
     * actually read is returned as an integer.
     *
     * @param dataBuffer - the buffer into which the data is read.
     *
     * @return the total number of bytes read into the buffer, or -1 if there is no more data because the end of the
     *         stream has been reached.
     *
     * @throws NadException - If the input stream is null, if the first byte cannot be read for any reason
     *             other than the end of the file, if the input stream has been closed, or if some other I/O error
     *             occurs.
     * @throws InterruptedIOException - if the thread was interrupted during the reading of the input stream
     */
    protected int readInput(byte[] dataBuffer) throws NadException, InterruptedIOException {
        InputStream dataIn = this.dataIn;
        if (dataIn == null) {
            throw new NadException("readInput failed: input stream is null");
        }
        try {
            return dataIn.read(dataBuffer);
        } catch (IOException e) {
            logger.debug("readInput failed: {}", e.getMessage());
            throw new NadException("readInput failed", e);
        }
    }

    /**
     * Method to send a command in the NAD command protocol format to the NAD Device.
     * Synchronized because the handler, the tuner monitor and the text stream jobs all send on this connection
     * from different scheduler threads, and their messages must not interleave.
     *
     * @param msg - NAD formated message to be sent
     * @throws NadException - details of any errors resulting from sending the command message to the NAD device
     */
    public synchronized void sendCommand(NadMessage msg) throws NadException {
        if (!verified && !isModelQuery(msg)) {
            throw new NadException("Not sending \"" + msg + "\": the device is not verified yet");
        }
        String data = NadProtocol.createNADCommand(msg);
        byte[] message = new byte[0];
        message = data.getBytes(StandardCharsets.US_ASCII);
        OutputStream dataOut = this.dataOut;
        if (dataOut == null) {
            throw new NadException("Send command \"" + msg.toString() + "\" failed: output stream is null");
        }
        try {
            dataOut.write(message);
            dataOut.flush();
        } catch (IOException e) {
            throw new NadException("Send command \"" + msg.toString() + "\" failed", e);
        }
        logger.debug("Send command \"{}\" succeeded.", msg.toString());
    }

    private static boolean isModelQuery(NadMessage msg) {
        return Prefix.Main.toString().equals(msg.getPrefix())
                && NadCommand.MODEL_QUERY.getVariable().equals(msg.getVariable())
                && (NAD_QUERY.equals(msg.getOperator()) || NAD_QUERY.equals(msg.getValue()));
    }

    /**
     * Method to add a listener to the list of listeners to be notified with events
     *
     * @param listener - the event listener to be added
     */
    public void addEventListener(NadEventListener listener) {
        listeners.add(listener);
    }

    /**
     * Method to remove a listener from the list of listeners to be notified with events
     *
     * @param listener - the event listener to be removed
     */
    public void removeEventListener(NadEventListener listener) {
        listeners.remove(listener);
    }

    /**
     * Method to analyze an incoming message and dispatch corresponding (key, value) to the event listeners
     *
     * @param incomingMessage - the message received from the NAD device
     */
    public void handleIncomingMessage(byte[] incomingMessage) {
        logger.debug("handleIncomingMessage: bytes {}", HexUtils.bytesToHex(incomingMessage));
        // Check for errors
        if (READ_ERROR == incomingMessage) {
            sendConnectionErrorEvent("Reading from the NAD device failed");
            return;
        }
        lastMessageNanos = System.nanoTime();
        try {
            // Validate the message received from the NAD device
            NadMessage message = NadProtocol.validateResponse(incomingMessage);
            // When a message has a prefix, send it to the event listeners so that the thing handler can process it
            if (!message.getPrefix().equals("")) {
                sendMessageEvent(message);
            }
        } catch (NadException e) {
            return;
        }
    }

    /**
     * Sends a power command: ON, OFF or REFRESH.
     *
     * @param command the command of the channel
     * @param zone the zone
     * @throws NadUnsupportedCommandTypeException if the command is not supported
     * @throws NadException if sending fails
     */
    public void sendPowerCommand(Command command, Prefix zone) throws NadUnsupportedCommandTypeException, NadException {
        send(zone, NadCommand.POWER_SET, onOffValue(command));
    }

    /**
     * Sends a listening mode command: a mode name or REFRESH.
     *
     * @param command the command of the channel
     * @param zone the zone
     * @throws NadUnsupportedCommandTypeException if the command is not supported
     * @throws NadException if sending fails
     */
    public void sendListeningModeCommand(Command command, Prefix zone)
            throws NadUnsupportedCommandTypeException, NadException {
        send(zone, NadCommand.LISTENING_MODE_SET, textValue(command));
    }

    /**
     * Sends a tuner band command: a band name or REFRESH.
     *
     * @param command the command of the channel
     * @param tuner the tuner prefix
     * @throws NadUnsupportedCommandTypeException if the command is not supported
     * @throws NadException if sending fails
     */
    public void sendTunerBandCommand(Command command, Prefix tuner)
            throws NadUnsupportedCommandTypeException, NadException {
        send(tuner, NadCommand.TUNER_BAND_SET, textValue(command));
    }

    /**
     * Sends a source command: an input number or REFRESH.
     *
     * @param command the command of the channel
     * @param zone the zone
     * @throws NadUnsupportedCommandTypeException if the command is not supported
     * @throws NadException if sending fails
     */
    public void sendSourceCommand(Command command, Prefix zone)
            throws NadUnsupportedCommandTypeException, NadException {
        send(zone, NadCommand.SOURCE_SET, numberValue(command));
    }

    /**
     * Sends a mute command: ON, OFF or REFRESH.
     *
     * @param command the command of the channel
     * @param zone the zone
     * @throws NadUnsupportedCommandTypeException if the command is not supported
     * @throws NadException if sending fails
     */
    public void sendMuteCommand(Command command, Prefix zone) throws NadUnsupportedCommandTypeException, NadException {
        send(zone, NadCommand.MUTE_SET, onOffValue(command));
    }

    /**
     * Sends a volume command: a percentage, a value in dB, a step up or down, or REFRESH.
     *
     * @param command the command of the channel
     * @param zone the zone
     * @throws NadUnsupportedCommandTypeException if the command is not supported
     * @throws NadException if sending fails
     */
    public void sendVolumeCommand(Command command, Prefix zone)
            throws NadUnsupportedCommandTypeException, NadException {
        send(zone, NadCommand.VOLUME_SET, volumeValue(command));
    }

    /**
     * Sends a fixed volume command for zones 2 to 4: a percentage, a value in dB, a step up or down, or REFRESH.
     *
     * @param command the command of the channel
     * @param zone the zone
     * @throws NadUnsupportedCommandTypeException if the command is not supported
     * @throws NadException if sending fails
     */
    public void sendVolumeFixedCommand(Command command, Prefix zone)
            throws NadUnsupportedCommandTypeException, NadException {
        send(zone, NadCommand.VOLUME_FIXED_SET, volumeValue(command));
    }

    /**
     * Sends a fixed volume command in dB for zones 2 to 4. A percentage is not accepted.
     *
     * @param command the command of the channel
     * @param zone the zone
     * @throws NadUnsupportedCommandTypeException if the command is not supported
     * @throws NadException if sending fails
     */
    public void sendVolumeFixedDBCommand(Command command, Prefix zone)
            throws NadUnsupportedCommandTypeException, NadException {
        if (command instanceof PercentType) {
            throw new NadUnsupportedCommandTypeException("Unsupported fixed volume dB command \"" + command + "\"");
        }
        sendVolumeFixedCommand(command, zone);
    }

    /**
     * Sends an FM frequency command: a frequency (MHz if it has no unit), a step up or down, or REFRESH.
     *
     * @param command the command of the channel
     * @param tuner the tuner prefix
     * @throws NadUnsupportedCommandTypeException if the command is not supported
     * @throws NadException if sending fails
     */
    public void sendTunerFmFrequencyCommand(Command command, Prefix tuner)
            throws NadUnsupportedCommandTypeException, NadException {
        BigDecimal megahertz = quantityValue(command, MetricPrefix.MEGA(Units.HERTZ));
        send(tuner, NadCommand.TUNER_FM_FREQUENCY_SET,
                megahertz != null ? megahertz.setScale(1, RoundingMode.HALF_UP).toPlainString() : stepValue(command));
    }

    /**
     * Sends an AM frequency command: a frequency (kHz if it has no unit), a step up or down, or REFRESH.
     *
     * @param command the command of the channel
     * @param tuner the tuner prefix
     * @throws NadUnsupportedCommandTypeException if the command is not supported
     * @throws NadException if sending fails
     */
    public void sendTunerAmFrequencyCommand(Command command, Prefix tuner)
            throws NadUnsupportedCommandTypeException, NadException {
        BigDecimal kilohertz = quantityValue(command, MetricPrefix.KILO(Units.HERTZ));
        send(tuner, NadCommand.TUNER_AM_FREQUENCY_SET,
                kilohertz != null ? integerString(kilohertz) : stepValue(command));
    }

    /**
     * Sends a preset command: a preset number, a step up or down, or REFRESH.
     *
     * @param command the command of the channel
     * @param tuner the tuner prefix
     * @throws NadUnsupportedCommandTypeException if the command is not supported
     * @throws NadException if sending fails
     */
    public void sendTunerPresetCommand(Command command, Prefix tuner)
            throws NadUnsupportedCommandTypeException, NadException {
        send(tuner, NadCommand.TUNER_PRESET_SET, numberValue(command));
    }

    /**
     * Sends an XM channel command: a channel number, a step up or down, or REFRESH.
     *
     * @param command the command of the channel
     * @param tuner the tuner prefix
     * @throws NadUnsupportedCommandTypeException if the command is not supported
     * @throws NadException if sending fails
     */
    public void sendTunerXMChannelCommand(Command command, Prefix tuner)
            throws NadUnsupportedCommandTypeException, NadException {
        send(tuner, NadCommand.TUNER_XM_CHANNEL_SET, numberValue(command));
    }

    /**
     * Sends an FM mute command: ON, OFF or REFRESH.
     *
     * @param command the command of the channel
     * @param tuner the tuner prefix
     * @throws NadUnsupportedCommandTypeException if the command is not supported
     * @throws NadException if sending fails
     */
    public void sendTunerFmMuteCommand(Command command, Prefix tuner)
            throws NadUnsupportedCommandTypeException, NadException {
        send(tuner, NadCommand.TUNER_FM_MUTE_SET, onOffValue(command));
    }

    /**
     * Sends an FM blend command: ON, OFF or REFRESH.
     *
     * @param command the command of the channel
     * @param tuner the tuner prefix
     * @throws NadUnsupportedCommandTypeException if the command is not supported
     * @throws NadException if sending fails
     */
    public void sendTunerFmBlendCommand(Command command, Prefix tuner)
            throws NadUnsupportedCommandTypeException, NadException {
        send(tuner, NadCommand.TUNER_FM_BLEND_SET, onOffValue(command));
    }

    /**
     * Sends an FM RDS text query. The text can only be read.
     *
     * @param command REFRESH
     * @param tuner the tuner prefix
     * @throws NadUnsupportedCommandTypeException if the command is not REFRESH
     * @throws NadException if sending fails
     */
    public void sendTunerFmRdsTextCommand(Command command, Prefix tuner)
            throws NadUnsupportedCommandTypeException, NadException {
        send(tuner, NadCommand.TUNER_FM_RDS_TEXT_SET, queryValue(command));
    }

    /**
     * Sends an FM RDS station name query. The name can only be read.
     *
     * @param command REFRESH
     * @param tuner the tuner prefix
     * @throws NadUnsupportedCommandTypeException if the command is not REFRESH
     * @throws NadException if sending fails
     */
    public void sendTunerFmRdsNameCommand(Command command, Prefix tuner)
            throws NadUnsupportedCommandTypeException, NadException {
        send(tuner, NadCommand.TUNER_FM_RDS_NAME_SET, queryValue(command));
    }

    /**
     * Sends a model query. The model can only be read.
     *
     * @param command REFRESH
     * @param zone the zone
     * @throws NadUnsupportedCommandTypeException if the command is not REFRESH
     * @throws NadException if sending fails
     */
    public void sendModelQueryCommand(Command command, Prefix zone)
            throws NadUnsupportedCommandTypeException, NadException {
        send(zone, NadCommand.MODEL_QUERY, queryValue(command));
    }

    /**
     * Sends a sleep timer command: a duration (minutes if it has no unit) from 0 (off) to 90 minutes, or REFRESH.
     *
     * @param command the command of the channel
     * @param zone the zone of the sleep timer, the main zone
     * @throws NadUnsupportedCommandTypeException if the command is not supported
     * @throws NadException if sending fails
     */
    public void sendSleepCommand(Command command, Prefix zone) throws NadUnsupportedCommandTypeException, NadException {
        BigDecimal minutes = quantityValue(command, Units.MINUTE);
        if (minutes == null) {
            send(zone, NadCommand.SLEEP_SET, queryValue(command));
        } else {
            send(zone, NadCommand.SLEEP_SET, String.valueOf(Math.max(0, Math.min(90, minutes.intValue()))));
        }
    }

    /**
     * Sends the variable or fixed volume control mode for zones 2 to 4, or a query.
     *
     * @param command the command of the channel
     * @param zone the zone
     * @throws NadUnsupportedCommandTypeException if the command is not supported
     * @throws NadException if sending fails
     */
    public void sendVolumeControlCommand(Command command, Prefix zone)
            throws NadUnsupportedCommandTypeException, NadException {
        send(zone, NadCommand.VOLUME_CONTROL_SET, textValue(command));
    }

    /**
     * Sends "Prefix.Variable=value". A value of "?" is sent as a query, and "+" or "-" as a step.
     */
    private void send(Prefix prefix, NadCommand command, String value) throws NadException {
        sendCommand(new NadMessage.MessageBuilder().prefix(prefix.toString()).variable(command.getVariable())
                .operator(NAD_EQUALS_OPERATOR).value(value).build());
    }

    private static String queryValue(Command command) throws NadUnsupportedCommandTypeException {
        if (command instanceof RefreshType) {
            return NAD_QUERY;
        }
        throw new NadUnsupportedCommandTypeException("Unsupported command \"" + command + "\"");
    }

    private static String onOffValue(Command command) throws NadUnsupportedCommandTypeException {
        if (command instanceof OnOffType onOff) {
            return onOff == OnOffType.ON ? "On" : "Off";
        }
        return queryValue(command);
    }

    private static String textValue(Command command) throws NadUnsupportedCommandTypeException {
        if (command instanceof StringType) {
            return command.toString();
        }
        return queryValue(command);
    }

    private static String stepValue(Command command) throws NadUnsupportedCommandTypeException {
        if (command == IncreaseDecreaseType.INCREASE) {
            return "+";
        } else if (command == IncreaseDecreaseType.DECREASE) {
            return "-";
        }
        return queryValue(command);
    }

    /**
     * @return a whole number from a number or a numeric string, otherwise a step or a query
     */
    private static String numberValue(Command command) throws NadUnsupportedCommandTypeException {
        if (command instanceof DecimalType number) {
            return integerString(number.toBigDecimal());
        } else if (command instanceof StringType text) {
            try {
                return integerString(new BigDecimal(text.toString().strip()));
            } catch (NumberFormatException e) {
                throw new NadUnsupportedCommandTypeException("\"" + command + "\" is not a number");
            }
        }
        return stepValue(command);
    }

    private String volumeValue(Command command) throws NadUnsupportedCommandTypeException {
        if (command instanceof PercentType percent) {
            return percentToNadDbValue(percent.toBigDecimal());
        }
        BigDecimal decibels = quantityValue(command, Units.DECIBEL);
        return decibels != null ? integerString(decibels) : stepValue(command);
    }

    /**
     * @return the value of a number in the given unit, or null if the command is not a number. A number without a
     *         unit is taken to be in the given unit.
     * @throws NadUnsupportedCommandTypeException if the number has a unit that does not convert to the given unit
     */
    private static @Nullable BigDecimal quantityValue(Command command, Unit<?> unit)
            throws NadUnsupportedCommandTypeException {
        if (command instanceof QuantityType<?> quantity) {
            if (Units.ONE.equals(quantity.getUnit())) {
                return quantity.toBigDecimal();
            }
            QuantityType<?> converted = quantity.toUnit(unit);
            if (converted == null) {
                throw new NadUnsupportedCommandTypeException("\"" + command + "\" cannot be converted to " + unit);
            }
            return converted.toBigDecimal();
        } else if (command instanceof DecimalType number) {
            return number.toBigDecimal();
        }
        return null;
    }

    private static String integerString(BigDecimal value) {
        return value.setScale(0, RoundingMode.HALF_UP).toPlainString();
    }

    protected String percentToNadDbValue(BigDecimal pct) {
        return integerString(pct.multiply(VOLUME_RANGE).divide(ONE_HUNDRED).add(VOLUME_DB_MIN));
    }

    /**
     * Method to send a received message to the thing Handler
     *
     * @param message - received from the NAD device
     */
    private void sendMessageEvent(NadMessage message) {
        for (NadEventListener listener : listeners) {
            listener.receivedMessage(message);
        }
    }

    /**
     * Method to send a connection diagnostic messages to event listeners
     *
     * @param errorMsg - error details to be sent to listener
     */
    private void sendConnectionErrorEvent(@Nullable String errorMsg) {
        for (NadEventListener listener : listeners) {
            listener.connectionError(errorMsg);
        }
    }
}

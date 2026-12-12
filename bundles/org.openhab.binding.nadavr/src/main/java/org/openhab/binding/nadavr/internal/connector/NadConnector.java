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
 * The {@link NadConnector} sends commands to a NAD receiver and passes the messages it receives to its listeners.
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

    protected @Nullable OutputStream dataOut;
    protected @Nullable InputStream dataIn;

    private volatile boolean connected;
    // Until the device reports the expected model only the model query is sent: another device may use the address
    private volatile boolean verified;
    private volatile long lastMessageNanos = System.nanoTime();

    protected String msgReaderThreadName;
    private @Nullable Thread msgReaderThread;

    private final List<NadEventListener> listeners = new CopyOnWriteArrayList<>();

    public NadConnector(String msgReaderThreadName) {
        this.msgReaderThreadName = msgReaderThreadName;
    }

    public boolean isConnected() {
        return connected;
    }

    protected void setConnected(boolean connected) {
        if (connected) {
            lastMessageNanos = System.nanoTime();
        }
        // The address may belong to another device after a reconnect
        verified = false;
        this.connected = connected;
    }

    public boolean isVerified() {
        return verified;
    }

    /**
     * Allows all commands on the current connection, once the device reported the expected model.
     */
    public void setVerified() {
        verified = connected;
    }

    /**
     * @return "Main.Model?", the only message sent before the device is verified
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

    protected void setMsgReaderThread(Thread readerThread) {
        this.msgReaderThread = readerThread;
    }

    /**
     * Opens the connection and starts reading from it.
     *
     * @throws NadException if the connection cannot be opened
     */
    public abstract void open() throws NadException;

    /**
     * Stops reading and closes the connection.
     */
    public abstract void close();

    /**
     * @return the address and port, for log messages
     */
    public abstract String getConnectionName();

    // Stops the reader thread and closes the streams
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
     * @return the number of bytes read, 0 if none arrived in time, or -1 at the end of the stream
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
     * Sends a message to the device. Before the device is verified, only the model query is sent. Synchronized: the
     * handler and the tuner monitor send from different threads, and their messages must not interleave.
     *
     * @throws NadException if the device is not verified or sending fails
     */
    public synchronized void sendCommand(NadMessage msg) throws NadException {
        if (!verified && !isModelQuery(msg)) {
            throw new NadException("Not sending \"" + msg + "\": the device is not verified yet");
        }
        byte[] message = NadProtocol.createNADCommand(msg).getBytes(StandardCharsets.US_ASCII);
        OutputStream dataOut = this.dataOut;
        if (dataOut == null) {
            throw new NadException("Send command \"" + msg + "\" failed: output stream is null");
        }
        try {
            dataOut.write(message);
            dataOut.flush();
        } catch (IOException e) {
            throw new NadException("Send command \"" + msg + "\" failed", e);
        }
        logger.debug("Send command \"{}\" succeeded.", msg);
    }

    private static boolean isModelQuery(NadMessage msg) {
        return Prefix.Main.toString().equals(msg.getPrefix())
                && NadCommand.MODEL_QUERY.getVariable().equals(msg.getVariable())
                && (NAD_QUERY.equals(msg.getOperator()) || NAD_QUERY.equals(msg.getValue()));
    }

    public void addEventListener(NadEventListener listener) {
        listeners.add(listener);
    }

    public void removeEventListener(NadEventListener listener) {
        listeners.remove(listener);
    }

    /**
     * Passes a message from the device to the listeners, or {@link #READ_ERROR} as a connection error.
     */
    public void handleIncomingMessage(byte[] incomingMessage) {
        logger.debug("handleIncomingMessage: bytes {}", HexUtils.bytesToHex(incomingMessage));
        if (READ_ERROR == incomingMessage) {
            sendConnectionErrorEvent("Reading from the NAD device failed");
            return;
        }
        lastMessageNanos = System.nanoTime();
        try {
            NadMessage message = NadProtocol.validateResponse(incomingMessage);
            if (!message.getPrefix().isEmpty()) {
                sendMessageEvent(message);
            }
        } catch (NadException e) {
            logger.debug("Ignoring invalid message: {}", e.getMessage());
        }
    }

    /**
     * Sends a power command: ON, OFF or REFRESH.
     */
    public void sendPowerCommand(Command command, Prefix zone) throws NadUnsupportedCommandTypeException, NadException {
        send(zone, NadCommand.POWER_SET, onOffValue(command));
    }

    /**
     * Sends a listening mode command: a mode name or REFRESH.
     */
    public void sendListeningModeCommand(Command command, Prefix zone)
            throws NadUnsupportedCommandTypeException, NadException {
        send(zone, NadCommand.LISTENING_MODE_SET, textValue(command));
    }

    /**
     * Sends a tuner band command: a band name or REFRESH.
     */
    public void sendTunerBandCommand(Command command, Prefix tuner)
            throws NadUnsupportedCommandTypeException, NadException {
        send(tuner, NadCommand.TUNER_BAND_SET, textValue(command));
    }

    /**
     * Sends a source command: an input number or REFRESH.
     */
    public void sendSourceCommand(Command command, Prefix zone)
            throws NadUnsupportedCommandTypeException, NadException {
        send(zone, NadCommand.SOURCE_SET, numberValue(command));
    }

    /**
     * Sends a mute command: ON, OFF or REFRESH.
     */
    public void sendMuteCommand(Command command, Prefix zone) throws NadUnsupportedCommandTypeException, NadException {
        send(zone, NadCommand.MUTE_SET, onOffValue(command));
    }

    /**
     * Sends a volume command: a percentage, a value in dB, a step up or down, or REFRESH.
     */
    public void sendVolumeCommand(Command command, Prefix zone)
            throws NadUnsupportedCommandTypeException, NadException {
        send(zone, NadCommand.VOLUME_SET, volumeValue(command));
    }

    /**
     * Sends a fixed volume command for zones 2 to 4: a percentage, a value in dB, a step up or down, or REFRESH.
     */
    public void sendVolumeFixedCommand(Command command, Prefix zone)
            throws NadUnsupportedCommandTypeException, NadException {
        send(zone, NadCommand.VOLUME_FIXED_SET, volumeValue(command));
    }

    /**
     * Sends a fixed volume command in dB for zones 2 to 4. A percentage is not accepted.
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
     */
    public void sendTunerFmFrequencyCommand(Command command, Prefix tuner)
            throws NadUnsupportedCommandTypeException, NadException {
        BigDecimal megahertz = quantityValue(command, MetricPrefix.MEGA(Units.HERTZ));
        send(tuner, NadCommand.TUNER_FM_FREQUENCY_SET,
                megahertz != null ? megahertz.setScale(1, RoundingMode.HALF_UP).toPlainString() : stepValue(command));
    }

    /**
     * Sends an AM frequency command: a frequency (kHz if it has no unit), a step up or down, or REFRESH.
     */
    public void sendTunerAmFrequencyCommand(Command command, Prefix tuner)
            throws NadUnsupportedCommandTypeException, NadException {
        BigDecimal kilohertz = quantityValue(command, MetricPrefix.KILO(Units.HERTZ));
        send(tuner, NadCommand.TUNER_AM_FREQUENCY_SET,
                kilohertz != null ? integerString(kilohertz) : stepValue(command));
    }

    /**
     * Sends a preset command: a preset number, a step up or down, or REFRESH.
     */
    public void sendTunerPresetCommand(Command command, Prefix tuner)
            throws NadUnsupportedCommandTypeException, NadException {
        send(tuner, NadCommand.TUNER_PRESET_SET, numberValue(command));
    }

    /**
     * Sends an XM channel command: a channel number, a step up or down, or REFRESH.
     */
    public void sendTunerXMChannelCommand(Command command, Prefix tuner)
            throws NadUnsupportedCommandTypeException, NadException {
        send(tuner, NadCommand.TUNER_XM_CHANNEL_SET, numberValue(command));
    }

    /**
     * Sends an FM mute command: ON, OFF or REFRESH.
     */
    public void sendTunerFmMuteCommand(Command command, Prefix tuner)
            throws NadUnsupportedCommandTypeException, NadException {
        send(tuner, NadCommand.TUNER_FM_MUTE_SET, onOffValue(command));
    }

    /**
     * Sends an FM blend command: ON, OFF or REFRESH.
     */
    public void sendTunerFmBlendCommand(Command command, Prefix tuner)
            throws NadUnsupportedCommandTypeException, NadException {
        send(tuner, NadCommand.TUNER_FM_BLEND_SET, onOffValue(command));
    }

    /**
     * Sends an FM RDS text query. The text can only be read.
     */
    public void sendTunerFmRdsTextCommand(Command command, Prefix tuner)
            throws NadUnsupportedCommandTypeException, NadException {
        send(tuner, NadCommand.TUNER_FM_RDS_TEXT_SET, queryValue(command));
    }

    /**
     * Sends an FM RDS station name query. The name can only be read.
     */
    public void sendTunerFmRdsNameCommand(Command command, Prefix tuner)
            throws NadUnsupportedCommandTypeException, NadException {
        send(tuner, NadCommand.TUNER_FM_RDS_NAME_SET, queryValue(command));
    }

    /**
     * Sends a model query. The model can only be read.
     */
    public void sendModelQueryCommand(Command command, Prefix zone)
            throws NadUnsupportedCommandTypeException, NadException {
        send(zone, NadCommand.MODEL_QUERY, queryValue(command));
    }

    /**
     * Sends a sleep timer command: a duration (minutes if it has no unit) from 0 (off) to 90 minutes, or REFRESH.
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
     */
    public void sendVolumeControlCommand(Command command, Prefix zone)
            throws NadUnsupportedCommandTypeException, NadException {
        send(zone, NadCommand.VOLUME_CONTROL_SET, textValue(command));
    }

    // NadProtocol sends a value of "?" as a query, and "+" or "-" as a step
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

    // A number without a unit is taken to be in the given unit; null if the command is not a number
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

    private void sendMessageEvent(NadMessage message) {
        for (NadEventListener listener : listeners) {
            listener.receivedMessage(message);
        }
    }

    private void sendConnectionErrorEvent(@Nullable String errorMsg) {
        for (NadEventListener listener : listeners) {
            listener.connectionError(errorMsg);
        }
    }
}

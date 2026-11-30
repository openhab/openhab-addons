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
package org.openhab.binding.solarman.internal.updater;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.solarman.internal.defmodel.Lookup;
import org.openhab.binding.solarman.internal.defmodel.ParameterItem;
import org.openhab.binding.solarman.internal.defmodel.Validation;
import org.openhab.binding.solarman.internal.enums.IntegerValueType;
import org.openhab.binding.solarman.internal.modbus.SolarmanLoggerConnection;
import org.openhab.binding.solarman.internal.modbus.SolarmanLoggerConnector;
import org.openhab.binding.solarman.internal.modbus.SolarmanProtocol;
import org.openhab.binding.solarman.internal.modbus.exception.SolarmanConnectionException;
import org.openhab.binding.solarman.internal.modbus.exception.SolarmanException;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.types.Command;
import org.openhab.core.types.RefreshType;
import org.openhab.core.util.HexUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The {@link SolarmanRegisterUpdater} is responsible for updating registers from received commands
 *
 * @author Oleksandr Mishchuk - Initial contribution
 */
@NonNullByDefault
public class SolarmanRegisterUpdater {
    private static final Logger logger = LoggerFactory.getLogger(SolarmanRegisterUpdater.class);

    private static final Pattern TIME_PATTERN = Pattern.compile("^([01][0-9]|2[0-3]):([0-5][0-9])$");

    private final SolarmanLoggerConnector solarmanLoggerConnector;
    private final SolarmanProtocol solarmanProtocol;
    private final Map<ChannelUID, ParameterItem> writableChannels;

    public SolarmanRegisterUpdater(Map<ParameterItem, ChannelUID> paramToChannelMapping,
            SolarmanLoggerConnector solarmanLoggerConnector, SolarmanProtocol solarmanProtocol) {
        this.solarmanProtocol = solarmanProtocol;
        this.solarmanLoggerConnector = solarmanLoggerConnector;

        writableChannels = paramToChannelMapping.entrySet().stream()
                .filter(e -> Boolean.FALSE.equals(e.getKey().getIsReadOnly())).filter(e -> {
                    final List<Integer> registers = e.getKey().getRegisters();
                    if (registers.isEmpty()) {
                        logger.warn("Writeable channel {} have no registers, skipping", e.getValue());
                        return false;
                    }

                    if (!areConsecutive(registers)) {
                        logger.warn("Writeable channel {} should have consecutive registers, skipping", e.getValue());
                        return false;
                    }

                    return true;
                }).collect(Collectors.toMap(Map.Entry::getValue, Map.Entry::getKey));
    }

    public void updateLoggerRegisters(ChannelUID channelUID, Command command) {
        // Ignore refresh command as we are using polling for reading data
        if (command instanceof RefreshType) {
            return;
        }

        final ParameterItem channelToUpdate = writableChannels.get(channelUID);
        if (channelToUpdate == null) {
            logger.warn("Channel '{}' is either read-only or doesn't exist", channelUID);
            return;
        }

        switch (channelToUpdate.getRule()) {
            case 1 -> updateIntRegisters(channelUID, channelToUpdate, command, Short.BYTES, IntegerValueType.UNSIGNED);
            case 2 -> updateIntRegisters(channelUID, channelToUpdate, command, Short.BYTES, IntegerValueType.SIGNED);
            case 3 ->
                updateIntRegisters(channelUID, channelToUpdate, command, Integer.BYTES, IntegerValueType.UNSIGNED);
            case 4 -> updateIntRegisters(channelUID, channelToUpdate, command, Integer.BYTES, IntegerValueType.SIGNED);
            case 5 -> updateStringRegisters(channelUID, channelToUpdate, command);
            case 6 -> updateRawRegisters(channelUID, channelToUpdate, command);
            case 7 -> updateVersionRegisters(channelUID, channelToUpdate, command);
            case 8 -> updateDateTimeRegisters(channelUID, channelToUpdate, command);
            case 9 -> updateTimeRegisters(channelUID, channelToUpdate, command);
        }
    }

    private void updateIntRegisters(ChannelUID channelUID, ParameterItem channelToUpdate, Command command, int size,
            IntegerValueType integerValueType) {
        final DecimalType decimalValue = switch (command) {
            case Number number -> new DecimalType(number);
            case OnOffType onOff -> onOff == OnOffType.ON ? new DecimalType(1) : DecimalType.ZERO;
            case StringType stringType -> {
                if (channelToUpdate.getLookup().isEmpty()) {
                    logUnexpectedCommand(channelUID, command);
                    yield null;
                } else {
                    final String lookupValue = stringType.toString();
                    final Optional<Lookup> lookupOptional = channelToUpdate.getLookup().stream()
                            .filter(l -> lookupValue.equals(l.getValue())).findFirst();
                    if (lookupOptional.isPresent()) {
                        yield new DecimalType(lookupOptional.get().getKey());
                    } else {
                        logUnexpectedCommand(channelUID, command);
                        yield null;
                    }
                }
            }
            default -> {
                logUnexpectedCommand(channelUID, command);
                yield null;
            }
        };

        if (decimalValue != null && isWithinValidation(channelUID, channelToUpdate, decimalValue)) {
            long value = convertNumericValue(decimalValue, channelToUpdate.getOffset(), channelToUpdate.getScale())
                    .longValue();
            if (IntegerValueType.UNSIGNED == integerValueType) {
                long mask = (1L << (size * 8)) - 1;
                value = value & mask;
            }
            final int registerCount = size / Short.BYTES;
            final List<Integer> registers = channelToUpdate.getRegisters();
            if (registers.size() < registerCount) {
                logger.warn("Channel '{}' needs {} registers for rule {}, but only {} are defined, not writing",
                        channelUID, registerCount, channelToUpdate.getRule(), registers.size());
                return;
            }
            // Same word order as reading (SolarmanChannelUpdater): the first register in the list holds the least
            // significant word. The list may be ascending or descending, the words are sent in address order.
            final int[] words = new int[registerCount];
            for (int i = 0; i < registerCount; i++) {
                words[i] = (int) ((value >> (Short.SIZE * i)) & 0xFFFF);
            }
            writeWords(registers.subList(0, registerCount), words);
        }
    }

    private void updateStringRegisters(ChannelUID channelUID, ParameterItem channelToUpdate, Command command) {
        if (command instanceof StringType stringType) {
            final byte[] bytes = stringType.toString().getBytes(StandardCharsets.UTF_8);
            final List<Integer> registers = channelToUpdate.getRegisters();
            int registerCount = (bytes.length + 1) / 2;
            if (registerCount > registers.size()) {
                logger.warn(
                        "String for channel '{}' needs {} registers, but only {} are defined. Data will be truncated!",
                        channelUID, registerCount, registers.size());
                registerCount = registers.size();
            }
            // Same order as reading (SolarmanChannelUpdater): two characters per register, starting with the first
            // register in the list. The list may be ascending or descending, the words are sent in address order.
            final byte[] data = ByteBuffer.allocate(registerCount * Short.BYTES)
                    .put(bytes, 0, Math.min(bytes.length, registerCount * Short.BYTES)).array();
            final int[] words = new int[registerCount];
            for (int i = 0; i < registerCount; i++) {
                words[i] = ((data[2 * i] & 0xFF) << 8) | (data[2 * i + 1] & 0xFF);
            }
            writeWords(registers.subList(0, registerCount), words);
        } else {
            logUnexpectedCommand(channelUID, command);
        }
    }

    /**
     * Writes all registers of the channel in one request. The command uses the format of the channel state, e.g.
     * {@code [0x0000,0x1388,0x0000,0x0000]}: one 16 bit value per register (hexadecimal with 0x prefix or decimal,
     * brackets optional), the first value belongs to the last register in the channel's register list.
     */
    private void updateRawRegisters(ChannelUID channelUID, ParameterItem channelToUpdate, Command command) {
        if (!(command instanceof StringType stringType)) {
            logUnexpectedCommand(channelUID, command);
            return;
        }

        String raw = stringType.toString().trim();
        if (raw.startsWith("[") && raw.endsWith("]")) {
            raw = raw.substring(1, raw.length() - 1);
        }
        final String[] tokens = raw.split(",");
        final List<Integer> registers = channelToUpdate.getRegisters();
        if (tokens.length != registers.size()) {
            logger.warn("Received {} values for channel '{}', but it has {} registers, not writing", tokens.length,
                    channelUID, registers.size());
            return;
        }

        final int[] words = new int[tokens.length];
        for (int i = 0; i < tokens.length; i++) {
            final String token = tokens[i].trim();
            final int word;
            try {
                word = token.toLowerCase().startsWith("0x") ? Integer.parseInt(token.substring(2), 16)
                        : Integer.parseInt(token);
            } catch (NumberFormatException e) {
                logger.warn("Received value '{}' for channel '{}' is not a number, not writing", token, channelUID);
                return;
            }
            if (word < Short.MIN_VALUE || word > 0xFFFF) {
                logger.warn("Received value '{}' for channel '{}' does not fit into a register, not writing", token,
                        channelUID);
                return;
            }
            // the state lists the registers in reverse order, see SolarmanChannelUpdater
            words[tokens.length - 1 - i] = word & 0xFFFF;
        }
        writeWords(registers, words);
    }

    private void updateVersionRegisters(ChannelUID channelUID, ParameterItem channelToUpdate, Command command) {
        logger.warn("Writing Version to logger is not implemented yet");
    }

    private void updateDateTimeRegisters(ChannelUID channelUID, ParameterItem channelToUpdate, Command command) {
        logger.warn("Writing DateTime to logger is not implemented yet");
    }

    private void updateTimeRegisters(ChannelUID channelUID, ParameterItem channelToUpdate, Command command) {
        if (command instanceof StringType string) {
            String timeString = string.toString();
            final Matcher timeMatcher = TIME_PATTERN.matcher(timeString);
            if (timeMatcher.matches()) {
                final int hour = Integer.parseInt(timeMatcher.group(1));
                final int minute = Integer.parseInt(timeMatcher.group(2));
                final short value = (short) (hour * 100 + minute);
                byte[] data = ByteBuffer.allocate(2).putShort(value).array();
                writeRegisters(channelToUpdate.getRegisters().getFirst(), 1, data);
            } else {
                logger.warn("Received string '{}' is not correct time format 'HH:mm'", timeString);
            }
        } else {
            logUnexpectedCommand(channelUID, command);
        }
    }

    private boolean isWithinValidation(ChannelUID channelUID, ParameterItem channelToUpdate, DecimalType value) {
        final Validation validation = channelToUpdate.getValidation();
        if (validation == null) {
            return true;
        }

        final BigDecimal min = validation.getMin();
        final BigDecimal max = validation.getMax();
        final BigDecimal decimal = value.toBigDecimal();
        if ((min != null && decimal.compareTo(min) < 0) || (max != null && decimal.compareTo(max) > 0)) {
            logger.warn("Value {} for channel '{}' is outside the allowed range [{}, {}], not writing",
                    decimal.toPlainString(), channelUID, min != null ? min.toPlainString() : "-",
                    max != null ? max.toPlainString() : "-");
            return false;
        }
        return true;
    }

    private BigDecimal convertNumericValue(DecimalType decimal, @Nullable BigDecimal offset,
            @Nullable BigDecimal scale) {
        return decimal.toBigDecimal().divide(scale != null ? scale : BigDecimal.ONE, RoundingMode.HALF_UP)
                .add(offset != null ? offset : BigDecimal.ZERO);
    }

    private static boolean areConsecutive(List<Integer> registers) {
        if (registers.size() < 2) {
            return true;
        }
        final int step = registers.get(1) - registers.getFirst();
        if (step != 1 && step != -1) {
            return false;
        }
        for (int i = 1; i < registers.size(); i++) {
            if (registers.get(i) != registers.getFirst() + step * i) {
                return false;
            }
        }
        return true;
    }

    /**
     * Writes {@code words[i]} to {@code registers.get(i)} in one request starting at the lowest register address.
     */
    private void writeWords(List<Integer> registers, int[] words) {
        if (words.length == 0) {
            return;
        }
        final boolean descending = registers.size() > 1 && registers.get(1) < registers.getFirst();
        final ByteBuffer buffer = ByteBuffer.allocate(words.length * Short.BYTES);
        for (int i = 0; i < words.length; i++) {
            buffer.putShort((short) words[descending ? words.length - 1 - i : i]);
        }
        writeRegisters(descending ? registers.getLast() : registers.getFirst(), words.length, buffer.array());
    }

    private void writeRegisters(int firstRegister, int registerCount, byte[] data) {
        if (data.length > registerCount * 2) {
            logger.warn(
                    "Data to be written ({}) is longer than the number of 2 byte registers declared for channel ({}). Data will be truncated!",
                    data.length, registerCount);
        }

        data = ByteBuffer.wrap(data, 0, registerCount * 2).array();

        try (SolarmanLoggerConnection solarmanLoggerConnection = solarmanLoggerConnector.createConnection()) {
            logger.debug("Writing data {} to {} logger register(s) starting from 0x{}", HexUtils.bytesToHex(data),
                    registerCount, String.format("%04X", firstRegister));

            if (!solarmanLoggerConnection.isConnected()) {
                throw new SolarmanConnectionException("Unable to connect to logger");
            }

            if (solarmanProtocol.writeRegisters(solarmanLoggerConnection, firstRegister, data)) {
                if (logger.isDebugEnabled()) {
                    logger.debug("Successfully updated {} register(s) starting from 0x{}", registerCount,
                            String.format("%04X", firstRegister));
                }
            } else {
                logger.error("Failed to update {} register(s) starting from 0x{}", registerCount,
                        String.format("%04X", firstRegister));
            }
        } catch (SolarmanException e) {
            logger.error("Failed to communicate with logger", e);
        }
    }

    private void logUnexpectedCommand(ChannelUID uid, Command command) {
        logger.warn("Received unexpected command {} ({}) in channel {}", command, command.getClass(), uid);
    }
}

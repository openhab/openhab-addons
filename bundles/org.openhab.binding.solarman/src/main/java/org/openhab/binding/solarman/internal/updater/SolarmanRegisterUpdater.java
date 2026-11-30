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
import java.math.MathContext;
import java.math.RoundingMode;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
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
import org.openhab.binding.solarman.internal.util.ModbusRegisterCodec;
import org.openhab.core.library.types.DateTimeType;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.QuantityType;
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
 * @author Ricardo Costa - Advanced profiles and shared compatibility corrections
 */
@NonNullByDefault
public class SolarmanRegisterUpdater {
    private final Logger logger;

    private static final Pattern TIME_PATTERN = Pattern.compile("^([01][0-9]|2[0-3]):([0-5][0-9])$");

    private final SolarmanLoggerConnector solarmanLoggerConnector;
    private final SolarmanProtocol solarmanProtocol;
    private final Map<ChannelUID, ParameterItem> writableChannels;

    public SolarmanRegisterUpdater(Map<ParameterItem, ChannelUID> paramToChannelMapping,
            SolarmanLoggerConnector solarmanLoggerConnector, SolarmanProtocol solarmanProtocol) {
        this(paramToChannelMapping, solarmanLoggerConnector, solarmanProtocol,
                LoggerFactory.getLogger(SolarmanRegisterUpdater.class));
    }

    SolarmanRegisterUpdater(Map<ParameterItem, ChannelUID> paramToChannelMapping,
            SolarmanLoggerConnector solarmanLoggerConnector, SolarmanProtocol solarmanProtocol, Logger logger) {
        this.logger = logger;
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
            case QuantityType<?> quantity -> {
                String unit = channelToUpdate.getUom();
                QuantityType<?> converted = unit == null || unit.isBlank() ? null : quantity.toUnit(unit);
                if (converted == null) {
                    throw new IllegalArgumentException("Command unit is incompatible with the channel");
                }
                yield new DecimalType(converted.toBigDecimal());
            }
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
            if (channelToUpdate.getRegisters().size() < size / Short.BYTES) {
                logger.warn("Channel '{}' needs {} registers for rule {}, but only {} are defined, not writing",
                        channelUID, size / Short.BYTES, channelToUpdate.getRule(),
                        channelToUpdate.getRegisters().size());
                return;
            }
            byte[] data = ModbusRegisterCodec.encode(
                    convertNumericValue(decimalValue, channelToUpdate.getOffset(), channelToUpdate.getScale())
                            .setScale(0, RoundingMode.HALF_UP).toBigIntegerExact(),
                    size / 2, integerValueType == IntegerValueType.SIGNED);
            writeRegisters(channelUID, channelToUpdate, command, data, true);
        }
    }

    private void updateStringRegisters(ChannelUID channelUID, ParameterItem channelToUpdate, Command command) {
        if (command instanceof StringType stringType) {
            byte[] encoded = stringType.toString().getBytes(StandardCharsets.UTF_8);
            int capacity = channelToUpdate.getRegisters().size() * Short.BYTES;
            if (encoded.length > capacity) {
                // Reject oversized multibyte text rather than truncate an encoded character.
                if (encoded.length != stringType.toString().length()) {
                    throw new IllegalArgumentException("UTF-8 string exceeds the configured register capacity");
                }
                logger.warn("String for channel '{}' exceeds {} bytes and will be truncated", channelUID, capacity);
            }
            int length = Math.min((encoded.length + 1) / 2 * 2, capacity);
            if (length == 0) {
                return;
            }
            byte[] data = ByteBuffer.allocate(length).put(encoded, 0, Math.min(encoded.length, length)).array();
            writeRegisters(channelUID, channelToUpdate, command, data, false);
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
                word = token.toLowerCase(Locale.ROOT).startsWith("0x") ? Integer.parseInt(token.substring(2), 16)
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
        ByteBuffer data = ByteBuffer.allocate(words.length * Short.BYTES);
        for (int word : words) {
            data.putShort((short) word);
        }
        writeRegisters(channelUID, channelToUpdate, command, data.array(), false);
    }

    private void updateVersionRegisters(ChannelUID channelUID, ParameterItem channelToUpdate, Command command) {
        logger.warn("Writing Version to logger is not implemented yet");
    }

    private void updateDateTimeRegisters(ChannelUID channelUID, ParameterItem channelToUpdate, Command command) {
        if (command instanceof DateTimeType dateTime && channelToUpdate.getRegisters().size() == 3) {
            ZonedDateTime value = dateTime.getZonedDateTime(ZoneId.systemDefault());
            int year = value.getYear() - 2000;
            if (year < 0 || year > 255) {
                throw new IllegalArgumentException("Device clock year must be between 2000 and 2255");
            }
            byte[] data = ByteBuffer.allocate(6).putShort((short) ((year << 8) | value.getMonthValue()))
                    .putShort((short) ((value.getDayOfMonth() << 8) | value.getHour()))
                    .putShort((short) ((value.getMinute() << 8) | value.getSecond())).array();
            writeRegisters(channelUID, channelToUpdate, command, data, false);
        } else {
            logUnexpectedCommand(channelUID, command);
        }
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
                writeRegisters(channelUID, channelToUpdate, command, data, false);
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
        return decimal.toBigDecimal().divide(scale != null ? scale : BigDecimal.ONE, MathContext.DECIMAL128)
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

    private void writeRegisters(ChannelUID channelUID, ParameterItem item, Command command, byte[] data,
            boolean retryNumericMismatch) {
        if (data.length == 0) {
            return;
        }
        int registerCount = data.length / Short.BYTES;
        if (data.length % Short.BYTES != 0 || registerCount > item.getRegisters().size()) {
            throw new IllegalArgumentException("Payload size exceeds the declared register count");
        }
        List<Integer> registers = item.getRegisters().subList(0, registerCount);
        int firstRegister = registers.stream().mapToInt(Integer::intValue).min().orElseThrow();
        byte[] payload = new byte[data.length];
        for (int i = 0; i < registers.size(); i++) {
            System.arraycopy(data, i * Short.BYTES, payload, (registers.get(i) - firstRegister) * Short.BYTES,
                    Short.BYTES);
        }
        String addresses = registers.stream().map(register -> String.format(Locale.ROOT, "0x%04X", register))
                .collect(Collectors.joining(","));
        try (SolarmanLoggerConnection connection = solarmanLoggerConnector.createConnection()) {
            if (!connection.isConnected()) {
                throw new SolarmanConnectionException("Unable to connect to logger");
            }
            Map<Integer, byte[]> before = readWriteRegisters(connection, firstRegister, registerCount);
            int attempts = retryNumericMismatch ? 2 : 1;
            for (int attempt = 1; attempt <= attempts; attempt++) {
                logger.debug("Writing channel {} registers [{}]: requested={}, payload={}", channelUID, addresses,
                        command, HexUtils.bytesToHex(payload));
                if (!solarmanProtocol.writeRegisters(connection, firstRegister, payload)) {
                    throw new SolarmanConnectionException("Logger rejected the register write");
                }
                Map<Integer, byte[]> after = readWriteRegisters(connection, firstRegister, registerCount);
                if (Arrays.equals(data, registerBytes(registers, after))) {
                    if (!Arrays.equals(registerBytes(registers, before), registerBytes(registers, after))) {
                        logger.info(
                                "Confirmed register change: channel={}, registers=[{}], previous={}, requested={}, confirmed={}",
                                channelUID, addresses, auditValue(item, registers, before), command,
                                auditValue(item, registers, after));
                    } else {
                        logger.debug(
                                "Confirmed unchanged value: channel={}, registers=[{}], requested={}, confirmed={}",
                                channelUID, addresses, command, auditValue(item, registers, after));
                    }
                    return;
                }
                if (item.getRule() == 8) {
                    // A running device clock can advance between the write and the read; do not claim exact success.
                    logger.debug(
                            "Clock write acknowledged without exact confirmation: channel={}, registers=[{}], requested={}, observed={}",
                            channelUID, addresses, command, auditValue(item, registers, after));
                    return;
                }
                logger.warn(
                        "Write confirmation mismatch: channel={}, registers=[{}], requested={}, observed={}, attempt={}/{}",
                        channelUID, addresses, command, auditValue(item, registers, after), attempt, attempts);
                if (attempt < attempts) {
                    logger.warn(
                            "Repeating numeric write after confirmed mismatch: channel={}, registers=[{}], requested={}",
                            channelUID, addresses, command);
                }
            }
            throw new SolarmanConnectionException("Register write did not match device readback at " + addresses);
        } catch (SolarmanException e) {
            logger.warn("Write or confirmation failed: channel={}, registers=[{}], requested={}, reason={}", channelUID,
                    addresses, command, e.getMessage());
            throw new IllegalStateException("Failed to write logger registers: " + e.getMessage(), e);
        }
    }

    private Map<Integer, byte[]> readWriteRegisters(SolarmanLoggerConnection connection, int firstRegister,
            int registerCount) throws SolarmanException {
        Map<Integer, byte[]> values = solarmanProtocol.readRegisters(connection, (byte) 3, firstRegister,
                firstRegister + registerCount - 1);
        for (int index = 0; index < registerCount; index++) {
            byte @Nullable [] word = values.get(firstRegister + index);
            if (word == null || word.length != Short.BYTES) {
                throw new SolarmanConnectionException("Incomplete write audit read at 0x"
                        + String.format(Locale.ROOT, "%04X", firstRegister + index));
            }
        }
        return values;
    }

    private byte[] registerBytes(List<Integer> registers, Map<Integer, byte[]> values) {
        ByteBuffer bytes = ByteBuffer.allocate(registers.size() * Short.BYTES);
        registers.forEach(register -> bytes.put(Objects.requireNonNull(values.get(register))));
        return bytes.array();
    }

    private String auditValue(ParameterItem item, List<Integer> registers, Map<Integer, byte[]> values) {
        if (item.getRule() >= 1 && item.getRule() <= 4) {
            var raw = ModbusRegisterCodec.decode(registers, values, item.getRule() == 2 || item.getRule() == 4);
            if (item.hasLookup()) {
                return Objects
                        .requireNonNull(item.getLookup().stream().filter(option -> option.getKey() == raw.intValue())
                                .map(Lookup::getValue).findFirst().orElse(raw.toString()));
            }
            BigDecimal value = new BigDecimal(raw)
                    .subtract(Objects.requireNonNullElse(item.getOffset(), BigDecimal.ZERO))
                    .multiply(Objects.requireNonNullElse(item.getScale(), BigDecimal.ONE));
            return value.stripTrailingZeros().toPlainString() + " " + Objects.requireNonNullElse(item.getUom(), "");
        }
        if (item.getRule() == 5) {
            return new String(registerBytes(registers, values), StandardCharsets.UTF_8).replace("\u0000", "");
        }
        if (item.getRule() == 9) {
            int time = Short.toUnsignedInt(ByteBuffer.wrap(registerBytes(registers, values)).getShort());
            return String.format(Locale.ROOT, "%02d:%02d", time / 100, time % 100);
        }
        return HexUtils.bytesToHex(registerBytes(registers, values));
    }

    private void logUnexpectedCommand(ChannelUID uid, Command command) {
        logger.warn("Received unexpected command {} ({}) in channel {}", command, command.getClass(), uid);
    }
}

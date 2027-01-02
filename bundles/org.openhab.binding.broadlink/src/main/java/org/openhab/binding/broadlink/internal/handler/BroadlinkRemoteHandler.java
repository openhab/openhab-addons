/*
 * Copyright (c) 2010-2027 Contributors to the openHAB project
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
package org.openhab.binding.broadlink.internal.handler;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.HexFormat;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.broadlink.internal.BroadlinkBindingConstants;
import org.openhab.binding.broadlink.internal.BroadlinkBindingConstants.CodeType;
import org.openhab.binding.broadlink.internal.BroadlinkMappingService;
import org.openhab.binding.broadlink.internal.BroadlinkRemoteDynamicCommandDescriptionProvider;
import org.openhab.binding.broadlink.internal.Utils;
import org.openhab.core.library.types.StringType;
import org.openhab.core.storage.StorageService;
import org.openhab.core.thing.Channel;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.type.ChannelTypeUID;
import org.openhab.core.types.Command;
import org.openhab.core.types.RefreshType;
import org.openhab.core.util.HexUtils;

/**
 * Remote blaster handler superclass
 *
 * @author Cato Sognen - Initial contribution
 * @author John Marshall - V3 rewrite with dynamic command description provider
 * @author Simmon Yau - Send the swept RF frequency when finding an RF packet and poll for learnt RF codes
 */
@NonNullByDefault
public abstract class BroadlinkRemoteHandler extends BroadlinkBaseThingHandler {
    public static final byte COMMAND_BYTE_SEND_CODE = 0x02;

    // IR commands
    public static final byte COMMAND_BYTE_ENTER_LEARNING = 0x03;
    public static final byte COMMAND_BYTE_CHECK_LEARNT_DATA = 0x04;

    // RF commands
    public static final byte COMMAND_BYTE_ENTER_RF_FREQ_LEARNING = 0x19; // Sweep frequency
    public static final byte COMMAND_BYTE_CHECK_RF_FREQ_LEARNING = 0x1A; // Check frequency
    public static final byte COMMAND_BYTE_EXIT_RF_FREQ_LEARNING = 0x1E; // Cancel sweep frequency
    public static final byte COMMAND_BYTE_FIND_RF_PACKET = 0x1B; // Find RF packet
    public static final byte COMMAND_BYTE_CHECK_RF_DATA = 0x4; // Check data

    private final BroadlinkRemoteDynamicCommandDescriptionProvider commandDescriptionProvider;
    private final StorageService storageService;
    protected @Nullable BroadlinkMappingService mappingService;

    // Frequency to tune capture to, in MHz, after the last RF sweep.
    // Null until a sweep has found a frequency.
    private @Nullable Double rfFrequency;

    private static final double RF_FREQUENCY_315_MHZ = 315.00;
    private static final double RF_FREQUENCY_433_MHZ = 433.92;
    private static final double RF_FREQUENCY_SNAP_TOLERANCE_MHZ = 0.1;

    private static double snapToStandardFrequency(double sweptFrequency) {
        if (Math.abs(sweptFrequency - RF_FREQUENCY_433_MHZ) <= RF_FREQUENCY_SNAP_TOLERANCE_MHZ) {
            return RF_FREQUENCY_433_MHZ;
        }
        if (Math.abs(sweptFrequency - RF_FREQUENCY_315_MHZ) <= RF_FREQUENCY_SNAP_TOLERANCE_MHZ) {
            return RF_FREQUENCY_315_MHZ;
        }
        return sweptFrequency;
    }

    public BroadlinkRemoteHandler(Thing thing,
            BroadlinkRemoteDynamicCommandDescriptionProvider commandDescriptionProvider,
            StorageService storageService) {
        super(thing);
        this.commandDescriptionProvider = commandDescriptionProvider;
        this.storageService = storageService;
    }

    @Override
    public void initialize() {
        super.initialize();
        this.mappingService = new BroadlinkMappingService(commandDescriptionProvider,
                new ChannelUID(thing.getUID(), BroadlinkBindingConstants.COMMAND_CHANNEL),
                new ChannelUID(thing.getUID(), BroadlinkBindingConstants.RF_COMMAND_CHANNEL), this.storageService);
    }

    @Override
    public void dispose() {
        BroadlinkMappingService mappingService = this.mappingService;
        if (mappingService != null) {
            mappingService.dispose();
            this.mappingService = null;
        }
        super.dispose();
    }

    protected byte @Nullable [] sendCommand(byte commandByte, String purpose) {
        return sendCommand(commandByte, new byte[0], purpose);
    }

    protected byte @Nullable [] sendCommand(byte commandByte, byte[] codeBytes, String purpose) {
        try {
            ByteArrayOutputStream outputStream = buildCommandMessage(commandByte, codeBytes);
            byte[] padded = Utils.padTo(outputStream.toByteArray(), 16);
            byte[] message = buildMessage((byte) 0x6a, padded);
            return sendAndReceiveDatagram(message, purpose);
        } catch (IOException e) {
            updateState(BroadlinkBindingConstants.LEARNING_CONTROL_CHANNEL,
                    new StringType("Error found during when entering IR learning mode"));
            logger.warn("Exception while sending command", e);
        }

        return null;
    }

    protected void sendCode(byte[] code) {
        logger.debug("Sending code: {}", Utils.toHexString(code));
        sendCommand(COMMAND_BYTE_SEND_CODE, code, "send remote code");
    }

    protected ByteArrayOutputStream buildCommandMessage(byte commandByte, byte[] codeBytes) throws IOException {
        ByteArrayOutputStream outputStream = new ByteArrayOutputStream();
        byte[] preamble = new byte[4];
        preamble[0] = commandByte;
        outputStream.write(preamble);
        if (codeBytes.length > 0) {
            outputStream.write(codeBytes);
        }

        return outputStream;
    }

    protected byte[] extractResponsePayload(byte[] responseBytes) throws IOException {
        byte decryptedResponse[] = decodeDevicePacket(responseBytes);
        // Interesting stuff begins at the fourth byte
        return Utils.slice(decryptedResponse, 4, decryptedResponse.length);
    }

    private void handleIRCommand(String irCommand, boolean replacement) {
        try {
            String message = "";
            if (replacement) {
                message = "Modifying ";
            } else {
                message = "Adding ";
            }

            BroadlinkMappingService mappingService = this.mappingService;
            if (mappingService == null) {
                logger.warn("Mapping service is null, this should not happen");
                updateState(BroadlinkBindingConstants.LEARNING_CONTROL_CHANNEL, new StringType("NULL"));
                return;
            }

            byte[] response = sendCommand(COMMAND_BYTE_CHECK_LEARNT_DATA, "send learnt code check command");

            if (response == null) {
                logger.warn("Got nothing back while getting learnt code");
                updateState(BroadlinkBindingConstants.LEARNING_CONTROL_CHANNEL, new StringType("NULL"));
            } else {
                logger.debug("Received response with length {}", response.length);
                String hexString = Utils.toHexString(extractResponsePayload(response));
                String cmdLabel = null;
                if (replacement) {
                    cmdLabel = mappingService.replaceCode(irCommand, hexString, CodeType.IR);
                    message = "modified";
                } else {
                    cmdLabel = mappingService.storeCode(irCommand, hexString, CodeType.IR);
                    message = "saved";
                }
                if (cmdLabel != null) {
                    logger.info("Learnt code '{}' ", hexString);
                    updateState(BroadlinkBindingConstants.LEARNING_CONTROL_CHANNEL,
                            new StringType("IR command " + irCommand + " " + message));
                } else {
                    if (replacement) {
                        logger.debug("Command label not previously stored. Skipping");
                        updateState(BroadlinkBindingConstants.LEARNING_CONTROL_CHANNEL,
                                new StringType("IR command " + irCommand + " does not exist"));
                    } else {
                        logger.debug("Command label previously stored. Skipping");
                        updateState(BroadlinkBindingConstants.LEARNING_CONTROL_CHANNEL,
                                new StringType("IR command " + irCommand + " already  exists"));
                    }
                }
            }
        } catch (IOException e) {
            logger.warn("Exception while attempting to check learnt code: {}", e.getMessage(), e);
            updateState(BroadlinkBindingConstants.LEARNING_CONTROL_CHANNEL, new StringType("NULL"));
        }
    }

    @SuppressWarnings("null")
    private void deleteIRCommand(String irCommand) {
        updateState(BroadlinkBindingConstants.LEARNING_CONTROL_CHANNEL,
                new StringType(BroadlinkBindingConstants.LEARNING_CONTROL_COMMAND_DELETE));
        updateState(BroadlinkBindingConstants.LEARNING_CONTROL_CHANNEL,
                new StringType("Deleting IR command " + irCommand + "..."));
        String cmdLabel = mappingService.deleteCode(irCommand, CodeType.IR);
        if (cmdLabel != null) {
            updateState(BroadlinkBindingConstants.LEARNING_CONTROL_CHANNEL,
                    new StringType("IR command " + irCommand + " deleted"));
        } else {
            updateState(BroadlinkBindingConstants.LEARNING_CONTROL_CHANNEL,
                    new StringType("IR command " + irCommand + " not found"));
        }
    }

    void handleLearningCommand(String learningCommand) {
        logger.trace("Sending learning-channel command {}", learningCommand);
        switch (learningCommand) {
            case BroadlinkBindingConstants.LEARNING_CONTROL_COMMAND_LEARN: {
                updateState(BroadlinkBindingConstants.LEARNING_CONTROL_CHANNEL,
                        new StringType(BroadlinkBindingConstants.LEARNING_CONTROL_COMMAND_LEARN));
                sendCommand(COMMAND_BYTE_ENTER_LEARNING, "enter remote code learning mode");
                updateState(BroadlinkBindingConstants.LEARNING_CONTROL_CHANNEL,
                        new StringType(BroadlinkBindingConstants.LEARNING_CONTROL_COMMAND_LEARN + " done"));
                break;
            }
            case BroadlinkBindingConstants.LEARNING_CONTROL_COMMAND_CHECK: {
                handleIRCommand(thingConfig.getNameOfCommandToLearn(), false);
                break;
            }
            case BroadlinkBindingConstants.LEARNING_CONTROL_COMMAND_MODIFY: {
                handleIRCommand(thingConfig.getNameOfCommandToLearn(), true);
                break;
            }
            case BroadlinkBindingConstants.LEARNING_CONTROL_COMMAND_DELETE: {
                deleteIRCommand(thingConfig.getNameOfCommandToLearn());
                break;
            }
            default: {
                logger.warn("Unrecognised learning channel command: {}", learningCommand);
            }
        }
    }

    @Override
    public void handleCommand(ChannelUID channelUID, Command command) {
        if (!Utils.isOnline(getThing())) {
            logger.debug("Can't handle command {} because handler for thing {} is not ONLINE", command,
                    getThing().getLabel());
            return;
        }
        if (command instanceof RefreshType) {
            updateItemStatus();
            return;
        }

        ChannelTypeUID channelTypeUID = extractChannelType(channelUID, command);
        if (channelTypeUID == null) {
            return;
        }

        switch (channelTypeUID.getId()) {
            case BroadlinkBindingConstants.COMMAND_CHANNEL: {
                byte code[] = lookupIRCode(command, channelUID);
                if (code != null) {
                    sendCode(code);
                } else {
                    logger.warn("Cannot find the data to send out for command {}", command.toString());
                }
                break;
            }
            case BroadlinkBindingConstants.RF_COMMAND_CHANNEL: {
                byte code[] = lookupRFCode(command, channelUID);
                if (code != null) {
                    sendCode(code);
                } else {
                    logger.warn("Cannot find the data to send out for command {}", command.toString());
                }
                break;
            }
            case BroadlinkBindingConstants.LEARNING_CONTROL_CHANNEL: {
                handleLearningCommand(command.toString());
                break;
            }
            case BroadlinkBindingConstants.RF_LEARNING_CONTROL_CHANNEL: {
                switch (command.toString()) {
                    case BroadlinkBindingConstants.LEARNING_CONTROL_COMMAND_LEARN: {
                        handleFindRFFrequencies();
                        break;
                    }
                    case BroadlinkBindingConstants.LEARNING_CONTROL_COMMAND_CHECK: {
                        handleFindRFCommand(false);
                        break;
                    }
                    case BroadlinkBindingConstants.LEARNING_CONTROL_COMMAND_MODIFY: {
                        handleFindRFCommand(true);
                        break;
                    }
                    case BroadlinkBindingConstants.LEARNING_CONTROL_COMMAND_DELETE: {
                        deleteRFCommand();
                        break;
                    }
                    default: {
                        logger.debug("Thing {} has unknown RF learning command '{}'", getThing().getLabel(), command);
                        break;
                    }
                }
                break;
            }
            default:
                logger.debug("Thing {} has unknown channel type '{}'", getThing().getLabel(), channelTypeUID.getId());
                break;
        }
    }

    protected @Nullable ChannelTypeUID extractChannelType(ChannelUID channelUID, Command command) {
        Channel channel = thing.getChannel(channelUID.getId());
        if (channel == null) {
            logger.warn("Unexpected null channel while handling command {}", command.toFullString());
            return null;
        }
        ChannelTypeUID channelTypeUID = channel.getChannelTypeUID();
        if (channelTypeUID == null) {
            logger.warn("Unexpected null channelTypeUID while handling command {}", command.toFullString());
            return null;
        }
        return channelTypeUID;
    }

    private byte @Nullable [] lookupIRCode(Command command, ChannelUID channelUID) {
        byte code[] = null;
        BroadlinkMappingService mappingService = this.mappingService;
        if (mappingService == null) {
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "Mapping service not defined.");
            return null;
        }

        String value = mappingService.lookupCode(command.toString(), CodeType.IR);

        if (value == null || value.isEmpty()) {
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR,
                    "No entries found for command in map file, or the file is missing.");
            return null;
        }

        code = HexUtils.hexToBytes(value);

        logger.debug("Transformed command '{}' for thing {}", command, getThing().getLabel());
        return code;
    }

    private byte @Nullable [] lookupRFCode(Command command, ChannelUID channelUID) {
        byte code[] = null;

        BroadlinkMappingService mappingService = this.mappingService;
        if (mappingService == null) {
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "Mapping service not defined.");
            return null;
        }

        String value = mappingService.lookupCode(command.toString(), CodeType.RF);

        if (value == null || value.isEmpty()) {
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR,
                    "No entries found for command " + command + " in RF map file, or the file is missing.");
            return null;
        }

        code = HexUtils.hexToBytes(value);

        logger.debug("Transformed command '{}' for thing {}", command, getThing().getLabel());
        return code;
    }

    void handleFindRFFrequencies() {
        // Let the user know we are processing his / her command
        updateState(BroadlinkBindingConstants.RF_LEARNING_CONTROL_CHANNEL,
                new StringType(BroadlinkBindingConstants.LEARNING_CONTROL_COMMAND_LEARN));
        updateState(BroadlinkBindingConstants.LEARNING_CONTROL_CHANNEL, new StringType("Learning new RF code..."));
        rfFrequency = null;
        sendCommand(COMMAND_BYTE_ENTER_RF_FREQ_LEARNING, "Enter remote rf frequency learning mode");
        boolean freqFound = false;

        long timeout = System.currentTimeMillis() + 30 * 1000;
        HexFormat hex = HexFormat.of();

        try {
            while ((System.currentTimeMillis() < timeout) && (!freqFound)) {
                TimeUnit.MILLISECONDS.sleep(500);
                logger.trace("Checking rf frequency");
                byte[] resp = (sendCommand(COMMAND_BYTE_CHECK_RF_FREQ_LEARNING, "check rf frequency"));
                if (resp != null) {
                    resp = extractResponsePayload(resp);
                    logger.trace("Response: {}", hex.formatHex(resp));
                    // A frequency reply is a found flag followed by the
                    // frequency as a little-endian unsigned 32-bit value
                    // in kHz, as in python-broadlink's check_frequency().
                    // Shorter replies mean no frequency yet, so keep
                    // polling instead of indexing into them.
                    if (resp.length >= 5 && resp[0] == 1) {
                        double sweptFrequency = ((resp[1] & 0xFF) | ((resp[2] & 0xFF) << 8) | ((resp[3] & 0xFF) << 16)
                                | ((resp[4] & 0xFF) << 24)) / 1000.0;
                        rfFrequency = snapToStandardFrequency(sweptFrequency);
                        freqFound = true;
                        logger.trace("Freq found: {} MHz (swept {})", rfFrequency, sweptFrequency);
                    }
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            logger.warn("RF learning interrupted: {}", e.getMessage());
            freqFound = false;
        } catch (IOException e) {
            logger.warn("RF learning unexpected interrupted: {}", e.getMessage());
            freqFound = false;
        }

        if (!freqFound) {
            rfFrequency = null;
            sendCommand(COMMAND_BYTE_EXIT_RF_FREQ_LEARNING, "exit remote rf frequency learning mode");
            logger.info("No RF frequency found.");
            updateState(BroadlinkBindingConstants.RF_LEARNING_CONTROL_CHANNEL, new StringType("NULL"));
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "Cannot locate the appropriate RF frequency.");
            return;
        }

        // Finding the frequency only arms the capture; the code itself is
        // retrieved later by CHECK, so do not claim a code was learnt yet.
        updateState(BroadlinkBindingConstants.RF_LEARNING_CONTROL_CHANNEL,
                new StringType("RF frequency found: " + rfFrequency + " MHz - press remote button again, then CHECK"));
    }

    void handleFindRFCommand(boolean replacement) {
        String statusInfo = (replacement) ? "Replacing" : "Adding";
        statusInfo = statusInfo + " RF command " + thingConfig.getNameOfCommandToLearn() + "..";
        updateState(BroadlinkBindingConstants.RF_LEARNING_CONTROL_CHANNEL, new StringType(statusInfo));

        BroadlinkMappingService mappingService = this.mappingService;
        if (mappingService == null) {
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "Mapping service not defined.");
            return;
        }

        Double frequency = rfFrequency;
        if (frequency == null) {
            logger.warn("No RF frequency found, run LEARN (frequency sweep) before CHECK");
            updateState(BroadlinkBindingConstants.RF_LEARNING_CONTROL_CHANNEL,
                    new StringType("No RF frequency found - LEARN first, then CHECK"));
            return;
        }

        // Tune capture to the swept frequency, as in python-broadlink's
        // find_rf_packet(): a little-endian unsigned 32-bit value in kHz.
        // Sending 0x1B with no payload leaves the device on the coarse
        // sweep step, which fails to decode many remotes (e.g. 433.92 MHz).
        int frequencyKhz = (int) Math.round(frequency * 1000.0);
        byte[] frequencyPayload = { (byte) (frequencyKhz & 0xFF), (byte) ((frequencyKhz >> 8) & 0xFF),
                (byte) ((frequencyKhz >> 16) & 0xFF), (byte) ((frequencyKhz >> 24) & 0xFF) };
        sendCommand(COMMAND_BYTE_FIND_RF_PACKET, frequencyPayload, "find the rf packet data");

        byte[] learntPayload = pollForLearnedRFCode();
        if (learntPayload == null) {
            updateState(BroadlinkBindingConstants.RF_LEARNING_CONTROL_CHANNEL, new StringType("No data found"));
            return;
        }

        String hexString = Utils.toHexString(learntPayload);
        String cmdLabel;
        if (replacement) {
            cmdLabel = mappingService.replaceCode(thingConfig.getNameOfCommandToLearn(), hexString, CodeType.RF);
        } else {
            cmdLabel = mappingService.storeCode(thingConfig.getNameOfCommandToLearn(), hexString, CodeType.RF);
        }
        if (cmdLabel != null) {
            logger.info("Learnt code '{}' ", hexString);
            updateState(BroadlinkBindingConstants.RF_LEARNING_CONTROL_CHANNEL, new StringType(
                    "RF command " + thingConfig.getNameOfCommandToLearn() + (replacement ? " updated" : " saved")));
        } else if (replacement) {
            updateState(BroadlinkBindingConstants.RF_LEARNING_CONTROL_CHANNEL,
                    new StringType("RF command " + thingConfig.getNameOfCommandToLearn() + " does not exist"));
        } else {
            updateState(BroadlinkBindingConstants.RF_LEARNING_CONTROL_CHANNEL,
                    new StringType("RF command " + thingConfig.getNameOfCommandToLearn() + " already exists"));
        }
    }

    /**
     * Whether a CHECK reply carries a learnt RF code, identified by its
     * first byte. RM4 Pro devices return 0xb1; older RM Pro devices return
     * 0xb2 (433 MHz) or 0xd7 (315 MHz).
     */
    private static boolean isLearnedRFCode(byte[] payload) {
        return payload.length > 0 && switch (payload[0]) {
            case (byte) 0xb1, (byte) 0xb2, (byte) 0xd7 -> true;
            default -> false;
        };
    }

    /**
     * Poll the device for a learnt RF code instead of trusting a single
     * CHECK response, mirroring {@link #pollForLearnedIRCode()}. While no
     * code has been captured yet the device either reports an error or
     * returns a payload that is not a learnt code; storing such a payload
     * as if it were a code produced bogus (e.g. empty) entries. Returns
     * {@code null} if no code appeared within the timeout.
     */
    private byte @Nullable [] pollForLearnedRFCode() {
        long timeout = System.currentTimeMillis() + 30 * 1000;
        while (System.currentTimeMillis() < timeout) {
            try {
                byte[] response = sendCommand(COMMAND_BYTE_CHECK_RF_DATA, "check the rf packet data");
                if (response != null) {
                    byte[] payload = extractResponsePayload(response);
                    // Rejecting non-code payloads keeps empty or
                    // non-code replies out of the code store.
                    if (isLearnedRFCode(payload)) {
                        return payload;
                    }
                    logger.debug("No learnt RF code yet, retrying...");
                }
            } catch (IOException e) {
                logger.debug("Learnt RF code not ready yet: {}", e.getMessage());
            }
            try {
                TimeUnit.MILLISECONDS.sleep(500);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return null;
            }
        }
        logger.debug("Timed out waiting for learnt RF code");
        return null;
    }

    private void deleteRFCommand() {
        updateState(BroadlinkBindingConstants.RF_LEARNING_CONTROL_CHANNEL,
                new StringType("Deleting RF command " + thingConfig.getNameOfCommandToLearn() + "..."));

        BroadlinkMappingService mappingService = this.mappingService;
        if (mappingService == null) {
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "Mapping service not defined.");
            return;
        }

        String cmdLabel = mappingService.deleteCode(thingConfig.getNameOfCommandToLearn(), CodeType.RF);
        if (cmdLabel != null) {
            updateState(BroadlinkBindingConstants.RF_LEARNING_CONTROL_CHANNEL,
                    new StringType("RF command " + thingConfig.getNameOfCommandToLearn() + " deleted"));
        } else {
            updateState(BroadlinkBindingConstants.RF_LEARNING_CONTROL_CHANNEL,
                    new StringType("RF command " + thingConfig.getNameOfCommandToLearn() + " not found"));
        }
    }
}

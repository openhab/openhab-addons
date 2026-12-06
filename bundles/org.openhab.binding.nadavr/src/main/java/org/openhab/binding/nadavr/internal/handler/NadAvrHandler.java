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
package org.openhab.binding.nadavr.internal.handler;

import static org.openhab.binding.nadavr.internal.NadAvrBindingConstants.*;

import java.math.BigDecimal;
import java.nio.file.InvalidPathException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.nadavr.internal.NadAvrConfiguration;
import org.openhab.binding.nadavr.internal.NadException;
import org.openhab.binding.nadavr.internal.NadModel;
import org.openhab.binding.nadavr.internal.connector.NadConnector;
import org.openhab.binding.nadavr.internal.connector.NadEventListener;
import org.openhab.binding.nadavr.internal.connector.NadIpConnector;
import org.openhab.binding.nadavr.internal.connector.NadTunerMonitor;
import org.openhab.binding.nadavr.internal.nadcp.NadCommand;
import org.openhab.binding.nadavr.internal.nadcp.NadCommand.Prefix;
import org.openhab.binding.nadavr.internal.nadcp.NadMessage;
import org.openhab.binding.nadavr.internal.nadcp.NadUnsupportedCommandTypeException;
import org.openhab.binding.nadavr.internal.state.NadAvrInputSourceList;
import org.openhab.binding.nadavr.internal.state.NadAvrState;
import org.openhab.binding.nadavr.internal.state.NadAvrStateChangedListener;
import org.openhab.binding.nadavr.internal.state.NadAvrStateDescriptionProvider;
import org.openhab.binding.nadavr.internal.state.NadPopulateInputs;
import org.openhab.binding.nadavr.internal.state.NadTunerPresetNameList;
import org.openhab.binding.nadavr.internal.xml.NadTunerPresets;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.thing.Channel;
import org.openhab.core.thing.ChannelGroupUID;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.binding.BaseThingHandler;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.types.Command;
import org.openhab.core.types.State;
import org.openhab.core.types.StateOption;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The {@link NadAvrHandler} connects to a NAD receiver, sends the commands of its channels and updates their states
 * from the messages the receiver sends.
 *
 * @author Dave J Schoepel - Initial contribution
 */
@NonNullByDefault
public class NadAvrHandler extends BaseThingHandler implements NadAvrStateChangedListener, NadEventListener {

    private final Logger logger = LoggerFactory.getLogger(NadAvrHandler.class);

    private static final int CONNECTION_CHECK_SECONDS = 5;
    private static final long PROBE_AFTER_SECONDS = 15;
    private static final long NO_RESPONSE_AFTER_SECONDS = 25;
    // Reconnect every second connection check, every 10 s
    private static final int RECONNECT_CHECKS = 2;

    private static final List<NadCommand> ZONE_REFRESH_QUERIES = List.of(NadCommand.POWER_QUERY, NadCommand.MODEL_QUERY,
            NadCommand.SLEEP_QUERY, NadCommand.INPUT_SOURCE_QUERY, NadCommand.VOLUME_QUERY,
            NadCommand.LISTENING_MODE_QUERY, NadCommand.MUTE_QUERY, NadCommand.VOLUME_CONTROL_QUERY,
            NadCommand.VOLUME_FIXED_QUERY);
    private static final List<NadCommand> TUNER_REFRESH_QUERIES = List.of(NadCommand.TUNER_BAND_QUERY,
            NadCommand.TUNER_AM_FREQUENCY_QUERY, NadCommand.TUNER_FM_FREQUENCY_QUERY, NadCommand.TUNER_FM_MUTE_QUERY,
            NadCommand.TUNER_FM_RDS_TEXT_QUERY, NadCommand.TUNER_FM_RDS_NAME_QUERY, NadCommand.TUNER_FM_BLEND_QUERY,
            NadCommand.TUNER_PRESET_QUERY, NadCommand.TUNER_XM_CHANNEL_QUERY);

    private @Nullable ScheduledFuture<?> connectionJob;
    private @Nullable ScheduledFuture<?> requestDeviceDetailsJob;
    private @Nullable ScheduledFuture<?> tunerRefreshJob;

    private NadAvrConfiguration config = new NadAvrConfiguration();
    private NadAvrStateDescriptionProvider stateDescriptionProvider;

    private NadConnector connector = new NadIpConnector("127.0.0.1", 23, "OH-binding-nadavr");
    private final NadAvrInputSourceList sourceNames = new NadAvrInputSourceList();
    private NadPopulateInputs populateInputs;
    private NadAvrState nadavrState = new NadAvrState(this);
    private NadTunerMonitor tunerMonitor = new NadTunerMonitor(connector, config, nadavrState, scheduler);
    // Only used by the connection job
    private int checksUntilReconnect;
    // Messages can still arrive from a connection that dispose() is closing
    private volatile boolean disposed;

    // RDS text arrives in segments: it is published after two identical reads in a row
    private String lastRdsRead = "";
    private String publishedRds = "";

    public NadAvrHandler(Thing thing, NadAvrStateDescriptionProvider stateDescriptionProvider) {
        super(thing);
        this.stateDescriptionProvider = stateDescriptionProvider;
        this.populateInputs = new NadPopulateInputs(thing.getUID(), config, connector, stateDescriptionProvider,
                sourceNames, true, 10, scheduler);
    }

    @Override
    public void initialize() {
        logger.debug("Start initializing handler for thing {}", getThing().getUID());
        disposed = false;
        config = getConfigAs(NadAvrConfiguration.class);
        if (!checkConfiguration(config)) {
            return;
        }
        logger.debug("Using configuration: {}", config);

        configureZoneChannels();
        if (config.enableTunerSupport) {
            populateTunerPresets();
            populateTunerBands();
        }

        connector = createConnector();
        updateStatus(ThingStatus.UNKNOWN);
        scheduleConnectionJob();

        // Reads the input names once the device is verified, see onDeviceVerified()
        populateInputs = new NadPopulateInputs(thing.getUID(), config, connector, stateDescriptionProvider, sourceNames,
                true, getNumberOfInputSources(), scheduler);
        tunerMonitor = new NadTunerMonitor(connector, config, nadavrState, scheduler);
        if (config.enableTunerSupport) {
            tunerMonitor.start();
        }

        if (config.refreshInterval > 0) {
            cancelRequestDeviceDetailsJob();
            requestDeviceDetailsJob = scheduler.scheduleWithFixedDelay(() -> {
                logger.debug("Send item state requests to NAD Receiver @{}", connector.getConnectionName());
                requestDeviceDetails();
            }, config.refreshInterval, config.refreshInterval, TimeUnit.SECONDS);
        }
    }

    /**
     * @return a new, not yet opened connection to the device of the configuration
     */
    protected NadConnector createConnector() {
        return new NadIpConnector(config.ipAddress, config.telnetPort, "OH-binding-" + getThing().getUID());
    }

    @Override
    public void dispose() {
        logger.debug("Disposing handler for thing {}", getThing().getUID());
        disposed = true;
        // Stop everything that could reopen the connection or send on it before closing it
        cancelConnectionJob();
        cancelRequestDeviceDetailsJob();
        // Waits for a message being processed, so that nothing it starts can outlive the jobs stopped below
        closeConnection();
        ScheduledFuture<?> job = tunerRefreshJob;
        if (job != null) {
            job.cancel(true);
            tunerRefreshJob = null;
        }
        populateInputs.stopPi();
        tunerMonitor.stop();
        stateDescriptionProvider.removeOptions(thing.getUID());
        super.dispose();
    }

    private boolean checkConfiguration(NadAvrConfiguration config) {
        if (config.ipAddress.isBlank()) {
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "@text/offline.conf-error-no-ip-address");
            return false;
        }
        int maxZones = getMaxZones();
        if (config.zoneCount < 1 || config.zoneCount > maxZones) {
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR,
                    "@text/offline.conf-error-zone-count [\"" + maxZones + "\"]");
            return false;
        }

        nadavrState.setTunerPresets(Map.of());
        if (config.enablePresetNames && config.enableTunerSupport) {
            if (config.presetNamesFilePath.isBlank()) {
                updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "@text/offline.conf-error-no-preset-file");
                return false;
            }
            try {
                nadavrState.setTunerPresets(NadTunerPresets.load(NadTunerPresets.resolve(config.presetNamesFilePath)));
            } catch (NadException | InvalidPathException e) {
                String reason = String.valueOf(e.getMessage()).replace('"', '\'');
                updateStatus(ThingStatusDetail.CONFIGURATION_ERROR,
                        "@text/offline.conf-error-preset-file [\"" + reason + "\"]");
                return false;
            }
        }
        return true;
    }

    // 4 for the generic thing type
    private int getMaxZones() {
        NadModel model = NadModel.find(thing.getThingTypeUID().getId());
        return model != null ? model.getMaxZones() : 4;
    }

    // 10 for the generic thing type
    private int getNumberOfInputSources() {
        NadModel model = NadModel.find(thing.getThingTypeUID().getId());
        return model != null ? model.getNumberOfInputSources() : 10;
    }

    // Groups removed for a lower zone count are created again from the thing type when the count goes up
    private void configureZoneChannels() {
        ThingHandlerCallback callback = getCallback();
        List<Channel> channels = new ArrayList<>(thing.getChannels());
        boolean changed = false;
        for (int zone = 2; zone <= getMaxZones(); zone++) {
            String groupId = "zone" + zone;
            boolean present = channels.stream().anyMatch(channel -> groupId.equals(channel.getUID().getGroupId()));
            if (zone > config.zoneCount && present) {
                channels.removeIf(channel -> groupId.equals(channel.getUID().getGroupId()));
                changed = true;
            } else if (zone <= config.zoneCount && !present && callback != null) {
                callback.createChannelBuilders(new ChannelGroupUID(thing.getUID(), groupId), ZONE_GROUP_TYPE)
                        .forEach(builder -> channels.add(builder.build()));
                changed = true;
            }
        }
        if (changed) {
            updateThing(editThing().withChannels(channels).build());
        }
    }

    private void scheduleConnectionJob() {
        cancelConnectionJob();
        checksUntilReconnect = 0;
        connectionJob = scheduler.scheduleWithFixedDelay(this::checkConnection, 1, CONNECTION_CHECK_SECONDS,
                TimeUnit.SECONDS);
    }

    /*
     * The receiver only sends when asked or when something changes, so a quiet connection is probed before it is
     * given up. A receiver behind a serial to Ethernet converter can only be found missing this way: the converter
     * keeps the connection open.
     */
    private void checkConnection() {
        if (disposed) {
            return;
        }
        if (connector.isConnected()) {
            long quietSeconds = connector.getSecondsSinceLastMessage();
            if (quietSeconds >= NO_RESPONSE_AFTER_SECONDS) {
                logger.debug("No reply from NAD device @{} for {} s, closing the connection",
                        connector.getConnectionName(), quietSeconds);
                closeConnection();
                updateStatus(ThingStatusDetail.COMMUNICATION_ERROR, "@text/offline.comm-error-no-response");
                checksUntilReconnect = RECONNECT_CHECKS;
            } else if (quietSeconds >= PROBE_AFTER_SECONDS) {
                try {
                    connector.sendCommand(NadConnector.modelQuery());
                } catch (NadException e) {
                    logger.debug("Probing NAD device @{} failed: {}", connector.getConnectionName(), e.getMessage());
                }
            }
            return;
        }
        if (--checksUntilReconnect > 0) {
            return;
        }
        checksUntilReconnect = RECONNECT_CHECKS;
        logger.debug("Trying to reconnect...");
        closeConnection();
        // The thing goes ONLINE when the receiver answers the model query
        if (!openConnection() && !disposed) {
            updateStatus(ThingStatusDetail.COMMUNICATION_ERROR, "@text/offline.comm-error-reconnection");
        }
    }

    private void cancelConnectionJob() {
        ScheduledFuture<?> connectionJob = this.connectionJob;
        if (connectionJob != null && !connectionJob.isCancelled()) {
            connectionJob.cancel(true);
            this.connectionJob = null;
        }
    }

    private void cancelRequestDeviceDetailsJob() {
        ScheduledFuture<?> requestDeviceDetailsJob = this.requestDeviceDetailsJob;
        if (requestDeviceDetailsJob != null && !requestDeviceDetailsJob.isCancelled()) {
            requestDeviceDetailsJob.cancel(true);
            this.requestDeviceDetailsJob = null;
        }
    }

    private boolean openConnection() {
        connector.addEventListener(this);
        try {
            connector.open();
            // dispose() ran during the connect, before there was a connection for it to close
            if (disposed) {
                closeConnection();
                return false;
            }
            // Nothing else is sent until the reply shows that this is the expected device
            connector.sendCommand(NadConnector.modelQuery());
        } catch (NadException e) {
            logger.debug("openConnection() failed", e);
        }
        logger.debug("openConnection(): {}", connector.isConnected() ? "connected" : "disconnected");
        return connector.isConnected();
    }

    // A different model closes the connection for good, so that no command reaches a device it was not meant for
    private void verifyDevice(String reportedModel) {
        NadModel expected = NadModel.find(thing.getThingTypeUID().getId());
        if (expected == null || expected.getId().equalsIgnoreCase(reportedModel)) {
            logger.debug("NAD device @{} is a {}", connector.getConnectionName(), reportedModel);
            connector.setVerified();
            onDeviceVerified(reportedModel);
            return;
        }
        logger.debug("NAD device @{} is a {}, not a {}: not using it", connector.getConnectionName(), reportedModel,
                expected.getId());
        cancelConnectionJob();
        closeConnection();
        updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "@text/offline.conf-error-wrong-model [\""
                + config.ipAddress + "\", \"" + reportedModel + "\", \"" + expected.getId() + "\"]");
    }

    private void onDeviceVerified(String model) {
        updateStatus(ThingStatus.ONLINE);
        nadavrState.setModelName(ZONE1, model);
        if (getNumberOfInputSources() > 0 && !populateInputs.isRunning()) {
            populateInputs.startPi();
        }
        scheduler.execute(this::requestDeviceDetails);
    }

    // Not synchronized: closing waits for the reader thread, which needs the handler's lock to update states
    private void closeConnection() {
        connector.removeEventListener(this);
        connector.close();
    }

    @Override
    public void handleCommand(ChannelUID channelUID, Command command) {
        if (!connector.isVerified()) {
            logger.debug("Ignoring command {} for channel {}: the device is not verified", command, channelUID.getId());
            return;
        }
        try {
            switch (channelUID.getId()) {
                case CHANNEL_TUNER_BAND:
                    connector.sendTunerBandCommand(command, Prefix.Tuner);
                    break;
                case CHANNEL_TUNER_AM_FREQUENCY:
                    connector.sendTunerAmFrequencyCommand(command, Prefix.Tuner);
                    break;
                case CHANNEL_TUNER_FM_FREQUENCY:
                    connector.sendTunerFmFrequencyCommand(command, Prefix.Tuner);
                    break;
                case CHANNEL_TUNER_FM_MUTE:
                    connector.sendTunerFmMuteCommand(command, Prefix.Tuner);
                    break;
                case CHANNEL_TUNER_PRESET:
                    connector.sendTunerPresetCommand(command, Prefix.Tuner);
                    break;
                case CHANNEL_TUNER_FM_RDS_TEXT:
                    connector.sendTunerFmRdsTextCommand(command, Prefix.Tuner);
                    break;
                case CHANNEL_TUNER_FM_RDS_NAME:
                    connector.sendTunerFmRdsNameCommand(command, Prefix.Tuner);
                    break;
                case CHANNEL_TUNER_FM_BLEND:
                    connector.sendTunerFmBlendCommand(command, Prefix.Tuner);
                    break;
                case CHANNEL_TUNER_XM_CHANNEL:
                    connector.sendTunerXMChannelCommand(command, Prefix.Tuner);
                    break;
                case CHANNEL_MAIN_POWER:
                    connector.sendPowerCommand(command, Prefix.Main);
                    break;
                case CHANNEL_MAIN_MODEL:
                    connector.sendModelQueryCommand(command, Prefix.Main);
                    break;
                case CHANNEL_MAIN_SLEEP:
                    connector.sendSleepCommand(command, Prefix.Main);
                    break;
                case CHANNEL_MAIN_LISTENING_MODE:
                    connector.sendListeningModeCommand(command, Prefix.Main);
                    break;
                case CHANNEL_MAIN_MUTE:
                    connector.sendMuteCommand(command, Prefix.Main);
                    break;
                case CHANNEL_MAIN_VOLUME:
                    connector.sendVolumeCommand(command, Prefix.Main);
                    break;
                case CHANNEL_MAIN_VOLUME_DB:
                    connector.sendVolumeCommand(command, Prefix.Main);
                    break;
                case CHANNEL_MAIN_SOURCE:
                    connector.sendSourceCommand(command, Prefix.Main);
                    break;
                case CHANNEL_ZONE2_POWER:
                    connector.sendPowerCommand(command, Prefix.Zone2);
                    break;
                case CHANNEL_ZONE2_MUTE:
                    connector.sendMuteCommand(command, Prefix.Zone2);
                    break;
                case CHANNEL_ZONE2_VOLUME:
                    connector.sendVolumeCommand(command, Prefix.Zone2);
                    break;
                case CHANNEL_ZONE2_VOLUME_DB:
                    connector.sendVolumeCommand(command, Prefix.Zone2);
                    break;
                case CHANNEL_ZONE2_SOURCE:
                    connector.sendSourceCommand(command, Prefix.Zone2);
                    break;
                case CHANNEL_ZONE2_VOLUME_FIXED:
                    connector.sendVolumeFixedCommand(command, Prefix.Zone2);
                    break;
                case CHANNEL_ZONE2_VOLUME_FIXED_DB:
                    connector.sendVolumeFixedDBCommand(command, Prefix.Zone2);
                    break;
                case CHANNEL_ZONE2_VOLUME_CONTROL:
                    connector.sendVolumeControlCommand(command, Prefix.Zone2);
                    break;
                case CHANNEL_ZONE3_POWER:
                    connector.sendPowerCommand(command, Prefix.Zone3);
                    break;
                case CHANNEL_ZONE3_MUTE:
                    connector.sendMuteCommand(command, Prefix.Zone3);
                    break;
                case CHANNEL_ZONE3_VOLUME:
                    connector.sendVolumeCommand(command, Prefix.Zone3);
                    break;
                case CHANNEL_ZONE3_VOLUME_DB:
                    connector.sendVolumeCommand(command, Prefix.Zone3);
                    break;
                case CHANNEL_ZONE3_SOURCE:
                    connector.sendSourceCommand(command, Prefix.Zone3);
                    break;
                case CHANNEL_ZONE3_VOLUME_FIXED:
                    connector.sendVolumeFixedCommand(command, Prefix.Zone3);
                    break;
                case CHANNEL_ZONE3_VOLUME_FIXED_DB:
                    connector.sendVolumeFixedDBCommand(command, Prefix.Zone3);
                    break;
                case CHANNEL_ZONE3_VOLUME_CONTROL:
                    connector.sendVolumeControlCommand(command, Prefix.Zone3);
                    break;
                case CHANNEL_ZONE4_POWER:
                    connector.sendPowerCommand(command, Prefix.Zone4);
                    break;
                case CHANNEL_ZONE4_MUTE:
                    connector.sendMuteCommand(command, Prefix.Zone4);
                    break;
                case CHANNEL_ZONE4_VOLUME:
                    connector.sendVolumeCommand(command, Prefix.Zone4);
                    break;
                case CHANNEL_ZONE4_VOLUME_DB:
                    connector.sendVolumeCommand(command, Prefix.Zone4);
                    break;
                case CHANNEL_ZONE4_SOURCE:
                    connector.sendSourceCommand(command, Prefix.Zone4);
                    break;
                case CHANNEL_ZONE4_VOLUME_FIXED:
                    connector.sendVolumeFixedCommand(command, Prefix.Zone4);
                    break;
                case CHANNEL_ZONE4_VOLUME_FIXED_DB:
                    connector.sendVolumeFixedDBCommand(command, Prefix.Zone4);
                    break;
                case CHANNEL_ZONE4_VOLUME_CONTROL:
                    connector.sendVolumeControlCommand(command, Prefix.Zone4);
                    break;
                default:
                    throw new NadUnsupportedCommandTypeException();
            }
        } catch (NadUnsupportedCommandTypeException e) {
            logger.debug("Unsupported Command {} for channel {}", command, channelUID.getId());
        } catch (NadException e) {
            logger.debug("Sending command {} to channel {} failed: {}", command, channelUID.getId(), e.getMessage());
        }
    }

    @Override
    public void receivedMessage(NadMessage msg) {
        logger.debug("Received status update from NAD Device @{}: data={}", connector.getConnectionName(), msg);
        if (disposed) {
            return;
        }
        if (!connector.isVerified()) {
            // Until the device is verified, its messages could come from another device: only the model is read
            if (ZONE1.equals(msg.getPrefix()) && NadCommand.MODEL_NAME.getVariable().equals(msg.getVariable())
                    && NAD_EQUALS_OPERATOR.equals(msg.getOperator())) {
                verifyDevice(msg.getValue().strip());
            }
            return;
        }
        NadCommand receivedCommand;
        try {
            receivedCommand = NadCommand.getCommandByVariableAndOperator(msg.getVariable(), msg.getOperator());
        } catch (IllegalArgumentException ex) {
            logger.debug("Ignoring unknown message from NAD device @{}: {}", config.ipAddress, msg);
            return;
        }
        try {
            String commandPrefix = msg.getPrefix();
            if (commandPrefix.contains(NAD_PREFIX_SOURCE) && msg.getVariable().contains(NAD_VARIABLE_NAME)
                    && NAD_EQUALS_OPERATOR.equals(msg.getOperator())) {
                int index = (Integer.parseInt(commandPrefix.substring(6).stripTrailing()) - 1);
                if (sourceNames.updateSourceName(index, msg.getValue())) {
                    logger.debug("Input {} is named {}", index + 1, msg.getValue());
                } else {
                    logger.debug("Ignoring the name of input {}, which this binding does not support", index + 1);
                }
            }
            if (receivedCommand != null) {
                switch (receivedCommand) {
                    case SOURCE_SET: {
                        int inputs = getNumberOfInputSources();
                        if (inputs > 0) {
                            int input = Integer.parseInt(msg.getValue().strip());
                            // Zones 2-4 report the inputs after the last one as Local
                            if (input > inputs && !ZONE1.equals(commandPrefix)) {
                                input = NadPopulateInputs.localInput(inputs);
                            }
                            nadavrState.setSource(commandPrefix, input);
                        }
                        break;
                    }
                    case POWER_SET: {
                        boolean powerOn = NAD_ON.equalsIgnoreCase(msg.getValue());
                        boolean wasOn = OnOffType.ON
                                .equals(nadavrState.getStateForChannelID(powerChannelFor(msg.getPrefix())));
                        nadavrState.setPower(msg.getPrefix(), powerOn);
                        // Refresh queries repeat the power state: only a change counts
                        if (config.enableTunerSupport && powerOn != wasOn && !disposed) {
                            if (powerOn) {
                                // Give the tuner a moment to start, then read band, frequency, preset and RDS
                                tunerRefreshJob = scheduler.schedule(() -> {
                                    refreshTunerDetails();
                                    tunerMonitor.setTunerStatus();
                                }, 2, TimeUnit.SECONDS);
                            } else {
                                tunerMonitor.setTunerStatus();
                            }
                        }
                        break;
                    }
                    case MODEL_NAME:
                        nadavrState.setModelName(msg.getPrefix(), msg.getValue());
                        break;
                    case SLEEP_SET:
                        nadavrState.setSleep(msg.getPrefix(), Integer.parseInt(msg.getValue().strip()));
                        break;
                    case TUNER_FM_BLEND_SET:
                        nadavrState.setTunerFMBlend(commandPrefix, NAD_ON.equalsIgnoreCase(msg.getValue().strip()));
                        break;
                    case TUNER_FM_RDS_NAME_SET:
                        nadavrState.setTunerFMRdsName(commandPrefix, msg.getValue().strip());
                        break;
                    case VOLUME_CONTROL_SET:
                        nadavrState.setVolumeControl(msg.getPrefix(), msg.getValue());
                        break;
                    case VOLUME_FIXED_SET:
                        BigDecimal volumeFixed = new BigDecimal(msg.getValue());
                        nadavrState.setVolumeFixed(msg.getPrefix(), volumeFixed);
                        break;
                    case VOLUME_SET:
                        BigDecimal volume = new BigDecimal(msg.getValue());
                        nadavrState.setVolume(msg.getPrefix(), volume);
                        break;
                    case MUTE_SET:
                        nadavrState.setMute(msg.getPrefix(), NAD_ON.equalsIgnoreCase(msg.getValue()));
                        break;
                    case LISTENING_MODE_SET:
                        nadavrState.setListeningMode(commandPrefix, msg.getValue());
                        break;
                    case TUNER_BAND_SET:
                        nadavrState.setTunerBand(commandPrefix, msg.getValue());
                        break;
                    case TUNER_FM_FREQUENCY_SET:
                        BigDecimal fmFrequency = new BigDecimal(msg.getValue());
                        nadavrState.setTunerFMFrequency(commandPrefix, fmFrequency);
                        break;
                    case TUNER_AM_FREQUENCY_SET:
                        BigDecimal amFrequency = new BigDecimal(msg.getValue());
                        nadavrState.setTunerAMFrequency(commandPrefix, amFrequency);
                        break;
                    case TUNER_FM_MUTE_SET:
                        nadavrState.setTunerFMMute(commandPrefix, NAD_ON.equalsIgnoreCase(msg.getValue()));
                        break;
                    case TUNER_PRESET_SET:
                        nadavrState.setTunerPreset(commandPrefix, msg.getValue());
                        break;
                    case TUNER_FM_RDS_TEXT_SET: {
                        String rdsText = msg.getValue();
                        if (rdsText.contains("  ")) {
                            // A gap of segments that did not arrive yet
                            lastRdsRead = rdsText;
                            break;
                        }
                        boolean rdsStable = rdsText.equals(lastRdsRead);
                        lastRdsRead = rdsText;
                        if (rdsStable && !rdsText.equals(publishedRds)) {
                            publishedRds = rdsText;
                            nadavrState.setTunerFMRdsText(commandPrefix, rdsText);
                        }
                        break;
                    }
                    case TUNER_XM_CHANNEL_SET: {
                        // "None" when no channel is tuned
                        String xmChannel = msg.getValue().strip();
                        nadavrState.setTunerXMChannel(commandPrefix,
                                "None".equalsIgnoreCase(xmChannel) ? null : Integer.valueOf(xmChannel));
                        break;
                    }
                    case TUNER_XM_CHANNEL_NAME_SET:
                        nadavrState.setTunerXMChannelName(commandPrefix, msg.getValue());
                        break;
                    case TUNER_XM_NAME_SET:
                        nadavrState.setTunerXMName(commandPrefix, msg.getValue());
                        break;
                    case TUNER_XM_SONG_TITLE_SET:
                        nadavrState.setTunerXMSongTitle(commandPrefix, msg.getValue());
                        break;
                    case TUNER_DAB_DLS_TEXT_SET:
                        nadavrState.setTunerDABDlsText(commandPrefix, msg.getValue());
                        break;
                    case TUNER_DAB_SERVICE_NAME_SET:
                        nadavrState.setTunerDABServiceName(commandPrefix, msg.getValue());
                        break;
                    default:
                        break;
                }
            }
        } catch (NumberFormatException | IndexOutOfBoundsException e) {
            logger.debug("Ignoring message {} from NAD device @{}: {}", msg, connector.getConnectionName(),
                    e.getMessage());
        }
    }

    private void requestDeviceDetails() {
        if (!connector.isConnected()) {
            return;
        }
        if (getNumberOfInputSources() > 0) {
            for (int input = 1; input <= 10; input++) {
                query("Source" + input, NadCommand.SOURCE_NAME_QUERY);
            }
        }
        if (config.enableTunerSupport) {
            refreshTunerDetails();
        }
        for (NadCommand nadCmd : ZONE_REFRESH_QUERIES) {
            for (int zone = 1; zone <= config.zoneCount; zone++) {
                // Listening mode and sleep are main zone only; volume control and fixed volume zones 2-4
                if (zone == 1 && (NadCommand.VOLUME_CONTROL_QUERY.equals(nadCmd)
                        || NadCommand.VOLUME_FIXED_QUERY.equals(nadCmd))) {
                    continue;
                }
                if (zone > 1
                        && (NadCommand.LISTENING_MODE_QUERY.equals(nadCmd) || NadCommand.SLEEP_QUERY.equals(nadCmd))) {
                    continue;
                }
                query(zone == 1 ? Prefix.Main.toString() : "Zone" + zone, nadCmd);
            }
        }
    }

    private void query(String prefix, NadCommand nadCmd) {
        NadMessage queryCmd = new NadMessage.MessageBuilder().prefix(prefix).variable(nadCmd.getVariable())
                .operator(nadCmd.getOperator()).value(nadCmd.getValue()).build();
        try {
            connector.sendCommand(queryCmd);
        } catch (NadException e) {
            logger.debug("Sending {} to NAD device @{} failed: {}", queryCmd, connector.getConnectionName(),
                    e.getMessage());
        }
    }

    @Override
    public void stateChanged(String channelID, State state) {
        if (isLinked(channelID)) {
            updateState(channelID, state);
        }
    }

    @Override
    public void connectionError(@Nullable String errorMessage) {
        if (disposed) {
            return;
        }
        logger.debug("Connection to NAD device @{} lost: {}", connector.getConnectionName(), errorMessage);
        updateStatus(ThingStatusDetail.COMMUNICATION_ERROR, "@text/offline.comm-error-connection-lost");
        // The connection job reconnects
        connector.close();
    }

    private void populateTunerBands() {
        List<StateOption> options = Arrays.stream(NadCommand.DefaultTunerBandNames.values()).map(Enum::name).sorted()
                .map(band -> new StateOption(band, band)).toList();
        stateDescriptionProvider.setStateOptions(new ChannelUID(getThing().getUID(), CHANNEL_TUNER_BAND), options);
    }

    // The names from the preset file, or the default names for presets the file does not have
    private void populateTunerPresets() {
        List<StateOption> options = new ArrayList<>();
        for (int i = 1; i <= NadTunerPresetNameList.size(); i++) {
            String detail = config.enablePresetNames ? nadavrState.getPresetDetail(String.valueOf(i)) : null;
            String name = detail != null ? detail : NadTunerPresetNameList.getTunerPresetName(i - 1);
            options.add(new StateOption(String.valueOf(i), name));
        }
        stateDescriptionProvider.setStateOptions(new ChannelUID(getThing().getUID(), CHANNEL_TUNER_PRESET), options);
    }

    private String powerChannelFor(String prefix) {
        if (Prefix.Zone2.toString().equals(prefix)) {
            return CHANNEL_ZONE2_POWER;
        } else if (Prefix.Zone3.toString().equals(prefix)) {
            return CHANNEL_ZONE3_POWER;
        } else if (Prefix.Zone4.toString().equals(prefix)) {
            return CHANNEL_ZONE4_POWER;
        }
        return CHANNEL_MAIN_POWER;
    }

    private void refreshTunerDetails() {
        for (NadCommand nadCmd : TUNER_REFRESH_QUERIES) {
            query(Prefix.Tuner.toString(), nadCmd);
        }
    }
}

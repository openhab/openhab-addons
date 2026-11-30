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
import java.util.Set;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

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
import org.openhab.core.library.types.StringType;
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
import org.openhab.core.types.UnDefType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The {@link NadHandler} is responsible for initializing the NAD AVR Thing, validating the configuration, handling
 * commands sent to one of the channels, updating item states when changes are detected, and disposing of the thing.
 *
 * @author Dave J Schoepel - Initial contribution
 */
@NonNullByDefault
public class NadAvrHandler extends BaseThingHandler implements NadAvrStateChangedListener, NadEventListener {

    private final Logger logger = LoggerFactory.getLogger(NadAvrHandler.class);

    // The connection job checks the connection this often
    private static final int CONNECTION_CHECK_SECONDS = 5;
    // A quiet connection is probed after this long, and given up after this long without any reply
    private static final long PROBE_AFTER_SECONDS = 15;
    private static final long NO_RESPONSE_AFTER_SECONDS = 25;
    // A lost connection is opened again every this many connection checks (10 s)
    private static final int RECONNECT_CHECKS = 2;

    private @Nullable ScheduledFuture<?> connectionJob;
    private @Nullable ScheduledFuture<?> requestDeviceDetailsJob;
    private @Nullable ScheduledFuture<?> tunerRefreshJob;

    private NadAvrConfiguration config = new NadAvrConfiguration();
    private NadAvrStateDescriptionProvider stateDescriptionProvider;

    private NadConnector connector = new NadIpConnector("127.0.0.1", 23, "OH-binding-nadavr");
    // Input names reported by this receiver
    private final NadAvrInputSourceList sourceNames = new NadAvrInputSourceList();
    private NadPopulateInputs populateInputs;
    private NadAvrState nadavrState = new NadAvrState(this);
    private NadTunerMonitor tunerMonitor = new NadTunerMonitor(connector, config, nadavrState, scheduler);
    // Connection checks left before the next reconnect attempt; only used by the connection job
    private int checksUntilReconnect;

    // FM RDS stability check: publish text only after two identical reads in a row
    private String lastRdsRead = "";
    private String publishedRds = "";

    /**
     * Constructor for NAD Audio Receiver Handler
     *
     * @param thing - Surround sound audio receiver
     * @param stateDescriptionProvider - Dynamic provider of state options for user described zone and tuner channels
     */
    public NadAvrHandler(Thing thing, NadAvrStateDescriptionProvider stateDescriptionProvider) {
        super(thing);
        this.stateDescriptionProvider = stateDescriptionProvider;
        this.populateInputs = new NadPopulateInputs(thing.getUID(), config, connector, stateDescriptionProvider,
                sourceNames, true, 10, scheduler);
    }

    /**
     * Method to initialize a NAD AV Receiver thing.
     * <ul>
     * <li>Validate configuration settings</li>
     * <li>Configure number of zones for the AV Receiver thing from 1 to up to max allowed for model</li>
     * <li>Connect to device and start thread to check for failed connections</li>
     * <li>Initialize channel states with settings retrieved from the receiver</li>
     * <li>Start threads to monitor for input name changes and tuner setting changes</li>
     * </ul>
     */
    @Override
    public void initialize() {
        logger.debug("Start initializing handler for thing {}", getThing().getUID());

        // Get configuration settings
        config = getConfigAs(NadAvrConfiguration.class);

        // Validate configuration settings
        if (!checkConfiguration(config)) {
            return;
        } else {
            logger.debug("Using configuration: {}", config);
        }

        /* Set up number of zones specified for this thing in the configuration */
        configureZoneChannels();

        if (config.enableTunerSupport) {
            /* Set the Tuner Preset option values, if active, update with the user provided preset descriptions */
            populateTunerPresets();

            /* Set the Tuner Band option values */
            populateTunerBands();
        }

        /* Initialize IP connector for the NAD device */
        connector = createConnector();

        updateStatus(ThingStatus.UNKNOWN);
        /* Start the IP connection to the NAD device */
        scheduleConnectionJob();

        // Reads the input names once the device is verified, see onDeviceVerified()
        populateInputs = new NadPopulateInputs(thing.getUID(), config, connector, stateDescriptionProvider, sourceNames,
                true, getNumberOfInputSources(), scheduler);

        // Start thread to capture state of the tuner input and capture RDS Stream if band is FM
        tunerMonitor = new NadTunerMonitor(connector, config, nadavrState, scheduler);
        if (config.enableTunerSupport) {
            tunerMonitor.start();
        }
        logger.debug("Finished initializing handler for thing {}", getThing().getUID());

        if (config.refreshInterval > 0) {
            // To be sure this job is not running try to cancel it before starting a new one
            cancelRequestDeviceDetailsJob();
            // Start state refresh updater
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

    /**
     * Method to shutdown and remove NAD AV Receiver thing.
     * <ul>
     * <li>Close connection</li>
     * <li>Kill reconnection thread</li>
     * <li>Kill threads to monitor for input name changes and tuner setting changes</li>
     * <li>Remove handler</li>
     * </ul>
     */
    @Override
    public void dispose() {
        logger.debug("Disposing handler for thing {}", getThing().getUID());
        // Stop everything that could reopen the connection or send on it before closing it
        cancelConnectionJob();
        cancelRequestDeviceDetailsJob();
        ScheduledFuture<?> job = tunerRefreshJob;
        if (job != null) {
            job.cancel(true);
            tunerRefreshJob = null;
        }
        populateInputs.stopPi();
        tunerMonitor.stop();
        closeConnection();
        stateDescriptionProvider.removeOptions(thing.getUID());
        super.dispose();
    }

    /**
     * Method to validate configuration settings before bringing NAD AVR Thing online
     *
     * @param config - NAD AV Receiver thing configuration settings
     * @return true indicating all checks passed or false when there are errors to be addressed
     */
    public boolean checkConfiguration(NadAvrConfiguration config) {
        if (config.ipAddress.isBlank()) {
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "@text/offline.conf-error-no-ip-address");
            return false;
        }
        // Check that zone count is within the supported range 1 - max zones for this model
        int maxZones = getMaxZones();
        if (config.zoneCount < 1 || config.zoneCount > maxZones) {
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR,
                    "@text/offline.conf-error-zone-count [\"" + maxZones + "\"]");
            return false;
        }

        logger.debug("enableTunerSupport is {}", config.enableTunerSupport);

        // The preset file is read once here; the presets are kept until the next initialize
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

    /**
     * @return the number of zones of the model, 4 for the generic thing type
     */
    private int getMaxZones() {
        NadModel model = NadModel.find(thing.getThingTypeUID().getId());
        return model != null ? model.getMaxZones() : 4;
    }

    /**
     * @return the number of inputs of the model, 10 for the generic thing type
     */
    private int getNumberOfInputSources() {
        NadModel model = NadModel.find(thing.getThingTypeUID().getId());
        return model != null ? model.getNumberOfInputSources() : 10;
    }

    /**
     * Shows the channel groups of the zones up to the configured zone count. The groups of higher zones are removed,
     * and groups removed earlier are created again from the thing type when the zone count goes up.
     */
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

    /**
     * Method to Schedule the reconnection job. If connection is dropped, will try to reconnect
     * or send diagnostic messages to troubleshoot.
     */
    private void scheduleConnectionJob() {
        logger.debug("Scheduling connection job");
        // Make sure there is no active connection
        cancelConnectionJob();
        checksUntilReconnect = 0;
        connectionJob = scheduler.scheduleWithFixedDelay(this::checkConnection, 1, CONNECTION_CHECK_SECONDS,
                TimeUnit.SECONDS);
    }

    /**
     * Opens the connection when it is closed, and closes it when the receiver stopped replying. The receiver only
     * sends when asked or when something changes, so a quiet connection is probed first. A receiver behind a serial
     * to Ethernet converter can only be found missing this way: the converter keeps the connection open.
     */
    private void checkConnection() {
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
        // The thing goes ONLINE when the receiver replies, see receivedMessage()
        if (!openConnection()) {
            updateStatus(ThingStatusDetail.COMMUNICATION_ERROR, "@text/offline.comm-error-reconnection");
        }
    }

    /**
     * Cancel the reconnection job
     */
    private void cancelConnectionJob() {
        ScheduledFuture<?> connectionJob = this.connectionJob;
        if (connectionJob != null && !connectionJob.isCancelled()) {
            connectionJob.cancel(true);
            this.connectionJob = null;
        }
    }

    /**
     * Cancel the checkStatus job
     */
    private void cancelRequestDeviceDetailsJob() {
        ScheduledFuture<?> requestDeviceDetailsJob = this.requestDeviceDetailsJob;
        if (requestDeviceDetailsJob != null && !requestDeviceDetailsJob.isCancelled()) {
            requestDeviceDetailsJob.cancel(true);
            this.requestDeviceDetailsJob = null;
        }
    }

    /**
     * Open the connection with the NAD AV Receiver
     *
     * @return true if the connection is opened successfully or false if not
     */
    private synchronized boolean openConnection() {
        connector.addEventListener(this);
        try {
            connector.open();
            // Nothing else is sent until the reply shows that this is the expected device
            connector.sendCommand(NadConnector.modelQuery());
        } catch (NadException e) {
            logger.debug("openConnection() failed", e);
        }
        logger.debug("openConnection(): {}", connector.isConnected() ? "connected" : "disconnected");
        return connector.isConnected();
    }

    /**
     * Checks that the device that answered the model query is the model of the thing. A different model gets the
     * thing OFFLINE and the connection closed for good, so that no command reaches a device it was not meant for.
     * The generic thing type accepts any NAD model.
     *
     * @param reportedModel model the device reported, e.g. "T778"
     */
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

    /**
     * Close the connection with the NAD device
     */
    private synchronized void closeConnection() {
        connector.close();
        connector.removeEventListener(this);
        logger.debug("closeConnection(): disconnected");
    }

    /**
     * Method to handle sending a command from a given channel to the NAD AV Receiver thing.
     */
    @Override
    public void handleCommand(ChannelUID channelUID, Command command) {
        if (!connector.isVerified()) {
            logger.debug("Ignoring command {} for channel {}: the device is not verified", command, channelUID.getId());
            return;
        }
        try {
            switch (channelUID.getId()) {
                /**
                 * Tuner settings
                 */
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
                /**
                 * Main zone (Zone 1)
                 */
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
                /**
                 * Zone 2
                 */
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
                /**
                 * Zone 3
                 */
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
                /**
                 * Zone 4
                 */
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
            // A lost connection is reported by the reader thread or the connection check
            logger.debug("Sending command {} to channel {} failed: {}", command, channelUID.getId(), e.getMessage());
        }
    }

    @Override
    public void receivedMessage(NadMessage msg) {
        logger.debug("Received status update from NAD Device @{}: data={}", connector.getConnectionName(), msg);
        if (!connector.isVerified()) {
            // Until the device is verified, its messages could come from another device: only the model is read
            if (ZONE1.equals(msg.getPrefix()) && NadCommand.MODEL_NAME.getVariable().equals(msg.getVariable())
                    && NAD_EQUALS_OPERATOR.equals(msg.getOperator())) {
                verifyDevice(msg.getValue().strip());
            }
            return;
        }
        // Initialize receivedCommand before validating the NadMesage
        NadCommand receivedCommand = NadCommand.EMPTY_COMMAND;
        try {
            receivedCommand = NadCommand.getCommandByVariableAndOperator(msg.getVariable(), msg.getOperator());
        } catch (IllegalArgumentException ex) {
            // Some messages are not configured/supported in this binding and are simply ignored. Use debug to see them.
            // The NaDCommand.java class defines the messages recognized by this binding //
            logger.debug("Received unknown status update from NAD Device @{}: data={}", config.ipAddress, msg);
            return;
        }
        try {
            String commandPrefix = msg.getPrefix();
            // Look for input source names to be used to update the the input options for a zone
            if (commandPrefix.contains(NAD_PREFIX_SOURCE) && msg.getVariable().contains(NAD_VARIABLE_NAME)
                    && NAD_EQUALS_OPERATOR.equals(msg.getOperator())) {
                int index = (Integer.parseInt(commandPrefix.substring(6).stripTrailing()) - 1);
                if (sourceNames.updateSourceName(index, msg.getValue())) {
                    logger.debug("Input {} is named {}", index + 1, msg.getValue());
                } else {
                    logger.debug("Ignoring the name of input {}, which this binding does not support", index + 1);
                }
            }
            // Process valid command to update the respective channel state.
            if (receivedCommand != null) {
                switch (receivedCommand) {
                    case SOURCE_SET:
                        if (sourceNames.size() > 0) {
                            String sourceName = "";
                            int index = (Integer.parseInt(msg.getValue()));
                            if (index >= 11 && !ZONE1.equals(commandPrefix)) { // Zones2-3 include Local source
                                sourceName = LOCAL;
                            } else {
                                sourceName = sourceNames.getSourceName(index - 1);
                            }
                            nadavrState.setSourceName(msg.getPrefix(), sourceName);
                        }
                        break;
                    case POWER_SET: {
                        boolean powerOn = NAD_ON.equalsIgnoreCase(msg.getValue());
                        boolean wasOn = OnOffType.ON
                                .equals(nadavrState.getStateForChannelID(powerChannelFor(msg.getPrefix())));
                        nadavrState.setPower(msg.getPrefix(), powerOn);
                        // Only act on a real change, not on repeated replies from refresh queries
                        if (config.enableTunerSupport && powerOn != wasOn) {
                            if (powerOn) {
                                // Give the tuner a moment to start, then read band, frequency, preset and RDS
                                tunerRefreshJob = scheduler.schedule(() -> {
                                    refreshTunerDetails();
                                    tunerMonitor.setTunerStatus();
                                }, 2, TimeUnit.SECONDS);
                            } else {
                                tunerMonitor.setTunerStatus(); // pauses the RDS thread right away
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
                            // Gap of missing segments: text is still being received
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
                    case TUNER_XM_CHANNEL_SET:
                        String xmChannel = "0";
                        if (msg.getValue().equals("None")) {
                            xmChannel = "1"; // Set to default Preview channel
                        } else {
                            xmChannel = msg.getValue();
                            nadavrState.setTunerXMChannel(commandPrefix, xmChannel);
                        }
                        break;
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
            // A value the binding cannot use, e.g. a source number it does not know
            logger.debug("Ignoring message {} from NAD device @{}: {}", msg, connector.getConnectionName(),
                    e.getMessage());
        }
    }

    /**
     * Method to send state query commands to the NAD AV Receiver to initialize/refresh channel states
     */
    private void requestDeviceDetails() {
        // Sends a series of state query commands over the connection
        int temp = getNumberOfInputSources();
        logger.debug("NADAvrHandler - checkStatus() started.... connector is started = {}, numberOfInputs {}",
                connector.isConnected(), temp);
        // Start a one-shot thread to send the queries to the Receiver
        if (connector.isConnected()) {
            // Initialize message with default "Main.Power=?" command
            NadMessage queryCmd = new NadMessage.MessageBuilder().prefix(Prefix.Main.toString())
                    .variable(NadCommand.POWER_QUERY.getVariable()).operator(NadCommand.POWER_QUERY.getOperator())
                    .value(NadCommand.POWER_QUERY.getValue()).build();

            // Refresh source input names if the number of inputs are greater than zero
            if (getNumberOfInputSources() > 0) {
                for (int input = 1; input <= 10; input++) {
                    String prefix = "Source" + input;
                    NadCommand nadCmd = NadCommand.SOURCE_NAME_QUERY;
                    queryCmd = new NadMessage.MessageBuilder().prefix(prefix).variable(nadCmd.getVariable())
                            .operator(nadCmd.getOperator()).value(nadCmd.getValue()).build();

                    try {
                        connector.sendCommand(queryCmd);
                    } catch (NadException e) {
                        logger.debug("Requesting {} from NAD device @{} failed: {}", "source names",
                                connector.getConnectionName(), e.getMessage());

                    }
                }
            }

            if (config.enableTunerSupport) {
                refreshTunerDetails();
            }

            // When adding new zone commands be sure to include in array to refresh states...
            List<NadCommand> nadZoneRefreshCmds = new ArrayList<>(
                    Arrays.asList(NadCommand.POWER_QUERY, NadCommand.MODEL_QUERY, NadCommand.SLEEP_QUERY,
                            NadCommand.INPUT_SOURCE_QUERY, NadCommand.VOLUME_QUERY, NadCommand.LISTENING_MODE_QUERY,
                            NadCommand.MUTE_QUERY, NadCommand.VOLUME_CONTROL_QUERY, NadCommand.VOLUME_FIXED_QUERY));
            // Refresh zone state information
            for (NadCommand nadCmd : nadZoneRefreshCmds) {
                if (NAD_QUERY.equals(nadCmd.getOperator())) {
                    logger.debug("------- >>> NADcmd = {}", nadCmd);
                    for (int zone = 1; zone <= config.zoneCount; zone++) {
                        // Listening mode and sleep are main zone only; volume control and fixed volume zones 2-4
                        if (zone == 1 && (NadCommand.VOLUME_CONTROL_QUERY.equals(nadCmd)
                                || NadCommand.VOLUME_FIXED_QUERY.equals(nadCmd))) {
                            continue;
                        }
                        if (zone > 1 && (NadCommand.LISTENING_MODE_QUERY.equals(nadCmd)
                                || NadCommand.SLEEP_QUERY.equals(nadCmd))) {
                            continue;
                        }
                        String zonePrefix = zone == 1 ? Prefix.Main.toString() : "Zone" + zone;
                        queryCmd = new NadMessage.MessageBuilder().prefix(zonePrefix).variable(nadCmd.getVariable())
                                .operator(nadCmd.getOperator()).value(nadCmd.getValue()).build();
                        try {
                            connector.sendCommand(queryCmd);
                        } catch (NadException e1) {
                            logger.debug("Requesting {} from NAD device @{} failed: {}", "zone states",
                                    connector.getConnectionName(), e1.getMessage());

                        }
                    }
                }
            }
        }
    }

    /**
     * Method to update a changed state
     */
    @Override
    public void stateChanged(String channelID, State state) {
        /* Only update channels if they are linked to an item */
        if (isLinked(channelID)) {
            updateState(channelID, state);
        }
    }

    /**
     * Method to handle/report connection errors
     */
    @Override
    public void connectionError(@Nullable String errorMessage) {
        logger.debug("Connection to NAD device @{} lost: {}", connector.getConnectionName(), errorMessage);
        updateStatus(ThingStatusDetail.COMMUNICATION_ERROR, "@text/offline.comm-error-connection-lost");
        // The connection job opens it again
        connector.close();
    }

    /**
     * Method to update tuner band channel name options
     */
    private void populateTunerBands() {
        Set<String> bandSet = Arrays.stream(NadCommand.DefaultTunerBandNames.values())
                .map(prefix -> new String(prefix.name())).collect(Collectors.toSet());
        String[] bands = bandSet.toArray(new String[bandSet.size()]);
        Arrays.sort(bands);
        List<StateOption> options = new ArrayList<>();
        for (String band : bands) {
            options.add(new StateOption(band, band));
        }
        /* Update the tuner band channel options with broadcast band descriptions */
        stateDescriptionProvider.setStateOptions(new ChannelUID(this.getThing().getUID(), CHANNEL_TUNER_BAND), options);
    }

    /**
     * Method to populate/update tuner preset names with default values (P01-P40) or user defined descriptions
     * from a file specified in the NAD AV Receiver thing configuration
     */
    private void populateTunerPresets() {
        List<StateOption> options = new ArrayList<>();
        if (config.enablePresetNames) {
            /* Build list of preset names to be used by Tuner Preset channel */
            for (int i = 1; i <= NadTunerPresetNameList.size(); i++) {
                /* Build key used for preset name to be located in the preset names file */
                String keyVal = String.valueOf(i);
                if (i <= 9) {
                    keyVal = "0" + keyVal;
                }
                StringType key = new StringType(String.valueOf(keyVal));
                /* Retrieve the default name for the preset preset names list array (index starts at zero) */
                String name = NadTunerPresetNameList.getTunerPresetName(i - 1);
                /* Get the preset name from the user provided file. If value returned is "Not Set" use default. */
                StringType presetName = nadavrState.getPresetDetail(key);
                if (!StringType.valueOf(UnDefType.UNDEF.toString()).equals(presetName)) {
                    name = presetName.toString();
                }
                /* Build options for the Tuner Preset channel */
                options.add(new StateOption(String.valueOf(i), name));
            }
        } else {
            /* Return presets to default if there is no user provided preset names file */
            for (int i = 1; i <= NadTunerPresetNameList.size(); i++) {
                /* Retrieve the default name for the preset preset names list array (index starts at zero) */
                String name = NadTunerPresetNameList.getTunerPresetName(i - 1);
                /* Build options for the Tuner Preset channel */
                options.add(new StateOption(String.valueOf(i), name));
            }
        }
        /* Update the tuner preset channel options with preset descriptions */
        stateDescriptionProvider.setStateOptions(new ChannelUID(this.getThing().getUID(), CHANNEL_TUNER_PRESET),
                options);
    }

    /**
     * Method to find the power channel for a message prefix (Main, Zone2, Zone3, Zone4)
     *
     * @param prefix - message prefix from the NAD device
     * @return channel ID of the power channel for that zone
     */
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

    /**
     * Method to refresh tuner channel details when the broadcast band changes
     */
    protected void refreshTunerDetails() {
        // Initialize message with empty command
        NadMessage queryCmd = new NadMessage.MessageBuilder().prefix(NadCommand.EMPTY_COMMAND.getPrefix())
                .variable(NadCommand.EMPTY_COMMAND.getVariable()).operator(NadCommand.EMPTY_COMMAND.getOperator())
                .value(NadCommand.EMPTY_COMMAND.getValue()).build();

        // When adding new tuner commands be sure to include in array to refresh states...
        List<NadCommand> nadTunerRefreshCmds = new ArrayList<>(Arrays.asList(NadCommand.TUNER_BAND_QUERY,
                NadCommand.TUNER_AM_FREQUENCY_QUERY, NadCommand.TUNER_FM_FREQUENCY_QUERY,
                NadCommand.TUNER_FM_MUTE_QUERY, NadCommand.TUNER_FM_RDS_TEXT_QUERY, NadCommand.TUNER_FM_RDS_NAME_QUERY,
                NadCommand.TUNER_FM_BLEND_QUERY, NadCommand.TUNER_PRESET_QUERY, NadCommand.TUNER_XM_CHANNEL_QUERY));

        // Refresh tuner state information
        for (NadCommand nadTunerCmd : nadTunerRefreshCmds) {
            if (NAD_QUERY.equals(nadTunerCmd.getOperator())) {
                queryCmd = new NadMessage.MessageBuilder().prefix(Prefix.Tuner.toString())
                        .variable(nadTunerCmd.getVariable()).operator(nadTunerCmd.getOperator())
                        .value(nadTunerCmd.getValue()).build();
                try {
                    connector.sendCommand(queryCmd);
                } catch (NadException e) {
                    logger.debug("Requesting {} from NAD device @{} failed: {}", "tuner states",
                            connector.getConnectionName(), e.getMessage());
                }
            }
        }
    }
}

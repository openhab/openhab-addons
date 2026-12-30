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
package org.openhab.binding.huesync.internal.handler;

import java.util.HashMap;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.HttpResponseException;
import org.eclipse.jetty.http.HttpStatus;
import org.openhab.binding.huesync.internal.HdmiChannels;
import org.openhab.binding.huesync.internal.HueSyncConstants;
import org.openhab.binding.huesync.internal.api.dto.device.HueSyncDevice;
import org.openhab.binding.huesync.internal.api.dto.device.HueSyncDeviceDetailed;
import org.openhab.binding.huesync.internal.api.dto.execution.HueSyncExecution;
import org.openhab.binding.huesync.internal.api.dto.execution.HueSyncExecutionGame;
import org.openhab.binding.huesync.internal.api.dto.execution.HueSyncExecutionMusic;
import org.openhab.binding.huesync.internal.api.dto.execution.HueSyncExecutionVideo;
import org.openhab.binding.huesync.internal.api.dto.hdmi.HueSyncHdmi;
import org.openhab.binding.huesync.internal.api.dto.hdmi.HueSyncHdmiConnectionInfo;
import org.openhab.binding.huesync.internal.api.dto.registration.HueSyncRegistration;
import org.openhab.binding.huesync.internal.config.HueSyncConfiguration;
import org.openhab.binding.huesync.internal.connection.HueSyncDeviceConnection;
import org.openhab.binding.huesync.internal.exceptions.HueSyncApiException;
import org.openhab.binding.huesync.internal.exceptions.HueSyncConnectionException;
import org.openhab.binding.huesync.internal.handler.tasks.HueSyncConnectionTask;
import org.openhab.binding.huesync.internal.handler.tasks.HueSyncRegistrationTask;
import org.openhab.binding.huesync.internal.handler.tasks.HueSyncUpdateTask;
import org.openhab.binding.huesync.internal.handler.tasks.HueSyncUpdateTaskResult;
import org.openhab.binding.huesync.internal.types.HueSyncExceptionHandler;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.io.net.http.HttpClientFactory;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.PercentType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.thing.Channel;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.binding.BaseThingHandler;
import org.openhab.core.thing.binding.builder.ThingStatusInfoBuilder;
import org.openhab.core.types.Command;
import org.openhab.core.types.RefreshType;
import org.openhab.core.types.State;
import org.openhab.core.types.UnDefType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The {@link HueSyncHandler} is responsible for handling commands, which are sent to one of the
 * channels.
 *
 * @author Patrik Gfeller - Initial contribution
 * @author Patrik Gfeller - Issue #18376, Exception message is not resolved using language resource strings
 * @author Patrik Gfeller - Issue #19079, Fix/improve log message and exception handling
 * @author Holger Friedrich - Fix reconnect loop and connection leaks
 * @author Rouven Weiler - Added device information, command, intensity, and background lighting channel support
 */
@NonNullByDefault
public class HueSyncHandler extends BaseThingHandler {

    /**
     * @author Patrik Gfeller - Initial contribution, Issue #18376
     */
    public static class TASKS {
        public static final String CONNECT = "Connect";
        public static final String REGISTER = "Registration";
        public static final String POLL = "Update";

        public static Map<String, Integer> delays = Map.ofEntries(Map.entry(TASKS.CONNECT, 0),
                Map.entry(TASKS.REGISTER, 5), Map.entry(TASKS.POLL, 10));
        public static Map<String, Integer> intervals = Map.ofEntries(Map.entry(TASKS.CONNECT, 10),
                Map.entry(TASKS.REGISTER, 1), Map.entry(TASKS.POLL, 10));
    }

    /**
     * Exception handler implementation
     *
     * @author Patrik Gfeller - Initial contribution
     * @author Patrik Gfeller - Issue #18062, improve connection exception handling.
     * @author Patrik Gfeller - Issue #18376, Exception message is not resolved using language resource strings
     */
    private class ExceptionHandler implements HueSyncExceptionHandler {
        private final HueSyncHandler handler;

        private ExceptionHandler(HueSyncHandler handler) {
            this.handler = handler;
        }

        @Override
        public void handle(Exception exception) {
            if (disposed) {
                return;
            }

            ThingStatusDetail detail = ThingStatusDetail.COMMUNICATION_ERROR;
            String description = exception.getLocalizedMessage();

            HttpResponseException httpResponseException = null;

            if (exception instanceof HueSyncConnectionException connectionException
                    && connectionException.getInnerException() instanceof HttpResponseException responseException) {
                httpResponseException = responseException;
            }
            if (exception instanceof HttpResponseException responseException) {
                httpResponseException = responseException;
            }

            if (httpResponseException != null) {
                detail = getThingStatusDetail(httpResponseException);
            }

            ThingStatusInfo statusInfo = new ThingStatusInfo(ThingStatus.OFFLINE, detail, description);
            this.handler.thing.setStatusInfo(statusInfo);

            if (detail == ThingStatusDetail.AUTHORIZATION_PENDING && tasks.containsKey(TASKS.REGISTER)) {
                return;
            }
            // The connect task retries at its own interval; restarting it would retry without delay
            if (isTaskActive(TASKS.CONNECT)) {
                return;
            }
            scheduler.execute(initializeHandler());
        }

        private ThingStatusDetail getThingStatusDetail(HttpResponseException innerException) {
            ThingStatusDetail detail;
            switch (innerException.getResponse().getStatus()) {
                case HttpStatus.BAD_REQUEST_400 -> {
                    detail = tasks.containsKey(TASKS.REGISTER) ? ThingStatusDetail.AUTHORIZATION_PENDING
                            : ThingStatusDetail.CONFIGURATION_ERROR;
                }
                case HttpStatus.UNAUTHORIZED_401 -> {
                    detail = ThingStatusDetail.CONFIGURATION_ERROR;
                }
                default -> {
                    detail = ThingStatusDetail.COMMUNICATION_ERROR;
                }
            }
            return detail;
        }
    }

    private static final String PROPERTY_API_VERSION = "apiVersion";

    private final ExceptionHandler exceptionHandler;
    private final Logger logger = LoggerFactory.getLogger(HueSyncHandler.class);

    Map<String, @Nullable ScheduledFuture<?>> tasks = new HashMap<>();

    private @Nullable HueSyncDevice deviceInfo = null;
    private @Nullable HueSyncDeviceConnection connection = null;
    private State lastIntensity = UnDefType.UNDEF;
    private volatile State lastBrightness = UnDefType.UNDEF;
    private volatile boolean disposed = false;

    private final HttpClient httpClient;

    public HueSyncHandler(Thing thing, HttpClientFactory httpClientFactory) {
        super(thing);

        this.exceptionHandler = new ExceptionHandler(this);
        this.httpClient = httpClientFactory.getCommonHttpClient();
    }

    // #region private
    private synchronized Runnable initializeHandler() {
        return () -> {
            this.stopTasks();
            this.startTasks();
        };
    }

    private @Nullable ScheduledFuture<?> executeTask(Runnable task, long initialDelay, long interval) {
        return scheduler.scheduleWithFixedDelay(task, initialDelay, interval, TimeUnit.SECONDS);
    }

    private synchronized void startTasks() {
        if (this.disposed) {
            return;
        }

        var localConnection = this.connection;
        String taskId = TASKS.POLL;

        if (localConnection == null) {
            taskId = TASKS.CONNECT;
        } else if (!localConnection.isRegistered()) {
            taskId = TASKS.REGISTER;
        }

        Runnable task = null;

        long delay = Objects.requireNonNull(TASKS.delays.get(taskId));
        long interval = Objects.requireNonNull(TASKS.intervals.get(taskId));

        this.logger.trace("startTasks - [{}, delay: {}s, interval: {}s]", taskId, delay, interval);

        switch (taskId) {
            case TASKS.CONNECT -> {
                task = new HueSyncConnectionTask(this, this.httpClient, instance -> this.handleConnection(instance),
                        this.exceptionHandler);
                break;
            }
            case TASKS.POLL -> {
                ThingStatusInfo statusInfo = ThingStatusInfoBuilder.create(ThingStatus.ONLINE).build();
                this.thing.setStatusInfo(statusInfo);

                interval = this.getHueSyncConfiguration().statusUpdateInterval;

                task = new HueSyncUpdateTask(Objects.requireNonNull(this.connection, "connection"),
                        Objects.requireNonNull(this.deviceInfo, "deviceInfo"), this::handleUpdate,
                        this.exceptionHandler);
                break;
            }
            case TASKS.REGISTER -> {
                task = new HueSyncRegistrationTask(Objects.requireNonNull(this.connection, "connection"),
                        Objects.requireNonNull(this.deviceInfo, "deviceInfo"), this.getHueSyncConfiguration(),
                        registration -> this.handleRegistration(registration), this.exceptionHandler);
                break;
            }
        }

        if (task != null) {
            logger.info("Starting task [{}]", taskId);
            this.tasks.put(taskId, this.executeTask(task, delay, interval));
        }
    }

    private synchronized void stopTasks() {
        logger.info("Stopping {} task(s): {}", this.tasks.values().size(), String.join(",", this.tasks.keySet()));

        this.tasks.values().forEach(task -> this.stopTask(task));
        this.tasks.clear();
    }

    private synchronized void stopTask(@Nullable ScheduledFuture<?> task) {
        if (task == null || task.isCancelled() || task.isDone()) {
            return;
        }

        task.cancel(true);
    }

    private synchronized boolean isTaskActive(String taskId) {
        var task = this.tasks.get(taskId);
        return task != null && !task.isDone();
    }

    private void handleUpdate(HueSyncUpdateTaskResult dto) {
        var deviceStatus = dto.deviceStatus;
        var hdmiStatus = dto.hdmiStatus;
        var execution = dto.execution;

        if (deviceStatus == null || hdmiStatus == null || execution == null) {
            logger.warn("HueSync update skipped for {}: deviceStatus={}, hdmiStatus={}, execution={}",
                    this.thing.getUID(), deviceStatus, hdmiStatus, execution);
            this.exceptionHandler.handle(new HueSyncConnectionException("Device returned incomplete update data"));
            return;
        }

        this.updateFirmwareInformation(deviceStatus);
        this.updateDeviceInformation(deviceStatus);
        this.updateHdmiInformation(hdmiStatus);
        this.updateExecutionInformation(execution);
    }

    private void updateHdmiInformation(HueSyncHdmi hdmiStatus) {
        updateHdmiStatus(HueSyncConstants.CHANNELS.HDMI.IN_1, hdmiStatus.input1);
        updateHdmiStatus(HueSyncConstants.CHANNELS.HDMI.IN_2, hdmiStatus.input2);
        updateHdmiStatus(HueSyncConstants.CHANNELS.HDMI.IN_3, hdmiStatus.input3);
        updateHdmiStatus(HueSyncConstants.CHANNELS.HDMI.IN_4, hdmiStatus.input4);

        updateHdmiStatus(HueSyncConstants.CHANNELS.HDMI.OUT, hdmiStatus.output);
    }

    private void updateHdmiStatus(HdmiChannels channels, @Nullable HueSyncHdmiConnectionInfo hdmiStatusInfo) {
        if (hdmiStatusInfo != null) {
            this.updateState(channels.name, new StringType(hdmiStatusInfo.name));
            this.updateState(channels.type, new StringType(hdmiStatusInfo.type));
            this.updateState(channels.mode, new StringType(hdmiStatusInfo.lastSyncMode));
            this.updateState(channels.status, new StringType(hdmiStatusInfo.status));
        }
    }

    private void updateFirmwareInformation(HueSyncDeviceDetailed deviceStatus) {
        State firmwareState = new StringType(deviceStatus.firmwareVersion);
        State firmwareAvailableState = new StringType(
                deviceStatus.updatableFirmwareVersion != null ? deviceStatus.updatableFirmwareVersion
                        : deviceStatus.firmwareVersion);

        setProperty(Thing.PROPERTY_FIRMWARE_VERSION, deviceStatus.firmwareVersion);
        setProperty(HueSyncHandler.PROPERTY_API_VERSION, String.valueOf(deviceStatus.apiLevel));

        this.updateState(HueSyncConstants.CHANNELS.DEVICE.INFORMATION.FIRMWARE, firmwareState);
        this.updateState(HueSyncConstants.CHANNELS.DEVICE.INFORMATION.FIRMWARE_AVAILABLE, firmwareAvailableState);
    }

    private void updateExecutionInformation(HueSyncExecution executionStatus) {
        String mode = executionStatus.getMode();
        this.updateState(HueSyncConstants.CHANNELS.COMMANDS.MODE,
                mode == null || !HueSyncExecution.KNOWN_MODES.contains(mode) ? UnDefType.UNDEF : new StringType(mode));
        this.updateState(HueSyncConstants.CHANNELS.COMMANDS.SYNCACTIVE,
                executionStatus.syncActive ? OnOffType.ON : OnOffType.OFF);
        this.updateState(HueSyncConstants.CHANNELS.COMMANDS.HDMIACTIVE,
                executionStatus.hdmiActive ? OnOffType.ON : OnOffType.OFF);
        this.updateState(HueSyncConstants.CHANNELS.COMMANDS.POWER,
                executionStatus.hdmiActive ? OnOffType.ON : OnOffType.OFF);
        this.updateState(HueSyncConstants.CHANNELS.COMMANDS.HDMISOURCE,
                executionStatus.hdmiSource == null
                        || !HueSyncExecution.KNOWN_HDMI_SOURCES.contains(executionStatus.hdmiSource) ? UnDefType.UNDEF
                                : new StringType(executionStatus.hdmiSource));
        this.updateState(HueSyncConstants.CHANNELS.COMMANDS.BRIGHTNESS, new DecimalType(executionStatus.brightness));
        State brightness = executionStatus.brightness >= 0 && executionStatus.brightness <= 200
                ? new PercentType((int) Math.round(executionStatus.brightness / 2.0))
                : UnDefType.UNDEF;
        this.lastBrightness = brightness;
        if (executionStatus.syncActive == false) {
            this.updateState(HueSyncConstants.CHANNELS.COMMANDS.BRIGHTNESS_DIMMER, OnOffType.OFF);
        } else {
            this.updateState(HueSyncConstants.CHANNELS.COMMANDS.BRIGHTNESS_DIMMER, brightness);
        }

        var game = executionStatus.game;
        if (game != null) {
            this.updateState(HueSyncConstants.CHANNELS.COMMANDS.GAME.INTENSITY,
                    enumState(game.intensity, HueSyncExecutionGame.KNOWN_INTENSITIES));
            this.updateState(HueSyncConstants.CHANNELS.COMMANDS.GAME.BACKGROUNDLIGHTING,
                    game.backgroundLighting ? OnOffType.ON : OnOffType.OFF);
        } else {
            this.updateState(HueSyncConstants.CHANNELS.COMMANDS.GAME.INTENSITY, UnDefType.UNDEF);
            this.updateState(HueSyncConstants.CHANNELS.COMMANDS.GAME.BACKGROUNDLIGHTING, UnDefType.UNDEF);
        }
        var music = executionStatus.music;
        if (music != null) {
            this.updateState(HueSyncConstants.CHANNELS.COMMANDS.MUSIC.INTENSITY,
                    enumState(music.intensity, HueSyncExecutionMusic.KNOWN_INTENSITIES));
            this.updateState(HueSyncConstants.CHANNELS.COMMANDS.MUSIC.PALETTE,
                    enumState(music.palette, HueSyncExecutionMusic.KNOWN_PALETTES));
        } else {
            this.updateState(HueSyncConstants.CHANNELS.COMMANDS.MUSIC.INTENSITY, UnDefType.UNDEF);
            this.updateState(HueSyncConstants.CHANNELS.COMMANDS.MUSIC.PALETTE, UnDefType.UNDEF);
        }
        var video = executionStatus.video;
        if (video != null) {
            this.updateState(HueSyncConstants.CHANNELS.COMMANDS.VIDEO.INTENSITY,
                    enumState(video.intensity, HueSyncExecutionVideo.KNOWN_INTENSITIES));
            this.updateState(HueSyncConstants.CHANNELS.COMMANDS.VIDEO.BACKGROUNDLIGHTING,
                    video.backgroundLighting ? OnOffType.ON : OnOffType.OFF);
        } else {
            this.updateState(HueSyncConstants.CHANNELS.COMMANDS.VIDEO.INTENSITY, UnDefType.UNDEF);
            this.updateState(HueSyncConstants.CHANNELS.COMMANDS.VIDEO.BACKGROUNDLIGHTING, UnDefType.UNDEF);
        }
    }

    private void updateDeviceInformation(HueSyncDeviceDetailed deviceStatus) {
        this.updateState(HueSyncConstants.CHANNELS.DEVICE.INFORMATION.NAME, stringState(deviceStatus.name));
        this.updateState(HueSyncConstants.CHANNELS.DEVICE.INFORMATION.TYPE, stringState(deviceStatus.deviceType));
        this.updateState(HueSyncConstants.CHANNELS.DEVICE.INFORMATION.UNIQUEID, stringState(deviceStatus.uniqueId));
        this.updateState(HueSyncConstants.CHANNELS.DEVICE.INFORMATION.APILEVEL,
                new StringType(String.valueOf(deviceStatus.apiLevel)));
        this.updateState(HueSyncConstants.CHANNELS.DEVICE.INFORMATION.WIFISTATE, stringState(deviceStatus.wifiState));
        var wifi = deviceStatus.wifi;
        this.updateState(HueSyncConstants.CHANNELS.DEVICE.INFORMATION.WIFI.STRENGTH,
                wifi == null ? UnDefType.UNDEF : new DecimalType(wifi.strength));
        this.updateState(HueSyncConstants.CHANNELS.DEVICE.INFORMATION.IPADDRESS, stringState(deviceStatus.ipAddress));
    }

    private State stringState(@Nullable String value) {
        return value == null ? UnDefType.UNDEF : new StringType(value);
    }

    private State enumState(@Nullable String value, java.util.List<String> supportedValues) {
        return value == null || !supportedValues.contains(value) ? UnDefType.UNDEF : new StringType(value);
    }

    private synchronized void handleConnection(HueSyncDeviceConnection connectionInstance) {
        if (this.disposed) {
            connectionInstance.dispose();
            return;
        }

        try {
            var information = Optional.ofNullable(connectionInstance.getDeviceInfo());

            this.deviceInfo = this.checkCompatibility(information);
            this.connection = connectionInstance;

            scheduler.execute(initializeHandler());
        } catch (Exception e) {
            connectionInstance.dispose();
            this.exceptionHandler.handle(e);
        }
    }

    private void handleRegistration(HueSyncRegistration registration) {
        setProperty(HueSyncConstants.REGISTRATION_ID, registration.registrationId);

        if ((!Objects.equals(this.getHueSyncConfiguration().apiAccessToken, registration.accessToken))
                && (!Objects.equals(this.getHueSyncConfiguration().registrationId, registration.registrationId))) {
            Configuration configuration = this.editConfiguration();

            configuration.put(HueSyncConstants.REGISTRATION_ID, registration.registrationId);
            configuration.put(HueSyncConstants.API_TOKEN, registration.accessToken);

            this.updateConfiguration(configuration);
        }

        scheduler.execute(initializeHandler());
    }

    private HueSyncDevice checkCompatibility(Optional<HueSyncDevice> deviceInfo) throws HueSyncApiException {
        try {
            HueSyncDevice deviceInformation = deviceInfo.orElseThrow();

            if (deviceInformation.apiLevel < HueSyncConstants.MINIMAL_API_VERSION) {
                throw new HueSyncApiException("@text/api.minimal-version");
            }

            return deviceInformation;
        } catch (NoSuchElementException e) {
            throw new HueSyncApiException("@text/api.communication-problem");
        }
    }

    private void setProperty(String key, @Nullable String value) {
        if (value == null) {
            return;
        }
        Map<String, String> properties = this.editProperties();
        String currentValue = properties.get(key);
        if (!value.equals(currentValue)) {
            saveProperty(key, value, properties);
        }
    }

    private void saveProperty(String key, String value, Map<String, String> properties) {
        properties.put(key, value);
        this.updateProperties(properties);
    }

    private HueSyncConfiguration getHueSyncConfiguration() {
        return this.getConfigAs(HueSyncConfiguration.class);
    }
    // #endregion

    // #region Override

    @Override
    public synchronized void initialize() {
        this.disposed = false;
        this.lastIntensity = UnDefType.UNDEF;
        this.lastBrightness = UnDefType.UNDEF;
        this.updateState(HueSyncConstants.CHANNELS.COMMANDS.INTENSITY, this.lastIntensity);

        try {
            scheduler.execute(initializeHandler());
        } catch (Exception e) {
            this.logger.warn("Unable to initialize HueSyncHandler for {}: {}", this.thing.getUID(), e.getMessage(), e);
        }
    }

    @Override
    protected synchronized Configuration editConfiguration() {
        this.logger.debug("Configuration change detected.");

        return new Configuration(this.thing.getConfiguration().getProperties());
    }

    @Override
    public synchronized void handleCommand(ChannelUID channelUID, Command command) {
        var localConnection = this.connection;
        if (thing.getStatus() != ThingStatus.ONLINE || localConnection == null) {
            this.logger.warn("Device status: {} - Command {} for channel {} will be ignored",
                    thing.getStatus().toString(), command.toFullString(), channelUID.toString());
            return;
        }

        logger.debug("Handling command {} for channel {}", command.toFullString(), channelUID);
        Channel channel = thing.getChannel(channelUID);

        if (channel == null) {
            logger.error("Channel UID:{} does not exist - please report this as an issue", channelUID);
            return;
        }

        String channelId = channelUID.getId();
        if (channelId.equals(HueSyncConstants.CHANNELS.COMMANDS.INTENSITY) && command == RefreshType.REFRESH) {
            this.updateState(channelId, this.lastIntensity);
            return;
        }

        boolean commandSucceeded = localConnection.executeCommand(channel, command);
        if (!commandSucceeded) {
            return;
        }

        if (channelId.equals(HueSyncConstants.CHANNELS.COMMANDS.INTENSITY) && command instanceof StringType intensity) {
            this.lastIntensity = intensity;
            this.updateState(channelId, intensity);
        } else if (channelId.equals(HueSyncConstants.CHANNELS.COMMANDS.BRIGHTNESS_DIMMER)) {
            if (command instanceof OnOffType onOffCommand) {
                logger.debug(
                        "Since received {} command for channel {}, updating SYNCACTIVE channel state to {} as well.",
                        onOffCommand.toFullString(), channelUID, onOffCommand.toFullString());
                this.updateState(HueSyncConstants.CHANNELS.COMMANDS.SYNCACTIVE, onOffCommand);
            }
        } else if (channelId.equals(HueSyncConstants.CHANNELS.COMMANDS.SYNCACTIVE)) {
            if (command instanceof OnOffType onOffCommand) {
                State dimmerState = onOffCommand == OnOffType.ON ? this.lastBrightness : OnOffType.OFF;
                logger.debug(
                        "Since received {} command for channel {}, updating BRIGHTNESS_DIMMER channel state to {} as well.",
                        onOffCommand.toFullString(), channelUID, dimmerState);
                this.updateState(HueSyncConstants.CHANNELS.COMMANDS.BRIGHTNESS_DIMMER, dimmerState);
            }
        }
    }

    @Override
    public synchronized void dispose() {
        this.disposed = true;
        this.lastBrightness = UnDefType.UNDEF;
        super.dispose();

        try {
            this.stopTasks();
            java.util.Optional.ofNullable(this.connection).ifPresent(HueSyncDeviceConnection::dispose);
            // initialize() may be called again on this instance, e.g. after a configuration change
            this.connection = null;
            this.deviceInfo = null;
        } catch (Exception e) {
            this.logger.warn("Failed to dispose thing {} ({})", this.thing.getLabel(), this.thing.getUID(), e);
        } finally {
            this.logger.debug("Thing {} ({}) disposed.", this.thing.getLabel(), this.thing.getUID());
        }
    }

    @Override
    public synchronized void handleRemoval() {
        // Unregister before reporting REMOVED, which leads to dispose() releasing the connection
        var localConnection = this.connection;
        if (localConnection != null) {
            localConnection.unregisterDevice();
        }

        super.handleRemoval();
    }

    // #endregion
}

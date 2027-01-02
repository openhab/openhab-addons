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
package org.openhab.binding.freeathome.internal.handler;

import static org.openhab.binding.freeathome.internal.FreeAtHomeBindingConstants.BINDING_ID;
import static org.openhab.binding.freeathome.internal.FreeAtHomeBindingConstants.SCENE_CHANNEL_ID;
import static org.openhab.binding.freeathome.internal.FreeAtHomeBindingConstants.SCENE_CHANNEL_TYPE_UID;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.freeathome.internal.configuration.FreeAtHomeDeviceHandlerConfiguration;
import org.openhab.binding.freeathome.internal.datamodel.FreeAtHomeDatapoint;
import org.openhab.binding.freeathome.internal.datamodel.FreeAtHomeDatapointGroup;
import org.openhab.binding.freeathome.internal.datamodel.FreeAtHomeDeviceChannel;
import org.openhab.binding.freeathome.internal.datamodel.FreeAtHomeDeviceDescription;
import org.openhab.binding.freeathome.internal.type.FreeAtHomeChannelTypeFactory;
import org.openhab.binding.freeathome.internal.type.FreeAtHomeChannelTypeProvider;
import org.openhab.binding.freeathome.internal.util.FreeAtHomeGeneralException;
import org.openhab.binding.freeathome.internal.util.FreeAtHomeHttpCommunicationException;
import org.openhab.binding.freeathome.internal.util.PidTranslationUtils;
import org.openhab.binding.freeathome.internal.util.UidUtils;
import org.openhab.binding.freeathome.internal.valuestateconverter.ValueStateConverter;
import org.openhab.core.common.ThreadPoolManager;
import org.openhab.core.i18n.LocaleProvider;
import org.openhab.core.i18n.TranslationProvider;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.StopMoveType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.library.types.UpDownType;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.Channel;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.DefaultSystemChannelTypeProvider;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.BaseThingHandler;
import org.openhab.core.thing.binding.ThingHandler;
import org.openhab.core.thing.binding.builder.ChannelBuilder;
import org.openhab.core.thing.binding.builder.ThingBuilder;
import org.openhab.core.thing.type.AutoUpdatePolicy;
import org.openhab.core.thing.type.ChannelKind;
import org.openhab.core.thing.type.ChannelTypeUID;
import org.openhab.core.types.Command;
import org.openhab.core.types.RefreshType;
import org.openhab.core.types.State;
import org.openhab.core.types.UnDefType;
import org.openhab.core.util.StringUtils;
import org.osgi.framework.Bundle;
import org.osgi.framework.FrameworkUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

/**
 * The {@link FreeAtHomeDeviceHandler} is responsible for handling the generic free@home device main communication
 * and thing updates
 *
 * @author Andras Uhrin - Initial contribution
 *
 */
@NonNullByDefault
public class FreeAtHomeDeviceHandler extends BaseThingHandler implements FreeAtHomeDeviceStateListener {

    private static final int INITIALIZATION_RETRY_DELAY_SECONDS = 30;
    private static final int MAX_INITIALIZATION_RETRIES = 120;
    private static final int READ_RETRY_DELAY_SECONDS = 30;
    private static final int MAX_READ_RETRIES = 120;
    private static final long MOVEMENT_REPORT_DELAY_NANOS = TimeUnit.SECONDS.toNanos(3);
    // Less than for other requests, a late command could start a blind that has stopped in the meantime
    static final int BLIND_TOTAL_TIMEOUT = 15; // Seconds

    private enum Movement {
        NONE,
        UP,
        DOWN,
        UNKNOWN;

        static Movement ofReport(String value) {
            try {
                return switch (new BigDecimal(value).intValueExact()) {
                    case 0, 1 -> NONE;
                    case 2 -> UP;
                    case 3 -> DOWN;
                    default -> UNKNOWN;
                };
            } catch (ArithmeticException | NumberFormatException e) {
                return UNKNOWN;
            }
        }
    }

    private record ExpectedMovement(Movement movement, long commandedAt, boolean standstillOwed) {
    }

    private final Logger logger = LoggerFactory.getLogger(FreeAtHomeDeviceHandler.class);
    private volatile FreeAtHomeDeviceDescription device = new FreeAtHomeDeviceDescription();
    private final FreeAtHomeChannelTypeProvider channelTypeProvider;
    private final TranslationProvider i18nProvider;
    private final Locale locale;
    private Bundle bundle;

    private final Map<ChannelUID, FreeAtHomeDatapointGroup> mapChannelUID = new ConcurrentHashMap<>();
    private final Map<String, Set<ChannelUID>> mapEventToChannelUIDs = new ConcurrentHashMap<>();
    private final Map<String, ChannelUID> mapEventToSceneChannelUID = new ConcurrentHashMap<>();
    private final Map<String, ExpectedMovement> expectedMovements = new ConcurrentHashMap<>();
    private final Map<String, Movement> reportedMovements = new ConcurrentHashMap<>();
    private final LongSupplier nanoClock;

    private volatile boolean disposed = false;
    private boolean deviceRead = false;
    private long initializationGeneration = 0;
    private int initializationRetries = 0;
    private @Nullable Future<?> initializeJob;
    private final Map<ChannelUID, ReadRetry> readRetries = new HashMap<>();
    private final Object initializeLock = new Object();
    // A SysAP that does not answer must not block the threads that all bindings share
    private final ScheduledExecutorService initializeScheduler = ThreadPoolManager.getScheduledPool(BINDING_ID);

    private record ReadRetry(ScheduledFuture<?> job, int number) {
    }

    public FreeAtHomeDeviceHandler(Thing thing, FreeAtHomeChannelTypeProvider channelTypeProvider,
            TranslationProvider i18nProvider, LocaleProvider localeProvider) {
        this(thing, channelTypeProvider, i18nProvider, localeProvider, System::nanoTime);
    }

    FreeAtHomeDeviceHandler(Thing thing, FreeAtHomeChannelTypeProvider channelTypeProvider,
            TranslationProvider i18nProvider, LocaleProvider localeProvider, LongSupplier nanoClock) {
        super(thing);

        this.channelTypeProvider = channelTypeProvider;
        this.i18nProvider = i18nProvider;
        this.bundle = FrameworkUtil.getBundle(getClass());
        this.locale = localeProvider.getLocale();
        this.nanoClock = nanoClock;
    }

    @Override
    public void initialize() {
        synchronized (initializeLock) {
            disposed = false;
            deviceRead = false;
            initializationRetries = 0;
            long generation = ++initializationGeneration;
            updateStatus(ThingStatus.UNKNOWN);

            cancelJobs();
            initializeJob = initializeScheduler.submit(() -> initializeDevice(generation));
        }
    }

    private void cancelJobs() {
        Future<?> pendingJob = initializeJob;
        if (pendingJob != null) {
            pendingJob.cancel(true);
            initializeJob = null;
        }
        readRetries.values().forEach(retry -> retry.job().cancel(true));
        readRetries.clear();
    }

    private void outdateInitialization() {
        deviceRead = false;
        initializationGeneration++;
        cancelJobs();
    }

    /**
     * A command sets the thing ONLINE without reading its values, so the status alone does not tell.
     */
    private void initializeAgainIfNeeded() {
        if (!deviceRead || getThing().getStatus() != ThingStatus.ONLINE) {
            initialize();
        }
    }

    private void scheduleInitializationRetry(long generation) {
        synchronized (initializeLock) {
            if (!isCurrentRun(generation)) {
                return;
            }
            if (initializationRetries < MAX_INITIALIZATION_RETRIES) {
                initializationRetries++;
                initializeJob = initializeScheduler.schedule(() -> initializeDevice(generation),
                        INITIALIZATION_RETRY_DELAY_SECONDS, TimeUnit.SECONDS);
            } else {
                logger.debug("Gave up reading device {} after {} retries", getThing().getUID(), initializationRetries);
            }
        }
    }

    private void scheduleReadRetry(long generation, ChannelUID channelUID) {
        synchronized (initializeLock) {
            if (!deviceRead || !isCurrentRun(generation)) {
                return;
            }
            ReadRetry pendingRetry = readRetries.get(channelUID);
            if (pendingRetry != null && pendingRetry.job().getDelay(TimeUnit.NANOSECONDS) > 0) {
                return;
            }
            int number = endReadRetry(channelUID) + 1;
            if (number <= MAX_READ_RETRIES) {
                readRetries.put(channelUID,
                        new ReadRetry(initializeScheduler.schedule(() -> readAgain(generation, channelUID),
                                READ_RETRY_DELAY_SECONDS, TimeUnit.SECONDS), number));
            } else {
                logger.debug("Gave up reading {} after {} retries", channelUID, MAX_READ_RETRIES);
            }
        }
    }

    private int endReadRetry(ChannelUID channelUID) {
        synchronized (initializeLock) {
            ReadRetry retry = readRetries.remove(channelUID);
            if (retry == null) {
                return 0;
            }
            retry.job().cancel(false);
            return retry.number();
        }
    }

    private boolean isSuperseded(@Nullable ReadRetry retry, ChannelUID channelUID) {
        return retry != null && !retry.equals(readRetries.get(channelUID));
    }

    private void readAgain(long generation, ChannelUID channelUID) {
        @Nullable
        ReadRetry retry;
        synchronized (initializeLock) {
            retry = readRetries.get(channelUID);
            if (retry == null || !isCurrentRun(generation)) {
                return;
            }
        }
        if (!isLinked(channelUID)) {
            endReadRetry(channelUID);
            return;
        }
        FreeAtHomeDatapointGroup dpg = mapChannelUID.get(channelUID);
        Bridge bridge = getBridge();

        if (dpg != null && bridge != null && bridge.getHandler() instanceof FreeAtHomeBridgeHandler bridgeHandler) {
            handleRefreshCommand(bridgeHandler, dpg, channelUID, generation, retry);
        }
    }

    long currentInitializationGeneration() {
        synchronized (initializeLock) {
            return initializationGeneration;
        }
    }

    private boolean isCurrentRun(long generation) {
        return !disposed && generation == initializationGeneration;
    }

    private void publishStatus(long generation, ThingStatus status, ThingStatusDetail detail,
            @Nullable String description) {
        synchronized (initializeLock) {
            if (isCurrentRun(generation)) {
                if (detail == ThingStatusDetail.NONE) {
                    updateStatus(status, description);
                } else {
                    updateStatus(detail, description);
                }
            }
        }
    }

    private void publishState(long generation, ChannelUID channelUID, State state) {
        synchronized (initializeLock) {
            if (isCurrentRun(generation)) {
                updateState(channelUID, state);
            }
        }
    }

    void initializeDevice(long generation) {
        FreeAtHomeDeviceHandlerConfiguration config = getConfigAs(FreeAtHomeDeviceHandlerConfiguration.class);

        Bridge bridge = this.getBridge();
        String locDeviceId = config.deviceId;

        if (bridge == null) {
            publishStatus(generation, ThingStatus.OFFLINE, ThingStatusDetail.CONFIGURATION_ERROR,
                    "@text/conf-error.bridge-not-configured");

            logger.debug("Device cannot be created: no bridge is configured!");
            return;
        }
        if (!(bridge.getHandler() instanceof FreeAtHomeBridgeHandler bridgeHandler)) {
            publishStatus(generation, ThingStatus.OFFLINE, ThingStatusDetail.CONFIGURATION_ERROR,
                    "@text/conf-error.bridge-not-configured");
            return;
        }
        if (bridge.getStatus() != ThingStatus.ONLINE) {
            publishStatus(generation, ThingStatus.OFFLINE, ThingStatusDetail.BRIDGE_OFFLINE, null);
            return;
        }
        if (locDeviceId.isBlank()) {
            publishStatus(generation, ThingStatus.OFFLINE, ThingStatusDetail.CONFIGURATION_ERROR,
                    "@text/conf-error.invalid-deviceconfig");

            logger.debug("Device cannot be created: device ID is null!");
            return;
        }

        try {
            FreeAtHomeDeviceDescription description = bridgeHandler.getFreeatHomeDeviceDescription(locDeviceId);

            synchronized (initializeLock) {
                if (!isCurrentRun(generation)) {
                    return;
                }
                device = description;
                reportedMovements.clear();
                updateChannels();
                addSceneChannels();
                bridgeHandler.registerDeviceStateListener(description.getDeviceId(), this);
                deviceRead = true;
                updateStatus(ThingStatus.ONLINE);
            }
            refreshLinkedChannels(generation);

            logger.debug("Device created - device id: {}", description.getDeviceId());
        } catch (FreeAtHomeHttpCommunicationException e) {
            logger.debug("Initialization of device {} failed: {}", locDeviceId, e.getMessage());

            publishStatus(generation, ThingStatus.OFFLINE, ThingStatusDetail.COMMUNICATION_ERROR,
                    "@text/comm-error.error-in-sysap-com");
            scheduleInitializationRetry(generation);
        } catch (FreeAtHomeGeneralException e) {
            logger.debug("General error in the binding - during initialization {}", locDeviceId);

            publishStatus(generation, ThingStatus.OFFLINE, ThingStatusDetail.CONFIGURATION_ERROR,
                    "@text/conf-error.general-binding-error");
        }
    }

    @Override
    public void bridgeStatusChanged(ThingStatusInfo bridgeStatusInfo) {
        synchronized (initializeLock) {
            if (disposed) {
                return;
            }
            if (bridgeStatusInfo.getStatus() == ThingStatus.ONLINE) {
                initializeAgainIfNeeded();
            } else {
                outdateInitialization();
                reportedMovements.clear();
                updateStatus(ThingStatusDetail.BRIDGE_OFFLINE);
            }
        }
    }

    @Override
    public void dispose() {
        String registeredDeviceId;
        synchronized (initializeLock) {
            disposed = true;

            cancelJobs();
            registeredDeviceId = device.getDeviceId();
        }

        Bridge bridge = this.getBridge();

        // Unregister device and specific channel for event based state updated
        if (bridge != null) {
            ThingHandler handler = bridge.getHandler();

            if (handler instanceof FreeAtHomeBridgeHandler bridgeHandler) {
                bridgeHandler.unregisterDeviceStateListener(registeredDeviceId, this);
            }
        }

        // Remove mapping tables
        mapChannelUID.clear();

        mapEventToChannelUIDs.clear();

        mapEventToSceneChannelUID.clear();
        forgetMovements();

        logger.debug("Device removed - device id: {}", registeredDeviceId);
    }

    private void handleRefreshCommand(FreeAtHomeBridgeHandler freeAtHomeBridge, FreeAtHomeDatapointGroup dpg,
            ChannelUID channelUID, long generation, @Nullable ReadRetry retry) {
        if (dpg.isSceneStart()) {
            updateState(channelUID, OnOffType.OFF);
            return;
        }

        FreeAtHomeDatapoint datapoint = dpg.getRefreshDatapoint();
        if (datapoint == null) {
            endReadRetry(channelUID);
            return;
        }

        try {
            String valueStr = freeAtHomeBridge.getDatapoint(device.getDeviceId(), datapoint.channelId,
                    datapoint.getDatapointId());
            publishStatus(generation, ThingStatus.ONLINE, ThingStatusDetail.NONE, null);

            State state = toState(channelUID, dpg, valueStr);
            synchronized (initializeLock) {
                if (isCurrentRun(generation) && !isSuperseded(retry, channelUID)) {
                    endReadRetry(channelUID);
                    updateState(channelUID, state);
                }
            }
        } catch (FreeAtHomeHttpCommunicationException e) {
            logger.debug("Communication error during refresh command {} - at channel {} - Error string {}",
                    device.getDeviceId(), channelUID.getAsString(), e.getMessage());

            synchronized (initializeLock) {
                if (isSuperseded(retry, channelUID)) {
                    return;
                }
                if (e.isTemporary()) {
                    scheduleReadRetry(generation, channelUID);
                } else {
                    endReadRetry(channelUID);
                }
            }
        } catch (FreeAtHomeGeneralException e) {
            logger.debug("General error in the binding - during REFRESH command {} - at channel {} - Error string {}",
                    device.getDeviceId(), channelUID.getAsString(), e.getMessage());

            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "@text/conf-error.general-binding-error");
        }
    }

    private void handleSetCommand(FreeAtHomeBridgeHandler freeAtHomeBridge, FreeAtHomeDatapointGroup dpg,
            ChannelUID channelUID, Command command) {
        long generation = currentInitializationGeneration();
        State state = null;
        String valueString = "0";

        // initial error handling. look for the data point group validity
        boolean stopsBlind = command == StopMoveType.STOP && !isThingHandlesVirtualDevice();
        FreeAtHomeDatapoint datapoint = stopsBlind ? dpg.getStopDatapoint() : dpg.getInputDatapoint();

        if (datapoint == null) {
            logger.debug("Command {} is not supported by channel {}", command, channelUID);
            return;
        }

        if (dpg.isSceneStart() && command != OnOffType.ON) {
            logger.debug("Command {} ignored, scene {} is started by ON", command, device.getDeviceId());
            return;
        }

        try {
            ValueStateConverter vsc = dpg.getValueStateConverter();

            if (stopsBlind) {
                Movement movement = getMovement(freeAtHomeBridge, dpg, datapoint.channelId);
                if (movement != Movement.UP && movement != Movement.DOWN) {
                    logger.debug("STOP is not sent, channel {} has the movement {}", channelUID, movement);
                    return;
                }
                valueString = movement == Movement.DOWN ? "1" : "0";
            } else if (command == StopMoveType.STOP) {
                valueString = "0";
            } else if (command instanceof State requestedState) {
                state = requestedState;
                valueString = vsc.convertToValueString(state);
            } else {
                logger.debug("Command {} is not supported by channel {}", command, channelUID);
                return;
            }

            // The value of a virtual device comes from openHAB, free@home still has the previous one
            if (isThingHandlesVirtualDevice()) {
                endReadRetry(channelUID);
            }
            boolean movesBlind = !isThingHandlesVirtualDevice()
                    && PidTranslationUtils.CATEGORY_BLINDS.equals(dpg.getOpenHabCategory());
            if (movesBlind) {
                freeAtHomeBridge.setDatapoint(device.getDeviceId(), datapoint.channelId, datapoint.getDatapointId(),
                        valueString, BLIND_TOTAL_TIMEOUT);
            } else {
                freeAtHomeBridge.setDatapoint(device.getDeviceId(), datapoint.channelId, datapoint.getDatapointId(),
                        valueString);
            }
            if (dpg.getStopDatapoint() != null || expectedMovements.containsKey(datapoint.channelId)) {
                expectMovement(dpg, datapoint.channelId, command);
            }
            publishStatus(generation, ThingStatus.ONLINE, ThingStatusDetail.NONE, null);

            if (!device.isScene()) {
                publishState(generation, channelUID, state != null ? state : new StringType("STOP"));
            }
        } catch (FreeAtHomeHttpCommunicationException e) {
            logger.debug(
                    "Communication error during set command {} - at channel {} - full command {} - Error string {}",
                    device.getDeviceId(), channelUID.getAsString(), command.toFullString(), e.getMessage());

            if (!dpg.isSceneStart() && !isThingHandlesVirtualDevice()) {
                scheduleReadRetry(generation, channelUID);
            }
        } catch (FreeAtHomeGeneralException e) {
            logger.debug("General error in the binding - during SET command {} - at channel {} - Error string {}",
                    device.getDeviceId(), channelUID.getAsString(), e.getMessage());

            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "@text/conf-error.general-binding-error");
        }
    }

    /** The actuator reports a movement late, so a command counts more than the report until it is confirmed. */
    private Movement getMovement(FreeAtHomeBridgeHandler freeAtHomeBridge, FreeAtHomeDatapointGroup dpg,
            String channelId) throws FreeAtHomeHttpCommunicationException {
        ExpectedMovement expected = getExpectedMovement(channelId);
        if (expected != null) {
            return expected.movement();
        }
        FreeAtHomeDatapoint report = dpg.getOutputDatapoint();
        if (report == null) {
            // without a report the blind counts as moving
            return Movement.UP;
        }
        // a failed read can take the bridge offline, which clears the reports
        Movement reportedBefore = reportedMovements.get(channelId);
        long requestedAt = nanoClock.getAsLong();
        try {
            return Movement.ofReport(freeAtHomeBridge.getDatapoint(device.getDeviceId(), channelId,
                    report.getDatapointId(), BLIND_TOTAL_TIMEOUT));
        } catch (FreeAtHomeHttpCommunicationException e) {
            Movement reportedMeanwhile = reportedMovements.get(channelId);
            Movement reported = reportedMeanwhile != null ? reportedMeanwhile : reportedBefore;
            // a late STOP could start a blind that has stopped in the meantime
            if (reported == null || nanoClock.getAsLong() - requestedAt >= MOVEMENT_REPORT_DELAY_NANOS) {
                throw e;
            }
            return reported;
        }
    }

    private @Nullable ExpectedMovement getExpectedMovement(String channelId) {
        ExpectedMovement expected = expectedMovements.get(channelId);
        return expected != null && nanoClock.getAsLong() - expected.commandedAt() < MOVEMENT_REPORT_DELAY_NANOS
                ? expected
                : null;
    }

    private void expectMovement(FreeAtHomeDatapointGroup dpg, String channelId, Command command) {
        ExpectedMovement previous = getExpectedMovement(channelId);
        Movement current = previous != null ? previous.movement() : reportedMovements.get(channelId);
        boolean standstillOwed = previous != null
                && (previous.movement() == Movement.NONE || previous.standstillOwed());

        if (command == StopMoveType.STOP) {
            expectMovement(channelId, Movement.NONE, standstillOwed);
        } else if (dpg.isStopAndStepGroup()) {
            // the same value stops a moving blind and starts a resting one
            boolean stops = previous != null && (current == Movement.UP || current == Movement.DOWN);
            boolean repeated = previous != null && current == Movement.UNKNOWN;
            expectMovement(channelId, stops ? Movement.NONE : Movement.UNKNOWN, standstillOwed || repeated);
        } else if (command instanceof UpDownType direction) {
            Movement next = direction == UpDownType.DOWN ? Movement.DOWN : Movement.UP;
            // the motor pauses before it turns around
            boolean turns = current == (next == Movement.DOWN ? Movement.UP : Movement.DOWN);
            expectMovement(channelId, next, standstillOwed || turns);
        } else if (current != Movement.NONE) {
            expectedMovements.remove(channelId);
        }
    }

    private void expectMovement(String channelId, Movement movement, boolean standstillOwed) {
        expectedMovements.put(channelId, new ExpectedMovement(movement, nanoClock.getAsLong(), standstillOwed));
    }

    private void forgetMovements() {
        expectedMovements.clear();
        reportedMovements.clear();
    }

    private void confirmMovement(FreeAtHomeDatapointGroup dpg, String report) {
        FreeAtHomeDatapoint stopDatapoint = dpg.getStopDatapoint();
        // both channels of the blind get the report, it counts once
        if (stopDatapoint != null && dpg.isStopAndStepGroup()) {
            Movement reported = Movement.ofReport(report);
            reportedMovements.put(stopDatapoint.channelId, reported);
            expectedMovements.computeIfPresent(stopDatapoint.channelId, (channelId, expected) -> {
                if (expected.standstillOwed()) {
                    return reported == Movement.NONE
                            ? new ExpectedMovement(expected.movement(), expected.commandedAt(), false)
                            : expected;
                }
                boolean confirmed = reported == Movement.NONE || expected.movement() == Movement.UNKNOWN
                        || expected.movement() == reported;
                return confirmed ? null : expected;
            });
        }
    }

    @Override
    public void handleCommand(ChannelUID channelUID, Command command) {
        Channel channel = getThing().getChannel(channelUID);

        if (channel != null && channel.getKind() == ChannelKind.TRIGGER) {
            return;
        }

        FreeAtHomeBridgeHandler freeAtHomeBridge = null;

        Bridge bridge = this.getBridge();

        if (bridge != null) {
            ThingHandler handler = bridge.getHandler();

            if (handler instanceof FreeAtHomeBridgeHandler bridgeHandler) {
                freeAtHomeBridge = bridgeHandler;
            }
        }

        if (freeAtHomeBridge == null) {
            updateStatus(ThingStatusDetail.OFFLINE.CONFIGURATION_ERROR, "@text/conf-error.invalid-bridge");
            return;
        }

        FreeAtHomeDatapointGroup dpg = mapChannelUID.get(channelUID);

        // is the datapointgroup invalid
        if (dpg == null) {
            logger.debug("Handle command for device (but invalid datapointgroup) {} - at channel {} - full command {}",
                    device.getDeviceId(), channelUID.getAsString(), command.toFullString());
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "@text/conf-error.invalid-deviceconfig");
        } else {
            if (command instanceof RefreshType) {
                handleRefreshCommand(freeAtHomeBridge, dpg, channelUID, currentInitializationGeneration(), null);
            } else {
                handleSetCommand(freeAtHomeBridge, dpg, channelUID, command);
            }

            logger.debug("Handle command for device {} - at channel {} - full command {}", device.getDeviceId(),
                    channelUID.getAsString(), command.toFullString());
        }
    }

    boolean isConfiguredFor(String deviceId) {
        return deviceId.equals(getConfigAs(FreeAtHomeDeviceHandlerConfiguration.class).deviceId);
    }

    @Override
    public void onDeviceAdded() {
        synchronized (initializeLock) {
            if (!disposed) {
                initializeAgainIfNeeded();
            }
        }
    }

    @Override
    public void onDeviceRemoved() {
        synchronized (initializeLock) {
            if (disposed) {
                return;
            }
            outdateInitialization();
            updateStatus(ThingStatusDetail.OFFLINE.GONE);
        }
    }

    @Override
    public void onDeviceStateChanged(String event, String valueString) {
        ChannelUID sceneChannelUID = mapEventToSceneChannelUID.get(event);

        if (sceneChannelUID != null && valueString.matches("\\d+(\\.0+)?")) {
            triggerChannel(sceneChannelUID, valueString);
        }

        Set<ChannelUID> channelUIDs = mapEventToChannelUIDs.get(event);

        try {
            if (channelUIDs != null) {
                for (ChannelUID channelUID : channelUIDs) {
                    // get the value State Converter for the channel
                    FreeAtHomeDatapointGroup dpg = mapChannelUID.get(channelUID);

                    if (dpg != null) {
                        confirmMovement(dpg, valueString);
                        applyValue(channelUID, dpg, valueString);
                    }
                }
            }
        } catch (FreeAtHomeGeneralException e) {
            logger.debug("General error in the binding during onDeviceStateChange");

            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "@text/conf-error.general-binding-error");
        }
    }

    /**
     * A scene reports the requested outputs of a virtual device and expects the device to confirm them. Physical
     * devices report their new state themselves. Channels that take no command keep their value.
     */
    void onSceneTriggered(JsonObject channels) {
        if (!isThingHandlesVirtualDevice()) {
            return;
        }

        try {
            for (Map.Entry<ChannelUID, FreeAtHomeDatapointGroup> entry : mapChannelUID.entrySet()) {
                FreeAtHomeDatapointGroup dpg = entry.getValue();
                String requestedValue = findRequestedValue(channels, dpg.getInputDatapoint());

                if (requestedValue != null && dpg.getOutputDatapoint() != null && !dpg.isSceneStart()) {
                    applyValue(entry.getKey(), dpg, requestedValue);
                }
            }
        } catch (FreeAtHomeGeneralException e) {
            logger.debug("Scene not applied to virtual device {}: {}", device.getDeviceId(), e.getMessage());

            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "@text/conf-error.general-binding-error");
        }
    }

    private @Nullable String findRequestedValue(JsonObject channels, @Nullable FreeAtHomeDatapoint datapoint) {
        if (datapoint != null && channels.get(datapoint.channelId) instanceof JsonObject channel
                && channel.get("outputs") instanceof JsonObject outputs
                && outputs.get(datapoint.getDatapointId()) instanceof JsonObject output
                && output.get("value") instanceof JsonPrimitive value && !value.getAsString().isEmpty()) {
            return value.getAsString();
        }

        return null;
    }

    private void applyValue(ChannelUID channelUID, FreeAtHomeDatapointGroup dpg, String valueString)
            throws FreeAtHomeGeneralException {
        long generation = currentInitializationGeneration();
        State state = toState(channelUID, dpg, valueString);
        if (state != UnDefType.UNDEF) {
            endReadRetry(channelUID);
        }

        // if it is virtual device, give a feedback to free@home also
        if (isThingHandlesVirtualDevice() && state != UnDefType.UNDEF) {
            feedbackForVirtualDevice(generation, channelUID, valueString);
        }

        updateState(channelUID, state);
    }

    private State toState(ChannelUID channelUID, FreeAtHomeDatapointGroup dpg, String value)
            throws FreeAtHomeGeneralException {
        ValueStateConverter converter = dpg.getValueStateConverter();
        State state;
        try {
            state = converter.convertToState(value);
        } catch (IllegalArgumentException | ArithmeticException e) {
            state = UnDefType.UNDEF;
        }

        if (state == UnDefType.UNDEF) {
            logger.debug("Unreadable value '{}' for channel {}", value, channelUID);
        }
        return state;
    }

    private void feedbackForVirtualDevice(long generation, ChannelUID channelUID, String valueString) {
        FreeAtHomeBridgeHandler freeAtHomeBridge = null;

        FreeAtHomeDatapointGroup dpg = mapChannelUID.get(channelUID);

        Bridge bridge = this.getBridge();

        if (bridge != null) {
            ThingHandler handler = bridge.getHandler();

            if (handler instanceof FreeAtHomeBridgeHandler bridgeHandler) {
                freeAtHomeBridge = bridgeHandler;
            }
        }

        if (freeAtHomeBridge == null) {
            updateStatus(ThingStatusDetail.BRIDGE_OFFLINE, "@text/gen-error.no-bridge-avail");
            return;
        }

        if (dpg == null) {
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "@text/conf-error.datapointgroup-invalid");
            return;
        }

        FreeAtHomeDatapoint inputDatapoint = dpg.getInputDatapoint();

        if (inputDatapoint == null) {
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "@text/conf-error.inputdatapoint-invalid");
            return;
        }

        try {
            freeAtHomeBridge.setDatapoint(device.getDeviceId(), inputDatapoint.channelId,
                    inputDatapoint.getDatapointId(), valueString);

            publishStatus(generation, ThingStatus.ONLINE, ThingStatusDetail.NONE, null);

            logger.debug("Handle feedback for virtual device {} - at channel {} - value {}", device.getDeviceId(),
                    channelUID.getAsString(), valueString);
        } catch (FreeAtHomeHttpCommunicationException e) {
            logger.debug("Communication error during set command {} - at channel {} - value {} - Error string {}",
                    device.getDeviceId(), channelUID.getAsString(), valueString, e.getMessage());
        }
    }

    public ChannelTypeUID createChannelTypeForDatapointgroup(FreeAtHomeDatapointGroup dpg,
            ChannelTypeUID channelTypeUID) throws FreeAtHomeGeneralException {
        channelTypeProvider.addChannelType(FreeAtHomeChannelTypeFactory.createChannelType(dpg, channelTypeUID));

        logger.debug("Channel type created {} - label: {} - category: {}", channelTypeUID.getAsString(), dpg.getLabel(),
                dpg.getOpenHabCategory());

        return channelTypeUID;
    }

    private ChannelTypeUID getOrCreateChannelType(FreeAtHomeDatapointGroup dpg) throws FreeAtHomeGeneralException {
        if (dpg.isColorTemperature()) {
            return DefaultSystemChannelTypeProvider.SYSTEM_CHANNEL_TYPE_UID_COLOR_TEMPERATURE;
        }

        ChannelTypeUID channelTypeUID = UidUtils.generateChannelTypeUID(dpg.getValueType(), dpg.isReadOnly());

        if (channelTypeProvider.getChannelType(channelTypeUID, null) == null) {
            return createChannelTypeForDatapointgroup(dpg, channelTypeUID);
        }

        return channelTypeUID;
    }

    public void updateChannels() throws FreeAtHomeGeneralException {
        // define update policy
        AutoUpdatePolicy policy = AutoUpdatePolicy.DEFAULT;

        if (device.isScene()) {
            policy = AutoUpdatePolicy.VETO;
        }

        // Initialize channels
        List<Channel> thingChannels = new ArrayList<>(this.getThing().getChannels());

        if (thingChannels.isEmpty()) {
            ThingBuilder thingBuilder = editThing();

            ThingUID thingUID = thing.getUID();

            for (int i = 0; i < device.getNumberOfChannels(); i++) {
                FreeAtHomeDeviceChannel channel = device.getChannel(i);

                for (int j = 0; j < channel.getNumberOfDatapointGroup(); j++) {
                    FreeAtHomeDatapointGroup dpg = channel.getDatapointGroup(j);
                    FreeAtHomeDatapoint outputDatapoint = dpg.getOutputDatapoint();

                    ChannelTypeUID channelTypeUID = getOrCreateChannelType(dpg);

                    ChannelUID channelUID = createChannelUID(thingUID, channel.getChannelId(), dpg.getLabel());

                    String channelLabel = String.format("%s",
                            i18nProvider.getText(bundle, dpg.getLabel(), "-", locale));

                    Channel thingChannel = ChannelBuilder.create(channelUID)
                            .withAcceptedItemType(dpg.getOpenHabItemType()).withKind(ChannelKind.STATE)
                            .withProperties(channelProperties(dpg))
                            .withLabel(Objects.requireNonNull(StringUtils.capitalizeByWhitespace(channelLabel)))
                            .withDescription(channelDescription(channel, dpg)).withType(channelTypeUID)
                            .withAutoUpdatePolicy(policy).build();
                    thingChannels.add(thingChannel);

                    logger.debug("Thing channel created - device: {} - channelUID: {} - channel label: {}",
                            device.getDeviceId() + device.getDeviceLabel(), channelUID.getAsString(), channelLabel);

                    // in case of output channel, register it for updates
                    if (outputDatapoint != null && !dpg.isSceneStart()) {
                        String eventDatapointID = device.getDeviceId() + "/" + channel.getChannelId() + "/"
                                + outputDatapoint.getDatapointId();

                        registerForStateEvents(eventDatapointID, channelUID);
                    }

                    // add the datapoint group to the mapping channel
                    mapChannelUID.put(channelUID, dpg);

                    if (dpg.getInputDatapoint() == null) {
                        logger.debug(
                                "Thing channel registered - device:  {} - channelUID: {} - channel label: {} - category: {}",
                                device.getDeviceId() + device.getDeviceLabel(), channelUID.getAsString(),
                                dpg.getLabel(), dpg.getOpenHabCategory());
                    } else {
                        logger.debug(
                                "Thing channel registered - device: {} - channelUID: {} - channel label: {} - category: {}",
                                device.getDeviceId() + device.getDeviceLabel(), channelUID.getAsString(),
                                dpg.getLabel(), dpg.getOpenHabCategory());
                    }
                }

                thingBuilder.withChannels(thingChannels);

                updateThing(thingBuilder.build());
            }
        } else {
            reloadChannelTypes();
        }
    }

    private void addSceneChannels() {
        for (int i = 0; i < device.getNumberOfChannels(); i++) {
            FreeAtHomeDeviceChannel channel = device.getChannel(i);
            FreeAtHomeDatapoint sceneInput = channel.getSceneInput();

            if (sceneInput != null) {
                ChannelUID channelUID = new ChannelUID(thing.getUID(), channel.getChannelId(), SCENE_CHANNEL_ID);

                if (getThing().getChannel(channelUID) == null) {
                    updateThing(editThing().withChannel(createSceneChannel(channelUID, channel)).build());
                }

                mapEventToSceneChannelUID.put(
                        device.getDeviceId() + "/" + channel.getChannelId() + "/" + sceneInput.getDatapointId(),
                        channelUID);
            }
        }
    }

    private Channel createSceneChannel(ChannelUID channelUID, FreeAtHomeDeviceChannel channel) {
        String label = i18nProvider.getText(bundle, "channel-type.freeathome.scene.label", "Scene", locale);
        String description = i18nProvider.getText(bundle, "channel-type.freeathome.scene.description", "-", locale);

        return ChannelBuilder.create(channelUID).withKind(ChannelKind.TRIGGER).withType(SCENE_CHANNEL_TYPE_UID)
                .withLabel(Objects.requireNonNullElse(label, "Scene"))
                .withDescription(String.format("(%s) %s", channel.getChannelLabel(), description)).build();
    }

    private void refreshLinkedChannels(long generation) {
        for (Channel channel : getThing().getChannels()) {
            synchronized (initializeLock) {
                if (!isCurrentRun(generation)) {
                    return;
                }
            }
            if (isLinked(channel.getUID())) {
                channelLinked(channel.getUID());
            }
        }
    }

    private void reloadChannelTypes() throws FreeAtHomeGeneralException {
        ThingUID thingUID = thing.getUID();

        for (int i = 0; i < device.getNumberOfChannels(); i++) {
            FreeAtHomeDeviceChannel channel = device.getChannel(i);

            for (int j = 0; j < channel.getNumberOfDatapointGroup(); j++) {
                FreeAtHomeDatapointGroup dpg = channel.getDatapointGroup(j);

                ChannelTypeUID channelTypeUID = getOrCreateChannelType(dpg);

                ChannelUID channelUID = createChannelUID(thingUID, channel.getChannelId(), dpg.getLabel());

                FreeAtHomeDatapoint outputDatapoint = dpg.getOutputDatapoint();

                // in case of output channel, register it for updates
                if (outputDatapoint != null && !dpg.isSceneStart()) {
                    String eventDatapointID = device.getDeviceId() + "/" + channel.getChannelId() + "/"
                            + outputDatapoint.getDatapointId();

                    registerForStateEvents(eventDatapointID, channelUID);
                }

                // add the datapoint group to the mapping channel
                mapChannelUID.put(channelUID, dpg);

                if (dpg.isSceneStart()) {
                    updateSceneStartChannel(channelUID, channelTypeUID, channel, dpg);
                }

                logger.debug("Thing channelType reloaded - Device: {} - channelTypeUID: {}",
                        device.getDeviceId() + device.getDeviceLabel(), channelTypeUID.getAsString());
            }
        }
    }

    private Map<String, String> channelProperties(FreeAtHomeDatapointGroup dpg) {
        Map<String, String> properties = new HashMap<>();
        FreeAtHomeDatapoint inputDatapoint = dpg.getInputDatapoint();
        FreeAtHomeDatapoint outputDatapoint = dpg.getOutputDatapoint();

        if (inputDatapoint != null) {
            properties.put("input", inputDatapoint.getDatapointId());
        }

        if (outputDatapoint != null) {
            properties.put("output", outputDatapoint.getDatapointId());
        }

        return properties;
    }

    private String channelDescription(FreeAtHomeDeviceChannel deviceChannel, FreeAtHomeDatapointGroup dpg)
            throws FreeAtHomeGeneralException {
        return String.format("(%s) %s", deviceChannel.getChannelLabel(),
                i18nProvider.getText(bundle, dpg.getDescription(), "-", locale));
    }

    private void updateSceneStartChannel(ChannelUID channelUID, ChannelTypeUID channelTypeUID,
            FreeAtHomeDeviceChannel deviceChannel, FreeAtHomeDatapointGroup dpg) throws FreeAtHomeGeneralException {
        Channel channel = getThing().getChannel(channelUID);

        // Scenes of older versions are read-only, and editing the Thing over REST can remove the auto update policy
        if (channel != null && (!channelTypeUID.equals(channel.getChannelTypeUID())
                || channel.getAutoUpdatePolicy() != AutoUpdatePolicy.VETO)) {
            Map<String, String> properties = new HashMap<>(channel.getProperties());
            properties.putAll(channelProperties(dpg));

            String oldText = i18nProvider.getText(bundle, "pid-scene-control-text", "-", locale);
            String description = channel.getDescription();
            if (description == null || (oldText != null && description.endsWith(oldText))) {
                description = channelDescription(deviceChannel, dpg);
            }

            Channel replacement = ChannelBuilder.create(channel).withType(channelTypeUID).withProperties(properties)
                    .withDescription(description).withAutoUpdatePolicy(AutoUpdatePolicy.VETO).build();

            updateThing(editThing().withoutChannel(channelUID).withChannel(replacement).build());
        }
    }

    private void registerForStateEvents(String eventDatapointID, ChannelUID channelUID) {
        Objects.requireNonNull(
                mapEventToChannelUIDs.computeIfAbsent(eventDatapointID, k -> ConcurrentHashMap.newKeySet()))
                .add(channelUID);
    }

    // Create a channel UID. Makes sure that the channel UID is unique and generated the same way every time
    private ChannelUID createChannelUID(ThingUID thingUID, String channelID, String dpgLabel) {
        return new ChannelUID(thingUID, channelID, dpgLabel.substring(4));
    }

    public void removeChannels() {
        Bridge bridge = this.getBridge();

        try {
            if (bridge != null) {
                ThingHandler handler = bridge.getHandler();

                if (handler instanceof FreeAtHomeBridgeHandler bridgeHandler) {
                    device = bridgeHandler.getFreeatHomeDeviceDescription(device.getDeviceId());
                }
            }
        } catch (FreeAtHomeHttpCommunicationException e) {
            updateStatus(ThingStatusDetail.COMMUNICATION_ERROR, "@text/comm-error.error-in-sysap-com");
        }

        mapChannelUID.clear();

        mapEventToChannelUIDs.clear();

        mapEventToSceneChannelUID.clear();
        forgetMovements();
    }

    private boolean isThingHandlesVirtualDevice() {
        return device.isVirtual();
    }
}

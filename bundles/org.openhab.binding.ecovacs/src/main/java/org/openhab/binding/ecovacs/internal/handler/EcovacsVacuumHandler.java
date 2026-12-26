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
package org.openhab.binding.ecovacs.internal.handler;

import static org.openhab.binding.ecovacs.internal.EcovacsBindingConstants.*;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.ecovacs.internal.EcovacsDynamicStateDescriptionProvider;
import org.openhab.binding.ecovacs.internal.action.EcovacsVacuumActions;
import org.openhab.binding.ecovacs.internal.api.EcovacsApi;
import org.openhab.binding.ecovacs.internal.api.EcovacsApiException;
import org.openhab.binding.ecovacs.internal.api.EcovacsDevice;
import org.openhab.binding.ecovacs.internal.api.commands.AbstractNoResponseCommand;
import org.openhab.binding.ecovacs.internal.api.commands.CustomAreaCleaningCommand;
import org.openhab.binding.ecovacs.internal.api.commands.EmptyDustbinCommand;
import org.openhab.binding.ecovacs.internal.api.commands.GetBatteryInfoCommand;
import org.openhab.binding.ecovacs.internal.api.commands.GetChargeStateCommand;
import org.openhab.binding.ecovacs.internal.api.commands.GetCleanStateCommand;
import org.openhab.binding.ecovacs.internal.api.commands.GetCleaningIntensityCommand;
import org.openhab.binding.ecovacs.internal.api.commands.GetComponentLifeSpanCommand;
import org.openhab.binding.ecovacs.internal.api.commands.GetContinuousCleaningCommand;
import org.openhab.binding.ecovacs.internal.api.commands.GetCustomMoppingWaterAmountCommand;
import org.openhab.binding.ecovacs.internal.api.commands.GetDefaultCleanPassesCommand;
import org.openhab.binding.ecovacs.internal.api.commands.GetDustbinAutoEmptyCommand;
import org.openhab.binding.ecovacs.internal.api.commands.GetErrorCommand;
import org.openhab.binding.ecovacs.internal.api.commands.GetMoppingWaterAmountCommand;
import org.openhab.binding.ecovacs.internal.api.commands.GetNetworkInfoCommand;
import org.openhab.binding.ecovacs.internal.api.commands.GetSavedMapsCommand;
import org.openhab.binding.ecovacs.internal.api.commands.GetSuctionPowerCommand;
import org.openhab.binding.ecovacs.internal.api.commands.GetTotalStatsCommand;
import org.openhab.binding.ecovacs.internal.api.commands.GetTotalStatsCommand.TotalStats;
import org.openhab.binding.ecovacs.internal.api.commands.GetTrueDetectCommand;
import org.openhab.binding.ecovacs.internal.api.commands.GetVolumeCommand;
import org.openhab.binding.ecovacs.internal.api.commands.GetWaterSystemPresentCommand;
import org.openhab.binding.ecovacs.internal.api.commands.GetWorkModeCommand;
import org.openhab.binding.ecovacs.internal.api.commands.GoChargingCommand;
import org.openhab.binding.ecovacs.internal.api.commands.PauseCleaningCommand;
import org.openhab.binding.ecovacs.internal.api.commands.PlaySoundCommand;
import org.openhab.binding.ecovacs.internal.api.commands.ResumeCleaningCommand;
import org.openhab.binding.ecovacs.internal.api.commands.SceneCleaningCommand;
import org.openhab.binding.ecovacs.internal.api.commands.SetActiveMapCommand;
import org.openhab.binding.ecovacs.internal.api.commands.SetCleaningIntensityCommand;
import org.openhab.binding.ecovacs.internal.api.commands.SetContinuousCleaningCommand;
import org.openhab.binding.ecovacs.internal.api.commands.SetCustomMoppingWaterAmountCommand;
import org.openhab.binding.ecovacs.internal.api.commands.SetDefaultCleanPassesCommand;
import org.openhab.binding.ecovacs.internal.api.commands.SetDustbinAutoEmptyCommand;
import org.openhab.binding.ecovacs.internal.api.commands.SetMoppingWaterAmountCommand;
import org.openhab.binding.ecovacs.internal.api.commands.SetSuctionPowerCommand;
import org.openhab.binding.ecovacs.internal.api.commands.SetTrueDetectCommand;
import org.openhab.binding.ecovacs.internal.api.commands.SetVolumeCommand;
import org.openhab.binding.ecovacs.internal.api.commands.SetWorkModeCommand;
import org.openhab.binding.ecovacs.internal.api.commands.SpotAreaCleaningCommand;
import org.openhab.binding.ecovacs.internal.api.commands.StartAutoCleaningCommand;
import org.openhab.binding.ecovacs.internal.api.commands.StopCleaningCommand;
import org.openhab.binding.ecovacs.internal.api.model.ChargeMode;
import org.openhab.binding.ecovacs.internal.api.model.CleanLogRecord;
import org.openhab.binding.ecovacs.internal.api.model.CleanMode;
import org.openhab.binding.ecovacs.internal.api.model.CleaningIntensity;
import org.openhab.binding.ecovacs.internal.api.model.Component;
import org.openhab.binding.ecovacs.internal.api.model.DeviceCapability;
import org.openhab.binding.ecovacs.internal.api.model.MapPositions;
import org.openhab.binding.ecovacs.internal.api.model.MapTrace;
import org.openhab.binding.ecovacs.internal.api.model.MoppingWaterAmount;
import org.openhab.binding.ecovacs.internal.api.model.NetworkInfo;
import org.openhab.binding.ecovacs.internal.api.model.SavedMap;
import org.openhab.binding.ecovacs.internal.api.model.SuctionPower;
import org.openhab.binding.ecovacs.internal.api.model.WorkMode;
import org.openhab.binding.ecovacs.internal.api.util.SchedulerTask;
import org.openhab.binding.ecovacs.internal.config.EcovacsVacuumConfiguration;
import org.openhab.binding.ecovacs.internal.util.StateOptionEntry;
import org.openhab.binding.ecovacs.internal.util.StateOptionMapping;
import org.openhab.core.i18n.ConfigurationException;
import org.openhab.core.i18n.LocaleProvider;
import org.openhab.core.i18n.TranslationProvider;
import org.openhab.core.library.types.DateTimeType;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.PercentType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.types.RawType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.library.unit.SIUnits;
import org.openhab.core.library.unit.Units;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.BaseThingHandler;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.thing.binding.ThingHandlerService;
import org.openhab.core.thing.binding.builder.ThingBuilder;
import org.openhab.core.thing.type.ChannelTypeUID;
import org.openhab.core.types.Command;
import org.openhab.core.types.State;
import org.openhab.core.types.StateOption;
import org.openhab.core.types.UnDefType;
import org.osgi.framework.Bundle;
import org.osgi.framework.FrameworkUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The {@link EcovacsVacuumHandler} is responsible for handling data and commands from/to vacuum cleaners.
 *
 * @author Danny Baumann - Initial contribution
 */
@NonNullByDefault
public class EcovacsVacuumHandler extends BaseThingHandler implements EcovacsDevice.EventListener {

    private final Logger logger = LoggerFactory.getLogger(EcovacsVacuumHandler.class);

    private final TranslationProvider i18Provider;
    private final LocaleProvider localeProvider;
    private final EcovacsDynamicStateDescriptionProvider stateDescriptionProvider;
    private final Bundle bundle;

    private final SchedulerTask initTask;
    private final SchedulerTask reconnectTask;
    private final SchedulerTask settingsCheckTask;
    private @Nullable EcovacsDevice device;
    // increased on each teardown, so that a running settings check can tell that its result is obsolete
    private volatile int connectionGeneration;
    private volatile @Nullable SettingsCheck pendingSettingsCheck;
    // the time of the regular poll and the times polls were requested for to confirm a change, e.g. after switching
    // the map; a poll satisfies those due when it starts
    private long regularPollTimestamp;
    private final TreeSet<Long> requestedPollTimestamps = new TreeSet<>();
    private @Nullable ScheduledFuture<?> pollFuture;
    // identifies the scheduled poll, so that a callback cancelled while it was starting doesn't run
    private long pollToken;
    // the running poll and its connection, to start the next poll when it's done and to stop it on teardown
    private @Nullable Thread pollThread;
    private int pollGeneration;
    private boolean pollInterrupted;
    private final Object mapImageLock = new Object();

    private @Nullable Boolean lastWasCharging;
    private @Nullable CleanMode lastCleanMode;
    private @Nullable CleanMode lastActiveCleanMode;
    private Optional<String> lastDownloadedCleanMapUrl = Optional.empty();
    private final CurrentMap currentMap = new CurrentMap();
    private long lastSuccessfulPollTimestamp;
    private int lastDefaultCleaningPasses = 1;
    private volatile List<SavedMap> savedMaps = List.of();
    private String serialNumber = "<unset>";

    public EcovacsVacuumHandler(Thing thing, TranslationProvider i18Provider, LocaleProvider localeProvider,
            EcovacsDynamicStateDescriptionProvider stateDescriptionProvider) {
        super(thing);
        this.i18Provider = i18Provider;
        this.localeProvider = localeProvider;
        this.stateDescriptionProvider = stateDescriptionProvider;
        bundle = FrameworkUtil.getBundle(getClass());

        initTask = new SchedulerTask(scheduler, logger, "Init", this::initDevice);
        reconnectTask = new SchedulerTask(scheduler, logger, "Connection", this::connectToDevice);
        settingsCheckTask = new SchedulerTask(scheduler, logger, "Settings check", this::checkOptionalSettings);
    }

    @Override
    public Collection<Class<? extends ThingHandlerService>> getServices() {
        return Set.of(EcovacsVacuumActions.class);
    }

    @Override
    public void handleCommand(ChannelUID channelUID, Command command) {
        // the connection the command is sent with, read together with its device in sync with teardown(), to confirm
        // the command only as long as that connection is current
        final EcovacsDevice device;
        final int generation;
        synchronized (this) {
            device = this.device;
            generation = connectionGeneration;
        }
        if (device == null) {
            logger.debug("{}: Ignoring command {}, no active connection", serialNumber, command);
            return;
        }
        String channel = channelUID.getId();

        try {
            if (channel.equals(CHANNEL_ID_COMMAND) && command instanceof StringType) {
                AbstractNoResponseCommand cmd = determineDeviceCommand(device, command.toString());
                if (cmd != null) {
                    device.sendCommand(cmd);
                    return;
                }
            } else if (channel.equals(CHANNEL_ID_VOICE_VOLUME) && command instanceof DecimalType volume) {
                int volumePercent = volume.intValue();
                device.sendCommand(new SetVolumeCommand((volumePercent + 5) / 10));
                return;
            } else if (channel.equals(CHANNEL_ID_SUCTION_POWER) && command instanceof StringType) {
                Optional<SuctionPower> power = SUCTION_POWER_MAPPING.findMappedEnumValue(command.toString());
                if (power.isPresent()) {
                    device.sendCommand(new SetSuctionPowerCommand(power.get()));
                    return;
                }
            } else if (channel.equals(CHANNEL_ID_WATER_AMOUNT) && command instanceof StringType) {
                Optional<MoppingWaterAmount> amount = WATER_AMOUNT_MAPPING.findMappedEnumValue(command.toString());
                if (amount.isPresent()) {
                    device.sendCommand(new SetMoppingWaterAmountCommand(amount.get()));
                    return;
                }
            } else if (channel.equals(CHANNEL_ID_WATER_AMOUNT_PERCENT) && command instanceof PercentType percent) {
                device.sendCommand(new SetCustomMoppingWaterAmountCommand(percent.intValue()));
                return;
            } else if (channel.equals(CHANNEL_ID_AUTO_EMPTY)) {
                if (command instanceof OnOffType) {
                    device.sendCommand(new SetDustbinAutoEmptyCommand(command == OnOffType.ON));
                    return;
                } else if (command instanceof StringType && "trigger".equals(command.toString())) {
                    device.sendCommand(new EmptyDustbinCommand());
                    return;
                }
            } else if (channel.equals(CHANNEL_ID_TRUE_DETECT_3D) && command instanceof OnOffType) {
                device.sendCommand(new SetTrueDetectCommand(command == OnOffType.ON));
                return;
            } else if (channel.equals(CHANNEL_ID_CONTINUOUS_CLEANING) && command instanceof OnOffType) {
                device.sendCommand(new SetContinuousCleaningCommand(command == OnOffType.ON));
                return;
            } else if (channel.equals(CHANNEL_ID_ACTIVE_MAP) && command instanceof StringType) {
                String mapId = command.toString();
                if (savedMaps.stream().anyMatch(map -> map.id().equals(mapId))) {
                    device.sendCommand(new SetActiveMapCommand(mapId));
                    // give the device some time to load the map before fetching it
                    scheduleConfirmationPoll(10, generation);
                    return;
                }
            } else if (channel.equals(CHANNEL_ID_WORK_MODE) && command instanceof StringType) {
                Optional<WorkMode> mode = WORK_MODE_MAPPING.findMappedEnumValue(command.toString());
                if (mode.isPresent()) {
                    device.sendCommand(new SetWorkModeCommand(mode.get()));
                    // a running poll may have read the previous mode, so confirm the new one soon
                    scheduleConfirmationPoll(5, generation);
                    return;
                }
            } else if (channel.equals(CHANNEL_ID_CLEANING_INTENSITY) && command instanceof StringType) {
                Optional<CleaningIntensity> intensity = CLEANING_INTENSITY_MAPPING
                        .findMappedEnumValue(command.toString());
                if (intensity.isPresent()) {
                    device.sendCommand(new SetCleaningIntensityCommand(intensity.get()));
                    // a running poll may have read the previous intensity, so confirm the new one soon
                    scheduleConfirmationPoll(5, generation);
                    return;
                }
            } else if (channel.equals(CHANNEL_ID_CLEANING_PASSES) && command instanceof DecimalType type) {
                int passes = type.intValue();
                device.sendCommand(new SetDefaultCleanPassesCommand(passes));
                lastDefaultCleaningPasses = passes; // if we get here, the command was executed successfully
                return;
            }
            logger.debug("{}: Ignoring unsupported device command {} for channel {}", serialNumber, command, channel);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (EcovacsApiException e) {
            logger.debug("{}: Handling device command {} failed", serialNumber, command, e);
        }
    }

    @Override
    public void initialize() {
        Bridge bridge = getBridge();
        if (bridge == null) {
            logger.debug("Bridge unavailable while initializing Thing: {}", thing.getUID());
            return;
        }
        serialNumber = getConfigAs(EcovacsVacuumConfiguration.class).serialNumber;
        if (serialNumber.isEmpty()) {
            updateStatus(ThingStatusDetail.COMMUNICATION_ERROR, "@text/offline.config-error-no-serial");
        } else {
            logger.debug("{}: Initializing handler", serialNumber);
            if (bridge.getStatus() == ThingStatus.OFFLINE) {
                updateStatus(ThingStatusDetail.BRIDGE_OFFLINE);
            } else {
                updateStatus(ThingStatus.UNKNOWN);
            }
            initTask.setNamePrefix(serialNumber);
            reconnectTask.setNamePrefix(serialNumber);
            settingsCheckTask.setNamePrefix(serialNumber);

            if (bridge.getStatus() == ThingStatus.ONLINE) {
                initTask.submit();
            }
        }
    }

    @Override
    public void dispose() {
        logger.debug("{}: Disposing handler", serialNumber);
        teardown(false);
    }

    @Override
    public void channelLinked(ChannelUID channelUID) {
        EcovacsDevice device = this.device;
        if (device == null) {
            return;
        }

        try {
            switch (channelUID.getId()) {
                case CHANNEL_ID_BATTERY_LEVEL:
                    fetchInitialBatteryStatus(device);
                    break;
                case CHANNEL_ID_STATE:
                case CHANNEL_ID_COMMAND:
                case CHANNEL_ID_CLEANING_MODE:
                    fetchInitialStateAndCommandValues(device);
                    break;
                case CHANNEL_ID_WATER_PLATE_PRESENT:
                    fetchInitialWaterSystemPresentState(device);
                    break;
                case CHANNEL_ID_ERROR_CODE:
                case CHANNEL_ID_ERROR_DESCRIPTION:
                    fetchInitialErrorCode(device);
                default:
                    scheduleNextPoll(5); // add some delay in case multiple channels are linked at once
                    break;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (EcovacsApiException e) {
            logger.debug("{}: Fetching initial data for channel {} failed", serialNumber, channelUID.getId(), e);
        }
    }

    @Override
    public void bridgeStatusChanged(ThingStatusInfo bridgeStatusInfo) {
        logger.debug("{}: Bridge status changed to {}", serialNumber, bridgeStatusInfo);
        if (bridgeStatusInfo.getStatus() == ThingStatus.ONLINE) {
            initTask.submit();
        } else if (bridgeStatusInfo.getStatus() == ThingStatus.OFFLINE) {
            teardown(false);
            updateStatus(ThingStatusDetail.BRIDGE_OFFLINE);
        }
    }

    @Override
    public void onBatteryLevelUpdated(EcovacsDevice device, int newLevelPercent) {
        // Some devices report weird values (> 100%), so better clamp to supported range
        int actualPercent = Math.max(0, Math.min(newLevelPercent, 100));
        updateState(CHANNEL_ID_BATTERY_LEVEL, new DecimalType(actualPercent));
    }

    @Override
    public void onChargingStateUpdated(EcovacsDevice device, boolean charging) {
        lastWasCharging = charging;
        updateStateAndCommandChannels();
    }

    @Override
    public void onCleaningModeUpdated(EcovacsDevice device, CleanMode newMode, Optional<String> areaDefinition) {
        lastCleanMode = newMode;
        if (newMode.isActive()) {
            lastActiveCleanMode = newMode;
        } else if (newMode.isIdle()) {
            lastActiveCleanMode = null;
        }
        updateStateAndCommandChannels();
        Optional<State> areaDefState = areaDefinition.map(def -> {
            if (newMode == CleanMode.SPOT_AREA) {
                // Map indices back to letters as shown in the app
                def = Arrays.stream(def.split(",")).map(item -> {
                    try {
                        int index = Integer.parseInt(item);
                        return String.valueOf((char) ('A' + index));
                    } catch (NumberFormatException e) {
                        return item;
                    }
                }).collect(Collectors.joining(";"));
            } else if (newMode == CleanMode.CUSTOM_AREA) {
                // Map the separator from comma to semicolon to allow using the output as command input
                def = def.replace(',', ';');
            }
            return new StringType(def);
        });
        updateState(CHANNEL_ID_CLEANING_SPOT_DEFINITION, Objects.requireNonNull(areaDefState.orElse(UnDefType.UNDEF)));
        if (newMode == CleanMode.RETURNING) {
            scheduleNextPoll(30);
        } else if (newMode.isIdle()) {
            updateState(CHANNEL_ID_CLEANED_AREA, UnDefType.UNDEF);
            updateState(CHANNEL_ID_CLEANING_TIME, UnDefType.UNDEF);
        }
    }

    @Override
    public void onCleaningStatsUpdated(EcovacsDevice device, int cleanedArea, int cleaningTimeSeconds) {
        updateState(CHANNEL_ID_CLEANED_AREA, new QuantityType<>(cleanedArea, SIUnits.SQUARE_METRE));
        updateState(CHANNEL_ID_CLEANING_TIME, new QuantityType<>(cleaningTimeSeconds, Units.SECOND));
    }

    @Override
    public void onWaterSystemPresentUpdated(EcovacsDevice device, boolean present) {
        updateState(CHANNEL_ID_WATER_PLATE_PRESENT, OnOffType.from(present));
    }

    @Override
    public void onErrorReported(EcovacsDevice device, int errorCode) {
        updateState(CHANNEL_ID_ERROR_CODE, new DecimalType(errorCode));
        final Locale locale = localeProvider.getLocale();
        String errorDesc = i18Provider.getText(bundle, "ecovacs.vacuum.error-code." + errorCode, null, locale);
        if (errorDesc == null) {
            errorDesc = i18Provider.getText(bundle, "ecovacs.vacuum.error-code.unknown", "", locale, errorCode);
        }
        updateState(CHANNEL_ID_ERROR_DESCRIPTION, new StringType(errorDesc));
    }

    @Override
    public void onMapPositionsUpdated(EcovacsDevice device, MapPositions positions) {
        currentMap.setPositions(positions);
        updateCurrentMapChannel();
    }

    @Override
    public void onMapTraceUpdated(EcovacsDevice device, MapTrace trace) {
        // the device reports its position as often as the trace, so the image is only updated with the position
        currentMap.addTrace(trace);
    }

    @Override
    public void onEventStreamFailure(final EcovacsDevice device, Throwable error) {
        logger.debug("{}: Device connection failed, reconnecting", serialNumber, error);
        teardownAndScheduleReconnection();
    }

    @Override
    public void onFirmwareVersionChanged(EcovacsDevice device, String fwVersion) {
        updateProperty(Thing.PROPERTY_FIRMWARE_VERSION, fwVersion);
    }

    public void playSound(PlaySoundCommand command) {
        doWithDevice(device -> {
            if (device.hasCapability(DeviceCapability.VOICE_REPORTING)) {
                device.sendCommand(command);
            } else {
                logger.info("{}: Device does not support voice reporting, ignoring sound action", serialNumber);
            }
        });
    }

    private void fetchInitialBatteryStatus(EcovacsDevice device) throws EcovacsApiException, InterruptedException {
        Integer batteryPercent = device.sendCommand(new GetBatteryInfoCommand());
        onBatteryLevelUpdated(device, batteryPercent);
    }

    private void fetchInitialStateAndCommandValues(EcovacsDevice device)
            throws EcovacsApiException, InterruptedException {
        lastWasCharging = device.sendCommand(new GetChargeStateCommand()) == ChargeMode.CHARGING;
        CleanMode mode = device
                .sendCommand(new GetCleanStateCommand(device.hasCapability(DeviceCapability.USES_WORK_STATE_QUERY)));
        if (mode.isActive()) {
            lastActiveCleanMode = mode;
        }
        lastCleanMode = mode;
        updateStateAndCommandChannels();
    }

    private void fetchInitialWaterSystemPresentState(EcovacsDevice device)
            throws EcovacsApiException, InterruptedException {
        if (!device.hasCapability(DeviceCapability.MOPPING_SYSTEM)) {
            return;
        }
        boolean present = device.sendCommand(new GetWaterSystemPresentCommand());
        onWaterSystemPresentUpdated(device, present);
    }

    private void fetchInitialErrorCode(EcovacsDevice device) throws EcovacsApiException, InterruptedException {
        Optional<Integer> errorOpt = device.sendCommand(new GetErrorCommand());
        if (errorOpt.isPresent()) {
            onErrorReported(device, errorOpt.get());
        }
    }

    private void removeUnsupportedChannels(EcovacsDevice device) {
        ThingBuilder builder = editThing();
        boolean hasChanges = false;

        if (!device.hasCapability(DeviceCapability.MOPPING_SYSTEM)) {
            hasChanges |= removeUnsupportedChannel(builder, CHANNEL_ID_WATER_AMOUNT);
            hasChanges |= removeUnsupportedChannel(builder, CHANNEL_ID_WATER_AMOUNT_PERCENT);
            hasChanges |= removeUnsupportedChannel(builder, CHANNEL_ID_WATER_PLATE_PRESENT);
        } else if (device.hasCapability(DeviceCapability.CUSTOM_WATER_AMOUNT)) {
            hasChanges |= removeUnsupportedChannel(builder, CHANNEL_ID_WATER_AMOUNT);
        } else {
            hasChanges |= removeUnsupportedChannel(builder, CHANNEL_ID_WATER_AMOUNT_PERCENT);
        }
        if (!device.hasCapability(DeviceCapability.CLEAN_SPEED_CONTROL)) {
            hasChanges |= removeUnsupportedChannel(builder, CHANNEL_ID_SUCTION_POWER);
        }
        if (!device.hasCapability(DeviceCapability.MAIN_BRUSH)) {
            hasChanges |= removeUnsupportedChannel(builder, CHANNEL_ID_MAIN_BRUSH_LIFETIME);
        }
        if (!device.hasCapability(DeviceCapability.VOICE_REPORTING)) {
            hasChanges |= removeUnsupportedChannel(builder, CHANNEL_ID_VOICE_VOLUME);
        }
        if (!device.hasCapability(DeviceCapability.EXTENDED_CLEAN_LOG_RECORD)) {
            hasChanges |= removeUnsupportedChannel(builder, CHANNEL_ID_LAST_CLEAN_MODE);
        }
        if (!device.hasCapability(DeviceCapability.MAPPING)
                || !device.hasCapability(DeviceCapability.EXTENDED_CLEAN_LOG_RECORD)) {
            hasChanges |= removeUnsupportedChannel(builder, CHANNEL_ID_LAST_CLEAN_MAP);
        }
        if (!device.hasCapability(DeviceCapability.MAP_OUTLINES)) {
            hasChanges |= removeUnsupportedChannel(builder, CHANNEL_ID_CURRENT_MAP);
            hasChanges |= removeUnsupportedChannel(builder, CHANNEL_ID_CURRENT_MAP_ROOMS);
        }
        // devices with the capabilities are asked for these settings after connecting, see checkOptionalSettings()
        if (!device.hasCapability(DeviceCapability.MAPPING)) {
            hasChanges |= removeUnsupportedChannel(builder, CHANNEL_ID_ACTIVE_MAP);
        }
        if (!device.hasCapability(DeviceCapability.MOPPING_SYSTEM)) {
            hasChanges |= removeUnsupportedChannel(builder, CHANNEL_ID_WORK_MODE);
        }
        if (!device.hasCapability(DeviceCapability.READ_NETWORK_INFO)) {
            hasChanges |= removeUnsupportedChannel(builder, CHANNEL_ID_WIFI_RSSI);
        }
        if (!device.hasCapability(DeviceCapability.AUTO_EMPTY_STATION)) {
            hasChanges |= removeUnsupportedChannel(builder, CHANNEL_ID_AUTO_EMPTY);
        }
        if (!device.hasCapability(DeviceCapability.TRUE_DETECT_3D)) {
            hasChanges |= removeUnsupportedChannel(builder, CHANNEL_ID_TRUE_DETECT_3D);
        }
        if (!device.hasCapability(DeviceCapability.DEFAULT_CLEAN_COUNT_SETTING)) {
            hasChanges |= removeUnsupportedChannel(builder, CHANNEL_ID_CLEANING_PASSES);
        }
        if (!device.hasCapability(DeviceCapability.UNIT_CARE_LIFESPAN)) {
            hasChanges |= removeUnsupportedChannel(builder, CHANNEL_ID_OTHER_COMPONENT_LIFETIME);
        }
        if (!device.hasCapability(DeviceCapability.ROUND_MOP_LIFESPAN)) {
            hasChanges |= removeUnsupportedChannel(builder, CHANNEL_ID_ROUND_MOP_LIFETIME);
        }

        if (hasChanges) {
            updateThing(builder.build());
        }
    }

    /**
     * Asks the device for the settings no device capability tells about, and removes or restores their channels
     * accordingly. As this may take a while on devices which don't answer unknown queries, it runs after connecting.
     * Channels removed before are checked again, so that a query missed once doesn't remove a channel permanently.
     */
    private void checkOptionalSettings() {
        SettingsCheck check = pendingSettingsCheck;
        if (check == null || check.generation() != connectionGeneration) {
            return;
        }
        EcovacsDevice device = check.device();
        Map<String, SettingSupportCheck.Result> results = new LinkedHashMap<>();
        try {
            if (device.hasCapability(DeviceCapability.MAPPING)) {
                results.put(CHANNEL_ID_ACTIVE_MAP, SettingSupportCheck.check(device, new GetSavedMapsCommand()));
            }
            if (device.hasCapability(DeviceCapability.MOPPING_SYSTEM)) {
                results.put(CHANNEL_ID_WORK_MODE, SettingSupportCheck.check(device, new GetWorkModeCommand()));
            }
            results.put(CHANNEL_ID_CLEANING_INTENSITY,
                    SettingSupportCheck.check(device, new GetCleaningIntensityCommand()));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return;
        }
        // serialized with teardown(), so that the result can't be applied after the connection was torn down
        synchronized (this) {
            if (check.generation() != connectionGeneration) {
                return;
            }
            applySettingsCheck(results);
        }
    }

    private void applySettingsCheck(Map<String, SettingSupportCheck.Result> results) {
        ThingBuilder builder = editThing();
        boolean hasChanges = false;
        for (Map.Entry<String, SettingSupportCheck.Result> entry : results.entrySet()) {
            switch (entry.getValue()) {
                case SUPPORTED -> hasChanges |= restoreChannel(builder, entry.getKey());
                case UNSUPPORTED -> hasChanges |= removeUnsupportedChannel(builder, entry.getKey());
                case UNKNOWN -> {
                }
            }
        }
        if (hasChanges) {
            updateThing(builder.build());
            scheduleNextPoll(0);
        }
    }

    /**
     * The connection a settings check was scheduled for, so that it can tell whether it is still current.
     */
    private record SettingsCheck(EcovacsDevice device, int generation) {
    }

    private boolean restoreChannel(ThingBuilder builder, String channelId) {
        ChannelUID channelUID = new ChannelUID(getThing().getUID(), channelId);
        ThingHandlerCallback callback = getCallback();
        if (getThing().getChannel(channelUID) != null || callback == null) {
            return false;
        }
        // the channel types of these channels are named like the channels in their group
        String channelTypeId = channelId.substring(channelId.indexOf(ChannelUID.CHANNEL_GROUP_SEPARATOR) + 1);
        ChannelTypeUID channelTypeUID = new ChannelTypeUID(THING_TYPE_VACUUM.getBindingId(), channelTypeId);
        logger.debug("{}: Restoring channel {}", serialNumber, channelId);
        builder.withChannel(callback.createChannelBuilder(channelUID, channelTypeUID).build());
        return true;
    }

    private boolean removeUnsupportedChannel(ThingBuilder builder, String channelId) {
        ChannelUID channelUID = new ChannelUID(getThing().getUID(), channelId);
        if (getThing().getChannel(channelUID) == null) {
            return false;
        }
        logger.debug("{}: Removing unsupported channel {}", serialNumber, channelId);
        builder.withoutChannel(channelUID);
        return true;
    }

    private void updateStateOptions(EcovacsDevice device) {
        List<StateOption> modeChannelOptions = createChannelOptions(device, CleanMode.values(), CLEAN_MODE_MAPPING,
                m -> m.enumValue.isActive());
        ThingUID thingUID = getThing().getUID();

        stateDescriptionProvider.setStateOptions(new ChannelUID(thingUID, CHANNEL_ID_CLEANING_MODE),
                modeChannelOptions);
        stateDescriptionProvider.setStateOptions(new ChannelUID(thingUID, CHANNEL_ID_LAST_CLEAN_MODE),
                modeChannelOptions);
        stateDescriptionProvider.setStateOptions(new ChannelUID(thingUID, CHANNEL_ID_SUCTION_POWER),
                createChannelOptions(device, SuctionPower.values(), SUCTION_POWER_MAPPING, null));
        stateDescriptionProvider.setStateOptions(new ChannelUID(thingUID, CHANNEL_ID_WATER_AMOUNT),
                createChannelOptions(device, MoppingWaterAmount.values(), WATER_AMOUNT_MAPPING, null));
        stateDescriptionProvider.setStateOptions(new ChannelUID(thingUID, CHANNEL_ID_WORK_MODE),
                createChannelOptions(device, WorkMode.values(), WORK_MODE_MAPPING, null));
    }

    private <T extends Enum<T>> List<StateOption> createChannelOptions(EcovacsDevice device, T[] values,
            StateOptionMapping<T> mapping, @Nullable Predicate<StateOptionEntry<T>> filter) {
        return Arrays.stream(values).map(v -> Optional.ofNullable(mapping.get(v)))
                // ensure we have a mapping (should always be the case)
                .filter(Optional::isPresent).map(opt -> opt.get())
                // apply supplied filter
                .filter(mv -> filter == null || filter.test(mv))
                // apply capability filter
                .filter(mv -> mv.capability.isEmpty() || device.hasCapability(mv.capability.get()))
                // map to actual option
                .map(mv -> new StateOption(mv.value, mv.value)).collect(Collectors.toList());
    }

    /**
     * Schedules a poll to confirm a command, unless the connection it was sent with was torn down meanwhile.
     */
    private synchronized void scheduleConfirmationPoll(long delaySeconds, int generation) {
        if (generation == connectionGeneration) {
            scheduleNextPoll(delaySeconds);
        }
    }

    private synchronized void scheduleNextPoll(long initialDelaySeconds) {
        final EcovacsVacuumConfiguration config = getConfigAs(EcovacsVacuumConfiguration.class);
        final long delayUntilNextPoll;
        if (initialDelaySeconds < 0) {
            long intervalSeconds = config.refresh * 60;
            long secondsSinceLastPoll = (System.currentTimeMillis() - lastSuccessfulPollTimestamp) / 1000;
            long deltaRemaining = intervalSeconds - secondsSinceLastPoll;
            delayUntilNextPoll = Math.max(0, deltaRemaining);
        } else {
            delayUntilNextPoll = initialDelaySeconds;
        }
        logger.debug("{}: Requesting poll in {}s, refresh interval {}min", serialNumber, delayUntilNextPoll,
                config.refresh);
        long pollTimestamp = System.currentTimeMillis() + delayUntilNextPoll * 1000;
        if (initialDelaySeconds < 0) {
            regularPollTimestamp = pollTimestamp;
        } else {
            requestedPollTimestamps.add(pollTimestamp);
        }
        // a running poll schedules the next one when it's done, so that polls never overlap
        if (pollThread == null) {
            schedulePollTask();
        }
    }

    private synchronized void schedulePollTask() {
        cancelPollTask();
        long nextPollTimestamp = regularPollTimestamp > 0 ? regularPollTimestamp : Long.MAX_VALUE;
        if (!requestedPollTimestamps.isEmpty()) {
            nextPollTimestamp = Math.min(nextPollTimestamp, requestedPollTimestamps.first());
        }
        if (nextPollTimestamp == Long.MAX_VALUE) {
            return;
        }
        long token = pollToken;
        int generation = connectionGeneration;
        long delayMillis = Math.max(0, nextPollTimestamp - System.currentTimeMillis());
        pollFuture = scheduler.schedule(() -> pollData(token, generation), delayMillis, TimeUnit.MILLISECONDS);
    }

    private synchronized void cancelPollTask() {
        ScheduledFuture<?> pollFuture = this.pollFuture;
        if (pollFuture != null) {
            pollFuture.cancel(false);
            this.pollFuture = null;
        }
        pollToken++;
    }

    private void initDevice() {
        Bridge bridge = getBridge();
        if (bridge == null) {
            logger.debug("Bridge unavailable for Thing: {}", thing.getUID());
            return;
        }
        if (bridge.getStatus() != ThingStatus.ONLINE) {
            if (bridge.getStatus() == ThingStatus.OFFLINE) {
                updateStatus(ThingStatusDetail.BRIDGE_OFFLINE);
            } else {
                updateStatus(ThingStatus.UNKNOWN);
            }
            return;
        }
        final EcovacsApiHandler handler = (EcovacsApiHandler) bridge.getHandler();
        if (handler == null) {
            updateStatus(ThingStatus.UNKNOWN);
            return;
        }

        try {
            final EcovacsApi api = handler.getApi();
            Optional<EcovacsDevice> deviceOpt = api.getDevices().stream()
                    .filter(d -> serialNumber.equals(d.getSerialNumber())).findFirst();
            if (deviceOpt.isPresent()) {
                EcovacsDevice device = deviceOpt.get();
                this.device = device;
                updateProperty(Thing.PROPERTY_MODEL_ID, device.getModelName());
                updateProperty(Thing.PROPERTY_SERIAL_NUMBER, device.getSerialNumber());
                updateStateOptions(device);
                removeUnsupportedChannels(device);
                connectToDevice();
            } else {
                logger.info("{}: Device not found in device list, setting offline", serialNumber);
                updateStatus(ThingStatus.OFFLINE);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (ConfigurationException e) {
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, e.getRawMessage());
        } catch (EcovacsApiException e) {
            logger.debug("API Exception: {}", e.getMessage(), e);
            updateStatus(ThingStatusDetail.COMMUNICATION_ERROR, e.getMessage());
        }
    }

    private void teardownAndScheduleReconnection() {
        teardown(true);
    }

    private synchronized void teardown(boolean scheduleReconnection) {
        EcovacsDevice device = this.device;
        if (device != null) {
            device.disconnect(scheduler);
        }

        connectionGeneration++;
        settingsCheckTask.cancel();
        cancelPollTask();
        regularPollTimestamp = 0;
        requestedPollTimestamps.clear();
        Thread pollThread = this.pollThread;
        if (pollThread != null && pollThread.threadId() != Thread.currentThread().threadId()) {
            // let a running poll stop at its next request instead of publishing the state of a torn down connection
            pollInterrupted = true;
            pollThread.interrupt();
        }

        reconnectTask.cancel();
        initTask.cancel();

        if (scheduleReconnection) {
            SchedulerTask connectTask = device != null ? reconnectTask : initTask;
            connectTask.schedule(5);
        }
    }

    private void connectToDevice() {
        // the settings check belongs to this connection, see checkOptionalSettings()
        int generation = connectionGeneration;
        doWithDevice(device -> {
            device.connect(this, scheduler);
            fetchInitialBatteryStatus(device);
            fetchInitialStateAndCommandValues(device);
            fetchInitialWaterSystemPresentState(device); // nop if unsupported
            fetchInitialErrorCode(device);
            scheduleNextPoll(-1);
            logger.debug("{}: Device connected", serialNumber);
            updateStatus(ThingStatus.ONLINE);
            pendingSettingsCheck = new SettingsCheck(device, generation);
            settingsCheckTask.submit();
        });
    }

    private void pollData(long token, int generation) {
        synchronized (this) {
            if (token != pollToken || generation != connectionGeneration || pollThread != null) {
                // the poll was cancelled or its connection torn down while it was starting
                return;
            }
            pollFuture = null;
            pollThread = Thread.currentThread();
            pollGeneration = generation;
            long now = System.currentTimeMillis();
            requestedPollTimestamps.headSet(now, true).clear();
            if (regularPollTimestamp <= now) {
                regularPollTimestamp = 0;
            }
        }
        try {
            logger.debug("{}: Polling data", serialNumber);
            doWithDevice(device -> {
                TotalStats totalStats = device.sendCommand(new GetTotalStatsCommand());
                updateState(CHANNEL_ID_TOTAL_CLEANED_AREA,
                        new QuantityType<>(totalStats.totalArea, SIUnits.SQUARE_METRE));
                updateState(CHANNEL_ID_TOTAL_CLEANING_TIME, new QuantityType<>(totalStats.totalRuntime, Units.SECOND));
                updateState(CHANNEL_ID_TOTAL_CLEAN_RUNS, new DecimalType(totalStats.cleanRuns));

                boolean continuousCleaningEnabled = device.sendCommand(new GetContinuousCleaningCommand());
                updateState(CHANNEL_ID_CONTINUOUS_CLEANING, OnOffType.from(continuousCleaningEnabled));

                List<CleanLogRecord> cleanLogRecords = device.getCleanLogs();
                if (!cleanLogRecords.isEmpty()) {
                    CleanLogRecord record = cleanLogRecords.get(0);

                    updateState(CHANNEL_ID_LAST_CLEAN_START, new DateTimeType(record.timestamp.toInstant()));
                    updateState(CHANNEL_ID_LAST_CLEAN_DURATION,
                            new QuantityType<>(record.cleaningDuration, Units.SECOND));
                    updateState(CHANNEL_ID_LAST_CLEAN_AREA,
                            new QuantityType<>(record.cleanedArea, SIUnits.SQUARE_METRE));
                    if (device.hasCapability(DeviceCapability.EXTENDED_CLEAN_LOG_RECORD)) {
                        StateOptionEntry<CleanMode> mode = CLEAN_MODE_MAPPING.get(record.mode);
                        updateState(CHANNEL_ID_LAST_CLEAN_MODE, stringToState(mode != null ? mode.value : null));

                        if (device.hasCapability(DeviceCapability.MAPPING)
                                && !lastDownloadedCleanMapUrl.equals(record.mapImageUrl)) {
                            Optional<State> content = device.downloadCleanMapImage(record).map(bytes -> {
                                lastDownloadedCleanMapUrl = record.mapImageUrl;
                                return new RawType(bytes, "image/png");
                            });
                            updateState(CHANNEL_ID_LAST_CLEAN_MAP,
                                    Objects.requireNonNull(content.orElse(UnDefType.NULL)));
                        }
                    }
                }

                boolean mapLinked = isLinked(CHANNEL_ID_CURRENT_MAP);
                boolean refreshMap = device.hasCapability(DeviceCapability.MAP_OUTLINES)
                        && (mapLinked || isLinked(CHANNEL_ID_CURRENT_MAP_ROOMS));
                if (refreshMap) {
                    try {
                        currentMap.refresh(device, mapLinked, mapPublisher);
                    } catch (EcovacsApiException e) {
                        if (e.isAuthFailure) {
                            throw e;
                        }
                        logger.debug("{}: Fetching the map failed", serialNumber, e);
                    }
                }

                // these channels only remain on devices supporting the settings, see removeUnsupportedChannels()
                if (!refreshMap) {
                    // otherwise the map refresh publishes the saved maps; a rejected query keeps the last known state
                    pollOptionalSetting(CHANNEL_ID_ACTIVE_MAP,
                            () -> device.sendCommand(new GetSavedMapsCommand()).ifPresent(this::updateSavedMaps));
                }
                pollOptionalSetting(CHANNEL_ID_WORK_MODE,
                        () -> device.sendCommand(new GetWorkModeCommand())
                                .ifPresent(mode -> updateState(CHANNEL_ID_WORK_MODE,
                                        stringToState(WORK_MODE_MAPPING.getMappedValue(mode)))));
                pollOptionalSetting(CHANNEL_ID_CLEANING_INTENSITY,
                        () -> device.sendCommand(new GetCleaningIntensityCommand())
                                .ifPresent(intensity -> updateState(CHANNEL_ID_CLEANING_INTENSITY,
                                        stringToState(CLEANING_INTENSITY_MAPPING.getMappedValue(intensity)))));

                if (device.hasCapability(DeviceCapability.CLEAN_SPEED_CONTROL)) {
                    SuctionPower power = device.sendCommand(new GetSuctionPowerCommand());
                    updateState(CHANNEL_ID_SUCTION_POWER, new StringType(SUCTION_POWER_MAPPING.getMappedValue(power)));
                }

                if (device.hasCapability(DeviceCapability.MOPPING_SYSTEM)) {
                    if (device.hasCapability(DeviceCapability.CUSTOM_WATER_AMOUNT)) {
                        Integer waterAmount = device.sendCommand(new GetCustomMoppingWaterAmountCommand());
                        updateState(CHANNEL_ID_WATER_AMOUNT_PERCENT, new PercentType(waterAmount));
                    } else {
                        MoppingWaterAmount waterAmount = device.sendCommand(new GetMoppingWaterAmountCommand());
                        updateState(CHANNEL_ID_WATER_AMOUNT,
                                new StringType(WATER_AMOUNT_MAPPING.getMappedValue(waterAmount)));
                    }
                }

                if (device.hasCapability(DeviceCapability.READ_NETWORK_INFO)) {
                    NetworkInfo netInfo = device.sendCommand(new GetNetworkInfoCommand());
                    if (netInfo.wifiRssi != 0) {
                        updateState(CHANNEL_ID_WIFI_RSSI,
                                new QuantityType<>(netInfo.wifiRssi, Units.DECIBEL_MILLIWATTS));
                    }
                }

                if (device.hasCapability(DeviceCapability.AUTO_EMPTY_STATION)) {
                    boolean autoEmptyEnabled = device.sendCommand(new GetDustbinAutoEmptyCommand());
                    updateState(CHANNEL_ID_AUTO_EMPTY, OnOffType.from(autoEmptyEnabled));
                }
                if (device.hasCapability(DeviceCapability.TRUE_DETECT_3D)) {
                    boolean trueDetectEnabled = device.sendCommand(new GetTrueDetectCommand());
                    updateState(CHANNEL_ID_TRUE_DETECT_3D, OnOffType.from(trueDetectEnabled));
                }
                if (device.hasCapability(DeviceCapability.DEFAULT_CLEAN_COUNT_SETTING)) {
                    lastDefaultCleaningPasses = device.sendCommand(new GetDefaultCleanPassesCommand());
                    updateState(CHANNEL_ID_CLEANING_PASSES, new DecimalType(lastDefaultCleaningPasses));
                }

                int sideBrushPercent = device.sendCommand(new GetComponentLifeSpanCommand(Component.SIDE_BRUSH));
                updateState(CHANNEL_ID_SIDE_BRUSH_LIFETIME, new QuantityType<>(sideBrushPercent, Units.PERCENT));
                int filterPercent = device.sendCommand(new GetComponentLifeSpanCommand(Component.DUST_CASE_HEAP));
                updateState(CHANNEL_ID_DUST_FILTER_LIFETIME, new QuantityType<>(filterPercent, Units.PERCENT));

                if (device.hasCapability(DeviceCapability.MAIN_BRUSH)) {
                    int mainBrushPercent = device.sendCommand(new GetComponentLifeSpanCommand(Component.BRUSH));
                    updateState(CHANNEL_ID_MAIN_BRUSH_LIFETIME, new QuantityType<>(mainBrushPercent, Units.PERCENT));
                }
                if (device.hasCapability(DeviceCapability.UNIT_CARE_LIFESPAN)) {
                    int unitCarePercent = device.sendCommand(new GetComponentLifeSpanCommand(Component.UNIT_CARE));
                    updateState(CHANNEL_ID_OTHER_COMPONENT_LIFETIME,
                            new QuantityType<>(unitCarePercent, Units.PERCENT));
                }
                if (device.hasCapability(DeviceCapability.ROUND_MOP_LIFESPAN)) {
                    int roundMopPercent = device.sendCommand(new GetComponentLifeSpanCommand(Component.ROUND_MOP));
                    updateState(CHANNEL_ID_ROUND_MOP_LIFETIME, new QuantityType<>(roundMopPercent, Units.PERCENT));
                }
                if (device.hasCapability(DeviceCapability.VOICE_REPORTING)) {
                    int level = device.sendCommand(new GetVolumeCommand());
                    updateState(CHANNEL_ID_VOICE_VOLUME, new PercentType(level * 10));
                }

                lastSuccessfulPollTimestamp = System.currentTimeMillis();
                synchronized (this) {
                    if (generation == connectionGeneration) {
                        scheduleNextPoll(-1);
                    }
                }
            }, generation);
            logger.debug("{}: Data polling completed", serialNumber);
        } finally {
            synchronized (this) {
                pollThread = null;
                if (pollInterrupted) {
                    // the interruption of teardown() must not affect the next task of the shared thread
                    pollInterrupted = false;
                    Thread.interrupted();
                }
                // polls requested meanwhile, e.g. after a command or by a new connection
                schedulePollTask();
            }
        }
    }

    private synchronized void updateSavedMaps(List<SavedMap> maps) {
        // the saved maps are used to validate map commands, so they are dropped like the state of a stale poll
        if (isPollOfTornDownConnection()) {
            logger.debug("{}: Dropping saved maps polled before teardown", serialNumber);
            return;
        }
        if (!maps.equals(savedMaps)) {
            savedMaps = maps;
            stateDescriptionProvider.setStateOptions(new ChannelUID(getThing().getUID(), CHANNEL_ID_ACTIVE_MAP),
                    maps.stream().map(map -> new StateOption(map.id(), map.name())).toList());
        }
        updateState(CHANNEL_ID_ACTIVE_MAP,
                stringToState(maps.stream().filter(SavedMap::active).map(SavedMap::id).findFirst().orElse(null)));
    }

    private final CurrentMap.Publisher mapPublisher = new CurrentMap.Publisher() {
        @Override
        public void publishRooms(@Nullable String rooms) {
            updateState(CHANNEL_ID_CURRENT_MAP_ROOMS, rooms != null ? new StringType(rooms) : UnDefType.UNDEF);
        }

        @Override
        public void publishImage() {
            updateCurrentMapChannel();
        }

        @Override
        public void publishSavedMaps(List<SavedMap> savedMaps) {
            if (getThing().getChannel(CHANNEL_ID_ACTIVE_MAP) != null) {
                updateSavedMaps(savedMaps);
            }
        }
    };

    private void updateCurrentMapChannel() {
        if (!isLinked(CHANNEL_ID_CURRENT_MAP)) {
            return;
        }
        // the image is also published on position updates of the device; rendering and publishing it at once keeps an
        // image rendered before a map refresh from being published after the refreshed one
        synchronized (mapImageLock) {
            try {
                byte[] image = currentMap.render();
                updateState(CHANNEL_ID_CURRENT_MAP, image != null ? new RawType(image, "image/png") : UnDefType.UNDEF);
            } catch (IOException e) {
                logger.debug("{}: Rendering the map failed", serialNumber, e);
            }
        }
    }

    private void updateStateAndCommandChannels() {
        Boolean charging = this.lastWasCharging;
        CleanMode cleanMode = this.lastCleanMode;
        if (charging == null || cleanMode == null) {
            return;
        }
        String commandState = determineCommandChannelValue(charging, cleanMode);
        String currentMode = determineCleaningModeChannelValue(cleanMode.isActive() ? cleanMode : lastActiveCleanMode);
        updateState(CHANNEL_ID_STATE, StringType.valueOf(determineStateChannelValue(charging, cleanMode)));
        updateState(CHANNEL_ID_CLEANING_MODE, stringToState(currentMode));
        updateState(CHANNEL_ID_COMMAND, stringToState(commandState));
    }

    private String determineStateChannelValue(boolean charging, CleanMode cleanMode) {
        if (charging) {
            // Some devices already report charging state while returning to charging station, make sure to not report
            // charging in that case. The same applies for models with pad washing/drying station, as those states imply
            // the device being charging.
            if (cleanMode != CleanMode.RETURNING && cleanMode != CleanMode.WASHING && cleanMode != CleanMode.DRYING
                    && cleanMode != CleanMode.EMPTYING) {
                return "charging";
            }
        }
        if (cleanMode.isActive()) {
            return "cleaning";
        }
        StateOptionEntry<CleanMode> result = CLEAN_MODE_MAPPING.get(cleanMode);
        return result != null ? result.value : "idle";
    }

    private @Nullable String determineCleaningModeChannelValue(@Nullable CleanMode activeCleanMode) {
        StateOptionEntry<CleanMode> result = activeCleanMode != null ? CLEAN_MODE_MAPPING.get(activeCleanMode) : null;
        return result != null ? result.value : null;
    }

    private @Nullable String determineCommandChannelValue(boolean charging, CleanMode cleanMode) {
        if (charging) {
            return CMD_CHARGE;
        }
        return switch (cleanMode) {
            case AUTO -> CMD_AUTO_CLEAN;
            case SPOT_AREA -> CMD_SPOT_AREA;
            case SCENE_CLEAN -> CMD_SCENE_CLEAN;
            case PAUSE -> CMD_PAUSE;
            case STOP -> CMD_STOP;
            case RETURNING -> CMD_CHARGE;
            default -> null;
        };
    }

    private State stringToState(@Nullable String value) {
        Optional<State> stateOpt = Optional.ofNullable(value).map(v -> StringType.valueOf(v));
        return Objects.requireNonNull(stateOpt.orElse(UnDefType.UNDEF));
    }

    private @Nullable AbstractNoResponseCommand determineDeviceCommand(EcovacsDevice device, String command) {
        CleanMode mode = lastActiveCleanMode;

        switch (command) {
            case CMD_AUTO_CLEAN:
                return new StartAutoCleaningCommand();
            case CMD_PAUSE:
                if (mode != null) {
                    return new PauseCleaningCommand(mode);
                }
                break;
            case CMD_RESUME:
                if (mode != null) {
                    return new ResumeCleaningCommand(mode);
                }
                break;
            case CMD_STOP:
                return new StopCleaningCommand();
            case CMD_CHARGE:
                return new GoChargingCommand();
        }

        if (command.startsWith(CMD_SPOT_AREA) && device.hasCapability(DeviceCapability.SPOT_AREA_CLEANING)) {
            String[] splitted = command.split(":");
            if (splitted.length == 2 || splitted.length == 3) {
                int passes = splitted.length == 3 && "x2".equals(splitted[2]) ? 2 : lastDefaultCleaningPasses;
                List<String> roomIds = new ArrayList<>();
                for (String id : splitted[1].split(";")) {
                    // We let the user pass in letters as in Ecovacs' app, but the API wants indices
                    if (id.length() == 1 && id.charAt(0) >= 'A' && id.charAt(0) <= 'Z') {
                        roomIds.add(String.valueOf(id.charAt(0) - 'A'));
                    } else {
                        logger.info("{}: Found invalid spot area room ID '{}', ignoring.", serialNumber, id);
                    }
                }
                if (!roomIds.isEmpty()) {
                    return new SpotAreaCleaningCommand(roomIds, passes,
                            device.hasCapability(DeviceCapability.FREE_CLEAN_FOR_SPOT_AREA));
                }
            } else {
                logger.warn("{}: spotArea command needs to have the form spotArea:<room1>[;<room2>][;<...roomX>][:x2]",
                        serialNumber);
            }
        }
        if (command.startsWith(CMD_CUSTOM_AREA) && device.hasCapability(DeviceCapability.CUSTOM_AREA_CLEANING)) {
            String[] splitted = command.split(":");
            if (splitted.length == 2 || splitted.length == 3) {
                String coords = splitted[1];
                int passes = splitted.length == 3 && "x2".equals(splitted[2]) ? 2 : lastDefaultCleaningPasses;
                String[] splittedAreaDef = coords.split(";");
                if (splittedAreaDef.length == 4) {
                    return new CustomAreaCleaningCommand(String.join(",", splittedAreaDef), passes);
                }
            }
            logger.warn("{}: customArea command needs to have the form customArea:<x1>;<y1>;<x2>;<y2>[:x2]",
                    serialNumber);
        }
        if (command.startsWith(CMD_SCENE_CLEAN) && device.hasCapability(DeviceCapability.SCENARIO_CLEANING)) {
            String[] splitted = command.split(":");
            if (splitted.length == 2) {
                String scenarioId = splitted[1];
                // Setting passes > 1 does not seem to have any effect (tested on T30).
                return new SceneCleaningCommand(scenarioId, 1);
            }
            logger.warn("{}: {} command needs to have the form {}:<scenarioId>", serialNumber, CMD_SCENE_CLEAN,
                    CMD_SCENE_CLEAN);
        }

        return null;
    }

    private interface OptionalSettingQuery {
        void run() throws EcovacsApiException, InterruptedException;
    }

    /**
     * Polls a setting not every device supports. As for the map, a failure only affects the setting's channel, unless
     * the account needs to log in again.
     */
    private void pollOptionalSetting(String channelId, OptionalSettingQuery query)
            throws EcovacsApiException, InterruptedException {
        if (getThing().getChannel(channelId) == null) {
            return;
        }
        try {
            query.run();
        } catch (EcovacsApiException e) {
            if (e.isAuthFailure) {
                throw e;
            }
            logger.debug("{}: Fetching channel {} failed", serialNumber, channelId, e);
        }
    }

    private interface WithDeviceAction {
        void run(EcovacsDevice device) throws EcovacsApiException, InterruptedException;
    }

    private void doWithDevice(WithDeviceAction action) {
        doWithDevice(action, connectionGeneration);
    }

    @Override
    protected void updateState(ChannelUID channelUID, State state) {
        // a poll may wait for teardown() here, as the state update synchronizes on the handler as well; the values of
        // a poll whose connection was torn down meanwhile are dropped
        synchronized (this) {
            if (isPollOfTornDownConnection()) {
                logger.debug("{}: Dropping state of {} polled before teardown", serialNumber, channelUID.getId());
                return;
            }
            super.updateState(channelUID, state);
        }
    }

    /**
     * Whether the current thread runs a poll whose connection was torn down meanwhile; to be called holding the
     * handler monitor, which teardown() holds as well.
     */
    private boolean isPollOfTornDownConnection() {
        Thread pollThread = this.pollThread;
        return pollThread != null && pollThread.threadId() == Thread.currentThread().threadId()
                && pollGeneration != connectionGeneration;
    }

    /**
     * @param generation the connection the action belongs to; failures of a torn down connection are ignored
     */
    private void doWithDevice(WithDeviceAction action, int generation) {
        EcovacsDevice device = this.device;
        if (device == null) {
            return;
        }
        try {
            action.run(device);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (EcovacsApiException e) {
            // serialized with teardown(), so that the failure of a torn down connection isn't committed
            synchronized (this) {
                if (generation != connectionGeneration) {
                    logger.debug("{}: Ignoring failure of a torn down connection: {}", serialNumber, e.getMessage());
                    return;
                }
                updateStatus(ThingStatusDetail.COMMUNICATION_ERROR, e.getMessage());
                if (e.isAuthFailure) {
                    // Drop our device instance to make sure we run a full init cycle on reconnection
                    teardown(false);
                } else {
                    logger.debug("{}: Failed communicating to device, reconnecting", serialNumber, e);
                    teardownAndScheduleReconnection();
                }
            }
            if (e.isAuthFailure) {
                // outside the lock, as the API handler notifies its things
                EcovacsApiHandler apiHandler = getApiHandler();
                if (apiHandler != null) {
                    apiHandler.onLoginExpired();
                }
            }
        }
    }

    private @Nullable EcovacsApiHandler getApiHandler() {
        final Bridge bridge = getBridge();
        return bridge != null ? (EcovacsApiHandler) bridge.getHandler() : null;
    }
}

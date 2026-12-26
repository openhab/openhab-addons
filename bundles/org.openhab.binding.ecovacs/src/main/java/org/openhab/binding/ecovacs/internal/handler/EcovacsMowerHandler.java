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

import java.time.Instant;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.ecovacs.internal.api.EcovacsApiException;
import org.openhab.binding.ecovacs.internal.api.EcovacsDevice;
import org.openhab.binding.ecovacs.internal.api.commands.AbstractNoResponseCommand;
import org.openhab.binding.ecovacs.internal.api.commands.GetActiveMapIdCommand;
import org.openhab.binding.ecovacs.internal.api.commands.GetBatteryInfoCommand;
import org.openhab.binding.ecovacs.internal.api.commands.GetChargeStateCommand;
import org.openhab.binding.ecovacs.internal.api.commands.GetChildLockCommand;
import org.openhab.binding.ecovacs.internal.api.commands.GetComponentLifeSpanCommand;
import org.openhab.binding.ecovacs.internal.api.commands.GetCuttingHeightCommand;
import org.openhab.binding.ecovacs.internal.api.commands.GetLastTimeStatsCommand;
import org.openhab.binding.ecovacs.internal.api.commands.GetMoveUpWarningCommand;
import org.openhab.binding.ecovacs.internal.api.commands.GetMowerStateCommand;
import org.openhab.binding.ecovacs.internal.api.commands.GetMowerStateCommand.MowerState;
import org.openhab.binding.ecovacs.internal.api.commands.GetNetworkInfoCommand;
import org.openhab.binding.ecovacs.internal.api.commands.GetProtectStateCommand;
import org.openhab.binding.ecovacs.internal.api.commands.GetSafeProtectCommand;
import org.openhab.binding.ecovacs.internal.api.commands.GetTotalStatsCommand;
import org.openhab.binding.ecovacs.internal.api.commands.GetTotalStatsCommand.TotalStats;
import org.openhab.binding.ecovacs.internal.api.commands.GetTrueDetectCommand;
import org.openhab.binding.ecovacs.internal.api.commands.GetVolumeCommand;
import org.openhab.binding.ecovacs.internal.api.commands.GoChargingCommand;
import org.openhab.binding.ecovacs.internal.api.commands.IotDeviceCommand;
import org.openhab.binding.ecovacs.internal.api.commands.MowerCleanCommand;
import org.openhab.binding.ecovacs.internal.api.commands.SetChildLockCommand;
import org.openhab.binding.ecovacs.internal.api.commands.SetMoveUpWarningCommand;
import org.openhab.binding.ecovacs.internal.api.commands.SetSafeProtectCommand;
import org.openhab.binding.ecovacs.internal.api.commands.SetTrueDetectCommand;
import org.openhab.binding.ecovacs.internal.api.commands.SetVolumeCommand;
import org.openhab.binding.ecovacs.internal.api.commands.StartEdgeCutCommand;
import org.openhab.binding.ecovacs.internal.api.commands.ZoneMowingCommand;
import org.openhab.binding.ecovacs.internal.api.impl.dto.response.deviceapi.json.LastTimeStatsReport;
import org.openhab.binding.ecovacs.internal.api.impl.dto.response.deviceapi.json.ProtectStateReport.Flags;
import org.openhab.binding.ecovacs.internal.api.model.ChargeMode;
import org.openhab.binding.ecovacs.internal.api.model.CleanMode;
import org.openhab.binding.ecovacs.internal.api.model.Component;
import org.openhab.binding.ecovacs.internal.api.model.DeviceCapability;
import org.openhab.binding.ecovacs.internal.api.model.MapPositions;
import org.openhab.binding.ecovacs.internal.api.model.MapTrace;
import org.openhab.binding.ecovacs.internal.api.model.NetworkInfo;
import org.openhab.core.i18n.LocaleProvider;
import org.openhab.core.i18n.TranslationProvider;
import org.openhab.core.library.types.DateTimeType;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.PercentType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.library.unit.MetricPrefix;
import org.openhab.core.library.unit.SIUnits;
import org.openhab.core.library.unit.Units;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.types.Command;
import org.openhab.core.types.UnDefType;

/**
 * Handles data and commands for GOAT mowers.
 *
 * <p>
 * The inherited {@link #handleCommand} uses the mower's capabilities and state to select commands,
 * such as resuming a paused mow. It also handles panel-lock and rain-delay refreshes.
 *
 * @author Stefan Höhn - Initial contribution
 */
@NonNullByDefault
public class EcovacsMowerHandler extends AbstractEcovacsDeviceHandler {

    private static final long CLEAN_V2_RETRY_INTERVAL = TimeUnit.MINUTES.toNanos(5);

    private final LongSupplier nanoTime;
    private volatile boolean pollingEnabled;
    private volatile @Nullable Boolean cleanV2;
    private long nextCleanV2Probe;
    private volatile String taskType = "auto";
    private long mowerStateRevision;
    private long protectStateRevision;
    private long chargeStateRevision;
    private @Nullable Boolean pinRequired;
    private @Nullable Boolean stopLocked;
    private long lastMowStart;
    private volatile long mowingStartTimeMs;
    private volatile boolean returningToDock;

    public EcovacsMowerHandler(Thing thing, TranslationProvider i18Provider, LocaleProvider localeProvider) {
        this(thing, i18Provider, localeProvider, System::nanoTime);
    }

    EcovacsMowerHandler(Thing thing, TranslationProvider i18Provider, LocaleProvider localeProvider,
            LongSupplier nanoTime) {
        super(thing, i18Provider, localeProvider);
        this.nanoTime = nanoTime;
    }

    @Override
    protected void handleDeviceFound(EcovacsDevice device) {
        removeUnsupportedChannels(device);
    }

    @Override
    protected void handleRefresh(EcovacsDevice device, String channel) {
        // These channels are only updated by events, so read their current value for newly linked items
        if (channel.equals(CHANNEL_ID_PANEL_LOCKED) || channel.equals(CHANNEL_ID_RAIN_DELAY)) {
            long generation = connectionGeneration;
            scheduler.execute(() -> doWithDevice(current -> refreshProtectState(current, generation),
                    () -> isCurrentConnection(generation) && isCurrentDevice(device)));
        }
    }

    /**
     * Maps openHAB mowing and settings commands to the mower's device commands.
     */
    @Override
    protected Optional<AbstractNoResponseCommand> convertCommand(EcovacsDevice device, String channel, Command command)
            throws EcovacsApiException, InterruptedException {
        if (channel.equals(CHANNEL_ID_COMMAND) && command instanceof StringType) {
            Optional<AbstractNoResponseCommand> mowerCommand = convertMowerCommand(device, command.toString());
            if (mowerCommand.isEmpty()) {
                // Pick up state changes, including command-family detection, even when this command was skipped.
                scheduleNextPoll(5);
            }
            return mowerCommand;
        } else if (channel.equals(CHANNEL_ID_VOICE_VOLUME) && command instanceof DecimalType volume) {
            // Device uses 0-10 scale, openHAB uses 0-100 percent. Add 5 for rounding before integer division.
            int volumePercent = volume.intValue();
            return Optional.of(new SetVolumeCommand((volumePercent + 5) / 10));
        } else if (channel.equals(CHANNEL_ID_TRUE_DETECT_3D) && command instanceof OnOffType) {
            return Optional.of(new SetTrueDetectCommand(command == OnOffType.ON));
        } else if (channel.equals(CHANNEL_ID_SAFE_PROTECT) && command instanceof OnOffType) {
            return Optional.of(new SetSafeProtectCommand(command == OnOffType.ON));
        } else if (channel.equals(CHANNEL_ID_CHILD_LOCK) && command instanceof OnOffType) {
            return Optional.of(new SetChildLockCommand(command == OnOffType.ON));
        } else if (channel.equals(CHANNEL_ID_MOVEUP_WARNING) && command instanceof OnOffType) {
            return Optional.of(new SetMoveUpWarningCommand(command == OnOffType.ON));
        }
        return Optional.empty();
    }

    private Optional<AbstractNoResponseCommand> convertMowerCommand(EcovacsDevice device, String command)
            throws EcovacsApiException, InterruptedException {
        if (CMD_DOCK.equals(command)) {
            return Optional.of(new GoChargingCommand());
        }

        Boolean family = cleanV2;
        if (family == null && probesCleanV2(device)) {
            logger.debug("{}: Waiting for mowing command support to be determined", serialNumber);
            return Optional.empty();
        }
        boolean v2 = Boolean.TRUE.equals(family);
        switch (command) {
            case CMD_MOW:
                // A paused mower only accepts resume, and an idle mower only accepts start.
                return Optional
                        .of(lastCleanMode == CleanMode.PAUSE ? new MowerCleanCommand("resume", v2, taskType, null)
                                : new MowerCleanCommand("start", v2, "auto", null));
            case CMD_PAUSE:
                return Optional.of(new MowerCleanCommand("pause", v2, taskType, null));
            case CMD_RESUME:
                return Optional.of(new MowerCleanCommand("resume", v2, taskType, null));
            case CMD_STOP:
                return Optional.of(new MowerCleanCommand("stop", v2, taskType, null));
            case CMD_EDGE_CUT:
                if (!device.hasCapability(DeviceCapability.EDGE_MOWING)) {
                    logger.debug("{}: Edge mowing is unsupported", serialNumber);
                    return Optional.empty();
                }
                String map = v2 ? device.sendCommand(new GetActiveMapIdCommand(true)) : "";
                if (v2 && (map.isBlank() || "0".equals(map))) {
                    logger.debug("{}: Edge mowing requires an active map", serialNumber);
                    return Optional.empty();
                }
                return Optional.of(new StartEdgeCutCommand(v2, v2 ? map : null));
            default:
                if (command.startsWith("zone:") && device.hasCapability(DeviceCapability.ZONE_MOWING)) {
                    String zones = command.substring(5);
                    if (zones.isEmpty()) {
                        logger.debug("{}: Zone mowing command requires zone IDs", serialNumber);
                        return Optional.empty();
                    }
                    return Optional.of(new ZoneMowingCommand(zones, v2));
                }
                return Optional.empty();
        }
    }

    @Override
    protected void sendDeviceCommand(EcovacsDevice device, AbstractNoResponseCommand command)
            throws EcovacsApiException, InterruptedException {
        if (command instanceof MowerCleanCommand mowerCommand) {
            if (mowerCommand.startsTask()) {
                startMowing(device, mowerCommand);
            } else {
                super.sendDeviceCommand(device, mowerCommand);
            }
            clearReturningToDock();
            // Pick up the state change in case the MQTT event is delayed.
            scheduleNextPoll(5);
        } else {
            super.sendDeviceCommand(device, command);
            if (command instanceof GoChargingCommand) {
                scheduleNextPoll(5);
            }
        }
    }

    private void startMowing(EcovacsDevice device, MowerCleanCommand command)
            throws EcovacsApiException, InterruptedException {
        long revision;
        long generation = connectionGeneration;
        synchronized (this) {
            revision = mowerStateRevision;
        }
        super.sendDeviceCommand(device, command);
        synchronized (this) {
            if (isCurrentConnection(generation) && revision == mowerStateRevision) {
                taskType = command.getTaskType();
                mowerStateRevision++;
            }
        }
    }

    // --- EcovacsDevice.EventListener implementation ---

    @Override
    public synchronized void onProtectStateUpdated(EcovacsDevice device, Flags flags) {
        if (!isCurrentDevice(device)) {
            return;
        }
        protectStateRevision++;
        if (flags.pinRequired() != null || flags.stopLocked() != null) {
            if (flags.pinRequired() != null) {
                pinRequired = flags.pinRequired();
            }
            if (flags.stopLocked() != null) {
                stopLocked = flags.stopLocked();
            }
            if (Boolean.TRUE.equals(pinRequired) || Boolean.TRUE.equals(stopLocked)) {
                updateState(CHANNEL_ID_PANEL_LOCKED, OnOffType.ON);
            } else if (Boolean.FALSE.equals(pinRequired) && Boolean.FALSE.equals(stopLocked)) {
                updateState(CHANNEL_ID_PANEL_LOCKED, OnOffType.OFF);
            } else {
                updateState(CHANNEL_ID_PANEL_LOCKED, UnDefType.UNDEF);
            }
        }
        Boolean rainDelay = flags.rainDelay();
        if (rainDelay != null && device.hasCapability(DeviceCapability.RAIN_DETECTION)) {
            updateState(CHANNEL_ID_RAIN_DELAY, OnOffType.from(rainDelay));
        }
    }

    @Override
    public synchronized void onChargingStateUpdated(EcovacsDevice device, boolean charging) {
        chargeStateRevision++;
        updateChargingState(charging);
        updateMowerStateChannel();
    }

    @Override
    public void onReturningToDockUpdated(EcovacsDevice device, boolean returning) {
        returningToDock = returning;
        updateMowerStateChannel();
    }

    @Override
    public void onCleaningModeUpdated(EcovacsDevice device, CleanMode newMode, Optional<String> areaDefinition) {
        onMowerStateUpdated(device, newMode, Optional.empty());
    }

    @Override
    public synchronized void onMowerStateUpdated(EcovacsDevice device, CleanMode newMode, Optional<String> type) {
        mowerStateRevision++;
        if (newMode.isActive()) {
            returningToDock = false;
        }
        if (newMode == CleanMode.PAUSE && mowingStartTimeMs == 0 && reportsIdleDuringMowing(device)) {
            mowingStartTimeMs = System.currentTimeMillis();
        }
        @Nullable
        String reportedType = type.orElse(null);
        applyMowerState(newMode, reportedType);
        if (newMode == CleanMode.RETURNING) {
            scheduleNextPoll(30);
        }
    }

    private void applyMowerState(CleanMode newMode, @Nullable String type) {
        lastCleanMode = newMode;
        if (newMode.isIdle() || newMode == CleanMode.STOP) {
            taskType = "auto";
        } else if (type != null && ("auto".equals(type) || "spotArea".equals(type) || "border".equals(type))) {
            taskType = type;
        }
        updateMowerStateChannel();
        if (newMode.isIdle() || newMode == CleanMode.STOP) {
            mowingStartTimeMs = 0;
            updateState(CHANNEL_ID_MOWED_AREA, UnDefType.UNDEF);
            updateState(CHANNEL_ID_MOWING_TIME, UnDefType.UNDEF);
        } else if (newMode.isActive() && mowingStartTimeMs == 0) {
            // Mowing started
            mowingStartTimeMs = System.currentTimeMillis();
        }
    }

    @Override
    public void onCleaningStatsUpdated(EcovacsDevice device, int cleanedArea, int cleaningTimeSeconds) {
    }

    @Override
    public void onMowingStatsUpdated(EcovacsDevice device, int mowedAreaSqCm, int timeSeconds) {
        if (mowedAreaSqCm > 0) {
            updateState(CHANNEL_ID_MOWED_AREA, new QuantityType<>(mowedAreaSqCm / 10000.0, SIUnits.SQUARE_METRE));
        }
        long startMs = mowingStartTimeMs;
        if (startMs > 0) {
            long elapsedSeconds = (System.currentTimeMillis() - startMs) / 1000;
            updateState(CHANNEL_ID_MOWING_TIME, new QuantityType<>(elapsedSeconds, Units.SECOND));
        }
    }

    @Override
    public void onWaterSystemPresentUpdated(EcovacsDevice device, boolean present) {
        // Not relevant for mowers, ignore
    }

    @Override
    public void onErrorReported(EcovacsDevice device, int errorCode) {
        // Error code 200 is sent on mow start and means "no error" — ignore it
        if (errorCode == 200) {
            return;
        }
        if (errorCode != 0) {
            // The mower stops on an error, so a pending return to the dock is no longer in progress.
            clearReturningToDock();
        }
        updateState(CHANNEL_ID_ERROR_CODE, new DecimalType(errorCode));
        final Locale locale = localeProvider.getLocale();
        String errorDesc = i18Provider.getText(bundle, "ecovacs.mower.error-code." + errorCode, null, locale);
        if (errorDesc == null) {
            errorDesc = i18Provider.getText(bundle, "ecovacs.mower.error-code.unknown", "", locale, errorCode);
        }
        updateState(CHANNEL_ID_ERROR_DESCRIPTION, new StringType(errorDesc));
    }

    @Override
    public synchronized void onMowingSessionFinished(EcovacsDevice device, long startTimestamp, int durationSeconds,
            int areaSqCm) {
        if (!isCurrentDevice(device) || startTimestamp <= lastMowStart || startTimestamp > Instant.MAX.getEpochSecond()
                || durationSeconds < 0 || areaSqCm < 0) {
            return;
        }
        long firstSeenMs = mowingStartTimeMs;
        if (reportsIdleDuringMowing(device) && hasMowingTask(lastCleanMode) && firstSeenMs > 0
                && startTimestamp + durationSeconds >= firstSeenMs / 1000) {
            // A run completed since we first saw this task, even if its final state report was lost.
            mowerStateRevision++;
            applyMowerState(CleanMode.IDLE, null);
        }
        lastMowStart = startTimestamp;
        updateState(CHANNEL_ID_LAST_MOW_START, new DateTimeType(Instant.ofEpochSecond(startTimestamp)));
        updateState(CHANNEL_ID_LAST_MOW_DURATION, new QuantityType<>(durationSeconds, Units.SECOND));
        updateState(CHANNEL_ID_LAST_MOW_AREA, new QuantityType<>(areaSqCm / 10000.0, SIUnits.SQUARE_METRE));
    }

    @Override
    public void onMapPositionsUpdated(EcovacsDevice device, MapPositions positions) {
        // live map is not supported for mowers
    }

    @Override
    public void onMapTraceUpdated(EcovacsDevice device, MapTrace trace) {
        // live map is not supported for mowers
    }

    // --- State management ---

    private void updateChargingState(boolean charging) {
        lastWasCharging = charging;
        if (charging) {
            returningToDock = false;
            if (lastCleanMode == CleanMode.RETURNING) {
                lastCleanMode = CleanMode.IDLE;
                mowerStateRevision++;
            }
        }
    }

    private void clearReturningToDock() {
        if (returningToDock) {
            returningToDock = false;
            updateMowerStateChannel();
        }
    }

    private void updateMowerStateChannel() {
        // A GOAT can report an idle or paused mowing job while it drives to the dock.
        if (returningToDock) {
            updateState(CHANNEL_ID_MOWER_STATE, StringType.valueOf("returning"));
            return;
        }
        Boolean charging = this.lastWasCharging;
        CleanMode cleanMode = this.lastCleanMode;
        if (charging == null || cleanMode == null) {
            return;
        }
        String state = determineMowerState(charging, cleanMode);
        updateState(CHANNEL_ID_MOWER_STATE, StringType.valueOf(state));
    }

    private String determineMowerState(boolean charging, CleanMode cleanMode) {
        if (charging) {
            return "charging";
        }
        if (cleanMode == CleanMode.RETURNING) {
            return "returning";
        }
        if (cleanMode.isActive()) {
            if (cleanMode == CleanMode.EDGE) {
                return "edgeCutting";
            }
            return "mowing";
        }
        if (cleanMode == CleanMode.PAUSE) {
            return "paused";
        }
        return "idle";
    }

    // --- Connectivity ---

    @Override
    protected synchronized void teardown(boolean scheduleReconnection) {
        pollingEnabled = false;
        super.teardown(scheduleReconnection);
    }

    @Override
    protected synchronized void scheduleNextPoll(long delaySeconds) {
        if (pollingEnabled) {
            super.scheduleNextPoll(delaySeconds);
        }
    }

    @Override
    protected void connectToDevice(long generation) {
        doWithDevice(device -> {
            synchronized (this) {
                if (!isCurrentConnection(generation)) {
                    return;
                }
                cleanV2 = null;
                returningToDock = false;
                pinRequired = null;
                stopLocked = null;
                updateState(CHANNEL_ID_PANEL_LOCKED, UnDefType.UNDEF);
            }
            device.connect(this, scheduler);
            if (!readMowerStatus(device, generation)) {
                return;
            }
            refreshProtectState(device, generation);
            synchronized (this) {
                if (isCurrentConnection(generation)) {
                    pollingEnabled = true;
                    scheduleNextPoll(-1);
                    logger.debug("{}: Mower connected", serialNumber);
                    updateStatus(ThingStatus.ONLINE);
                }
            }
        }, () -> isCurrentConnection(generation));
    }

    private void refreshProtectState(EcovacsDevice device, long generation)
            throws EcovacsApiException, InterruptedException {
        long revision;
        synchronized (this) {
            revision = protectStateRevision;
        }
        Flags flags = pollCommand(device, generation, new GetProtectStateCommand(), "protect state");
        synchronized (this) {
            if (flags != null && isCurrentConnection(generation) && revision == protectStateRevision) {
                onProtectStateUpdated(device, flags);
            }
        }
    }

    // --- Polling ---

    private boolean probesCleanV2(EcovacsDevice device) {
        String model = device.getModelName();
        return "GOAT G1".equals(model) || "GOAT G1-800".equals(model);
    }

    private static boolean reportsIdleDuringMowing(EcovacsDevice device) {
        return "GOAT O1200 LiDAR Pro".equals(device.getModelName());
    }

    private static boolean hasMowingTask(@Nullable CleanMode mode) {
        return mode != null && (mode.isActive() || mode == CleanMode.PAUSE);
    }

    private boolean readMowerStatus(EcovacsDevice device, long generation)
            throws EcovacsApiException, InterruptedException {
        int battery = device.sendCommand(new GetBatteryInfoCommand());
        if (!isCurrentConnection(generation)) {
            return false;
        }
        long chargeRevision;
        synchronized (this) {
            chargeRevision = chargeStateRevision;
        }
        ChargeMode charge = device.sendCommand(new GetChargeStateCommand());

        long revision;
        Boolean family;
        boolean probeV2;
        synchronized (this) {
            if (!isCurrentConnection(generation)) {
                return false;
            }
            onBatteryLevelUpdated(device, battery);
            if (chargeRevision == chargeStateRevision) {
                updateChargingState(charge == ChargeMode.CHARGING);
            }
            revision = mowerStateRevision;
            family = cleanV2;
            // Probe eligible devices on the first read or when the legacy fallback is due for a retry.
            // Once V2 is confirmed, regular polls already use it.
            probeV2 = probesCleanV2(device)
                    && (family == null || (!family && nanoTime.getAsLong() - nextCleanV2Probe >= 0));
        }
        boolean v2 = Boolean.TRUE.equals(family);
        MowerState status;
        if (probeV2) {
            MowerState probe = pollCommand(device, generation, new GetMowerStateCommand(true), "V2 mower state");
            if (!isCurrentConnection(generation)) {
                return false;
            }
            v2 = probe != null;
            status = probe != null ? probe : device.sendCommand(new GetMowerStateCommand(false));
        } else {
            status = device.sendCommand(new GetMowerStateCommand(v2));
        }
        synchronized (this) {
            if (!isCurrentConnection(generation)) {
                return false;
            }
            cleanV2 = v2;
            if (probeV2 && !v2) {
                // A failed V2 request can be transient even when the legacy read succeeds.
                nextCleanV2Probe = nanoTime.getAsLong() + CLEAN_V2_RETRY_INTERVAL;
            }
            // The O1200 LiDAR Pro can return bare idle even while a pushed state shows an active task.
            boolean misleadingIdle = status.bareIdle() && reportsIdleDuringMowing(device)
                    && hasMowingTask(lastCleanMode);
            if (revision == mowerStateRevision && !misleadingIdle) {
                applyMowerState(status.mode(), status.taskType());
            } else {
                updateMowerStateChannel();
            }
            return true;
        }
    }

    @Override
    protected void pollData() {
        long generation = connectionGeneration;
        doWithDevice(device -> pollData(device, generation), () -> pollingEnabled && isCurrentConnection(generation));
    }

    private void pollData(EcovacsDevice device, long generation) throws EcovacsApiException, InterruptedException {
        logger.debug("{}: Polling mower data", serialNumber);
        if (!readMowerStatus(device, generation)) {
            return;
        }

        TotalStats totalStats = pollCommand(device, generation, new GetTotalStatsCommand(), "total stats");
        if (totalStats != null) {
            updateState(CHANNEL_ID_TOTAL_MOWING_TIME, new QuantityType<>(totalStats.totalRuntime / 3600.0, Units.HOUR));
            updateState(CHANNEL_ID_TOTAL_MOWED_AREA, new QuantityType<>(totalStats.totalArea, SIUnits.SQUARE_METRE));
            updateState(CHANNEL_ID_TOTAL_MOW_RUNS, new DecimalType(totalStats.cleanRuns));
        }

        if (device.hasCapability(DeviceCapability.READ_NETWORK_INFO)) {
            NetworkInfo netInfo = pollCommand(device, generation, new GetNetworkInfoCommand(), "network info");
            if (netInfo != null && netInfo.wifiRssi != 0) {
                updateState(CHANNEL_ID_WIFI_RSSI, new QuantityType<>(netInfo.wifiRssi, Units.DECIBEL_MILLIWATTS));
            }
        }

        Integer bladePercent = pollCommand(device, generation, new GetComponentLifeSpanCommand(Component.BLADE),
                "blade lifespan");
        if (bladePercent != null) {
            updateState(CHANNEL_ID_BLADE_LIFETIME, new QuantityType<>(bladePercent, Units.PERCENT));
        }

        if (device.hasCapability(DeviceCapability.CUTTING_HEIGHT)) {
            Integer heightMm = pollCommand(device, generation, new GetCuttingHeightCommand(), "cutting height");
            if (heightMm != null) {
                updateState(CHANNEL_ID_CUTTING_HEIGHT, new QuantityType<>(heightMm, MetricPrefix.MILLI(SIUnits.METRE)));
            }
        }

        if (device.hasCapability(DeviceCapability.VOICE_REPORTING)) {
            Integer level = pollCommand(device, generation, new GetVolumeCommand(), "volume");
            if (level != null) {
                updateState(CHANNEL_ID_VOICE_VOLUME, new PercentType(level * 10));
            }
        }

        if (device.hasCapability(DeviceCapability.TRUE_DETECT_3D)) {
            Boolean trueDetectEnabled = pollCommand(device, generation, new GetTrueDetectCommand(), "TrueDetect state");
            if (trueDetectEnabled != null) {
                updateState(CHANNEL_ID_TRUE_DETECT_3D, OnOffType.from(trueDetectEnabled));
            }
        }

        if (device.hasCapability(DeviceCapability.SAFE_PROTECT)) {
            Boolean safeProtect = pollCommand(device, generation, new GetSafeProtectCommand(), "SafeProtect state");
            if (safeProtect != null) {
                updateState(CHANNEL_ID_SAFE_PROTECT, OnOffType.from(safeProtect));
            }
        }

        if (device.hasCapability(DeviceCapability.CHILD_LOCK)) {
            Boolean childLock = pollCommand(device, generation, new GetChildLockCommand(), "child lock state");
            if (childLock != null) {
                updateState(CHANNEL_ID_CHILD_LOCK, OnOffType.from(childLock));
            }
        }

        if (device.hasCapability(DeviceCapability.MOVEUP_WARNING)) {
            Boolean moveUpWarning = pollCommand(device, generation, new GetMoveUpWarningCommand(),
                    "move-up warning state");
            if (moveUpWarning != null) {
                updateState(CHANNEL_ID_MOVEUP_WARNING, OnOffType.from(moveUpWarning));
            }
        }

        pollLastMowingSession(device, generation);

        synchronized (this) {
            if (isCurrentConnection(generation)) {
                lastSuccessfulPollTimestamp = System.currentTimeMillis();
                // Poll more frequently while the mower is active to recover from dropped MQTT messages.
                CleanMode mode = lastCleanMode;
                boolean active = returningToDock || (mode != null && (mode.isActive() || mode == CleanMode.RETURNING));
                scheduleNextPoll(active ? 30 : -1);
            }
        }
        logger.debug("{}: Mower data polling completed", serialNumber);
    }

    private void pollLastMowingSession(EcovacsDevice device, long generation)
            throws EcovacsApiException, InterruptedException {
        long revision;
        synchronized (this) {
            CleanMode mode = lastCleanMode;
            if (mode == null || (!mode.isIdle() && !(reportsIdleDuringMowing(device) && hasMowingTask(mode)))) {
                return;
            }
            revision = mowerStateRevision;
        }
        LastTimeStatsReport stats = pollCommand(device, generation, new GetLastTimeStatsCommand(),
                "last mowing session");
        if (stats == null) {
            return;
        }
        Long start = stats.startTimestamp;
        Integer duration = stats.durationSeconds;
        Integer area = stats.areaSqCm;
        if (start != null && duration != null && area != null) {
            synchronized (this) {
                if (isCurrentConnection(generation) && revision == mowerStateRevision) {
                    onMowingSessionFinished(device, start, duration, area);
                }
            }
        }
    }

    private <T> @Nullable T pollCommand(EcovacsDevice device, long generation, IotDeviceCommand<T> command, String name)
            throws EcovacsApiException, InterruptedException {
        if (!isCurrentConnection(generation)) {
            return null;
        }
        try {
            T result = device.sendCommand(command);
            return isCurrentConnection(generation) ? result : null;
        } catch (EcovacsApiException e) {
            if (e.isAuthFailure) {
                throw e;
            }
            logger.debug("{}: Could not get {}: {}", serialNumber, name, e.getMessage());
            return null;
        }
    }

    // --- Channel management ---

    private void removeUnsupportedChannels(EcovacsDevice device) {
        var builder = editThing();
        boolean hasChanges = false;

        if (!device.hasCapability(DeviceCapability.CUTTING_HEIGHT)) {
            hasChanges |= removeUnsupportedChannel(builder, CHANNEL_ID_CUTTING_HEIGHT);
        }
        if (!device.hasCapability(DeviceCapability.VOICE_REPORTING)) {
            hasChanges |= removeUnsupportedChannel(builder, CHANNEL_ID_VOICE_VOLUME);
        }
        if (!device.hasCapability(DeviceCapability.TRUE_DETECT_3D)) {
            hasChanges |= removeUnsupportedChannel(builder, CHANNEL_ID_TRUE_DETECT_3D);
        }
        if (!device.hasCapability(DeviceCapability.SAFE_PROTECT)) {
            hasChanges |= removeUnsupportedChannel(builder, CHANNEL_ID_SAFE_PROTECT);
        }
        if (!device.hasCapability(DeviceCapability.CHILD_LOCK)) {
            hasChanges |= removeUnsupportedChannel(builder, CHANNEL_ID_CHILD_LOCK);
        }
        if (!device.hasCapability(DeviceCapability.RAIN_DETECTION)) {
            hasChanges |= removeUnsupportedChannel(builder, CHANNEL_ID_RAIN_DELAY);
        }
        if (!device.hasCapability(DeviceCapability.MOVEUP_WARNING)) {
            hasChanges |= removeUnsupportedChannel(builder, CHANNEL_ID_MOVEUP_WARNING);
        }
        if (!device.hasCapability(DeviceCapability.READ_NETWORK_INFO)) {
            hasChanges |= removeUnsupportedChannel(builder, CHANNEL_ID_WIFI_RSSI);
        }

        if (hasChanges) {
            updateThing(builder.build());
        }
    }
}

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
package org.openhab.binding.ocpp.internal.handler;

import static org.openhab.binding.ocpp.internal.OcppBindingConstants.*;

import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.Arrays;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.ocpp.internal.config.OcppConnectorConfiguration;
import org.openhab.binding.ocpp.internal.transport.ChargerCapabilities;
import org.openhab.binding.ocpp.internal.transport.ChargingProfileBuilder;
import org.openhab.binding.ocpp.internal.transport.MeterValueMapper;
import org.openhab.core.library.types.DateTimeType;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.library.unit.Units;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.BaseThingHandler;
import org.openhab.core.thing.binding.BridgeHandler;
import org.openhab.core.thing.binding.builder.ChannelBuilder;
import org.openhab.core.thing.binding.builder.ThingBuilder;
import org.openhab.core.thing.type.ChannelTypeUID;
import org.openhab.core.types.Command;
import org.openhab.core.types.RefreshType;
import org.openhab.core.types.State;
import org.openhab.core.types.UnDefType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import eu.chargetime.ocpp.CallErrorException;
import eu.chargetime.ocpp.model.Confirmation;
import eu.chargetime.ocpp.model.core.AvailabilityStatus;
import eu.chargetime.ocpp.model.core.AvailabilityType;
import eu.chargetime.ocpp.model.core.ChangeAvailabilityConfirmation;
import eu.chargetime.ocpp.model.core.ChangeAvailabilityRequest;
import eu.chargetime.ocpp.model.core.ChangeConfigurationConfirmation;
import eu.chargetime.ocpp.model.core.ChangeConfigurationRequest;
import eu.chargetime.ocpp.model.core.ChargePointStatus;
import eu.chargetime.ocpp.model.core.ChargingRateUnitType;
import eu.chargetime.ocpp.model.core.ConfigurationStatus;
import eu.chargetime.ocpp.model.core.MeterValue;
import eu.chargetime.ocpp.model.core.MeterValuesRequest;
import eu.chargetime.ocpp.model.core.RemoteStartStopStatus;
import eu.chargetime.ocpp.model.core.RemoteStartTransactionRequest;
import eu.chargetime.ocpp.model.core.RemoteStopTransactionConfirmation;
import eu.chargetime.ocpp.model.core.RemoteStopTransactionRequest;
import eu.chargetime.ocpp.model.core.StartTransactionRequest;
import eu.chargetime.ocpp.model.core.StatusNotificationRequest;
import eu.chargetime.ocpp.model.core.StopTransactionRequest;
import eu.chargetime.ocpp.model.core.UnlockConnectorRequest;
import eu.chargetime.ocpp.model.remotetrigger.TriggerMessageRequest;
import eu.chargetime.ocpp.model.remotetrigger.TriggerMessageRequestType;
import eu.chargetime.ocpp.model.smartcharging.ChargingProfileStatus;
import eu.chargetime.ocpp.model.smartcharging.ClearChargingProfileConfirmation;
import eu.chargetime.ocpp.model.smartcharging.ClearChargingProfileStatus;
import eu.chargetime.ocpp.model.smartcharging.SetChargingProfileConfirmation;
import eu.chargetime.ocpp.model.smartcharging.SetChargingProfileRequest;

/**
 * Handles one connector (outlet) of a charger: status, metering and transaction channels plus the
 * control channels.
 *
 * @author Stamate Viorel - Initial contribution
 */
@NonNullByDefault
public class OcppConnectorHandler extends BaseThingHandler {

    private static final EnumSet<ChargePointStatus> CABLE_PRESENT = EnumSet.of(ChargePointStatus.Preparing,
            ChargePointStatus.Charging, ChargePointStatus.SuspendedEV, ChargePointStatus.SuspendedEVSE,
            ChargePointStatus.Finishing);
    private static final EnumSet<ChargePointStatus> CHARGING_ACTIVE = EnumSet.of(ChargePointStatus.Charging,
            ChargePointStatus.SuspendedEV, ChargePointStatus.SuspendedEVSE);
    private static final EnumSet<ChargePointStatus> TRANSIENT = EnumSet.of(ChargePointStatus.Preparing,
            ChargePointStatus.Finishing);
    private static final long STUCK_STATE_SECONDS = 120;
    private static final int PROFILE_RETRY_LIMIT = 3;
    // ChargingSchedulePeriod puts this on the wire when no phase count is set.
    private static final int DEFAULT_PHASES = 3;
    private static final long REMOTE_START_RETRY_DELAY_SECONDS = 5;

    private record DynamicChannel(String channelTypeId, String itemType, @Nullable String label) {
    }

    private static final String ITEM_CURRENT = "Number:ElectricCurrent";
    private static final String ITEM_POWER = "Number:Power";
    private static final String ITEM_ENERGY = "Number:Energy";
    private static final String TYPE_ENERGY = "energy";
    private static final String TYPE_POWER_REACTIVE = "power-reactive";

    private static final Map<String, DynamicChannel> DYNAMIC_CHANNELS = Map.ofEntries(
            Map.entry(CHANNEL_HARDWARE_MAX_CURRENT, new DynamicChannel("hardware-max-current", ITEM_CURRENT, null)),
            Map.entry(CHANNEL_CURRENT_IMPORT, new DynamicChannel("current-measure", ITEM_CURRENT, "Current Imported")),
            Map.entry(CHANNEL_CURRENT_EXPORT, new DynamicChannel("current-measure", ITEM_CURRENT, "Current Exported")),
            Map.entry(CHANNEL_VOLTAGE, new DynamicChannel("voltage-measure", "Number:ElectricPotential", "Voltage")),
            Map.entry(CHANNEL_FREQUENCY, new DynamicChannel("frequency", "Number:Frequency", "Frequency")),
            Map.entry(CHANNEL_POWER_ACTIVE_EXPORT,
                    new DynamicChannel("power-active", ITEM_POWER, "Active Power Exported")),
            Map.entry(CHANNEL_POWER_REACTIVE_IMPORT,
                    new DynamicChannel(TYPE_POWER_REACTIVE, ITEM_POWER, "Reactive Power Imported")),
            Map.entry(CHANNEL_POWER_REACTIVE_EXPORT,
                    new DynamicChannel(TYPE_POWER_REACTIVE, ITEM_POWER, "Reactive Power Exported")),
            Map.entry(CHANNEL_POWER_FACTOR, new DynamicChannel("power-factor", "Number", "Power Factor")),
            Map.entry(CHANNEL_ENERGY_ACTIVE_EXPORT,
                    new DynamicChannel(TYPE_ENERGY, ITEM_ENERGY, "Active Energy Exported")),
            Map.entry(CHANNEL_ENERGY_ACTIVE_IMPORT_INTERVAL,
                    new DynamicChannel(TYPE_ENERGY, ITEM_ENERGY, "Energy Import Interval")),
            Map.entry(CHANNEL_ENERGY_ACTIVE_EXPORT_INTERVAL,
                    new DynamicChannel(TYPE_ENERGY, ITEM_ENERGY, "Energy Export Interval")),
            Map.entry(CHANNEL_ENERGY_REACTIVE_IMPORT,
                    new DynamicChannel(TYPE_ENERGY, ITEM_ENERGY, "Reactive Energy Imported")),
            Map.entry(CHANNEL_ENERGY_REACTIVE_EXPORT,
                    new DynamicChannel(TYPE_ENERGY, ITEM_ENERGY, "Reactive Energy Exported")),
            Map.entry(CHANNEL_ENERGY_REACTIVE_IMPORT_INTERVAL,
                    new DynamicChannel(TYPE_ENERGY, ITEM_ENERGY, "Reactive Import Interval")),
            Map.entry(CHANNEL_ENERGY_REACTIVE_EXPORT_INTERVAL,
                    new DynamicChannel(TYPE_ENERGY, ITEM_ENERGY, "Reactive Export Interval")),
            Map.entry(CHANNEL_SOC, new DynamicChannel("soc", "Number:Dimensionless", "State of Charge")),
            Map.entry(CHANNEL_RPM, new DynamicChannel("rpm", "Number", "RPM")),
            Map.entry(CHANNEL_TEMPERATURE, new DynamicChannel("temperature", "Number:Temperature", "Temperature")));

    private final Logger logger = LoggerFactory.getLogger(OcppConnectorHandler.class);
    private final MeterValueMapper meterValues = new MeterValueMapper();

    private volatile int connectorId = 1;
    private @Nullable ThingUID chargePointUID;
    private volatile boolean configured;
    private volatile boolean forceTxDefaultProfile;
    private volatile boolean chargePointMax;
    private volatile boolean disableSmartCharging;
    private volatile int profileMinIntervalMs;
    private volatile String hardwareMaxCurrentKey = "";
    private volatile String remoteStartTag = "openhab";
    private volatile int refreshInterval;
    private volatile boolean stuckStateRecovery;
    private volatile double nominalVoltage = 230.0;
    private volatile int phases = 1;
    private volatile int remoteStartRetries;
    private volatile double startLimit = -1;

    private volatile @Nullable OcppChargePointHandler chargePoint;
    private volatile @Nullable Outlet outlet;
    private volatile @Nullable Integer transactionId;
    private final AtomicReference<@Nullable PendingStop> pendingStop = new AtomicReference<>();
    private volatile @Nullable Integer meterStart;
    // A charger may report Available before it sends the stop, which still has to settle the session it ends.
    private volatile @Nullable ForgottenTransaction forgotten;
    // A meter-less charger can be sized from an energy item linked to external-energy instead.
    private volatile @Nullable Double externalEnergyWh;
    private volatile @Nullable Double externalStartWh;
    // NaN is no limit, which leaves the charger at its own maximum; 0 is a limit that stops the charge.
    private volatile double currentLimitAmps = Double.NaN;
    private volatile double powerLimitWatts = Double.NaN;
    private volatile int numberPhasesRequested;
    private volatile boolean paused;
    // A TxProfile lapses with its transaction (OCPP 1.6 errata 7.10), so what it carried moves to the default.
    private volatile boolean limitHeldByTxProfile;
    private volatile boolean limitDeferred;
    // The unit the last profile went out in, checked again once the charger has said which units it takes.
    private volatile @Nullable ChargingRateUnitType lastWireUnit;
    // Cleared once this run has accounted for a stop a previous run may have left on the charger.
    private volatile boolean rememberedStopUnchecked = true;
    private volatile boolean smartChargingUnsupportedLogged;
    private volatile boolean smartChargingObservedUnsupported;
    private volatile boolean phaseSwitchWarningLogged;
    private volatile boolean stopRefusalLogged;
    private volatile boolean secondCapLogged;
    private volatile @Nullable ProfileClaim lastAccepted;

    // Dedicated lock: the base class synchronizes on the handler monitor.
    private final Object lock = new Object();

    private double pendingLimitAmps;
    private long lastProfileSentAt;
    private long profileGeneration;
    private long lastPublishedGeneration;
    // Raised when the Thing moves to another outlet, so work begun for the previous one can tell.
    private volatile int outletGeneration;
    // Also kept here, as a Thing edited in a file comes back without its properties.
    private volatile Set<String> stopOutlets = Set.of();
    private long deferredGeneration;
    private @Nullable ScheduledFuture<?> pendingFlush;
    private @Nullable ScheduledFuture<?> pollTask;
    private @Nullable ScheduledFuture<?> stuckTask;
    private volatile @Nullable ScheduledFuture<?> remoteStartRetryTask;
    private @Nullable ScheduledFuture<?> profileRetryTask;
    private int profileRetries;
    long profileRetryMillis = TimeUnit.SECONDS.toMillis(30);
    // Counted from the first send: a stop repeated much later would end a charge out of the blue.
    long unansweredStopMillis = TimeUnit.MINUTES.toMillis(15);
    // A start answered after a stop, or after a newer start, must not schedule another attempt.
    private final AtomicInteger remoteStartRun = new AtomicInteger();
    private @Nullable CompletableFuture<eu.chargetime.ocpp.model.Confirmation> pendingPoll;

    /** Names its target, so a Thing that moves before the claim is sent cannot redirect it. */
    private record ProfileClaim(long generation, int outletGeneration, String outlet,
            @Nullable OcppChargePointHandler target, int connectorId, @Nullable Integer transactionId,
            ChargingRateUnitType wireUnit, double wireValue, double limitAmps, double limitWatts, boolean powerSourced,
            @Nullable Integer numberPhases, boolean paused) {
    }

    /** The physical outlet the Thing stands for, which an edit can change under the same handler. */
    private record Outlet(@Nullable ThingUID server, String chargePointId, int connectorId) {
    }

    /** Compared by identity: a stop given again after a start is another one. */
    private static final class PendingStop {
        private final @Nullable Outlet outlet;
        private final int transactionId;
        /** 0 until the stop first left the queue for the charger. */
        private volatile long sentAt;

        PendingStop(@Nullable Outlet outlet, int transactionId) {
            this.outlet = outlet;
            this.transactionId = transactionId;
        }
    }

    public OcppConnectorHandler(Thing thing) {
        super(thing);
    }

    @Override
    public void initialize() {
        OcppConnectorConfiguration config = getConfigAs(OcppConnectorConfiguration.class);
        ThingUID bridgeUID = getThing().getBridgeUID();
        boolean moved = configured && (config.connectorId != connectorId || !Objects.equals(bridgeUID, chargePointUID));
        configured = true;
        synchronized (lock) {
            // Read before the outlet changes, as a plain "true" means the one before.
            Set<String> stops = moved ? rememberedStops() : Set.of();
            if (moved) {
                // Raised before the new connectorId can be read, which tells a command built from it apart.
                outletGeneration++;
            }
            connectorId = config.connectorId;
            chargePointUID = bridgeUID;
            keepRememberedStops(moved ? stops : rememberedStops());
            if (moved) {
                rememberedStopUnchecked = true;
                // Anything claimed or still to be answered is about the previous outlet.
                lastPublishedGeneration = profileGeneration;
                cancel(pendingFlush);
                pendingFlush = null;
                cancel(profileRetryTask);
                profileRetryTask = null;
                profileRetries = 0;
                forgetPreviousConnector();
            }
        }
        forceTxDefaultProfile = config.forceTxDefaultProfile;
        chargePointMax = PURPOSE_CHARGE_POINT_MAX.equals(config.profilePurpose);
        stopRefusalLogged = false;
        secondCapLogged = false;
        lastAccepted = null;
        if (chargePointMax) {
            // A stop left in the connector's default by the other mode is not overwritten by this one.
            rememberedStopUnchecked = true;
        }
        disableSmartCharging = config.disableSmartCharging;
        profileMinIntervalMs = config.profileMinIntervalMs;
        hardwareMaxCurrentKey = config.hardwareMaxCurrentKey;
        remoteStartTag = config.remoteStartTag;
        refreshInterval = config.refreshInterval;
        stuckStateRecovery = config.stuckStateRecovery;
        nominalVoltage = config.nominalVoltage;
        phases = config.phases;
        remoteStartRetries = config.remoteStartRetries;
        startLimit = config.startLimit;
        smartChargingObservedUnsupported = false;
        smartChargingUnsupportedLogged = false;
        OcppChargePointHandler parent = chargePointHandler();
        if (parent == null) {
            updateStatus(ThingStatusDetail.BRIDGE_OFFLINE);
            return;
        }
        attachTo(parent);
        if (!hardwareMaxCurrentKey.isBlank()) {
            ensureDynamicChannels(Set.of(CHANNEL_HARDWARE_MAX_CURRENT));
        }
        updateProperty(PROPERTY_UNIQUE_ID, uniqueConnectorId(parent.getChargePointId(), connectorId));
        Bridge bridge = getBridge();
        if (bridge != null && bridge.getStatus() != ThingStatus.ONLINE) {
            updateStatus(ThingStatusDetail.BRIDGE_OFFLINE);
        } else {
            updateStatus(ThingStatus.UNKNOWN);
        }
        parent.registerConnector(connectorId, this);
        recoverTransaction(parent);
        startPolling();
        if (parent.isReady()) {
            requestStatus();
            onChargePointReady();
        }
    }

    /** An edited connectorId or bridge points the Thing at another outlet, which shares neither session nor limits. */
    private void forgetPreviousConnector() {
        // A start already on its way here can have set it again after dispose().
        transactionId = null;
        pendingStop.set(null);
        meterStart = null;
        externalEnergyWh = null;
        externalStartWh = null;
        forgotten = null;
        currentLimitAmps = Double.NaN;
        powerLimitWatts = Double.NaN;
        numberPhasesRequested = 0;
        paused = false;
        limitHeldByTxProfile = false;
        limitDeferred = false;
        lastWireUnit = null;
        for (String channel : List.of(CHANNEL_TRANSACTION_ID, CHANNEL_METER_START, CHANNEL_METER_STOP,
                CHANNEL_SESSION_ENERGY, CHANNEL_TIMESTAMP_START, CHANNEL_TIMESTAMP_STOP, CHANNEL_CHARGE_LIMIT,
                CHANNEL_POWER_LIMIT, CHANNEL_NUMBER_PHASES)) {
            updateState(channel, UnDefType.UNDEF);
        }
        updateState(CHANNEL_PAUSE, OnOffType.OFF);
    }

    private void attachTo(OcppChargePointHandler parent) {
        outlet = new Outlet(parent.getServerUID(), parent.getChargePointId(), connectorId);
        chargePoint = parent;
    }

    private void recoverTransaction(OcppChargePointHandler parent) {
        // Read and taken over in one go, so a stop arriving meanwhile clears it afterwards.
        synchronized (lock) {
            Integer open = parent.recoverTransactionId(connectorId);
            if (open != null) {
                transactionId = open;
                Integer start = parent.recoverMeterStart(open);
                if (start != null) {
                    meterStart = start;
                    updateState(CHANNEL_METER_START, new QuantityType<>(start, Units.WATT_HOUR));
                }
                externalStartWh = parent.recoverExternalStart(open);
                refreshTransactionId();
                logger.debug("Recovered open transaction {} on connector {} after restart", open, connectorId);
            }
        }
    }

    private void startPolling() {
        cancel(pollTask);
        pollTask = null;
        if (refreshInterval > 0) {
            pollTask = scheduler.scheduleWithFixedDelay(this::pollMeterValues, refreshInterval, refreshInterval,
                    TimeUnit.SECONDS);
        }
    }

    @Override
    public void bridgeStatusChanged(ThingStatusInfo bridgeStatusInfo) {
        if (bridgeStatusInfo.getStatus() == ThingStatus.ONLINE) {
            OcppChargePointHandler parent = chargePointHandler();
            if (parent != null) {
                attachTo(parent);
                if (getThing().getStatus() != ThingStatus.ONLINE) {
                    updateStatus(ThingStatus.UNKNOWN);
                }
                synchronized (lock) {
                    parent.registerConnector(connectorId, this);
                }
                startPolling();
            }
        } else {
            cancel(pollTask);
            pollTask = null;
            synchronized (lock) {
                cancel(stuckTask);
                if (pendingFlush != null) {
                    deferLimit(profileGeneration);
                }
                cancel(pendingFlush);
                stuckTask = null;
                pendingFlush = null;
            }
            updateStatus(ThingStatusDetail.BRIDGE_OFFLINE);
        }
    }

    @Override
    public void dispose() {
        cancel(pollTask);
        pollTask = null;
        abandonRemoteStart();
        CompletableFuture<?> poll = pendingPoll;
        if (poll != null) {
            poll.cancel(false);
        }
        pendingPoll = null;
        // Detached before the transaction is cleared, so a profile send still running cannot turn the session's
        // limit into a persistent default.
        OcppChargePointHandler parent = chargePoint;
        chargePoint = null;
        if (parent != null) {
            parent.unregisterConnector(connectorId, this);
        }
        synchronized (lock) {
            cancel(stuckTask);
            if (pendingFlush != null) {
                deferLimit(profileGeneration);
            }
            cancel(pendingFlush);
            cancel(profileRetryTask);
            stuckTask = null;
            pendingFlush = null;
            profileRetryTask = null;
            // The next run recovers a still open transaction from the store.
            transactionId = null;
        }
    }

    public boolean sendsChargePointMax() {
        return chargePointMax;
    }

    private @Nullable OcppChargePointHandler chargePointHandler() {
        Bridge bridge = getBridge();
        if (bridge == null) {
            return null;
        }
        BridgeHandler handler = bridge.getHandler();
        return handler instanceof OcppChargePointHandler chargePointHandler ? chargePointHandler : null;
    }

    @Override
    public void handleCommand(ChannelUID channelUID, Command command) {
        if (command instanceof RefreshType) {
            if (CHANNEL_TRANSACTION_ID.equals(channelUID.getId())) {
                refreshTransactionId();
            }
            return;
        }
        int outlet = outlet();
        switch (channelUID.getId()) {
            case CHANNEL_CHARGE_LIMIT:
                Double limit = toAmps(command);
                // Last command wins: a once-set power-limit must not shadow every later amps command.
                if (limit != null && record(outlet, () -> {
                    currentLimitAmps = Math.max(0, limit);
                    powerLimitWatts = Double.NaN;
                }) && !paused) {
                    applyLimit(outlet);
                }
                break;
            case CHANNEL_POWER_LIMIT:
                Double powerWatts = toWatts(command);
                if (powerWatts != null && record(outlet, () -> powerLimitWatts = Math.max(0, powerWatts)) && !paused) {
                    applyLimit(outlet);
                }
                break;
            case CHANNEL_NUMBER_PHASES:
                Integer phaseCount = toPhaseCount(command);
                // The count travels in a profile. Without a limit there is none to send, and applying "no limit"
                // would clear one the charger still holds from before a restart.
                if (phaseCount != null && record(outlet, () -> numberPhasesRequested = phaseCount) && !paused
                        && hasLimit()) {
                    applyLimit(outlet);
                }
                break;
            case CHANNEL_PAUSE:
                // A pause recorded but never sent would gate every later limit, and only pause OFF clears it.
                if (command instanceof OnOffType onOff && !smartChargingUnsupported()
                        && record(outlet, () -> paused = onOff == OnOffType.ON)) {
                    applyLimit(outlet);
                }
                break;
            case CHANNEL_CHARGING:
                if (command instanceof OnOffType onOff) {
                    if (onOff == OnOffType.ON) {
                        remoteStart(outlet);
                    } else {
                        remoteStop(outlet);
                    }
                }
                break;
            case CHANNEL_AVAILABILITY:
                if (command instanceof OnOffType onOff) {
                    changeAvailability(onOff == OnOffType.ON, outlet);
                }
                break;
            case CHANNEL_CLEAR_LIMIT:
                if (command == OnOffType.ON) {
                    if (record(outlet, () -> {
                        currentLimitAmps = Double.NaN;
                        powerLimitWatts = Double.NaN;
                    }) && !paused) {
                        applyLimit(outlet);
                    }
                    updateState(CHANNEL_CLEAR_LIMIT, OnOffType.OFF);
                }
                break;
            case CHANNEL_UNLOCK:
                if (command == OnOffType.ON) {
                    dispatchIfReady(new UnlockConnectorRequest(connectorId), "UnlockConnector", outlet);
                    updateState(CHANNEL_UNLOCK, OnOffType.OFF);
                }
                break;
            case CHANNEL_HARDWARE_MAX_CURRENT:
                changeHardwareMaxCurrent(command, outlet);
                break;
            case CHANNEL_EXTERNAL_ENERGY:
                Double wattHours = toWattHours(command);
                if (wattHours != null) {
                    record(outlet, () -> externalEnergyWh = wattHours);
                }
                break;
            default:
                break;
        }
    }

    /** @return false when the Thing has moved on from the outlet the command was given for */
    private boolean record(int outlet, Runnable change) {
        synchronized (lock) {
            if (outlet != outletGeneration) {
                return false;
            }
            change.run();
            return true;
        }
    }

    private boolean hasLimit() {
        return !Double.isNaN(currentLimitAmps) || !Double.isNaN(powerLimitWatts);
    }

    private void applyLimit(int outlet) {
        if (smartChargingUnsupported()) {
            return;
        }
        if (isReadyToSend()) {
            coalesceProfile(paused ? 0.0 : currentLimitAmps, outlet);
        } else {
            synchronized (lock) {
                if (outlet == outletGeneration) {
                    deferLimit(profileGeneration);
                }
            }
        }
    }

    /**
     * @param generation the newest profile that did not bring the waiting limit across, so its answer settles nothing
     */
    private void deferLimit(long generation) {
        synchronized (lock) {
            limitDeferred = true;
            deferredGeneration = Math.max(deferredGeneration, generation);
        }
    }

    private boolean smartChargingUnsupported() {
        if (smartChargingObservedUnsupported || disableSmartCharging) {
            return true;
        }
        OcppChargePointHandler cp = chargePoint;
        if (cp == null || !Boolean.FALSE.equals(cp.getCapabilities().supportsSmartCharging().orElse(null))) {
            return false;
        }
        warnSmartChargingOff("does not support OCPP SmartCharging");
        return true;
    }

    private boolean isCurrent(ProfileClaim claim) {
        synchronized (lock) {
            return claim.generation() > lastPublishedGeneration;
        }
    }

    private void observeSmartChargingUnsupported(String answer) {
        synchronized (lock) {
            if (smartChargingObservedUnsupported) {
                return;
            }
            smartChargingObservedUnsupported = true;
            // Outranks every profile still in flight, so a late Accepted cannot publish over the UNDEF below.
            lastPublishedGeneration = profileGeneration;
            paused = false;
        }
        warnSmartChargingOff("answered " + answer
                + " to a charging profile and gets no more until it reboots or its configuration is edited");
        updateState(CHANNEL_CHARGE_LIMIT, UnDefType.UNDEF);
        updateState(CHANNEL_POWER_LIMIT, UnDefType.UNDEF);
        updateState(CHANNEL_NUMBER_PHASES, UnDefType.UNDEF);
        updateState(CHANNEL_PAUSE, UnDefType.UNDEF);
    }

    private void warnSmartChargingOff(String reason) {
        if (smartChargingUnsupportedLogged) {
            return;
        }
        smartChargingUnsupportedLogged = true;
        logger.warn(
                "Charger {} connector {} {}; charge-limit, power-limit, number-phases and pause have no "
                        + "effect and are not sent (some chargers stop charging on a profile)",
                chargePointId(), connectorId, reason);
    }

    private String chargePointId() {
        OcppChargePointHandler cp = chargePoint;
        return cp != null ? cp.getChargePointId() : "?";
    }

    /** A limit released before the charger reported its units may have gone out in one it rejects. */
    public void onCapabilitiesRead() {
        int outlet = outletGeneration;
        ChargingRateUnitType unit = lastWireUnit;
        OcppChargePointHandler cp = chargePoint;
        if (unit == null || cp == null) {
            return;
        }
        ChargerCapabilities caps = cp.getCapabilities();
        Optional<Boolean> allowed = unit == ChargingRateUnitType.W ? caps.allowsPowerUnit() : caps.allowsCurrentUnit();
        if (Boolean.FALSE.equals(allowed.orElse(null))) {
            applyLimit(outlet);
        }
    }

    public void onChargePointReady() {
        int outlet;
        boolean due;
        synchronized (lock) {
            profileRetries = 0;
            outlet = outletGeneration;
            due = limitDeferred;
            limitDeferred = false;
        }
        if (due) {
            applyLimit(outlet);
        }
        if (startLimit >= 0 && transactionId == null && !paused && Double.isNaN(currentLimitAmps)
                && Double.isNaN(powerLimitWatts)) {
            // Nothing of this run's own yet, so the charger starts out where every charge is meant to.
            startAgainAtStartLimit(outlet);
        }
        dropRememberedStop();
        sendPendingStop();
    }

    /** A genuine BootNotification; a charger that only drops and reopens its socket does not reach here. */
    public void onChargerBooted() {
        rememberedStopUnchecked = true;
        smartChargingObservedUnsupported = false;
        smartChargingUnsupportedLogged = false;
    }

    /**
     * A 0 A profile stops a charge, and a TxDefaultProfile outlives the runtime that wrote it. So a session
     * that ended stopped leaves the charger holding a stop, openHAB restarts knowing nothing about it, and
     * every charge after that is suspended with nothing on screen to explain it. Whether what was left
     * behind was a stop is kept in a Thing property, so the next run can tell a stop from a cap: a stop is
     * dropped, a cap is left exactly where it is.
     */
    private void dropRememberedStop() {
        if (!rememberedStopUnchecked || !isReadyToSend() || smartChargingUnsupported()) {
            return;
        }
        rememberedStopUnchecked = false;
        if (!chargePointMax && (paused || !Double.isNaN(currentLimitAmps) || !Double.isNaN(powerLimitWatts))) {
            // This run has an intent of its own, and sending it already overwrote whatever was there.
            return;
        }
        int outlet;
        int outletId;
        OcppChargePointHandler cp;
        synchronized (lock) {
            outlet = outletGeneration;
            outletId = connectorId;
            cp = chargePoint;
        }
        if (!isRememberedStop()) {
            return;
        }
        dispatch(cp, ChargingProfileBuilder.clearDefaultLimit(outletId), "ClearChargingProfile[remembered-stop]",
                () -> outlet == outletGeneration).whenComplete((confirmation, ex) -> {
                    synchronized (lock) {
                        if (outlet != outletGeneration) {
                            return;
                        }
                        if (ex == null && isCleared(confirmation)) {
                            logger.info("Connector {} released a 0 A charging profile left by an earlier run; "
                                    + "it would have suspended every charge", connectorId);
                            rememberPersistedStop(outletKey(), false);
                            if (!chargePointMax) {
                                // Items restored from persistence may still say paused; a rule that only writes on
                                // change would then never send the pause it still wants.
                                updateState(CHANNEL_CHARGE_LIMIT, UnDefType.UNDEF);
                                updateState(CHANNEL_POWER_LIMIT, UnDefType.UNDEF);
                                updateState(CHANNEL_PAUSE, OnOffType.OFF);
                            }
                        } else if (ex != null) {
                            // Worth another attempt on the next reconnect: until it lands the stop still binds.
                            rememberedStopUnchecked = true;
                        }
                    }
                });
    }

    private boolean isRememberedStop() {
        return rememberedStops().contains(outletKey());
    }

    /** The charge point is named too, as connector 1 of another charger is another outlet. */
    private String outletKey() {
        synchronized (lock) {
            return chargePointUID + "#" + connectorId;
        }
    }

    /** @return the outlets that still hold a stop this Thing wrote; a plain "true" of an earlier version is this one */
    private Set<String> rememberedStops() {
        Set<String> outlets = new LinkedHashSet<>(stopOutlets);
        String stored = getThing().getProperties().get(PROPERTY_PERSISTED_STOP);
        if (stored != null && !stored.isBlank()) {
            for (String outlet : stored.split(",")) {
                outlets.add("true".equals(outlet) ? outletKey() : outlet);
            }
        }
        return outlets;
    }

    private void keepRememberedStops(Set<String> outlets) {
        stopOutlets = Set.copyOf(outlets);
        if (!outlets.isEmpty()) {
            updateProperty(PROPERTY_PERSISTED_STOP, String.join(",", outlets));
        }
    }

    /**
     * The charger took the profile although the run or the outlet it was for is over. Answers arrive in order, so it is
     * what the outlet holds, and a stop in it is still to be released: the check may have run before it was known.
     */
    private void rememberStopLeftBehind(ProfileClaim claim) {
        synchronized (lock) {
            rememberPersistedStop(claim.outlet(), ChargingProfileBuilder.wireLimit(claim.wireValue()) == 0);
            rememberedStopUnchecked = true;
        }
    }

    /**
     * Only whether a stop is persisted is worth remembering, not the value: a property update goes through
     * the Thing registry, and on a connector that always writes the default profile every solar ramp step
     * would too. A stop arrives and leaves rarely, so only the transition is written.
     */
    private void rememberPersistedStop(String outlet, boolean stop) {
        synchronized (lock) {
            Set<String> outlets = rememberedStops();
            if (stop ? outlets.add(outlet) : outlets.remove(outlet)) {
                stopOutlets = Set.copyOf(outlets);
                updateProperty(PROPERTY_PERSISTED_STOP, outlets.isEmpty() ? null : String.join(",", outlets));
            }
        }
    }

    private static boolean isCleared(eu.chargetime.ocpp.model.@Nullable Confirmation confirmation) {
        return confirmation instanceof ClearChargingProfileConfirmation cleared
                && (cleared.getStatus() == ClearChargingProfileStatus.Accepted
                        || cleared.getStatus() == ClearChargingProfileStatus.Unknown);
    }

    private boolean isReadyToSend() {
        OcppChargePointHandler cp = chargePoint;
        return cp != null && cp.isReady();
    }

    private void coalesceProfile(double amps, int outlet) {
        ProfileClaim claim = null;
        synchronized (lock) {
            if (outlet != outletGeneration) {
                return;
            }
            pendingLimitAmps = amps;
            long elapsed = System.currentTimeMillis() - lastProfileSentAt;
            if (profileMinIntervalMs <= 0 || elapsed >= profileMinIntervalMs) {
                claim = claimSend();
            } else if (pendingFlush == null) {
                pendingFlush = scheduler.schedule(() -> flushProfile(outlet), profileMinIntervalMs - elapsed,
                        TimeUnit.MILLISECONDS);
            }
        }
        if (claim != null) {
            sendProfile(claim);
        }
    }

    private void flushProfile(int outlet) {
        ProfileClaim claim;
        synchronized (lock) {
            if (outlet != outletGeneration) {
                return;
            }
            claim = claimSend();
        }
        sendProfile(claim);
    }

    private ProfileClaim claimSend() {
        cancel(pendingFlush);
        pendingFlush = null;
        lastProfileSentAt = System.currentTimeMillis();
        profileGeneration++;
        double amps = pendingLimitAmps;
        double watts = powerLimitWatts;
        OcppChargePointHandler cp = chargePoint;
        ChargerCapabilities caps = cp != null ? cp.getCapabilities() : ChargerCapabilities.unknown();
        Optional<Boolean> powerUnit = caps.allowsPowerUnit();
        Optional<Boolean> currentUnit = caps.allowsCurrentUnit();
        boolean allowsPower = powerUnit.isEmpty() || powerUnit.get();
        boolean allowsCurrent = currentUnit.isEmpty() || currentUnit.get();
        Integer numberPhases = numberPhasesRequested > 0 ? numberPhasesRequested : null;
        int conversionPhases = numberPhasesRequested > 0 ? numberPhasesRequested : phases;
        if (numberPhases != null && Boolean.FALSE.equals(caps.phaseSwitchSupported().orElse(null))
                && !phaseSwitchWarningLogged) {
            phaseSwitchWarningLogged = true;
            logger.warn(
                    "Charger {} connector {} does not advertise phase switching (ConnectorSwitch3to1PhaseSupported); "
                            + "the requested {}-phase setting may be ignored",
                    cp != null ? cp.getChargePointId() : "?", connectorId, numberPhases);
        }
        boolean powerSourced = !Double.isNaN(watts) && !paused;
        ChargingRateUnitType wireUnit;
        double wireValue;
        if (powerSourced && allowsPower) {
            wireUnit = ChargingRateUnitType.W;
            wireValue = watts;
        } else if (powerSourced) {
            // Rounded down: a cap converted up would let the car draw past the power it was given.
            wireUnit = ChargingRateUnitType.A;
            wireValue = Math.floor(watts / (nominalVoltage * conversionPhases) * 10) / 10;
        } else if (!allowsCurrent && allowsPower) {
            wireUnit = ChargingRateUnitType.W;
            wireValue = amps * nominalVoltage * conversionPhases;
        } else {
            wireUnit = ChargingRateUnitType.A;
            wireValue = amps;
        }
        lastWireUnit = !paused && Double.isNaN(wireValue) ? null : wireUnit;
        Integer transaction = transactionId;
        if (transaction != null && !forceTxDefaultProfile && !chargePointMax) {
            limitHeldByTxProfile = true;
        }
        return new ProfileClaim(profileGeneration, outletGeneration, outletKey(), cp, connectorId, transaction,
                wireUnit, wireValue, currentLimitAmps, watts, powerSourced, numberPhases, paused);
    }

    private boolean claimPublication(ProfileClaim claim) {
        synchronized (lock) {
            if (claim.generation() <= lastPublishedGeneration) {
                return false;
            }
            lastPublishedGeneration = claim.generation();
            return true;
        }
    }

    private void sendProfile(ProfileClaim claim) {
        // A coalesced flush does not pass applyLimit() again.
        if (smartChargingUnsupported()) {
            return;
        }
        if (chargePointMax) {
            OcppChargePointHandler cp = chargePoint;
            int owner = cp != null ? cp.chargePointMaxOwner().orElse(connectorId) : connectorId;
            if (owner != connectorId) {
                synchronized (lock) {
                    refuseSecondCap(claim, owner);
                }
                return;
            }
        }
        if (chargePointMax && ChargingProfileBuilder.wireLimit(claim.wireValue()) == 0) {
            synchronized (lock) {
                refuseStop(claim);
            }
        } else if (!claim.paused() && Double.isNaN(claim.wireValue())) {
            // A 0 A profile suspends the EVSE, so 'no cap' must clear the profile.
            clearProfile(claim);
        } else {
            setProfile(claim);
        }
    }

    private void setProfile(ProfileClaim claim) {
        // A TxProfile lapses with its transaction; anything else lands in the charger's persistent default.
        boolean persists = !chargePointMax && (forceTxDefaultProfile || claim.transactionId() == null);
        SetChargingProfileRequest request = chargePointMax
                ? ChargingProfileBuilder.chargePointMaxLimit(claim.wireUnit(), claim.wireValue(), claim.numberPhases(),
                        ZonedDateTime.now(ZoneOffset.UTC))
                : ChargingProfileBuilder.limit(claim.connectorId(), claim.wireUnit(), claim.wireValue(),
                        claim.numberPhases(), forceTxDefaultProfile, claim.transactionId());
        dispatch(claim, request, "SetChargingProfile").whenComplete((confirmation, ex) -> {
            if (ex == null && confirmation instanceof SetChargingProfileConfirmation profile
                    && profile.getStatus() == ChargingProfileStatus.Accepted) {
                boolean leftBehind = false;
                // Under the lock, so a move waits and starts empty after this.
                synchronized (lock) {
                    if (claimPublication(claim)) {
                        profileLanded(claim);
                        publishAcceptedLimit(claim);
                        lastAccepted = claim;
                        if (persists) {
                            rememberPersistedStop(claim.outlet(),
                                    ChargingProfileBuilder.wireLimit(claim.wireValue()) == 0);
                        }
                    } else {
                        if (persists) {
                            rememberStopLeftBehind(claim);
                            leftBehind = true;
                        }
                        logger.debug("Stale SetChargingProfile confirmation on connector {} ignored", connectorId);
                    }
                }
                if (leftBehind) {
                    dropRememberedStop();
                }
            } else if (!isCurrent(claim)) {
                logger.debug("Stale SetChargingProfile answer on connector {} ignored", connectorId);
            } else if (smartChargingRefusal(confirmation, ex) instanceof String refusal) {
                Integer phaseCount = claim.numberPhases();
                if (phaseCount != null && phaseCount != DEFAULT_PHASES) {
                    resendWithDefaultPhases(claim);
                } else if (persists && claim.wireUnit() == ChargingRateUnitType.A) {
                    synchronized (lock) {
                        if (isCurrent(claim)) {
                            observeSmartChargingUnsupported(refusal);
                        }
                    }
                } else {
                    logger.debug("SetChargingProfile on connector {} refused: {}", connectorId, refusal);
                }
            } else if (ex == null) {
                logger.debug("SetChargingProfile on connector {} not accepted: {}", connectorId, confirmation);
            } else {
                deferClaimed(claim);
            }
        });
    }

    private void resendWithDefaultPhases(ProfileClaim claim) {
        synchronized (lock) {
            if (claim.generation() != profileGeneration) {
                return;
            }
        }
        sendProfile(new ProfileClaim(claim.generation(), claim.outletGeneration(), claim.outlet(), claim.target(),
                claim.connectorId(), claim.transactionId(), claim.wireUnit(), claim.wireValue(), claim.limitAmps(),
                claim.limitWatts(), claim.powerSourced(), null, claim.paused()));
    }

    private static @Nullable String smartChargingRefusal(@Nullable Confirmation confirmation, @Nullable Throwable ex) {
        if (ex == null) {
            return confirmation instanceof SetChargingProfileConfirmation profile
                    && profile.getStatus() == ChargingProfileStatus.NotSupported ? "NotSupported" : null;
        }
        // dispatch() hands back a dependent stage, so a CALL ERROR always arrives wrapped.
        if (ex.getCause() instanceof CallErrorException callError && ("NotSupported".equals(callError.getErrorCode())
                || "NotImplemented".equals(callError.getErrorCode()))) {
            return "CALL ERROR " + callError.getErrorCode();
        }
        return null;
    }

    /**
     * A CALL that went unanswered leaves the session up, so waiting for the next connect could hold a stale
     * limit for days. Bounded, because a charger that keeps dropping this one CALL will not answer a retry either.
     */
    private void retryProfileLater(int outlet) {
        synchronized (lock) {
            if (profileRetries >= PROFILE_RETRY_LIMIT || profileRetryTask != null) {
                return;
            }
            profileRetries++;
            profileRetryTask = scheduler.schedule(() -> {
                synchronized (lock) {
                    if (outlet != outletGeneration) {
                        return;
                    }
                    profileRetryTask = null;
                    if (!limitDeferred || !isReadyToSend()) {
                        return;
                    }
                    limitDeferred = false;
                }
                applyLimit(outlet);
            }, profileRetryMillis, TimeUnit.MILLISECONDS);
        }
    }

    /** Checked and recorded under one lock, so a move comes either before the check or after the retry is due. */
    private void deferClaimed(ProfileClaim claim) {
        synchronized (lock) {
            if (isCurrent(claim)) {
                deferLimit(claim.generation());
                retryProfileLater(outletGeneration);
            } else {
                logger.debug("Stale charging profile failure on connector {} ignored", connectorId);
            }
        }
    }

    private void profileLanded(ProfileClaim claim) {
        synchronized (lock) {
            if (limitDeferred && claim.generation() <= deferredGeneration) {
                return;
            }
            limitDeferred = false;
            profileRetries = 0;
            cancel(profileRetryTask);
            profileRetryTask = null;
        }
    }

    private void publishAcceptedLimit(ProfileClaim claim) {
        if (claim.powerSourced()) {
            updateState(CHANNEL_POWER_LIMIT, new QuantityType<>(claim.limitWatts(), Units.WATT));
        } else {
            updateState(CHANNEL_CHARGE_LIMIT, Double.isNaN(claim.limitAmps()) ? UnDefType.UNDEF
                    : new QuantityType<>(claim.limitAmps(), Units.AMPERE));
        }
        Integer phaseCount = claim.numberPhases();
        if (phaseCount != null) {
            updateState(CHANNEL_NUMBER_PHASES, new DecimalType(phaseCount));
        }
        updateState(CHANNEL_PAUSE, OnOffType.from(claim.paused()));
    }

    /**
     * A ChargePointMaxProfile of 0 is no stop: an EN+ charger on firmware V1.10.311 answered one by applying its
     * own 32 A maximum and the car charged on.
     */
    private void refuseStop(ProfileClaim claim) {
        if (!claimPublication(claim)) {
            return;
        }
        String what = claim.paused() ? "pause" : "a limit of 0";
        if (!stopRefusalLogged) {
            stopRefusalLogged = true;
            logger.warn(
                    "Connector {} sends its limit as a ChargePointMaxProfile, where 0 does not stop a charge: "
                            + "{} was not sent and the last limit stays. Use the charging channel to stop and start.",
                    connectorId, what);
        } else {
            logger.debug("Connector {}: {} not sent as a ChargePointMaxProfile", connectorId, what);
        }
        ProfileClaim last = lastAccepted;
        paused = false;
        currentLimitAmps = last != null ? last.limitAmps() : Double.NaN;
        powerLimitWatts = last != null && last.powerSourced() ? last.limitWatts() : Double.NaN;
        if (last != null) {
            publishAcceptedLimit(last);
        } else {
            updateState(CHANNEL_CHARGE_LIMIT, UnDefType.UNDEF);
            updateState(CHANNEL_POWER_LIMIT, UnDefType.UNDEF);
            updateState(CHANNEL_PAUSE, OnOffType.OFF);
        }
    }

    private void refuseSecondCap(ProfileClaim claim, int owner) {
        if (!claimPublication(claim)) {
            return;
        }
        if (!secondCapLogged) {
            secondCapLogged = true;
            logger.warn("Connectors {} and {} are both set to profilePurpose ChargePointMaxProfile, but a charger has "
                    + "one such limit: connector {} keeps it and connector {} sends none. Set it on one connector "
                    + "only.", owner, connectorId, owner, connectorId);
        } else {
            logger.debug("Connector {}: limit not sent, connector {} holds the ChargePointMaxProfile", connectorId,
                    owner);
        }
        paused = false;
        currentLimitAmps = Double.NaN;
        powerLimitWatts = Double.NaN;
        updateState(CHANNEL_CHARGE_LIMIT, UnDefType.UNDEF);
        updateState(CHANNEL_POWER_LIMIT, UnDefType.UNDEF);
        updateState(CHANNEL_PAUSE, OnOffType.OFF);
    }

    private void clearProfile(ProfileClaim claim) {
        dispatch(claim,
                chargePointMax ? ChargingProfileBuilder.clearChargePointMaxLimit()
                        : ChargingProfileBuilder.clearLimit(claim.connectorId()),
                "ClearChargingProfile").whenComplete((confirmation, ex) -> {
                    if (ex == null && isCleared(confirmation)) {
                        synchronized (lock) {
                            if (claimPublication(claim)) {
                                profileLanded(claim);
                                updateState(CHANNEL_CHARGE_LIMIT, UnDefType.UNDEF);
                                updateState(CHANNEL_POWER_LIMIT, UnDefType.UNDEF);
                                updateState(CHANNEL_PAUSE, OnOffType.OFF);
                                lastAccepted = null;
                                if (!chargePointMax) {
                                    rememberPersistedStop(claim.outlet(), false);
                                }
                            } else {
                                logger.debug("Stale ClearChargingProfile confirmation on connector {} ignored",
                                        connectorId);
                            }
                        }
                    } else if (ex == null) {
                        logger.debug("ClearChargingProfile on connector {} not accepted: {}", connectorId,
                                confirmation);
                    } else if (!isCurrent(claim)) {
                        logger.debug("Stale ClearChargingProfile answer on connector {} ignored", connectorId);
                    } else {
                        deferClaimed(claim);
                    }
                });
    }

    private void remoteStart(int outlet) {
        pendingStop.set(null);
        if (!isReadyToSend()) {
            logger.debug("RemoteStart on connector {} skipped — charge point not ready", connectorId);
            return;
        }
        attemptRemoteStart(abandonRemoteStart(), outlet, remoteStartRetries);
    }

    /** @return the run a new start attempt belongs to */
    private int abandonRemoteStart() {
        cancel(remoteStartRetryTask);
        remoteStartRetryTask = null;
        return remoteStartRun.incrementAndGet();
    }

    private void attemptRemoteStart(int run, int outlet, int remaining) {
        RemoteStartTransactionRequest request = new RemoteStartTransactionRequest(remoteStartTag);
        OcppChargePointHandler cp;
        synchronized (lock) {
            if (outlet != outletGeneration) {
                return;
            }
            request.setConnectorId(connectorId);
            cp = chargePoint;
        }
        dispatch(cp, request, "RemoteStart", () -> outlet == outletGeneration).whenComplete((confirmation, ex) -> {
            if (ex == null || remaining <= 0 || run != remoteStartRun.get() || transactionId != null
                    || !isReadyToSend()) {
                return;
            }
            logger.debug("RemoteStart on connector {} did not answer; retrying ({} attempt(s) left)", connectorId,
                    remaining);
            remoteStartRetryTask = scheduler.schedule(() -> {
                if (run == remoteStartRun.get() && transactionId == null && isReadyToSend()) {
                    attemptRemoteStart(run, outlet, remaining - 1);
                }
            }, REMOTE_START_RETRY_DELAY_SECONDS, TimeUnit.SECONDS);
        });
    }

    private void remoteStop(int outlet) {
        abandonRemoteStart();
        synchronized (lock) {
            Integer transaction = outlet == outletGeneration ? transactionId : null;
            if (transaction == null) {
                logger.debug("No active transaction to stop on connector {}", connectorId);
                return;
            }
            pendingStop.set(new PendingStop(this.outlet, transaction));
        }
        sendPendingStop();
    }

    /** Only ever stops the transaction the stop was asked for, however late the charger comes back. */
    private void sendPendingStop() {
        PendingStop wanted = pendingStop.get();
        if (wanted == null || !isForOpenTransaction(wanted)) {
            return;
        }
        if (isGivenUp(wanted)) {
            logger.debug("RemoteStop on connector {} was never accepted and is given up", connectorId);
            pendingStop.compareAndSet(wanted, null);
            return;
        }
        if (!isReadyToSend()) {
            logger.debug("RemoteStop on connector {} waits for the charge point", connectorId);
            return;
        }
        dispatch(chargePoint, new RemoteStopTransactionRequest(wanted.transactionId), "RemoteStop",
                () -> takeOffQueue(wanted)).whenComplete((confirmation, ex) -> {
                    if (ex == null && confirmation instanceof RemoteStopTransactionConfirmation stop
                            && stop.getStatus() == RemoteStartStopStatus.Accepted) {
                        pendingStop.compareAndSet(wanted, null);
                    }
                });
    }

    /** @return whether the stop is still to be sent now that its turn has come */
    private boolean takeOffQueue(PendingStop stop) {
        if (!stop.equals(pendingStop.get()) || !isForOpenTransaction(stop) || isGivenUp(stop)) {
            return false;
        }
        if (stop.sentAt == 0) {
            stop.sentAt = System.currentTimeMillis();
        }
        return true;
    }

    private boolean isForOpenTransaction(PendingStop stop) {
        Integer transaction = transactionId;
        return transaction != null && stop.transactionId == transaction && Objects.equals(stop.outlet, outlet);
    }

    private boolean isGivenUp(PendingStop stop) {
        return stop.sentAt != 0 && System.currentTimeMillis() - stop.sentAt > unansweredStopMillis;
    }

    private void changeAvailability(boolean operative, int outlet) {
        if (!isReadyToSend()) {
            logger.debug("ChangeAvailability on connector {} skipped — charge point not ready", connectorId);
            return;
        }
        AvailabilityType type = operative ? AvailabilityType.Operative : AvailabilityType.Inoperative;
        dispatch(chargePoint, new ChangeAvailabilityRequest(connectorId, type), "ChangeAvailability",
                () -> outlet == outletGeneration).whenComplete((confirmation, ex) -> {
                    if (ex == null && confirmation instanceof ChangeAvailabilityConfirmation change
                            && change.getStatus() == AvailabilityStatus.Accepted) {
                        publishForOutlet(outlet, CHANNEL_AVAILABILITY, OnOffType.from(operative));
                    }
                });
    }

    private void changeHardwareMaxCurrent(Command command, int outlet) {
        if (hardwareMaxCurrentKey.isBlank()) {
            logger.debug("Connector {} has no hardwareMaxCurrentKey configured", connectorId);
            return;
        }
        if (!isReadyToSend()) {
            logger.debug("ChangeConfiguration[hardwareMax] on connector {} skipped — charge point not ready",
                    connectorId);
            return;
        }
        Double amps = toAmps(command);
        if (amps == null) {
            return;
        }
        int rounded = (int) Math.round(amps);
        dispatch(chargePoint, new ChangeConfigurationRequest(hardwareMaxCurrentKey, Integer.toString(rounded)),
                "ChangeConfiguration[hardwareMax]", () -> outlet == outletGeneration)
                .whenComplete((confirmation, ex) -> {
                    if (ex == null && confirmation instanceof ChangeConfigurationConfirmation change
                            && change.getStatus() == ConfigurationStatus.Accepted) {
                        publishForOutlet(outlet, CHANNEL_HARDWARE_MAX_CURRENT,
                                new QuantityType<>(rounded, Units.AMPERE));
                    }
                });
    }

    private void publishForOutlet(int outlet, String channelId, State state) {
        synchronized (lock) {
            if (outlet == outletGeneration) {
                updateState(channelId, state);
            }
        }
    }

    private void pollMeterValues() {
        if (!isReadyToSend()) {
            return;
        }
        CompletableFuture<eu.chargetime.ocpp.model.Confirmation> previous = pendingPoll;
        if (previous != null && !previous.isDone()) {
            logger.debug("MeterValues poll on connector {} skipped — the previous poll is still outstanding",
                    connectorId);
            return;
        }
        TriggerMessageRequest request = new TriggerMessageRequest(TriggerMessageRequestType.MeterValues);
        request.setConnectorId(connectorId);
        pendingPoll = dispatch(request, "TriggerMessage[MeterValues]").toCompletableFuture();
    }

    public void requestStatus() {
        sendStatusRequest(null);
    }

    void requestStatusNow(OcppChargePointHandler.BootConfigRun run) {
        sendStatusRequest(run);
    }

    private void sendStatusRequest(OcppChargePointHandler.@Nullable BootConfigRun beforeReady) {
        OcppChargePointHandler cp = chargePoint;
        if (cp == null) {
            return;
        }
        TriggerMessageRequest request = new TriggerMessageRequest(TriggerMessageRequestType.StatusNotification);
        request.setConnectorId(connectorId);
        CompletionStage<eu.chargetime.ocpp.model.Confirmation> result = beforeReady != null
                ? cp.sendNow(request, beforeReady)
                : cp.send(request);
        result.whenComplete((confirmation, ex) -> {
            if (ex != null) {
                logger.debug("TriggerMessage[StatusNotification] on connector {} failed: {}", connectorId,
                        ex.toString());
            }
        });
    }

    private void dispatchIfReady(eu.chargetime.ocpp.model.Request request, String name, int outlet) {
        if (isReadyToSend()) {
            dispatch(chargePoint, request, name, () -> outlet == outletGeneration);
        } else {
            logger.debug("{} on connector {} skipped — charge point not ready", name, connectorId);
        }
    }

    /** Checked once the request is built: from here on it can only reach the outlet it was claimed for. */
    private CompletionStage<eu.chargetime.ocpp.model.Confirmation> dispatch(ProfileClaim claim,
            eu.chargetime.ocpp.model.Request request, String name) {
        boolean attached = Objects.equals(claim.target(), chargePoint) && isCurrent(claim);
        return dispatch(attached ? claim.target() : null, request, name,
                () -> claim.outletGeneration() == outletGeneration);
    }

    private CompletionStage<eu.chargetime.ocpp.model.Confirmation> dispatch(eu.chargetime.ocpp.model.Request request,
            String name) {
        return dispatch(chargePoint, request, name, () -> true);
    }

    private CompletionStage<eu.chargetime.ocpp.model.Confirmation> dispatch(@Nullable OcppChargePointHandler cp,
            eu.chargetime.ocpp.model.Request request, String name, BooleanSupplier wanted) {
        if (cp == null) {
            logger.debug("Cannot send {} — connector {} has no charge point", name, connectorId);
            return CompletableFuture.failedFuture(new IllegalStateException("no charge point"));
        }
        return cp.send(request, wanted).whenComplete((confirmation, ex) -> {
            if (ex != null) {
                Throwable unwrapped = ex.getCause();
                Throwable cause = ex instanceof CompletionException && unwrapped != null ? unwrapped : ex;
                if (cause instanceof IllegalStateException || "TriggerMessage[MeterValues]".equals(name)) {
                    logger.debug("{} on connector {} failed: {}", name, connectorId, cause.toString());
                } else {
                    logger.warn("{} on connector {} failed: {}", name, connectorId, cause.toString());
                }
            } else {
                logger.debug("{} on connector {} -> {}", name, connectorId, confirmation);
            }
        });
    }

    private @Nullable Double toAmps(Command command) {
        if (command instanceof QuantityType<?> quantity) {
            QuantityType<?> inAmperes = quantity.toUnit(Units.AMPERE);
            return inAmperes != null ? inAmperes.doubleValue() : null;
        }
        if (command instanceof DecimalType decimal) {
            return decimal.doubleValue();
        }
        return null;
    }

    private @Nullable Double toWatts(Command command) {
        if (command instanceof QuantityType<?> quantity) {
            QuantityType<?> inWatts = quantity.toUnit(Units.WATT);
            return inWatts != null ? inWatts.doubleValue() : null;
        }
        if (command instanceof DecimalType decimal) {
            return decimal.doubleValue();
        }
        return null;
    }

    private @Nullable Integer toPhaseCount(Command command) {
        int value;
        if (command instanceof QuantityType<?> quantity) {
            value = quantity.intValue();
        } else if (command instanceof DecimalType decimal) {
            value = decimal.intValue();
        } else {
            return null;
        }
        return value >= 0 && value <= 3 ? value : null;
    }

    /** Tells one outlet this Thing has served from the next, for a message on its way here while the Thing moves. */
    public int outlet() {
        // Not while a move is halfway, when the connectorId is still that of the previous outlet.
        synchronized (lock) {
            return outletGeneration;
        }
    }

    /** Published under the lock, so a move waits and what the old outlet reported does not land after it. */
    public void onStatusNotification(StatusNotificationRequest request, int outlet) {
        Integer stale;
        OcppChargePointHandler cp;
        synchronized (lock) {
            if (outlet != outletGeneration) {
                return;
            }
            ChargePointStatus status = request.getStatus();
            // Available means no active transaction.
            stale = status == ChargePointStatus.Available ? transactionId : null;
            cp = chargePoint;
            if (status != null) {
                publishStatus(status);
                armStuckWatchdog(status, outlet);
            }
            if (stale != null) {
                forgotten = new ForgottenTransaction(stale, meterStart, externalStartWh);
                meterStart = null;
                externalStartWh = null;
                publishTransactionId(null);
            }
            updateStatus(ThingStatus.ONLINE);
        }
        if (stale != null) {
            if (cp != null) {
                cp.transactionCompleted(stale);
            }
            carryLimitPastTransaction(outlet);
        }
    }

    private void publishStatus(ChargePointStatus status) {
        updateState(CHANNEL_STATUS, new StringType(status.name()));
        updateState(CHANNEL_CABLE_CONNECTED, OnOffType.from(CABLE_PRESENT.contains(status)));
        // Faulted is a fault, not an availability/charging state.
        if (status == ChargePointStatus.Unavailable) {
            updateState(CHANNEL_AVAILABILITY, OnOffType.OFF);
        } else if (status != ChargePointStatus.Faulted) {
            updateState(CHANNEL_AVAILABILITY, OnOffType.ON);
        }
        if (status != ChargePointStatus.Faulted) {
            updateState(CHANNEL_CHARGING, OnOffType.from(CHARGING_ACTIVE.contains(status)));
        }
    }

    public void onMeterValues(MeterValuesRequest request, int outlet) {
        if (outlet != outletGeneration) {
            return;
        }
        Map<String, State> states = meterValues.toStates(request);
        ensureDynamicChannels(states.keySet());
        synchronized (lock) {
            if (outlet != outletGeneration) {
                return;
            }
            states.forEach(this::updateState);
            MeterValue[] meterValues = request.getMeterValue();
            if (meterValues != null && meterValues.length > 0) {
                Arrays.stream(meterValues).map(MeterValue::getTimestamp).filter(Objects::nonNull)
                        .max(Comparator.naturalOrder())
                        .ifPresent(timestamp -> updateState(CHANNEL_TIMESTAMP, new DateTimeType(timestamp)));
            }
            if (getThing().getStatus() != ThingStatus.ONLINE) {
                updateStatus(ThingStatus.ONLINE);
            }
        }
        logger.trace("Connector {} applied {} metering states", connectorId, states.size());
    }

    private void ensureDynamicChannels(Set<String> reportedChannelIds) {
        ThingBuilder builder = null;
        for (String channelId : reportedChannelIds) {
            DynamicChannel spec = DYNAMIC_CHANNELS.get(channelId);
            if (spec == null) {
                continue;
            }
            ChannelUID channelUID = new ChannelUID(getThing().getUID(), channelId);
            if (getThing().getChannel(channelUID) != null) {
                continue;
            }
            if (builder == null) {
                builder = editThing();
            }
            ChannelBuilder channelBuilder = ChannelBuilder.create(channelUID, spec.itemType())
                    .withType(new ChannelTypeUID(BINDING_ID, spec.channelTypeId()));
            String label = spec.label();
            if (label != null) {
                channelBuilder = channelBuilder.withLabel(label);
            }
            builder.withChannel(channelBuilder.build());
            logger.debug("Connector {} adding dynamic telemetry channel {}", connectorId, channelId);
        }
        if (builder != null) {
            updateThing(builder.build());
        }
    }

    public void onTransactionStarted(StartTransactionRequest request, int transactionId, int outlet) {
        Double external;
        OcppChargePointHandler cp;
        synchronized (lock) {
            if (outlet != outletGeneration) {
                return;
            }
            abandonRemoteStart();
            publishTransactionId(transactionId);
            String idTag = request.getIdTag();
            if (idTag != null) {
                updateState(CHANNEL_ID_TAG, new StringType(idTag));
            }
            Integer meterStart = request.getMeterStart();
            if (meterStart != null) {
                this.meterStart = meterStart;
                updateState(CHANNEL_METER_START, new QuantityType<>(meterStart, Units.WATT_HOUR));
            }
            ZonedDateTime timestamp = request.getTimestamp();
            if (timestamp != null) {
                updateState(CHANNEL_TIMESTAMP_START, new DateTimeType(timestamp));
            }
            // Without a reading at the start the session falls back to the charger's own register.
            external = isLinked(CHANNEL_EXTERNAL_ENERGY) ? externalEnergyWh : null;
            externalStartWh = external;
            cp = chargePoint;
        }
        if (external != null && cp != null) {
            cp.rememberExternalStart(transactionId, external);
        }
    }

    public void onTransactionStopped(StopTransactionRequest request, int outlet) {
        Integer meterStop = request.getMeterStop();
        Integer stopped = request.getTransactionId();
        synchronized (lock) {
            if (outlet != outletGeneration) {
                return;
            }
            ForgottenTransaction late = forgotten;
            if (late != null && stopped != null && late.transactionId() == stopped) {
                forgotten = null;
                if (meterStop != null) {
                    updateState(CHANNEL_METER_STOP, new QuantityType<>(meterStop, Units.WATT_HOUR));
                }
                if (transactionId == null) {
                    updateState(CHANNEL_SESSION_ENERGY,
                            sessionEnergy(meterStop, late.meterStart(), late.externalStart()));
                }
                publishStopTimestamp(request);
                return;
            }
            Integer start = meterStart;
            if (meterStop != null) {
                updateState(CHANNEL_METER_STOP, new QuantityType<>(meterStop, Units.WATT_HOUR));
            }
            updateState(CHANNEL_SESSION_ENERGY, sessionEnergy(meterStop, start, externalStartWh));
            meterStart = null;
            externalStartWh = null;
            publishStopTimestamp(request);
            publishTransactionId(null);
        }
        carryLimitPastTransaction(outlet);
    }

    /** Under the lock, so a REFRESH cannot publish an id that a concurrent start or stop has just replaced. */
    private void publishTransactionId(@Nullable Integer id) {
        synchronized (lock) {
            transactionId = id;
            refreshTransactionId();
        }
    }

    private void refreshTransactionId() {
        synchronized (lock) {
            Integer id = transactionId;
            updateState(CHANNEL_TRANSACTION_ID, id != null ? new DecimalType(id) : UnDefType.UNDEF);
        }
    }

    private void publishStopTimestamp(StopTransactionRequest request) {
        ZonedDateTime timestamp = request.getTimestamp();
        if (timestamp != null) {
            updateState(CHANNEL_TIMESTAMP_STOP, new DateTimeType(timestamp));
        }
    }

    /** A session started on the external meter is closed against it, never against the charger's register. */
    private State sessionEnergy(@Nullable Integer meterStop, @Nullable Integer start, @Nullable Double externalStart) {
        if (externalStart != null) {
            Double externalStop = isLinked(CHANNEL_EXTERNAL_ENERGY) ? externalEnergyWh : null;
            // A meter that was reset or replaced mid-session runs backwards.
            return externalStop != null && externalStop >= externalStart
                    ? new QuantityType<>(externalStop - externalStart, Units.WATT_HOUR)
                    : UnDefType.UNDEF;
        }
        return meterStop != null && start != null ? new QuantityType<>(meterStop - start, Units.WATT_HOUR)
                : UnDefType.UNDEF;
    }

    /** A plain number from an item without a unit is taken as kWh, the unit meters count in. */
    static @Nullable Double toWattHours(Command command) {
        if (command instanceof QuantityType<?> quantity) {
            QuantityType<?> wattHours = quantity.toUnit(Units.WATT_HOUR);
            return wattHours != null ? wattHours.doubleValue() : null;
        }
        if (command instanceof DecimalType number) {
            return number.doubleValue() * 1000;
        }
        return null;
    }

    /** With the transaction gone, a re-send lands as the TxDefaultProfile the next transaction starts under. */
    private void carryLimitPastTransaction(int outlet) {
        boolean held;
        synchronized (lock) {
            if (outlet != outletGeneration) {
                return;
            }
            held = limitHeldByTxProfile;
            limitHeldByTxProfile = false;
        }
        if (startLimit >= 0) {
            startAgainAtStartLimit(outlet);
        } else if (held) {
            applyLimit(outlet);
        }
    }

    /** With a start limit set, every charge begins at it with pause off, whatever the last one ended on. */
    private void startAgainAtStartLimit(int outlet) {
        if (record(outlet, () -> {
            paused = false;
            currentLimitAmps = startLimit;
            powerLimitWatts = Double.NaN;
        })) {
            applyLimit(outlet);
        }
    }

    private void armStuckWatchdog(ChargePointStatus status, int outlet) {
        // Opt-in: auto-unlocking a normal Preparing/Finishing is a physical side effect.
        if (!stuckStateRecovery) {
            return;
        }
        synchronized (lock) {
            if (outlet != outletGeneration) {
                return;
            }
            cancel(stuckTask);
            stuckTask = null;
            if (TRANSIENT.contains(status)) {
                stuckTask = scheduler.schedule(() -> onStuck(status, outlet), STUCK_STATE_SECONDS, TimeUnit.SECONDS);
            }
        }
    }

    private void onStuck(ChargePointStatus status, int outlet) {
        UnlockConnectorRequest request;
        OcppChargePointHandler cp;
        synchronized (lock) {
            if (outlet != outletGeneration) {
                return;
            }
            request = new UnlockConnectorRequest(connectorId);
            cp = chargePoint;
        }
        logger.warn("Connector {} stuck in {} for over {}s; sending UnlockConnector", request.getConnectorId(), status,
                STUCK_STATE_SECONDS);
        dispatch(cp, request, "UnlockConnector[stuck-recovery]", () -> outlet == outletGeneration);
    }

    private static void cancel(@Nullable ScheduledFuture<?> task) {
        if (task != null) {
            task.cancel(false);
        }
    }

    private record ForgottenTransaction(int transactionId, @Nullable Integer meterStart,
            @Nullable Double externalStart) {
    }
}

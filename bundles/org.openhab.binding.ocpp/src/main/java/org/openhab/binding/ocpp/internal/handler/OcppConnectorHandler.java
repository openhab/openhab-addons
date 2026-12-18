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

import java.time.ZonedDateTime;
import java.util.Arrays;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledExecutorService;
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
import eu.chargetime.ocpp.model.core.RemoteStartTransactionRequest;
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

    static final long NOT_SERVING = -1;
    // Passed by user commands, which belong to the Thing whichever run is serving it when they go out.
    private static final long CURRENT_RUN = -2;

    private final Logger logger = LoggerFactory.getLogger(OcppConnectorHandler.class);
    private final MeterValueMapper meterValues = new MeterValueMapper();

    private volatile int connectorId = 1;
    private volatile boolean forceTxDefaultProfile;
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
    private volatile @Nullable Integer transactionId;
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

    // Dedicated lock: the base class synchronizes on the handler monitor.
    private final Object lock = new Object();
    private final Map<String, State> published = new ConcurrentHashMap<>();
    private volatile long lifecycle;
    // Set between dispose() and the next initialize(), so nothing routed then lands in either run.
    private volatile boolean disposed;
    // The last transaction a stop closed, so a recovery that read the store before its release does not reopen it.
    private volatile @Nullable Integer closedTransaction;

    private double pendingLimitAmps;
    private long lastProfileSentAt;
    private long profileGeneration;
    private long lastPublishedGeneration;
    private @Nullable ScheduledFuture<?> pendingFlush;
    private @Nullable ScheduledFuture<?> pollTask;
    private @Nullable ScheduledFuture<?> stuckTask;
    private volatile @Nullable ScheduledFuture<?> remoteStartRetryTask;
    private @Nullable ScheduledFuture<?> profileRetryTask;
    private int profileRetries;
    long profileRetryMillis = TimeUnit.SECONDS.toMillis(30);
    ScheduledExecutorService stuckScheduler = scheduler;
    // A start answered after a stop, or after a newer start, must not schedule another attempt.
    private final AtomicInteger remoteStartRun = new AtomicInteger();
    private volatile @Nullable CompletableFuture<eu.chargetime.ocpp.model.Confirmation> pendingPoll;

    /** Everything a profile goes out with is taken under the lock, so a re-initialise cannot redirect it. */
    private record ProfileClaim(long lifecycle, long generation, int connectorId, @Nullable Integer transactionId,
            boolean forceTxDefault, ChargingRateUnitType wireUnit, double wireValue, double limitAmps,
            double limitWatts, boolean powerSourced, @Nullable Integer numberPhases, boolean paused) {

        /** A TxProfile lapses with its transaction; anything else lands in the charger's persistent default. */
        boolean persists() {
            return forceTxDefault || transactionId == null;
        }

        ProfileClaim withoutPhases() {
            return new ProfileClaim(lifecycle, generation, connectorId, transactionId, forceTxDefault, wireUnit,
                    wireValue, limitAmps, limitWatts, powerSourced, null, paused);
        }
    }

    public OcppConnectorHandler(Thing thing) {
        super(thing);
    }

    @Override
    public void initialize() {
        OcppConnectorConfiguration config = getConfigAs(OcppConnectorConfiguration.class);
        OcppChargePointHandler parent = chargePointHandler();
        long run;
        boolean hadTransaction;
        synchronized (published) {
            synchronized (lock) {
                run = ++lifecycle;
                disposed = false;
                connectorId = config.connectorId;
                forceTxDefaultProfile = config.forceTxDefaultProfile;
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
                // thingUpdated() is dispose() then initialize() on this same instance, so a transaction of the old
                // connectorId would otherwise stay open here to be the one a stop or a TxProfile names; the store
                // says which one this connector has.
                hadTransaction = transactionId != null;
                transactionId = null;
                meterStart = null;
                externalStartWh = null;
                forgotten = null;
                closedTransaction = null;
                limitHeldByTxProfile = false;
                cancel(pendingFlush);
                cancel(profileRetryTask);
                pendingFlush = null;
                profileRetryTask = null;
                chargePoint = parent;
            }
            published.clear();
            if (hadTransaction) {
                publish(run, CHANNEL_TRANSACTION_ID, UnDefType.UNDEF);
            }
        }
        if (parent == null) {
            updateStatus(ThingStatusDetail.BRIDGE_OFFLINE);
            return;
        }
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
        recoverTransaction(parent, run);
        startPolling();
        if (parent.isReady()) {
            requestStatus();
            onChargePointReady();
        }
    }

    private void recoverTransaction(OcppChargePointHandler parent, long run) {
        Integer open = parent.recoverTransactionId(connectorId);
        if (open == null) {
            return;
        }
        Integer start = parent.recoverMeterStart(open);
        Double externalStart = parent.recoverExternalStart(open);
        boolean recovered = inRun(run, () -> {
            // A start routed here since registerConnector is newer than what the store held when it was read, and
            // a stop routed meanwhile closed what it held.
            if (transactionId != null || open.equals(closedTransaction)) {
                return false;
            }
            transactionId = open;
            if (start != null) {
                meterStart = start;
                publish(run, CHANNEL_METER_START, new QuantityType<>(start, Units.WATT_HOUR));
            }
            externalStartWh = externalStart;
            publish(run, CHANNEL_TRANSACTION_ID, new DecimalType(open));
            return true;
        });
        if (recovered) {
            logger.debug("Recovered open transaction {} on connector {} after restart", open, connectorId);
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
                this.chargePoint = parent;
                if (getThing().getStatus() != ThingStatus.ONLINE) {
                    updateStatus(ThingStatus.UNKNOWN);
                }
                parent.registerConnector(connectorId, this);
                startPolling();
            }
        } else {
            cancel(pollTask);
            pollTask = null;
            synchronized (lock) {
                cancel(stuckTask);
                if (pendingFlush != null) {
                    limitDeferred = true;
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
        synchronized (published) {
            synchronized (lock) {
                // First, so nothing still running for this run can schedule or settle after the cancels below.
                lifecycle++;
                disposed = true;
                cancel(stuckTask);
                cancel(pendingFlush);
                cancel(profileRetryTask);
                stuckTask = null;
                pendingFlush = null;
                profileRetryTask = null;
            }
            published.clear();
            CompletableFuture<?> poll = pendingPoll;
            if (poll != null) {
                poll.cancel(false);
            }
            pendingPoll = null;
        }
        cancel(pollTask);
        pollTask = null;
        abandonRemoteStart();
        OcppChargePointHandler parent = chargePoint;
        if (parent != null) {
            parent.unregisterConnector(connectorId, this);
        }
        chargePoint = null;
    }

    /**
     * @return the current run if this handler still serves {@code connectorId}, else {@link #NOT_SERVING}; a
     *         message is applied only under the run this returns when it is delivered, so one for a connector the
     *         Thing no longer serves is dropped while a re-initialise on the same connector still gets it
     */
    long runServing(int connectorId) {
        synchronized (published) {
            return !disposed && this.connectorId == connectorId ? lifecycle : NOT_SERVING;
        }
    }

    /** Runs {@code action} under the cache lock only while {@code run} is current, so a re-initialise waits for it. */
    private boolean inRun(long run, BooleanSupplier action) {
        synchronized (published) {
            return run == lifecycle && action.getAsBoolean();
        }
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
            synchronized (published) {
                State last = published.get(channelUID.getId());
                if (last != null) {
                    updateState(channelUID, last);
                }
            }
            return;
        }
        long started = lifecycle;
        switch (channelUID.getId()) {
            case CHANNEL_CHARGE_LIMIT:
                Double limit = toAmps(command);
                if (limit != null) {
                    currentLimitAmps = Math.max(0, limit);
                    // Last command wins: a once-set power-limit must not shadow every later amps command.
                    powerLimitWatts = Double.NaN;
                    if (!paused) {
                        applyLimit(CURRENT_RUN);
                    }
                }
                break;
            case CHANNEL_POWER_LIMIT:
                Double powerWatts = toWatts(command);
                if (powerWatts != null) {
                    powerLimitWatts = Math.max(0, powerWatts);
                    if (!paused) {
                        applyLimit(CURRENT_RUN);
                    }
                }
                break;
            case CHANNEL_NUMBER_PHASES:
                Integer phaseCount = toPhaseCount(command);
                if (phaseCount != null) {
                    numberPhasesRequested = phaseCount;
                    if (!paused) {
                        applyLimit(CURRENT_RUN);
                    }
                }
                break;
            case CHANNEL_PAUSE:
                if (command instanceof OnOffType onOff && !smartChargingUnsupported()) {
                    // A pause recorded but never sent would gate every later limit, and only pause OFF clears it.
                    paused = onOff == OnOffType.ON;
                    applyLimit(CURRENT_RUN);
                }
                break;
            case CHANNEL_CHARGING:
                if (command instanceof OnOffType onOff) {
                    if (onOff == OnOffType.ON) {
                        remoteStart();
                    } else {
                        remoteStop();
                    }
                }
                break;
            case CHANNEL_AVAILABILITY:
                if (command instanceof OnOffType onOff) {
                    changeAvailability(onOff == OnOffType.ON);
                }
                break;
            case CHANNEL_CLEAR_LIMIT:
                if (command == OnOffType.ON) {
                    currentLimitAmps = Double.NaN;
                    powerLimitWatts = Double.NaN;
                    if (!paused) {
                        applyLimit(CURRENT_RUN);
                    }
                    publish(started, CHANNEL_CLEAR_LIMIT, OnOffType.OFF);
                }
                break;
            case CHANNEL_UNLOCK:
                if (command == OnOffType.ON) {
                    dispatchIfReady(new UnlockConnectorRequest(connectorId), "UnlockConnector");
                    publish(started, CHANNEL_UNLOCK, OnOffType.OFF);
                }
                break;
            case CHANNEL_HARDWARE_MAX_CURRENT:
                changeHardwareMaxCurrent(command);
                break;
            case CHANNEL_EXTERNAL_ENERGY:
                Double wattHours = toWattHours(command);
                if (wattHours != null) {
                    externalEnergyWh = wattHours;
                }
                break;
            default:
                break;
        }
    }

    private void applyLimit(long run) {
        if (smartChargingUnsupported()) {
            return;
        }
        if (isReadyToSend()) {
            coalesceProfile(run, paused ? 0.0 : currentLimitAmps);
        } else {
            synchronized (lock) {
                if (run == CURRENT_RUN || run == lifecycle) {
                    limitDeferred = true;
                }
            }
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

    /** Called under the cache lock for a current run. */
    private boolean observeSmartChargingUnsupported(long started) {
        synchronized (lock) {
            if (smartChargingObservedUnsupported) {
                return false;
            }
            smartChargingObservedUnsupported = true;
            // Outranks every profile still in flight, so a late Accepted cannot publish over the UNDEF below.
            lastPublishedGeneration = profileGeneration;
            paused = false;
        }
        publish(started, CHANNEL_CHARGE_LIMIT, UnDefType.UNDEF);
        publish(started, CHANNEL_POWER_LIMIT, UnDefType.UNDEF);
        publish(started, CHANNEL_NUMBER_PHASES, UnDefType.UNDEF);
        publish(started, CHANNEL_PAUSE, UnDefType.UNDEF);
        return true;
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
        long run = lifecycle;
        ChargingRateUnitType unit = lastWireUnit;
        OcppChargePointHandler cp = chargePoint;
        if (unit == null || cp == null) {
            return;
        }
        ChargerCapabilities caps = cp.getCapabilities();
        Optional<Boolean> allowed = unit == ChargingRateUnitType.W ? caps.allowsPowerUnit() : caps.allowsCurrentUnit();
        if (Boolean.FALSE.equals(allowed.orElse(null))) {
            applyLimit(run);
        }
    }

    public void onChargePointReady() {
        long run = lifecycle;
        boolean send = inRun(run, () -> {
            synchronized (lock) {
                profileRetries = 0;
            }
            boolean due = limitDeferred;
            limitDeferred = false;
            if (startLimit >= 0 && transactionId == null && !paused && Double.isNaN(currentLimitAmps)
                    && Double.isNaN(powerLimitWatts)) {
                // Nothing of this run's own yet, so the charger starts out where every charge is meant to.
                restartAtStartLimit();
                due = true;
            }
            return due;
        });
        if (send) {
            applyLimit(run);
        }
        dropRememberedStop(run);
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
    private void dropRememberedStop(long run) {
        if (!isReadyToSend() || smartChargingUnsupported()) {
            return;
        }
        AtomicInteger target = new AtomicInteger();
        boolean due = inRun(run, () -> {
            if (!rememberedStopUnchecked) {
                return false;
            }
            rememberedStopUnchecked = false;
            target.set(connectorId);
            // With an intent of this run's own, sending it already overwrote whatever was there.
            return !(paused || !Double.isNaN(currentLimitAmps) || !Double.isNaN(powerLimitWatts));
        });
        if (!due || !isRememberedStop()) {
            return;
        }
        dispatch(ChargingProfileBuilder.clearDefaultLimit(target.get()), "ClearChargingProfile[remembered-stop]")
                .whenComplete((confirmation, ex) -> {
                    boolean released = ex == null && isCleared(confirmation);
                    inRun(run, () -> {
                        if (released) {
                            // Items restored from persistence may still say paused; a rule that only writes on
                            // change would then never send the pause it still wants.
                            publish(run, CHANNEL_CHARGE_LIMIT, UnDefType.UNDEF);
                            publish(run, CHANNEL_POWER_LIMIT, UnDefType.UNDEF);
                            publish(run, CHANNEL_PAUSE, OnOffType.OFF);
                        } else if (ex != null) {
                            // Worth another attempt on the next reconnect: until it lands the stop still binds.
                            rememberedStopUnchecked = true;
                        }
                        if (released) {
                            logger.info("Connector {} released a 0 A charging profile left by an earlier run; "
                                    + "it would have suspended every charge", target.get());
                            rememberPersistedStop(false);
                        }
                        return true;
                    });
                });
    }

    private boolean isRememberedStop() {
        return Boolean.parseBoolean(getThing().getProperties().get(PROPERTY_PERSISTED_STOP));
    }

    /**
     * Only whether a stop is persisted is worth remembering, not the value: a property update goes through
     * the Thing registry, and on a connector that always writes the default profile every solar ramp step
     * would too. A stop arrives and leaves rarely, so only the transition is written.
     */
    private void rememberPersistedStop(boolean stop) {
        if (isRememberedStop() != stop) {
            updateProperty(PROPERTY_PERSISTED_STOP, stop ? "true" : null);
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

    private void coalesceProfile(long run, double amps) {
        ProfileClaim claim = null;
        synchronized (lock) {
            if (run != CURRENT_RUN && run != lifecycle) {
                return;
            }
            long owner = lifecycle;
            pendingLimitAmps = amps;
            long elapsed = System.currentTimeMillis() - lastProfileSentAt;
            if (profileMinIntervalMs <= 0 || elapsed >= profileMinIntervalMs) {
                claim = claimSend();
            } else if (pendingFlush == null) {
                AtomicReference<@Nullable ScheduledFuture<?>> self = new AtomicReference<>();
                ScheduledFuture<?> flush = scheduler.schedule(() -> flushProfile(owner, self.get()),
                        profileMinIntervalMs - elapsed, TimeUnit.MILLISECONDS);
                self.set(flush);
                pendingFlush = flush;
            }
        }
        if (claim != null) {
            sendProfile(claim);
        }
    }

    private void flushProfile(long run, @Nullable ScheduledFuture<?> self) {
        ProfileClaim claim;
        synchronized (lock) {
            if (run != lifecycle) {
                if (Objects.equals(pendingFlush, self)) {
                    pendingFlush = null;
                }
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
        if (transactionId != null && !forceTxDefaultProfile) {
            limitHeldByTxProfile = true;
        }
        return new ProfileClaim(lifecycle, profileGeneration, connectorId, transactionId, forceTxDefaultProfile,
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
        // A 0 A profile suspends the EVSE, so 'no cap' must clear the profile.
        if (!claim.paused() && Double.isNaN(claim.wireValue())) {
            clearProfile(claim);
        } else {
            setProfile(claim);
        }
    }

    private void setProfile(ProfileClaim claim) {
        boolean persists = claim.persists();
        dispatch(ChargingProfileBuilder.limit(claim.connectorId(), claim.wireUnit(), claim.wireValue(),
                claim.numberPhases(), claim.forceTxDefault(), claim.transactionId()), "SetChargingProfile")
                .whenComplete((confirmation, ex) -> {
                    if (ex == null && confirmation instanceof SetChargingProfileConfirmation profile
                            && profile.getStatus() == ChargingProfileStatus.Accepted) {
                        if (!inRun(claim.lifecycle(), () -> landAccepted(claim, persists))) {
                            logger.debug("Stale SetChargingProfile confirmation on connector {} ignored", connectorId);
                        }
                    } else if (!inRun(claim.lifecycle(), () -> isCurrent(claim))) {
                        logger.debug("Stale SetChargingProfile answer on connector {} ignored", connectorId);
                    } else if (smartChargingRefusal(confirmation, ex) instanceof String refusal) {
                        Integer phaseCount = claim.numberPhases();
                        if (phaseCount != null && phaseCount != DEFAULT_PHASES) {
                            resendWithDefaultPhases(claim);
                        } else if (persists && claim.wireUnit() == ChargingRateUnitType.A) {
                            if (inRun(claim.lifecycle(),
                                    () -> isCurrent(claim) && observeSmartChargingUnsupported(claim.lifecycle()))) {
                                warnSmartChargingOff("answered " + refusal + " to a charging profile and gets no "
                                        + "more until it reboots or its configuration is edited");
                            }
                        } else {
                            logger.debug("SetChargingProfile on connector {} refused: {}", connectorId, refusal);
                        }
                    } else if (ex == null) {
                        logger.debug("SetChargingProfile on connector {} not accepted: {}", connectorId, confirmation);
                    } else {
                        inRun(claim.lifecycle(), () -> deferAndRetry(claim));
                    }
                });
    }

    private void resendWithDefaultPhases(ProfileClaim claim) {
        synchronized (lock) {
            if (claim.lifecycle() != lifecycle || claim.generation() != profileGeneration) {
                return;
            }
        }
        sendProfile(claim.withoutPhases());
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
    private void retryProfileLater(long run) {
        synchronized (lock) {
            if (run != lifecycle || profileRetries >= PROFILE_RETRY_LIMIT || profileRetryTask != null) {
                return;
            }
            profileRetries++;
            AtomicReference<@Nullable ScheduledFuture<?>> self = new AtomicReference<>();
            ScheduledFuture<?> retry = scheduler.schedule(() -> {
                synchronized (lock) {
                    // Whatever its run, or a retry that outlived it would hold off every later one.
                    if (Objects.equals(profileRetryTask, self.get())) {
                        profileRetryTask = null;
                    }
                }
                boolean due = inRun(run, () -> {
                    if (!limitDeferred || !isReadyToSend()) {
                        return false;
                    }
                    limitDeferred = false;
                    return true;
                });
                if (due) {
                    applyLimit(run);
                }
            }, profileRetryMillis, TimeUnit.MILLISECONDS);
            self.set(retry);
            profileRetryTask = retry;
        }
    }

    /** Settles an accepted profile; the caller holds the cache lock and has checked the run. */
    private boolean landAccepted(ProfileClaim claim, boolean persists) {
        if (!claimPublication(claim)) {
            return false;
        }
        profileLanded();
        publishAcceptedLimit(claim);
        if (persists) {
            rememberPersistedStop(claim.wireValue() == 0);
        }
        return true;
    }

    private boolean deferAndRetry(ProfileClaim claim) {
        if (!isCurrent(claim)) {
            return false;
        }
        limitDeferred = true;
        retryProfileLater(claim.lifecycle());
        return true;
    }

    private void profileLanded() {
        limitDeferred = false;
        synchronized (lock) {
            profileRetries = 0;
            cancel(profileRetryTask);
            profileRetryTask = null;
        }
    }

    private void publishAcceptedLimit(ProfileClaim claim) {
        if (claim.powerSourced()) {
            publish(claim.lifecycle(), CHANNEL_POWER_LIMIT, new QuantityType<>(claim.limitWatts(), Units.WATT));
        } else {
            publish(claim.lifecycle(), CHANNEL_CHARGE_LIMIT, Double.isNaN(claim.limitAmps()) ? UnDefType.UNDEF
                    : new QuantityType<>(claim.limitAmps(), Units.AMPERE));
        }
        Integer phaseCount = claim.numberPhases();
        if (phaseCount != null) {
            publish(claim.lifecycle(), CHANNEL_NUMBER_PHASES, new DecimalType(phaseCount));
        }
        publish(claim.lifecycle(), CHANNEL_PAUSE, OnOffType.from(claim.paused()));
    }

    private void clearProfile(ProfileClaim claim) {
        dispatch(ChargingProfileBuilder.clearLimit(claim.connectorId()), "ClearChargingProfile")
                .whenComplete((confirmation, ex) -> {
                    if (ex == null && isCleared(confirmation)) {
                        if (!inRun(claim.lifecycle(), () -> landCleared(claim))) {
                            logger.debug("Stale ClearChargingProfile confirmation on connector {} ignored",
                                    connectorId);
                        }
                    } else if (ex == null) {
                        logger.debug("ClearChargingProfile on connector {} not accepted: {}", connectorId,
                                confirmation);
                    } else {
                        inRun(claim.lifecycle(), () -> deferAndRetry(claim));
                    }
                });
    }

    private boolean landCleared(ProfileClaim claim) {
        if (!claimPublication(claim)) {
            return false;
        }
        profileLanded();
        publish(claim.lifecycle(), CHANNEL_CHARGE_LIMIT, UnDefType.UNDEF);
        publish(claim.lifecycle(), CHANNEL_POWER_LIMIT, UnDefType.UNDEF);
        publish(claim.lifecycle(), CHANNEL_PAUSE, OnOffType.OFF);
        rememberPersistedStop(false);
        return true;
    }

    private void remoteStart() {
        if (!isReadyToSend()) {
            logger.debug("RemoteStart on connector {} skipped — charge point not ready", connectorId);
            return;
        }
        attemptRemoteStart(abandonRemoteStart(), remoteStartRetries);
    }

    /** @return the run a new start attempt belongs to */
    private int abandonRemoteStart() {
        cancel(remoteStartRetryTask);
        remoteStartRetryTask = null;
        return remoteStartRun.incrementAndGet();
    }

    private void attemptRemoteStart(int run, int remaining) {
        RemoteStartTransactionRequest request = new RemoteStartTransactionRequest(remoteStartTag);
        request.setConnectorId(connectorId);
        dispatch(request, "RemoteStart").whenComplete((confirmation, ex) -> {
            if (ex == null || remaining <= 0 || run != remoteStartRun.get() || transactionId != null
                    || !isReadyToSend()) {
                return;
            }
            logger.debug("RemoteStart on connector {} did not answer; retrying ({} attempt(s) left)", connectorId,
                    remaining);
            remoteStartRetryTask = scheduler.schedule(() -> {
                if (run == remoteStartRun.get() && transactionId == null && isReadyToSend()) {
                    attemptRemoteStart(run, remaining - 1);
                }
            }, REMOTE_START_RETRY_DELAY_SECONDS, TimeUnit.SECONDS);
        });
    }

    private void remoteStop() {
        abandonRemoteStart();
        Integer transaction = transactionId;
        if (transaction == null) {
            logger.debug("No active transaction to stop on connector {}", connectorId);
            return;
        }
        dispatchIfReady(new RemoteStopTransactionRequest(transaction), "RemoteStop");
    }

    private void changeAvailability(boolean operative) {
        if (!isReadyToSend()) {
            logger.debug("ChangeAvailability on connector {} skipped — charge point not ready", connectorId);
            return;
        }
        AvailabilityType type = operative ? AvailabilityType.Operative : AvailabilityType.Inoperative;
        long started = lifecycle;
        dispatch(new ChangeAvailabilityRequest(connectorId, type), "ChangeAvailability")
                .whenComplete((confirmation, ex) -> {
                    if (ex == null && confirmation instanceof ChangeAvailabilityConfirmation change
                            && change.getStatus() == AvailabilityStatus.Accepted) {
                        publish(started, CHANNEL_AVAILABILITY, OnOffType.from(operative));
                    }
                });
    }

    private void changeHardwareMaxCurrent(Command command) {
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
        long started = lifecycle;
        dispatch(new ChangeConfigurationRequest(hardwareMaxCurrentKey, Integer.toString(rounded)),
                "ChangeConfiguration[hardwareMax]").whenComplete((confirmation, ex) -> {
                    if (ex == null && confirmation instanceof ChangeConfigurationConfirmation change
                            && change.getStatus() == ConfigurationStatus.Accepted) {
                        publish(started, CHANNEL_HARDWARE_MAX_CURRENT, new QuantityType<>(rounded, Units.AMPERE));
                    }
                });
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
        long started = lifecycle;
        CompletableFuture<eu.chargetime.ocpp.model.Confirmation> poll = dispatch(request, "TriggerMessage[MeterValues]")
                .toCompletableFuture();
        synchronized (published) {
            if (started == lifecycle) {
                pendingPoll = poll;
            }
        }
    }

    public void requestStatus() {
        sendStatusRequest(false);
    }

    public void requestStatusNow() {
        sendStatusRequest(true);
    }

    private void sendStatusRequest(boolean bypassReadiness) {
        OcppChargePointHandler cp = chargePoint;
        if (cp == null) {
            return;
        }
        TriggerMessageRequest request = new TriggerMessageRequest(TriggerMessageRequestType.StatusNotification);
        request.setConnectorId(connectorId);
        CompletionStage<eu.chargetime.ocpp.model.Confirmation> result = bypassReadiness ? cp.sendNow(request)
                : cp.send(request);
        result.whenComplete((confirmation, ex) -> {
            if (ex != null) {
                logger.debug("TriggerMessage[StatusNotification] on connector {} failed: {}", connectorId,
                        ex.toString());
            }
        });
    }

    private void dispatchIfReady(eu.chargetime.ocpp.model.Request request, String name) {
        if (isReadyToSend()) {
            dispatch(request, name);
        } else {
            logger.debug("{} on connector {} skipped — charge point not ready", name, connectorId);
        }
    }

    private CompletionStage<eu.chargetime.ocpp.model.Confirmation> dispatch(eu.chargetime.ocpp.model.Request request,
            String name) {
        OcppChargePointHandler cp = chargePoint;
        if (cp == null) {
            logger.debug("Cannot send {} — connector {} has no charge point", name, connectorId);
            return CompletableFuture.failedFuture(new IllegalStateException("no charge point"));
        }
        return cp.send(request).whenComplete((confirmation, ex) -> {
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

    /** Applied under the run serving {@code connectorId} when it arrives, or dropped if none does. */
    public void onStatusNotification(int connectorId, StatusNotificationRequest request) {
        long started;
        boolean resend;
        synchronized (published) {
            started = runServing(connectorId);
            if (started == NOT_SERVING) {
                return;
            }
            resend = applyStatus(started, request.getStatus());
            if (started == lifecycle) {
                updateStatus(ThingStatus.ONLINE);
            }
        }
        if (resend) {
            applyLimit(started);
        }
    }

    private boolean applyStatus(long started, @Nullable ChargePointStatus status) {
        if (status == null) {
            return false;
        }
        publish(started, CHANNEL_STATUS, new StringType(status.name()));
        publish(started, CHANNEL_CABLE_CONNECTED, OnOffType.from(CABLE_PRESENT.contains(status)));
        // Faulted is a fault, not an availability/charging state.
        if (status == ChargePointStatus.Unavailable) {
            publish(started, CHANNEL_AVAILABILITY, OnOffType.OFF);
        } else if (status != ChargePointStatus.Faulted) {
            publish(started, CHANNEL_AVAILABILITY, OnOffType.ON);
        }
        if (status != ChargePointStatus.Faulted) {
            publish(started, CHANNEL_CHARGING, OnOffType.from(CHARGING_ACTIVE.contains(status)));
        }
        boolean resend = status == ChargePointStatus.Available && forgetOpenTransaction(started);
        armStuckWatchdog(started, status);
        return resend;
    }

    /** Applied under the run serving {@code connectorId} when it arrives, or dropped if none does. */
    public void onMeterValues(int connectorId, MeterValuesRequest request) {
        Map<String, State> states = meterValues.toStates(request);
        synchronized (published) {
            long started = runServing(connectorId);
            if (started != NOT_SERVING) {
                applyMeterValues(started, request, states);
            }
        }
    }

    private void applyMeterValues(long started, MeterValuesRequest request, Map<String, State> states) {
        ensureDynamicChannels(states.keySet());
        states.forEach((channelId, state) -> publish(started, channelId, state));
        MeterValue[] meterValues = request.getMeterValue();
        if (meterValues != null && meterValues.length > 0) {
            Arrays.stream(meterValues).map(MeterValue::getTimestamp).filter(Objects::nonNull)
                    .max(Comparator.naturalOrder())
                    .ifPresent(timestamp -> publish(started, CHANNEL_TIMESTAMP, new DateTimeType(timestamp)));
        }
        if (started == lifecycle && getThing().getStatus() != ThingStatus.ONLINE) {
            updateStatus(ThingStatus.ONLINE);
        }
        logger.trace("Connector {} applied {} metering states", connectorId, states.size());
    }

    @Override
    protected void updateState(ChannelUID channelUID, State state) {
        synchronized (published) {
            published.put(channelUID.getId(), state);
            super.updateState(channelUID, state);
        }
    }

    private void publish(long started, String channelId, State state) {
        synchronized (published) {
            if (started == lifecycle) {
                updateState(channelId, state);
            }
        }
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

    public void onTransactionStarted(int connectorId, StartTransactionRequest request, int transactionId) {
        Integer meterStart = request.getMeterStart();
        // Without a reading at the start the session falls back to the charger's own register.
        Double external = isLinked(CHANNEL_EXTERNAL_ENERGY) ? externalEnergyWh : null;
        synchronized (published) {
            long started = runServing(connectorId);
            if (started == NOT_SERVING) {
                return;
            }
            abandonRemoteStart();
            this.transactionId = transactionId;
            if (meterStart != null) {
                this.meterStart = meterStart;
            }
            externalStartWh = external;
            OcppChargePointHandler cp = chargePoint;
            if (external != null && cp != null) {
                cp.rememberExternalStart(transactionId, external);
            }
            publish(started, CHANNEL_TRANSACTION_ID, new DecimalType(transactionId));
            String idTag = request.getIdTag();
            if (idTag != null) {
                publish(started, CHANNEL_ID_TAG, new StringType(idTag));
            }
            if (meterStart != null) {
                publish(started, CHANNEL_METER_START, new QuantityType<>(meterStart, Units.WATT_HOUR));
            }
            ZonedDateTime timestamp = request.getTimestamp();
            if (timestamp != null) {
                publish(started, CHANNEL_TIMESTAMP_START, new DateTimeType(timestamp));
            }
        }
    }

    public void onTransactionStopped(int connectorId, StopTransactionRequest request) {
        Integer meterStop = request.getMeterStop();
        Integer stopped = request.getTransactionId();
        long started;
        boolean resend;
        synchronized (published) {
            started = runServing(connectorId);
            if (started == NOT_SERVING) {
                return;
            }
            closedTransaction = stopped;
            ForgottenTransaction late = forgotten;
            if (late != null && stopped != null && late.transactionId() == stopped) {
                forgotten = null;
                if (meterStop != null) {
                    publish(started, CHANNEL_METER_STOP, new QuantityType<>(meterStop, Units.WATT_HOUR));
                }
                if (transactionId == null) {
                    publish(started, CHANNEL_SESSION_ENERGY,
                            sessionEnergy(meterStop, late.meterStart(), late.externalStart()));
                }
                publishStopTimestamp(started, request);
                return;
            }
            Integer start = meterStart;
            if (meterStop != null) {
                publish(started, CHANNEL_METER_STOP, new QuantityType<>(meterStop, Units.WATT_HOUR));
            }
            publish(started, CHANNEL_SESSION_ENERGY, sessionEnergy(meterStop, start, externalStartWh));
            meterStart = null;
            externalStartWh = null;
            publishStopTimestamp(started, request);
            this.transactionId = null;
            publish(started, CHANNEL_TRANSACTION_ID, UnDefType.UNDEF);
            resend = carryLimitPastTransaction();
        }
        if (resend) {
            applyLimit(started);
        }
    }

    /** Available means no transaction is running, so one still open here never had its StopTransaction. */
    /** Called under the cache lock; @return whether the limit has to go out again. */
    private boolean forgetOpenTransaction(long started) {
        synchronized (published) {
            Integer stale = transactionId;
            if (started != lifecycle || stale == null) {
                return false;
            }
            forgotten = new ForgottenTransaction(stale, meterStart, externalStartWh);
            transactionId = null;
            meterStart = null;
            externalStartWh = null;
            publish(started, CHANNEL_TRANSACTION_ID, UnDefType.UNDEF);
            OcppChargePointHandler cp = chargePoint;
            if (cp != null) {
                cp.transactionCompleted(stale);
            }
            return carryLimitPastTransaction();
        }
    }

    private void publishStopTimestamp(long started, StopTransactionRequest request) {
        ZonedDateTime timestamp = request.getTimestamp();
        if (timestamp != null) {
            publish(started, CHANNEL_TIMESTAMP_STOP, new DateTimeType(timestamp));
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

    /**
     * With the transaction gone, a re-send lands as the TxDefaultProfile the next transaction starts under. Called
     * under the cache lock for a current run.
     *
     * @return whether the limit has to go out again
     */
    private boolean carryLimitPastTransaction() {
        if (startLimit >= 0) {
            limitHeldByTxProfile = false;
            restartAtStartLimit();
            return true;
        }
        boolean held = limitHeldByTxProfile;
        limitHeldByTxProfile = false;
        return held;
    }

    /** With a start limit set, every charge begins at it with pause off, whatever the last one ended on. */
    private void restartAtStartLimit() {
        paused = false;
        currentLimitAmps = startLimit;
        powerLimitWatts = Double.NaN;
    }

    /** Called under the cache lock for a current run. */
    private void armStuckWatchdog(long run, ChargePointStatus status) {
        // Opt-in: auto-unlocking a normal Preparing/Finishing is a physical side effect.
        if (!stuckStateRecovery) {
            return;
        }
        synchronized (lock) {
            cancel(stuckTask);
            stuckTask = null;
            if (TRANSIENT.contains(status)) {
                stuckTask = stuckScheduler.schedule(() -> onStuck(run, status), STUCK_STATE_SECONDS, TimeUnit.SECONDS);
            }
        }
    }

    private void onStuck(long run, ChargePointStatus status) {
        int stuck;
        synchronized (lock) {
            // A cancel does not stop a task that already started and waits here while the Thing re-initialises.
            if (run != lifecycle) {
                return;
            }
            stuck = connectorId;
        }
        logger.warn("Connector {} stuck in {} for over {}s; sending UnlockConnector", stuck, status,
                STUCK_STATE_SECONDS);
        dispatch(new UnlockConnectorRequest(stuck), "UnlockConnector[stuck-recovery]");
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

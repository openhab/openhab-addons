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
package org.openhab.binding.mercedesme.internal.handler;

import static org.openhab.binding.mercedesme.internal.Constants.*;

import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.LongSupplier;

import javax.measure.Unit;
import javax.measure.quantity.Length;
import javax.measure.quantity.Temperature;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.json.JSONObject;
import org.openhab.binding.mercedesme.internal.Constants;
import org.openhab.binding.mercedesme.internal.MercedesMeCommandOptionProvider;
import org.openhab.binding.mercedesme.internal.MercedesMeStateOptionProvider;
import org.openhab.binding.mercedesme.internal.actions.VehicleActions;
import org.openhab.binding.mercedesme.internal.api.CommandWriteListener;
import org.openhab.binding.mercedesme.internal.config.VehicleConfiguration;
import org.openhab.binding.mercedesme.internal.utils.ChannelStateMap;
import org.openhab.binding.mercedesme.internal.utils.Mapper;
import org.openhab.binding.mercedesme.internal.utils.UOMObserver;
import org.openhab.binding.mercedesme.internal.utils.Utils;
import org.openhab.core.i18n.LocationProvider;
import org.openhab.core.library.types.DateTimeType;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.PointType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.library.unit.ImperialUnits;
import org.openhab.core.library.unit.SIUnits;
import org.openhab.core.library.unit.Units;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.binding.BaseThingHandler;
import org.openhab.core.thing.binding.BridgeHandler;
import org.openhab.core.thing.binding.ThingHandlerService;
import org.openhab.core.types.Command;
import org.openhab.core.types.CommandOption;
import org.openhab.core.types.RefreshType;
import org.openhab.core.types.State;
import org.openhab.core.types.StateOption;
import org.openhab.core.types.UnDefType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.daimler.mbcarkit.proto.Acp.ACP.CommandType;
import com.daimler.mbcarkit.proto.Acp.VehicleAPI.CommandState;
import com.daimler.mbcarkit.proto.Client.ClientMessage;
import com.daimler.mbcarkit.proto.VehicleCommands.AuxheatStart;
import com.daimler.mbcarkit.proto.VehicleCommands.AuxheatStop;
import com.daimler.mbcarkit.proto.VehicleCommands.ChargeProgramConfigure;
import com.daimler.mbcarkit.proto.VehicleCommands.ChargingConfigure;
import com.daimler.mbcarkit.proto.VehicleCommands.CommandRequest;
import com.daimler.mbcarkit.proto.VehicleCommands.DoorsLock;
import com.daimler.mbcarkit.proto.VehicleCommands.DoorsUnlock;
import com.daimler.mbcarkit.proto.VehicleCommands.EngineStart;
import com.daimler.mbcarkit.proto.VehicleCommands.EngineStop;
import com.daimler.mbcarkit.proto.VehicleCommands.SigPosStart;
import com.daimler.mbcarkit.proto.VehicleCommands.SigPosStart.HornType;
import com.daimler.mbcarkit.proto.VehicleCommands.SigPosStart.LightType;
import com.daimler.mbcarkit.proto.VehicleCommands.SigPosStart.SigposType;
import com.daimler.mbcarkit.proto.VehicleCommands.SunroofClose;
import com.daimler.mbcarkit.proto.VehicleCommands.SunroofLift;
import com.daimler.mbcarkit.proto.VehicleCommands.SunroofOpen;
import com.daimler.mbcarkit.proto.VehicleCommands.TemperatureConfigure;
import com.daimler.mbcarkit.proto.VehicleCommands.TemperatureConfigure.TemperaturePoint;
import com.daimler.mbcarkit.proto.VehicleCommands.TemperatureConfigure.TemperaturePoint.Zone;
import com.daimler.mbcarkit.proto.VehicleCommands.WindowsClose;
import com.daimler.mbcarkit.proto.VehicleCommands.WindowsOpen;
import com.daimler.mbcarkit.proto.VehicleCommands.WindowsVentilate;
import com.daimler.mbcarkit.proto.VehicleCommands.ZEVPreconditioningConfigureSeats;
import com.daimler.mbcarkit.proto.VehicleCommands.ZEVPreconditioningStart;
import com.daimler.mbcarkit.proto.VehicleCommands.ZEVPreconditioningStop;
import com.daimler.mbcarkit.proto.VehicleCommands.ZEVPreconditioningType;
import com.daimler.mbcarkit.proto.VehicleEvents;
import com.daimler.mbcarkit.proto.VehicleEvents.ChargeProgram;
import com.daimler.mbcarkit.proto.VehicleEvents.ChargeProgramParameters;
import com.daimler.mbcarkit.proto.VehicleEvents.ChargeProgramsValue;
import com.daimler.mbcarkit.proto.VehicleEvents.TemperaturePointsValue;
import com.daimler.mbcarkit.proto.VehicleEvents.VehicleAttributeStatus;
import com.daimler.mbcarkit.proto.Vehicleapi.AppTwinCommandStatus;
import com.daimler.mbcarkit.proto.Vehicleapi.AppTwinCommandStatusUpdatesByPID;
import com.google.protobuf.BoolValue;
import com.google.protobuf.Int32Value;

/**
 * {@link VehicleHandler} transform data into state updates and handling of vehicle commands
 *
 * @author Bernd Weymann - Initial contribution
 * @author Bernd Weymann - Bugfix https://github.com/openhab/openhab-addons/issues/16932
 * @author Bernd Weymann - Added adblue-channel https://community.openhab.org/t/mercedes-me-binding/136852/239
 * @author Simon Spielmann - Zone temperature channels, whole-vehicle temperature and seat action
 * @author Simon Spielmann - Added setTemperatures action
 * @author Simon Spielmann - Command tracking and result channels
 */
@NonNullByDefault
public class VehicleHandler extends BaseThingHandler {
    private static final int COMMAND_ERROR_MAX_LENGTH = 255;
    private static final Map<Integer, String> ZONE_TEMPERATURE_CHANNELS = Map.of(Zone.frontLeft_VALUE,
            OH_CHANNEL_TEMPERATURE_FRONT_LEFT, Zone.frontRight_VALUE, OH_CHANNEL_TEMPERATURE_FRONT_RIGHT,
            Zone.rearLeft_VALUE, OH_CHANNEL_TEMPERATURE_REAR_LEFT, Zone.rearRight_VALUE,
            OH_CHANNEL_TEMPERATURE_REAR_RIGHT);

    private final Logger logger = LoggerFactory.getLogger(VehicleHandler.class);
    private final LocationProvider locationProvider;
    private final MercedesMeCommandOptionProvider mmcop;
    private final MercedesMeStateOptionProvider mmsop;

    private Map<String, UOMObserver> unitStorage = new HashMap<>();
    private int ignitionState = -1;
    private boolean chargingState = false;
    private int selectedChargeProgram = -1;
    // True once a chargePrograms list was received; false means max-soc must be read/written
    // via the flat maxSoc / ChargingConfigure fallback (e.g. MB-BEV-CLA)
    private boolean hasChargePrograms = false;
    // guards the selected zone and the reported zones: every read and write of both runs under zoneLock, so a
    // command cannot use or select a zone that a full update removed
    private final Object zoneLock = new Object();
    private int activeTemperaturePoint = -1;
    // replaced as a whole by a full update, a partial update adds or changes zones
    private Map<Integer, QuantityType<Temperature>> temperaturePointsStorage = new ConcurrentHashMap<>();
    private JSONObject chargeGroupValueStorage = new JSONObject();
    private Map<String, State> hvacGroupValueStorage = new HashMap<>();
    private String vehicleType = NOT_SET;
    private List<VehicleStatusAttributes> eventQueue = new ArrayList<>();
    private boolean updateRunning = false;

    Map<String, ChannelStateMap> eventStorage = new ConcurrentHashMap<>();
    VehicleConfiguration config = new VehicleConfiguration();
    @Nullable
    AccountHandler accountHandler;
    CommandTracker commandTracker = newCommandTracker(scheduler, System::nanoTime);

    public VehicleHandler(Thing thing, LocationProvider lp, MercedesMeCommandOptionProvider cop,
            MercedesMeStateOptionProvider sop) {
        super(thing);
        vehicleType = thing.getThingTypeUID().getId();
        locationProvider = lp;
        mmcop = cop;
        mmsop = sop;
    }

    @Override
    public void initialize() {
        config = getConfigAs(VehicleConfiguration.class);
        Bridge bridge = getBridge();
        if (bridge != null) {
            updateStatus(ThingStatus.UNKNOWN);
            BridgeHandler handler = bridge.getHandler();
            if (handler instanceof AccountHandler accountHandler) {
                setCommandStateOptions();
                this.accountHandler = accountHandler;
                commandTracker.open();
                accountHandler.registerVin(config.vin, this);
            } else {
                throw new IllegalStateException("BridgeHandler is null");
            }
        } else {
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, STATUS_BRIDGE_MISSING);
        }
    }

    private boolean supports(final String propertyName) {
        String supported = thing.getProperties().get(propertyName);
        return Boolean.TRUE.toString().equals(supported);
    }

    private ClientMessage createCM(CommandRequest cr) {
        return ClientMessage.newBuilder().setCommandRequest(cr).build();
    }

    private CommandTracker newCommandTracker(ScheduledExecutorService timers, LongSupplier nanoTime) {
        return new CommandTracker(timers, nanoTime, () -> Utils.maskVin(config.vin), this, this::publishCommandOutcome);
    }

    /** Replaces the tracker's timers and clock, for VehicleHandlerTest. */
    void setCommandTimers(ScheduledExecutorService timers, LongSupplier nanoTime) {
        commandTracker = newCommandTracker(timers, nanoTime);
    }

    /** Called with the handler monitor held, see {@link CommandTracker}. */
    private void publishCommandOutcome(CommandTracker.Outcome outcome) {
        String errorText = outcome.errorText();
        updateChannel(new ChannelStateMap(OH_CHANNEL_CMD_ERROR, GROUP_COMMAND,
                errorText != null ? StringType.valueOf(errorText) : UnDefType.UNDEF));
        updateChannel(new ChannelStateMap(OH_CHANNEL_CMD_RESULT, GROUP_COMMAND,
                StringType.valueOf(outcome.result().value())));
        String requestId = outcome.requestId();
        if (requestId != null) {
            updateChannel(new ChannelStateMap(OH_CHANNEL_CMD_ID, GROUP_COMMAND, StringType.valueOf(requestId)));
        }
    }

    private static boolean isCommandResultChannel(ChannelUID channelUID) {
        String channel = channelUID.getIdWithoutGroup();
        return GROUP_COMMAND.equals(channelUID.getGroupId()) && (OH_CHANNEL_CMD_RESULT.equals(channel)
                || OH_CHANNEL_CMD_ID.equals(channel) || OH_CHANNEL_CMD_ERROR.equals(channel));
    }

    /** The account a command is sent through, bound to the handler lifecycle in which it was captured. */
    record CommandTarget(AccountHandler account, long lifecycle) {
    }

    /** @return the current account and lifecycle, or null without an account */
    @Nullable
    CommandTarget commandTarget() {
        // lifecycle first: an account read afterwards belongs to this lifecycle or to a later one, which voids it
        long lifecycle = commandTracker.lifecycle();
        AccountHandler localAccountHandler = accountHandler;
        return localAccountHandler != null ? new CommandTarget(localAccountHandler, lifecycle) : null;
    }

    /** @return false if the lifecycle of the target is over, then nothing is sent */
    boolean submitCommand(CommandTarget target, CommandRequest cr) {
        CommandWriteListener listener = commandTracker.record(target.lifecycle(), cr.getRequestId(),
                cr.getCommandCase().name());
        if (listener == null) {
            return false;
        }
        target.account().sendCommand(createCM(cr), listener);
        return true;
    }

    @Override
    public void dispose() {
        AccountHandler localAccountHandler = accountHandler;
        if (localAccountHandler != null) {
            localAccountHandler.unregisterVin(config.vin);
        }
        eventQueue.clear();
        // same monitor as the delivery of results: nothing of the old epoch is published after this block
        synchronized (this) {
            commandTracker.close();
            eventStorage.remove(GROUP_COMMAND + "#" + OH_CHANNEL_CMD_RESULT);
            eventStorage.remove(GROUP_COMMAND + "#" + OH_CHANNEL_CMD_ID);
            eventStorage.remove(GROUP_COMMAND + "#" + OH_CHANNEL_CMD_ERROR);
        }
        super.dispose();
    }

    @Override
    public void handleCommand(ChannelUID channelUID, Command command) {
        /**
         * Commands shall be not that frequent so trace level for identifying problems should be feasible
         */
        logger.trace("Received command {} {} for {}", command.getClass(), command, channelUID);

        if (command instanceof RefreshType) {
            if (isCommandResultChannel(channelUID)) {
                // same monitor as the publication and dispose(), and no write back, so a stale value cannot return
                synchronized (this) {
                    ChannelStateMap tracked = eventStorage.get(channelUID.getId());
                    if (tracked != null) {
                        updateState(channelUID, tracked.getState());
                    }
                }
                return;
            }
            // deliver from event storage. The replay of hvac#zone sets the selected zone, see zoneLock
            synchronized (zoneLock) {
                ChannelStateMap csm = eventStorage.get(channelUID.getId());
                if (csm != null) {
                    updateChannel(csm);
                }
            }
            // ensure unit update
            unitStorage.remove(channelUID.getIdWithoutGroup());
            return;
        }

        CommandTarget target = commandTarget();
        if (target == null) {
            logger.warn("Sending command not possible without active account");
            return;
        }
        var crBuilder = CommandRequest.newBuilder().setVin(config.vin).setRequestId(UUID.randomUUID().toString());
        String group = channelUID.getGroupId();
        String channel = channelUID.getIdWithoutGroup();
        String pin = target.account().config.pin;
        if (group == null) {
            logger.trace("No command {} found for {}", command, channel);
            return;
        }
        switch (group) {
            case GROUP_VEHICLE:
                switch (channel) {
                    case OH_CHANNEL_IGNITION:
                        if (!supports(MB_KEY_COMMAND_ENGINE_START)) {
                            logger.trace("Engine Start/Stop not supported");
                            return;
                        }
                        int commandValue = ((DecimalType) command).intValue();
                        if (commandValue == 4) {
                            if (Constants.NOT_SET.equals(pin)) {
                                logger.trace("Security PIN missing in Account bridge");
                                return;
                            }
                            EngineStart eStart = EngineStart.newBuilder().setPin(pin).build();
                            CommandRequest cr = crBuilder.setEngineStart(eStart).build();
                            submitCommand(target, cr);
                        } else if (commandValue == 0) {
                            EngineStop eStop = EngineStop.newBuilder().build();
                            CommandRequest cr = crBuilder.setEngineStop(eStop).build();
                            submitCommand(target, cr);
                        }
                        break;
                    case OH_CHANNEL_WINDOWS:
                        if (!supports(MB_KEY_COMMAND_WINDOWS_OPEN)) {
                            logger.trace("Windows control not supported");
                            return;
                        }
                        CommandRequest cr;
                        switch (((DecimalType) command).intValue()) {
                            case 0:
                                if (Constants.NOT_SET.equals(pin)) {
                                    logger.trace("Security PIN missing in Account bridge");
                                    return;
                                }
                                WindowsVentilate wv = WindowsVentilate.newBuilder().setPin(pin).build();
                                cr = crBuilder.setWindowsVentilate(wv).build();
                                submitCommand(target, cr);
                                break;
                            case 1:
                                WindowsClose wc = WindowsClose.newBuilder().build();
                                cr = crBuilder.setWindowsClose(wc).build();
                                submitCommand(target, cr);
                                break;
                            case 2:
                                if (Constants.NOT_SET.equals(pin)) {
                                    logger.trace("Security PIN missing in Account bridge");
                                    return;
                                }
                                WindowsOpen wo = WindowsOpen.newBuilder().setPin(pin).build();
                                cr = crBuilder.setWindowsOpen(wo).build();
                                submitCommand(target, cr);
                                break;
                            default:
                                logger.trace("No Windows movement known for {}", command);
                                break;
                        }
                        break;
                    case OH_CHANNEL_LOCK:
                        if (!supports(MB_KEY_COMMAND_DOORS_LOCK)) {
                            logger.trace("Door Lock not supported");
                            return;
                        }
                        switch (((DecimalType) command).intValue()) {
                            case 2:
                                DoorsLock dl = DoorsLock.newBuilder().build();
                                cr = crBuilder.setDoorsLock(dl).build();
                                submitCommand(target, cr);
                                break;
                            case 0:
                                if (Constants.NOT_SET.equals(pin)) {
                                    logger.trace("Security PIN missing in Account bridge");
                                    return;
                                }
                                DoorsUnlock du = DoorsUnlock.newBuilder().setPin(pin).build();
                                cr = crBuilder.setDoorsUnlock(du).build();
                                submitCommand(target, cr);
                                break;
                            default:
                                logger.trace("No lock command mapped to {}", command);
                                break;
                        }
                        break;
                    default:
                        logger.trace("No command {} found for {}#{}", command, group, channel);
                        break;
                }
                break; // vehicle group
            case GROUP_HVAC:
                switch (channel) {
                    case OH_CHANNEL_TEMPERATURE:
                        if (!supports(MB_KEY_COMMAND_TEMPERATURE_CONFIGURE)) {
                            logger.trace("Air Conditioning Temperature Setting not supported");
                            return;
                        }
                        // read and checked under zoneLock, the request uses this value while a full update
                        // can change the selection
                        int selectedZone;
                        synchronized (zoneLock) {
                            selectedZone = activeTemperaturePoint;
                            if (!temperaturePointsStorage.containsKey(selectedZone)) {
                                logger.trace("Selected temperature zone {} not reported by the vehicle", selectedZone);
                                return;
                            }
                        }
                        Double targetCelsius = roundToHalfDegreeCelsius(command);
                        if (targetCelsius != null) {
                            TemperatureConfigure tc = TemperatureConfigure
                                    .newBuilder().addTemperaturePoints(TemperaturePoint.newBuilder()
                                            .setZoneValue(selectedZone).setTemperatureInCelsius(targetCelsius).build())
                                    .build();
                            CommandRequest cr = crBuilder.setTemperatureConfigure(tc).build();
                            submitCommand(target, cr);
                        }
                        break;
                    case OH_CHANNEL_TEMPERATURE_VEHICLE:
                        if (!supports(MB_KEY_COMMAND_TEMPERATURE_CONFIGURE)) {
                            logger.trace("Air Conditioning Temperature Setting not supported");
                            return;
                        }
                        Double vehicleCelsius = roundToHalfDegreeCelsius(command);
                        if (vehicleCelsius != null) {
                            // one snapshot per command, a full update can replace the zones meanwhile
                            List<Integer> reportedZones = reportedZones();
                            SortedMap<Integer, Double> celsiusByZone = new TreeMap<>();
                            for (int zoneNumber = Zone.frontLeft_VALUE; zoneNumber <= Zone.rear2Center_VALUE; zoneNumber++) {
                                if (reportedZones.contains(zoneNumber)) {
                                    celsiusByZone.put(zoneNumber, vehicleCelsius);
                                }
                            }
                            if (!sendTemperatures(target, celsiusByZone)) {
                                logger.trace("No Temperature Zone known for {}", command);
                                return;
                            }
                        }
                        break;
                    case OH_CHANNEL_ACTIVE:
                        if (!supports(MB_KEY_COMMAND_ZEV_PRECONDITIONING_START)) {
                            logger.trace("Air Conditioning not supported");
                            return;
                        }
                        if (OnOffType.ON.equals(command)) {
                            ZEVPreconditioningStart precondStart = ZEVPreconditioningStart.newBuilder()
                                    .setType(ZEVPreconditioningType.NOW).build();
                            CommandRequest cr = crBuilder.setZevPreconditioningStart(precondStart).build();
                            submitCommand(target, cr);
                        } else {
                            ZEVPreconditioningStop precondStop = ZEVPreconditioningStop.newBuilder()
                                    .setType(ZEVPreconditioningType.NOW).build();
                            CommandRequest cr = crBuilder.setZevPreconditioningStop(precondStop).build();
                            submitCommand(target, cr);
                        }
                        break;
                    case OH_CHANNEL_AUX_HEAT:
                        if (!supports(MB_KEY_FEATURE_AUX_HEAT)) {
                            logger.trace("Auxiliary Heating not supported");
                            return;
                        }
                        if (OnOffType.ON.equals(command)) {
                            AuxheatStart auxHeatStart = AuxheatStart.newBuilder().build();
                            CommandRequest cr = crBuilder.setAuxheatStart(auxHeatStart).build();
                            submitCommand(target, cr);
                        } else {
                            AuxheatStop auxHeatStop = AuxheatStop.newBuilder().build();
                            CommandRequest cr = crBuilder.setAuxheatStop(auxHeatStop).build();
                            submitCommand(target, cr);
                        }
                        break;
                    case OH_CHANNEL_ZONE:
                        int zone = ((DecimalType) command).intValue();
                        synchronized (zoneLock) {
                            if (!temperaturePointsStorage.containsKey(zone)) {
                                logger.trace("No Temperature Zone found for {}", command);
                                return;
                            }
                            ChannelStateMap zoneMap = new ChannelStateMap(OH_CHANNEL_ZONE, GROUP_HVAC,
                                    (DecimalType) command);
                            updateChannel(zoneMap);
                            QuantityType<Temperature> selectedTemp = temperaturePointsStorage.get(zone);
                            if (selectedTemp != null) {
                                ChannelStateMap tempCSM = new ChannelStateMap(OH_CHANNEL_TEMPERATURE, GROUP_HVAC,
                                        selectedTemp);
                                updateChannel(tempCSM);
                            }
                        }
                        break;
                    default:
                        logger.trace("No command {} found for {}#{}", command, group, channel);
                        break;
                }
                break; // hvac group
            case GROUP_POSITION:
                switch (channel) {
                    case OH_CHANNEL_SIGNAL:
                        if (!supports(MB_KEY_COMMAND_SIGPOS_START)) {
                            logger.trace("Signal Position not supported");
                            return;
                        }
                        SigPosStart sps;
                        CommandRequest cr;
                        switch (((DecimalType) command).intValue()) {
                            case 0: // light
                                sps = SigPosStart.newBuilder().setSigposType(SigposType.LIGHT_ONLY)
                                        .setLightType(LightType.DIPPED_HEAD_LIGHT).setSigposDuration(10).build();
                                cr = crBuilder.setSigposStart(sps).build();
                                submitCommand(target, cr);
                                break;
                            case 1: // horn
                                sps = SigPosStart.newBuilder().setSigposType(SigposType.HORN_ONLY).setHornRepeat(3)
                                        .setHornType(HornType.HORN_LOW_VOLUME).build();
                                cr = crBuilder.setSigposStart(sps).build();
                                submitCommand(target, cr);
                                break;
                            default:
                                logger.trace("No Positioning known for {}", command);
                        }
                        break;
                    default:
                        logger.trace("No command {} found for {}#{}", command, group, channel);
                        break;
                }
                break; // position group
            case GROUP_CHARGE:
                if (OH_CHANNEL_MAX_SOC.equals(channel) && !hasChargePrograms) {
                    /**
                     * Vehicle doesn't report a chargePrograms list (e.g. MB-BEV-CLA) - set max-soc
                     * directly via ChargingConfigure, which needs no charge program selection, instead of
                     * ChargeProgramConfigure.
                     */
                    int flatMaxSocToSelect;
                    if (command instanceof QuantityType<?> quantityTypeCommand) {
                        flatMaxSocToSelect = quantityTypeCommand.intValue();
                    } else if (command instanceof DecimalType decimalTypeCommand) {
                        flatMaxSocToSelect = decimalTypeCommand.intValue();
                    } else {
                        logger.trace("Cannot handle max-soc command {}", command);
                        return;
                    }
                    Int32Value maxSocValue = Int32Value.newBuilder().setValue(flatMaxSocToSelect).build();
                    ChargingConfigure cc = ChargingConfigure.newBuilder().setMaxSoc(maxSocValue).build();
                    CommandRequest cr = crBuilder.setChargingConfigure(cc).build();
                    submitCommand(target, cr);
                    break;
                }
                if (!supports(MB_KEY_COMMAND_CHARGE_PROGRAM_CONFIGURE)) {
                    logger.trace("Charge Program Configure not supported");
                    return;
                }
                int maxSocToSelect = 80;
                boolean autoUnlockToSelect = false;
                boolean sendCommand = false;

                synchronized (chargeGroupValueStorage) {
                    switch (channel) {
                        case OH_CHANNEL_PROGRAM:
                            selectedChargeProgram = ((DecimalType) command).intValue();
                            if (chargeGroupValueStorage.has(Integer.toString(selectedChargeProgram))) {
                                maxSocToSelect = chargeGroupValueStorage
                                        .getJSONObject(Integer.toString(selectedChargeProgram))
                                        .getInt(Constants.MAX_SOC_KEY);
                                autoUnlockToSelect = chargeGroupValueStorage
                                        .getJSONObject(Integer.toString(selectedChargeProgram))
                                        .getBoolean(Constants.AUTO_UNLOCK_KEY);
                                updateChannel(new ChannelStateMap(OH_CHANNEL_MAX_SOC, GROUP_CHARGE,
                                        QuantityType.valueOf(maxSocToSelect, Units.PERCENT)));
                                updateChannel(new ChannelStateMap(OH_CHANNEL_AUTO_UNLOCK, GROUP_CHARGE,
                                        OnOffType.from(autoUnlockToSelect)));
                                sendCommand = true;
                            } else {
                                logger.trace("No charge program found for {}", selectedChargeProgram);
                            }
                            break;
                        case OH_CHANNEL_AUTO_UNLOCK:
                            autoUnlockToSelect = OnOffType.ON.equals(command);
                            sendCommand = true;
                            break;
                        case OH_CHANNEL_MAX_SOC:
                            maxSocToSelect = ((QuantityType<?>) command).intValue();
                            sendCommand = true;
                            break;
                        default:
                            logger.trace("No command {} found for {}#{}", command, group, channel);
                            break;
                    }
                    if (sendCommand) {
                        Int32Value maxSocValue = Int32Value.newBuilder().setValue(maxSocToSelect).build();
                        BoolValue autoUnlockValue = BoolValue.newBuilder().setValue(autoUnlockToSelect).build();
                        ChargeProgramConfigure cpc = ChargeProgramConfigure.newBuilder()
                                .setChargeProgramValue(selectedChargeProgram).setMaxSoc(maxSocValue)
                                .setAutoUnlock(autoUnlockValue).build();
                        CommandRequest cr = crBuilder.setChargeProgramConfigure(cpc).build();
                        submitCommand(target, cr);
                    }
                }
                break; // charge group
            case GROUP_DOORS:
                switch (channel) {
                    case OH_CHANNEL_SUNROOF:
                        if (!supports(MB_KEY_COMMAND_SUNROOF_OPEN)) {
                            logger.trace("Sunroof control not supported");
                            return;
                        }
                        CommandRequest cr;
                        switch (((DecimalType) command).intValue()) {
                            case 0:
                                SunroofClose sc = SunroofClose.newBuilder().build();
                                cr = crBuilder.setSunroofClose(sc).build();
                                submitCommand(target, cr);
                                break;
                            case 1:
                                if (Constants.NOT_SET.equals(pin)) {
                                    logger.trace("Security PIN missing in Account bridge");
                                    return;
                                }
                                SunroofOpen so = SunroofOpen.newBuilder().setPin(pin).build();
                                cr = crBuilder.setSunroofOpen(so).build();
                                submitCommand(target, cr);
                                break;
                            case 2:
                                if (Constants.NOT_SET.equals(pin)) {
                                    logger.trace("Security PIN missing in Account bridge");
                                }
                                SunroofLift sl = SunroofLift.newBuilder().setPin(pin).build();
                                cr = crBuilder.setSunroofLift(sl).build();
                                submitCommand(target, cr);
                                break;
                            default:
                                logger.trace("No Sunroof movement known for {}", command);
                        }
                    default:
                        logger.trace("No command {} found for {}#{}", command, group, channel);
                        break;
                }
                break; // doors group
            default: // no group matching
                logger.trace("No command {} found for {}#{}", command, group, channel);
                break;
        }
    }

    /**
     * The vehicle accepts half degree steps, so the temperature is rounded to the nearest 0.5 °C instead of truncated.
     *
     * @return the temperature in °C, or null if the command is no temperature
     */
    private @Nullable Double roundToHalfDegreeCelsius(Command command) {
        if (!(command instanceof QuantityType<?> quantityTypeCommand)) {
            logger.trace("Temperature {} shall be QuantityType with degree Celsius or Fahrenheit", command);
            return null;
        }
        return toHalfDegreeCelsius(quantityTypeCommand);
    }

    /** A plain number is read as degrees Celsius, a quantity is converted to it. */
    private @Nullable Double toHalfDegreeCelsius(Number temperature) {
        double celsius;
        if (temperature instanceof QuantityType<?> quantity) {
            QuantityType<?> converted = quantity.toInvertibleUnit(SIUnits.CELSIUS);
            if (converted == null) {
                logger.trace("Cannot handle temperature command {}", quantity);
                return null;
            }
            celsius = converted.doubleValue();
        } else {
            celsius = temperature.doubleValue();
        }
        // Math.round(NaN) would turn an unknown value into 0.0 °C
        if (!Double.isFinite(celsius)) {
            logger.trace("Cannot handle temperature {}", temperature);
            return null;
        }
        return Math.round(celsius * 2) / 2.0;
    }

    /** Sends one request with a point per map entry, in the iteration order of the map. */
    private boolean sendTemperatures(CommandTarget target, SortedMap<Integer, Double> celsiusByZone) {
        if (celsiusByZone.isEmpty()) {
            return false;
        }
        // The vehicle rejects zones in any order other than ascending zone number
        TemperatureConfigure.Builder tcBuilder = TemperatureConfigure.newBuilder();
        celsiusByZone.forEach((zoneNumber, celsius) -> tcBuilder.addTemperaturePoints(
                TemperaturePoint.newBuilder().setZoneValue(zoneNumber).setTemperatureInCelsius(celsius).build()));
        CommandRequest cr = CommandRequest.newBuilder().setVin(config.vin).setRequestId(UUID.randomUUID().toString())
                .setTemperatureConfigure(tcBuilder.build()).build();
        return submitCommand(target, cr);
    }

    /**
     * Sets the temperature of the given zones in one request. A plain number is read as degrees Celsius, a zone given
     * as null or not reported by the vehicle is left out.
     *
     * @return true if the binding accepted the request for sending, {@code cmd-result} reports the outcome
     */
    public boolean setTemperatures(@Nullable Number frontLeft, @Nullable Number frontRight, @Nullable Number rearLeft,
            @Nullable Number rearRight) {
        if (frontLeft == null && frontRight == null && rearLeft == null && rearRight == null) {
            logger.trace("No temperature value given");
            return false;
        }
        if (!supports(MB_KEY_COMMAND_TEMPERATURE_CONFIGURE)) {
            logger.trace("Air Conditioning Temperature Setting not supported");
            return false;
        }
        CommandTarget target = commandTarget();
        if (target == null) {
            logger.trace("Setting temperatures not possible without active account");
            return false;
        }
        SortedMap<Integer, Number> given = new TreeMap<>();
        if (frontLeft != null) {
            given.put(Zone.frontLeft_VALUE, frontLeft);
        }
        if (frontRight != null) {
            given.put(Zone.frontRight_VALUE, frontRight);
        }
        if (rearLeft != null) {
            given.put(Zone.rearLeft_VALUE, rearLeft);
        }
        if (rearRight != null) {
            given.put(Zone.rearRight_VALUE, rearRight);
        }
        // Convert all values first: one unusable value stops the whole call, even for a zone the vehicle lacks
        List<Integer> reportedZones = reportedZones();
        SortedMap<Integer, Double> celsiusByZone = new TreeMap<>();
        for (Map.Entry<Integer, Number> entry : given.entrySet()) {
            Double celsius = toHalfDegreeCelsius(entry.getValue());
            if (celsius == null) {
                return false;
            }
            if (reportedZones.contains(entry.getKey())) {
                celsiusByZone.put(entry.getKey(), celsius);
            } else {
                logger.debug("Temperature zone {} not reported by the vehicle, skipped", entry.getKey());
            }
        }
        return sendTemperatures(target, celsiusByZone);
    }

    /**
     * Sets the seats of the preconditioning. A seat given as null is left out of the request; what the vehicle does
     * with it is up to the vehicle.
     *
     * @return true if the binding accepted the request for sending, {@code cmd-result} reports the outcome
     */
    public boolean setSeats(@Nullable Boolean frontLeft, @Nullable Boolean frontRight, @Nullable Boolean rearLeft,
            @Nullable Boolean rearRight) {
        if (frontLeft == null && frontRight == null && rearLeft == null && rearRight == null) {
            logger.trace("No seat value given");
            return false;
        }
        if (!supports(MB_KEY_COMMAND_ZEV_PRECONDITION_CONFIGURE_SEATS)) {
            logger.trace("Seat Conditioning not supported");
            return false;
        }
        CommandTarget target = commandTarget();
        if (target == null) {
            logger.trace("Setting seats not possible without active account");
            return false;
        }
        ZEVPreconditioningConfigureSeats.Builder seats = ZEVPreconditioningConfigureSeats.newBuilder();
        if (frontLeft != null) {
            seats.setFrontLeft(BoolValue.newBuilder().setValue(frontLeft).build());
        }
        if (frontRight != null) {
            seats.setFrontRight(BoolValue.newBuilder().setValue(frontRight).build());
        }
        if (rearLeft != null) {
            seats.setRearLeft(BoolValue.newBuilder().setValue(rearLeft).build());
        }
        if (rearRight != null) {
            seats.setRearRight(BoolValue.newBuilder().setValue(rearRight).build());
        }
        CommandRequest cr = CommandRequest.newBuilder().setVin(config.vin).setRequestId(UUID.randomUUID().toString())
                .setZevPreconditionConfigureSeats(seats.build()).build();
        return submitCommand(target, cr);
    }

    public void distributeCommandStatus(AppTwinCommandStatusUpdatesByPID cmdUpdates) {
        Map<Long, AppTwinCommandStatus> updates = cmdUpdates.getUpdatesByPidMap();
        updates.forEach((key, value) -> {
            try {
                // getting type and state may throw Exception
                int commandType = value.getType().getNumber();
                int commandState = value.getState().getNumber();
                // Command name
                ChannelStateMap csmCommand = new ChannelStateMap(OH_CHANNEL_CMD_NAME, GROUP_COMMAND,
                        new DecimalType(commandType));
                updateChannel(csmCommand);
                // Command State
                ChannelStateMap csmState = new ChannelStateMap(OH_CHANNEL_CMD_STATE, GROUP_COMMAND,
                        new DecimalType(commandState));
                updateChannel(csmState);
                // Command Time
                DateTimeType dtt = Utils.getDateTimeType(value.getTimestampInMs());
                UOMObserver observer = null;
                if (Locale.US.getCountry().equals(Utils.getCountry())) {
                    observer = new UOMObserver(UOMObserver.TIME_US);
                } else {
                    observer = new UOMObserver(UOMObserver.TIME_ROW);
                }
                ChannelStateMap csmUpdated = new ChannelStateMap(OH_CHANNEL_CMD_LAST_UPDATE, GROUP_COMMAND, dtt,
                        observer);
                updateChannel(csmUpdated);
                // attributes of the errors are deliberately never read
                String errorText = Utils.commandErrorText(value.getErrorsList());
                if (!errorText.isEmpty()) {
                    logger.debug("{} command process {} type {} state {} reported errors: {}",
                            Utils.maskVin(config.vin), key, commandType, commandState, errorText);
                }
                commandTracker.onStatus(key, value.getRequestId(), commandState,
                        Utils.shorten(errorText, COMMAND_ERROR_MAX_LENGTH));
            } catch (IllegalArgumentException iae) {
                // the status itself is not logged, it can carry error attributes and request ids of other apps
                logger.trace("{} cannot decode the command status of process {}: {}", Utils.maskVin(config.vin), key,
                        iae.getMessage());
                // silent ignore update
            }
        });
    }

    public void enqueueUpdate(VehicleStatusAttributes update) {
        synchronized (eventQueue) {
            eventQueue.add(update);
            scheduler.execute(this::scheduleUpdate);
        }
    }

    private void scheduleUpdate() {
        VehicleStatusAttributes data;
        synchronized (eventQueue) {
            while (updateRunning) {
                try {
                    eventQueue.wait();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    eventQueue.clear();
                    return;
                }
            }
            if (!eventQueue.isEmpty()) {
                data = eventQueue.remove(0);
            } else {
                return;
            }
            updateRunning = true;
        }
        try {
            handleUpdate(data);
        } finally {
            synchronized (eventQueue) {
                updateRunning = false;
                eventQueue.notifyAll();
            }
        }
    }

    public void handleUpdate(VehicleStatusAttributes update) {
        boolean fullUpdate = update.fullUpdate();
        logger.trace("{} received {} attributes - full update? {}", Utils.maskVin(config.vin),
                update.attributes().size(), fullUpdate);
        updateStatus(ThingStatus.ONLINE);
        /**
         * Deliver proto update
         */
        String newProto = Utils.proto2Json(update.attributes(), thing.getThingTypeUID());
        String combinedProto = newProto;
        ChannelUID protoUpdateChannelUID = new ChannelUID(thing.getUID(), GROUP_VEHICLE, OH_CHANNEL_PROTO_UPDATE);
        ChannelStateMap oldProtoMap = eventStorage.get(protoUpdateChannelUID.getId());
        if (oldProtoMap != null) {
            String oldProto = ((StringType) oldProtoMap.getState()).toFullString();
            Map<?, ?> combinedMap = Utils.combineMaps(new JSONObject(oldProto).toMap(),
                    new JSONObject(newProto).toMap());
            combinedProto = (new JSONObject(combinedMap)).toString();
        }
        // proto updates causing large printouts in openhab.log
        // update channel in case of user connected this channel with an item
        ChannelStateMap dataUpdateMap = new ChannelStateMap(OH_CHANNEL_PROTO_UPDATE, GROUP_VEHICLE,
                StringType.valueOf(combinedProto));
        updateChannel(dataUpdateMap);

        // check if soc or soc-max value changed
        final AtomicBoolean socChanged = new AtomicBoolean(false);
        Map<String, VehicleAttributeStatus> atts = update.attributes();
        /**
         * handle "simple" values
         */
        atts.forEach((key, value) -> {
            ChannelStateMap csm = Mapper.getChannelStateMap(key, value, fullUpdate);
            if (csm.isValid()) {
                /**
                 * Store some values and UOM Observer
                 */
                if (GROUP_HVAC.equals(csm.getGroup())) {
                    hvacGroupValueStorage.put(csm.getChannel(), csm.getState());
                }

                /**
                 * handle some specific channels
                 */
                String channel = csm.getChannel();
                // handle range channels very specific regarding to vehicle type
                boolean block = false;
                switch (channel) {
                    case OH_CHANNEL_RANGE_ELECTRIC:
                        if (!Constants.COMBUSTION.equals(vehicleType)) {
                            ChannelStateMap radiusElectric = new ChannelStateMap(OH_CHANNEL_RADIUS_ELECTRIC,
                                    GROUP_RANGE, guessRangeRadius(csm.getState()), csm.getUomObserver());
                            updateChannel(radiusElectric);
                        } else {
                            block = true;
                        }
                        break;
                    case OH_CHANNEL_RANGE_FUEL:
                        if (!Constants.BEV.equals(vehicleType)) {
                            ChannelStateMap radiusFuel = new ChannelStateMap(OH_CHANNEL_RADIUS_FUEL, GROUP_RANGE,
                                    guessRangeRadius(csm.getState()), csm.getUomObserver());
                            updateChannel(radiusFuel);
                        } else {
                            block = true;
                        }
                        break;
                    case OH_CHANNEL_RANGE_HYBRID:
                        if (Constants.HYBRID.equals(vehicleType)) {
                            ChannelStateMap radiusHybrid = new ChannelStateMap(OH_CHANNEL_RADIUS_HYBRID, GROUP_RANGE,
                                    guessRangeRadius(csm.getState()), csm.getUomObserver());
                            updateChannel(radiusHybrid);
                        } else {
                            block = true;
                        }
                        break;
                    case OH_CHANNEL_SOC:
                        if (!Constants.COMBUSTION.equals(vehicleType)) {
                            socChanged.set(true);
                        } else {
                            block = true;
                        }
                        break;
                    case OH_CHANNEL_FUEL_LEVEL:
                        if (!Constants.BEV.equals(vehicleType)) {
                            if (config.fuelCapacity > 0) {
                                // fuel level may be UNDEF (see Utils.isNil()) - keep the last known tank values
                                if (csm.getState() instanceof QuantityType<?> fuelLevelQuantity) {
                                    float fuelLevelValue = fuelLevelQuantity.floatValue();
                                    float fuelCapacity = config.fuelCapacity;
                                    float litersInTank = Math.round(fuelLevelValue * 1000 * fuelCapacity / 1000)
                                            / (float) 100;
                                    ChannelStateMap tankFilled = new ChannelStateMap(OH_CHANNEL_TANK_REMAIN,
                                            GROUP_RANGE, QuantityType.valueOf(litersInTank, Mapper.defaultVolumeUnit));
                                    updateChannel(tankFilled);
                                    float litersFree = Math.round((100 - fuelLevelValue) * 1000 * fuelCapacity / 1000)
                                            / (float) 100;
                                    ChannelStateMap tankOpen = new ChannelStateMap(OH_CHANNEL_TANK_OPEN, GROUP_RANGE,
                                            QuantityType.valueOf(litersFree, Mapper.defaultVolumeUnit));
                                    updateChannel(tankOpen);
                                }
                            } else {
                                ChannelStateMap tankFilled = new ChannelStateMap(OH_CHANNEL_TANK_REMAIN, GROUP_RANGE,
                                        QuantityType.valueOf(0, Mapper.defaultVolumeUnit));
                                updateChannel(tankFilled);
                                ChannelStateMap tankOpen = new ChannelStateMap(OH_CHANNEL_TANK_OPEN, GROUP_RANGE,
                                        QuantityType.valueOf(0, Mapper.defaultVolumeUnit));
                                updateChannel(tankOpen);
                            }
                        } else {
                            block = true;
                        }
                        break;
                    case OH_CHANNEL_ADBLUE_LEVEL:
                        if (!Constants.COMBUSTION.equals(vehicleType)) {
                            block = true;
                        }
                        break;
                    case OH_CHANNEL_COOLANT_FLUID:
                    case OH_CHANNEL_ENGINE:
                    case OH_CHANNEL_GAS_FLAP:
                        if (Constants.BEV.equals(vehicleType)) {
                            block = true;
                        }
                        break;
                }
                if (!block) {
                    updateChannel(csm);
                }
            }
        });
        /**
         * handle GPS
         */
        if (atts.containsKey(MB_KEY_POSITION_LAT) && atts.containsKey(MB_KEY_POSITION_LONG)) {
            double lat = Utils.getDouble(atts.get(MB_KEY_POSITION_LAT));
            double lon = Utils.getDouble(atts.get(MB_KEY_POSITION_LONG));
            if (lat != -1 && lon != -1) {
                PointType pt = new PointType(lat + "," + lon);
                updateChannel(new ChannelStateMap(OH_CHANNEL_GPS, Constants.GROUP_POSITION, pt));

                // calculate distance to home
                PointType homePoint = locationProvider.getLocation();
                Unit<Length> lengthUnit = KILOMETRE_UNIT;
                if (homePoint != null) {
                    double distance = Utils.distance(homePoint.getLatitude().doubleValue(), lat,
                            homePoint.getLongitude().doubleValue(), lon, 0.0, 0.0);
                    UOMObserver observer = new UOMObserver(UOMObserver.LENGTH_KM_UNIT);
                    if (Locale.US.getCountry().equals(Utils.getCountry())) {
                        observer = new UOMObserver(UOMObserver.LENGTH_MILES_UNIT);
                        lengthUnit = ImperialUnits.MILE;
                    }
                    updateChannel(new ChannelStateMap(OH_CHANNEL_HOME_DISTANCE, Constants.GROUP_RANGE,
                            QuantityType.valueOf(distance / 1000, lengthUnit), observer));
                } else {
                    logger.trace("No home location found");
                }

            } else {
                if (fullUpdate) {
                    logger.trace("Either Latitude {} or Longitude {} attribute nil", lat, lon);
                    updateChannel(new ChannelStateMap(OH_CHANNEL_GPS, Constants.GROUP_POSITION, UnDefType.UNDEF));
                }
            }
        }

        /**
         * handle temperature point
         */
        synchronized (zoneLock) {
            // a full update replaces the known zones, a partial update adds or changes them
            Map<Integer, QuantityType<Temperature>> zones = fullUpdate ? new ConcurrentHashMap<>()
                    : temperaturePointsStorage;
            boolean pointsDelivered = false;
            if (atts.containsKey(MB_KEY_TEMPERATURE_POINTS)) {
                VehicleAttributeStatus hvacTemperaturePointAttribute = atts.get(MB_KEY_TEMPERATURE_POINTS);
                if (hvacTemperaturePointAttribute != null) {
                    if (hvacTemperaturePointAttribute.hasTemperaturePointsValue()) {
                        TemperaturePointsValue tpValue = hvacTemperaturePointAttribute.getTemperaturePointsValue();
                        if (tpValue.getTemperaturePointsCount() > 0) {
                            pointsDelivered = true;
                            List<VehicleEvents.TemperaturePoint> tPointList = tpValue.getTemperaturePointsList();
                            List<CommandOption> commandOptions = new ArrayList<>();
                            List<StateOption> stateOptions = new ArrayList<>();
                            tPointList.forEach(point -> {
                                String zoneName = point.getZone();
                                int zoneNumber = Utils.getZoneNumber(zoneName);
                                Unit<Temperature> temperatureUnit = Mapper.defaultTemperatureUnit;
                                UOMObserver observer = null;
                                if (hvacTemperaturePointAttribute.hasTemperatureUnit()) {
                                    observer = new UOMObserver(
                                            hvacTemperaturePointAttribute.getTemperatureUnit().toString());
                                    Unit<?> observerUnit = observer.getUnit();
                                    if (observerUnit != null) {
                                        temperatureUnit = observerUnit.asType(Temperature.class);
                                    }
                                }
                                ChannelUID cuid = new ChannelUID(thing.getUID(), GROUP_HVAC, OH_CHANNEL_TEMPERATURE);
                                mmcop.setCommandOptions(cuid, Utils.getTemperatureOptions(temperatureUnit));
                                if (zoneNumber > 0) {
                                    if (activeTemperaturePoint == -1) {
                                        activeTemperaturePoint = zoneNumber;
                                    }
                                    double temperature = point.getTemperature();
                                    if (point.getTemperatureDisplayValue() != null) {
                                        if (point.getTemperatureDisplayValue().strip().length() > 0) {
                                            try {
                                                temperature = Double.valueOf(point.getTemperatureDisplayValue());
                                            } catch (NumberFormatException nfe) {
                                                logger.trace(
                                                        "Cannot transform Temperature Display Value {} into Double",
                                                        point.getTemperatureDisplayValue());
                                            }
                                        }
                                    }
                                    QuantityType<Temperature> temperatureState = QuantityType.valueOf(temperature,
                                            temperatureUnit);
                                    zones.put(zoneNumber, temperatureState);
                                    if (activeTemperaturePoint == zoneNumber) {
                                        ChannelStateMap zoneCSM = new ChannelStateMap(OH_CHANNEL_ZONE,
                                                Constants.GROUP_HVAC, new DecimalType(activeTemperaturePoint));
                                        updateChannel(zoneCSM);
                                        ChannelStateMap tempCSM = new ChannelStateMap(OH_CHANNEL_TEMPERATURE,
                                                Constants.GROUP_HVAC, temperatureState, observer);
                                        updateChannel(tempCSM);
                                    }
                                } else {
                                    logger.trace("No Integer mapping found for Temperature Zone {}", zoneName);
                                }
                                commandOptions.add(new CommandOption(Integer.toString(zoneNumber), zoneName));
                                stateOptions.add(new StateOption(Integer.toString(zoneNumber), zoneName));
                            });
                            ChannelUID cuid = new ChannelUID(thing.getUID(), GROUP_HVAC, OH_CHANNEL_ZONE);
                            mmcop.setCommandOptions(cuid, commandOptions);
                            mmsop.setStateOptions(cuid, stateOptions);
                            temperaturePointsStorage = zones;
                            UOMObserver zoneObserver = hvacTemperaturePointAttribute.hasTemperatureUnit()
                                    ? new UOMObserver(hvacTemperaturePointAttribute.getTemperatureUnit().toString())
                                    : null;
                            reconcileSelectedZone(zones, zoneObserver);
                            updateZoneTemperatureChannels(zoneObserver);
                        } else {
                            // a partial update keeps the known zones, a full update is handled below
                            logger.trace("No TemperaturePoints found - list empty");
                        }
                    } else {
                        // a partial update keeps the known zones, a full update is handled below
                        logger.trace("No TemperaturePointsValue found");
                    }
                } else {
                    // a partial update keeps the known zones, a full update is handled below
                    logger.trace("No TemperaturePoints found");
                }
            }
            if (fullUpdate && !pointsDelivered) {
                // full update without temperature points: no zone is known any more
                temperaturePointsStorage = zones;
                activeTemperaturePoint = -1;
                ChannelUID zoneUID = new ChannelUID(thing.getUID(), GROUP_HVAC, OH_CHANNEL_ZONE);
                mmcop.setCommandOptions(zoneUID, List.of());
                mmsop.setStateOptions(zoneUID, List.of());
                ChannelStateMap zoneMap = new ChannelStateMap(OH_CHANNEL_ZONE, Constants.GROUP_HVAC, UnDefType.UNDEF);
                updateChannel(zoneMap);
                QuantityType<Temperature> tempState = QuantityType.valueOf(-1, Mapper.defaultTemperatureUnit);
                ChannelStateMap tempMap = new ChannelStateMap(OH_CHANNEL_TEMPERATURE, Constants.GROUP_HVAC, tempState);
                updateChannel(tempMap);
                ZONE_TEMPERATURE_CHANNELS.values().forEach(this::setZoneTemperatureUndef);
                setZoneTemperatureUndef(OH_CHANNEL_TEMPERATURE_VEHICLE);
            }
        }

        /**
         * handle Charge Program values
         */
        if (Constants.BEV.equals(thing.getThingTypeUID().getId())
                || Constants.HYBRID.equals(thing.getThingTypeUID().getId())) {
            VehicleAttributeStatus vas = atts.get(MB_KEY_CHARGE_PROGRAMS);
            if (vas != null) {
                ChargeProgramsValue cpv = vas.getChargeProgramsValue();
                if (cpv.getChargeProgramParametersCount() > 0) {
                    List<ChargeProgramParameters> chargeProgramParameters = cpv.getChargeProgramParametersList();
                    List<CommandOption> commandOptions = new ArrayList<>();
                    List<StateOption> stateOptions = new ArrayList<>();
                    synchronized (chargeGroupValueStorage) {
                        chargeGroupValueStorage.clear();
                        chargeProgramParameters.forEach(program -> {
                            String programName = program.getChargeProgram().name();
                            int number = Utils.getChargeProgramNumber(programName);
                            if (number >= 0) {
                                JSONObject programValuesJson = new JSONObject();
                                programValuesJson.put(Constants.MAX_SOC_KEY, program.getMaxSoc());
                                programValuesJson.put(Constants.AUTO_UNLOCK_KEY, program.getAutoUnlock());
                                chargeGroupValueStorage.put(Integer.toString(number), programValuesJson);
                                commandOptions.add(new CommandOption(Integer.toString(number), programName));
                                stateOptions.add(new StateOption(Integer.toString(number), programName));

                            }
                        });
                    }
                    ChannelUID cuid = new ChannelUID(thing.getUID(), GROUP_CHARGE, OH_CHANNEL_PROGRAM);
                    mmcop.setCommandOptions(cuid, commandOptions);
                    mmsop.setStateOptions(cuid, stateOptions);
                    hasChargePrograms = true;
                } else {
                    logger.trace("No Charge Program property available for {}", thing.getThingTypeUID());
                }
            } else {
                if (fullUpdate) {
                    logger.trace("No Charge Programs found");
                }
            }

            /**
             * handle Charge Program index
             */
            vas = atts.get(MB_KEY_SELECTED_CHARGE_PROGRAM);
            if (vas != null) {
                selectedChargeProgram = (int) vas.getIntValue();
            } else {
                if (fullUpdate) {
                    selectedChargeProgram = ChargeProgram.DEFAULT_CHARGE_PROGRAM_VALUE;
                }
            }
            if (hasChargePrograms) {
                if (selectedChargeProgram != -1 && !chargeGroupValueStorage.isEmpty()) {
                    if (chargeGroupValueStorage.has(Integer.toString(selectedChargeProgram))) {
                        ChannelStateMap programMap = new ChannelStateMap(OH_CHANNEL_PROGRAM, GROUP_CHARGE,
                                new DecimalType(selectedChargeProgram));
                        updateChannel(programMap);
                        JSONObject chargeProgramValues = chargeGroupValueStorage
                                .getJSONObject(Integer.toString(selectedChargeProgram));
                        int maxSocToSelect = chargeProgramValues.getInt(Constants.MAX_SOC_KEY);
                        ChannelStateMap maxSocMap = new ChannelStateMap(OH_CHANNEL_MAX_SOC, GROUP_CHARGE,
                                QuantityType.valueOf(maxSocToSelect, Units.PERCENT));
                        updateChannel(maxSocMap);
                        socChanged.set(true);
                        boolean autoUnlockToSelect = chargeProgramValues.getBoolean(Constants.AUTO_UNLOCK_KEY);
                        ChannelStateMap autoUnlockMap = new ChannelStateMap(OH_CHANNEL_AUTO_UNLOCK, GROUP_CHARGE,
                                OnOffType.from(autoUnlockToSelect));
                        updateChannel(autoUnlockMap);
                    } else {
                        logger.trace("Charge Program index {} not found in {}", selectedChargeProgram,
                                chargeGroupValueStorage);
                    }
                } else {
                    logger.trace("Either Charge Program index {} not valid or charge programs not supported {} ",
                            selectedChargeProgram, chargeGroupValueStorage);
                }
            } else {
                /**
                 * Fallback: vehicle doesn't report a chargePrograms list (e.g. MB-BEV-CLA) - read the
                 * flat maxSoc attribute directly and derive command options from maxSocLowerLimit/UpperLimit
                 * instead of the static XML option list.
                 */
                VehicleAttributeStatus maxSocVas = atts.get(MB_KEY_MAX_SOC);
                if (maxSocVas != null && !Utils.isNil(maxSocVas)) {
                    int maxSocToSelect = (int) maxSocVas.getIntValue();
                    ChannelStateMap maxSocMap = new ChannelStateMap(OH_CHANNEL_MAX_SOC, GROUP_CHARGE,
                            QuantityType.valueOf(maxSocToSelect, Units.PERCENT));
                    updateChannel(maxSocMap);
                    socChanged.set(true);
                } else {
                    logger.trace("No chargePrograms and no flat maxSoc attribute found for {}",
                            thing.getThingTypeUID());
                }
                updateMaxSocCommandOptions(atts);
            }
        }

        /**
         * handle day of charge end
         */
        ChannelStateMap chargeTimeEndCSM = eventStorage.get(GROUP_CHARGE + "#" + OH_CHANNEL_END_TIME);
        if (chargeTimeEndCSM != null) {
            State entTimeState = chargeTimeEndCSM.getState();
            if (entTimeState instanceof DateTimeType endDateTimeType) {
                // we've a valid charged end time
                VehicleAttributeStatus vas = atts.get(MB_KEY_ENDOFCHARGEDAY);
                if (vas != null && !Utils.isNil(vas)) {
                    // proto weekday starts with MONDAY=0, java ZonedDateTime starts with MONDAY=1
                    long estimatedWeekday = Utils.getInt(vas) + 1;
                    ZonedDateTime storedZdt = endDateTimeType.getZonedDateTime(ZoneId.systemDefault());
                    long storedWeekday = storedZdt.getDayOfWeek().getValue();
                    // check if estimated weekday is smaller than stored
                    // estimation Monday=1 vs. stored Saturday=6 => (7+1)-6=2 days ahead
                    if (estimatedWeekday < storedWeekday) {
                        estimatedWeekday += 7;
                    }
                    if (estimatedWeekday != storedWeekday) {
                        DateTimeType adjustedDtt = new DateTimeType(
                                storedZdt.plusDays(estimatedWeekday - storedWeekday));
                        ChannelStateMap adjustedCsm = new ChannelStateMap(OH_CHANNEL_END_TIME, GROUP_CHARGE,
                                adjustedDtt);
                        updateChannel(adjustedCsm);
                    }
                }
            }
        }

        // after update check energy values
        if (socChanged.get()) {
            energyUpdate();
        }
        /**
         * Check if Websocket shall be kept alive
         */
        AccountHandler localAccountHandler = accountHandler;
        if (localAccountHandler != null) {
            localAccountHandler.keepAlive(config.vin, ignitionState == 4 || chargingState);
        }
    }

    /** @return snapshot of the zones the vehicle reports, taken under zoneLock */
    private List<Integer> reportedZones() {
        synchronized (zoneLock) {
            return List.copyOf(temperaturePointsStorage.keySet());
        }
    }

    /** Keeps the selected zone if the vehicle still reports it, otherwise selects the lowest reported zone or none. */
    private void reconcileSelectedZone(Map<Integer, QuantityType<Temperature>> zones, @Nullable UOMObserver observer) {
        if (zones.containsKey(activeTemperaturePoint)) {
            return;
        }
        int selected = -1;
        for (int zoneNumber : zones.keySet()) {
            if (selected == -1 || zoneNumber < selected) {
                selected = zoneNumber;
            }
        }
        activeTemperaturePoint = selected;
        QuantityType<Temperature> selectedTemperature = zones.get(selected);
        if (selectedTemperature != null) {
            updateChannel(new ChannelStateMap(OH_CHANNEL_ZONE, GROUP_HVAC, new DecimalType(selected)));
            updateChannel(new ChannelStateMap(OH_CHANNEL_TEMPERATURE, GROUP_HVAC, selectedTemperature, observer));
        } else {
            updateChannel(new ChannelStateMap(OH_CHANNEL_ZONE, GROUP_HVAC, UnDefType.UNDEF));
        }
    }

    private void updateZoneTemperatureChannels(@Nullable UOMObserver observer) {
        ZONE_TEMPERATURE_CHANNELS.forEach((zoneNumber, channel) -> {
            State state = temperaturePointsStorage.get(zoneNumber);
            updateChannel(new ChannelStateMap(channel, GROUP_HVAC, state != null ? state : UnDefType.UNDEF, observer));
        });
        // common setpoint of all known zones, UNDEF if they differ or none is known
        QuantityType<Temperature> common = null;
        boolean differ = false;
        for (int zoneNumber = Zone.frontLeft_VALUE; zoneNumber <= Zone.rear2Center_VALUE; zoneNumber++) {
            QuantityType<Temperature> zoneTemperature = temperaturePointsStorage.get(zoneNumber);
            if (zoneTemperature == null) {
                continue;
            }
            if (common == null) {
                common = zoneTemperature;
            } else if (!common.equals(zoneTemperature)) {
                differ = true;
                break;
            }
        }
        State vehicleState = common != null && !differ ? common : UnDefType.UNDEF;
        updateChannel(new ChannelStateMap(OH_CHANNEL_TEMPERATURE_VEHICLE, GROUP_HVAC, vehicleState, observer));
    }

    private void setZoneTemperatureUndef(String channel) {
        updateChannel(new ChannelStateMap(channel, GROUP_HVAC, UnDefType.UNDEF));
    }

    /**
     * For vehicles without a chargePrograms list, derive the max-soc command options from the
     * vehicle-reported maxSocLowerLimit/maxSocUpperLimit instead of the static option list in
     * charge-channel-types.xml. Options are offered in 10 % steps within the reported bounds.
     */
    private void updateMaxSocCommandOptions(Map<String, VehicleAttributeStatus> atts) {
        VehicleAttributeStatus lowerLimitVas = atts.get(MB_KEY_MAX_SOC_LOWER_LIMIT);
        VehicleAttributeStatus upperLimitVas = atts.get(MB_KEY_MAX_SOC_UPPER_LIMIT);
        if (lowerLimitVas == null || upperLimitVas == null || Utils.isNil(lowerLimitVas)
                || Utils.isNil(upperLimitVas)) {
            return;
        }
        int lowerLimit = (int) lowerLimitVas.getIntValue();
        int upperLimit = (int) upperLimitVas.getIntValue();
        if (lowerLimit <= 0 || upperLimit <= 0 || lowerLimit > upperLimit) {
            logger.trace("Ignoring implausible max-soc limits [{}, {}]", lowerLimit, upperLimit);
            return;
        }
        List<CommandOption> commandOptions = new ArrayList<>();
        List<StateOption> stateOptions = new ArrayList<>();
        int step = (lowerLimit / 10) * 10;
        if (step < lowerLimit) {
            step += 10;
        }
        for (; step <= upperLimit; step += 10) {
            String label = step + " %";
            commandOptions.add(new CommandOption(label, label));
            stateOptions.add(new StateOption(label, label));
        }
        ChannelUID cuid = new ChannelUID(thing.getUID(), GROUP_CHARGE, OH_CHANNEL_MAX_SOC);
        mmcop.setCommandOptions(cuid, commandOptions);
        mmsop.setStateOptions(cuid, stateOptions);
    }

    private void energyUpdate() {
        ChannelStateMap socMap = eventStorage.get(GROUP_RANGE + "#" + OH_CHANNEL_SOC);
        ChannelStateMap socMaxMap = eventStorage.get(GROUP_CHARGE + "#" + OH_CHANNEL_MAX_SOC);
        // socMap/socMaxMap may hold UNDEF instead of a QuantityType - fall through to the "no data" branch
        if (config.batteryCapacity > 0 && socMap != null && socMap.getState() instanceof QuantityType<?> socQuantity) {
            float socValue = socQuantity.floatValue();
            float batteryCapacity = config.batteryCapacity;
            float chargedValue = Math.round(socValue * batteryCapacity) / 100f;
            ChannelStateMap charged = new ChannelStateMap(OH_CHANNEL_CHARGED, GROUP_RANGE,
                    QuantityType.valueOf(chargedValue, Units.KILOWATT_HOUR));
            updateChannel(charged);
            float unchargedValue = Math.round((100 - socValue) * batteryCapacity) / 100f;
            ChannelStateMap uncharged = new ChannelStateMap(OH_CHANNEL_UNCHARGED, GROUP_RANGE,
                    QuantityType.valueOf(unchargedValue, Units.KILOWATT_HOUR));
            updateChannel(uncharged);
            if (socMaxMap != null && socMaxMap.getState() instanceof QuantityType<?> socMaxQuantity) {
                float socMaxValue = socMaxQuantity.floatValue();
                float percentToMax = socMaxValue > socValue ? socMaxValue - socValue : 0;
                float energyToMaxValue = Math.round(percentToMax * batteryCapacity) / 100f;
                ChannelStateMap energyToMax = new ChannelStateMap(OH_CHANNEL_ENERGY_TO_MAX_SOC, GROUP_RANGE,
                        QuantityType.valueOf(energyToMaxValue, Units.KILOWATT_HOUR));
                updateChannel(energyToMax);
            } else {
                ChannelStateMap energyToMax = new ChannelStateMap(OH_CHANNEL_ENERGY_TO_MAX_SOC, GROUP_RANGE,
                        UnDefType.NULL);
                updateChannel(energyToMax);
            }
        } else {
            ChannelStateMap charged = new ChannelStateMap(OH_CHANNEL_CHARGED, GROUP_RANGE, UnDefType.NULL);
            updateChannel(charged);
            ChannelStateMap uncharged = new ChannelStateMap(OH_CHANNEL_UNCHARGED, GROUP_RANGE, UnDefType.NULL);
            updateChannel(uncharged);
            ChannelStateMap energyToMax = new ChannelStateMap(OH_CHANNEL_ENERGY_TO_MAX_SOC, GROUP_RANGE,
                    UnDefType.NULL);
            updateChannel(energyToMax);
        }
    }

    /**
     * Easy function but there's some measures behind:
     * Guessing the range of the Vehicle on Map. If you can drive x kilometers with your Vehicle it's not feasible to
     * project this x km Radius on Map. The roads to be taken are causing some overhead because they are not a straight
     * line from Location A to B.
     * I've taken some measurements to calculate the overhead factor based on Google Maps
     * Berlin - Dresden: Road Distance: 193 air-line Distance 167 = Factor 87%
     * Kassel - Frankfurt: Road Distance: 199 air-line Distance 143 = Factor 72%
     * After measuring more distances you'll find out that the outcome is between 70% and 90%. So
     *
     * This depends also on the roads of a concrete route but this is only a guess without any Route Navigation behind
     *
     * @param s
     * @return mapping from air-line distance to "real road" distance
     */
    public static State guessRangeRadius(State state) {
        if (state instanceof QuantityType<?> qt) {
            double radius = qt.intValue() * 0.8;
            return QuantityType.valueOf(Math.round(radius), qt.getUnit());
        }
        return QuantityType.valueOf(-1, Units.ONE);
    }

    protected void updateChannel(ChannelStateMap csm) {
        String channel = csm.getChannel();
        ChannelUID cuid = new ChannelUID(thing.getUID(), csm.getGroup(), channel);
        eventStorage.put(cuid.getId(), csm);

        /**
         * proto updates causing large printouts in openhab.log
         * only log in case of channel is connected to an item
         */
        if (OH_CHANNEL_PROTO_UPDATE.equals(csm.getChannel())) {
            ChannelUID protoUpdateChannelUID = new ChannelUID(thing.getUID(), GROUP_VEHICLE, OH_CHANNEL_PROTO_UPDATE);
            if (!isLinked(protoUpdateChannelUID)) {
                eventStorage.put(protoUpdateChannelUID.getId(), csm);
                return;
            }
        }

        /**
         * Check correct channel patterns
         */
        UOMObserver deliveredObserver = csm.getUomObserver();
        if (deliveredObserver != null) {
            UOMObserver storedObserver = unitStorage.get(channel);
            boolean change = storedObserver == null;
            if (storedObserver != null) {
                change = !storedObserver.equals(deliveredObserver);
            }
            // Channel adaption for items with configurable units
            String pattern = deliveredObserver.getPattern(csm.getGroup(), csm.getChannel());
            if (pattern != null) {
                if (pattern.startsWith("%") && change) {
                    mmsop.setStatePattern(cuid, pattern);
                } else {
                    handleComplexTripPattern(channel, pattern);
                }
            }
            unitStorage.put(channel, deliveredObserver);
        }

        /**
         * Check if Websocket shall be kept alive during charging or driving
         */
        if (!UnDefType.UNDEF.equals(csm.getState())) {
            if (GROUP_VEHICLE.equals(csm.getGroup()) && OH_CHANNEL_IGNITION.equals(csm.getChannel())) {
                ignitionState = ((DecimalType) csm.getState()).intValue();
            } else if (GROUP_CHARGE.equals(csm.getGroup()) && OH_CHANNEL_ACTIVE.equals(csm.getChannel())) {
                chargingState = OnOffType.ON.equals((csm.getState()));
            }
        }

        if (OH_CHANNEL_ZONE.equals(channel) && !UnDefType.UNDEF.equals(csm.getState())) {
            activeTemperaturePoint = ((DecimalType) csm.getState()).intValue();
        }

        updateState(cuid, csm.getState());
    }

    private void handleComplexTripPattern(String channel, String pattern) {
        switch (channel) {
            case OH_CHANNEL_CONS_EV:
            case OH_CHANNEL_CONS_EV_RESET:
                StringType consumptionUnitEv = StringType.valueOf(pattern);
                ChannelStateMap csmEv = new ChannelStateMap(OH_CHANNEL_CONS_EV_UNIT, GROUP_TRIP, consumptionUnitEv);
                updateChannel(csmEv);
                break;
            case OH_CHANNEL_CONS_CONV:
            case OH_CHANNEL_CONS_CONV_RESET:
                StringType consumptionUnitFuel = StringType.valueOf(pattern);
                ChannelStateMap csmFuel = new ChannelStateMap(OH_CHANNEL_CONS_CONV_UNIT, GROUP_TRIP,
                        consumptionUnitFuel);
                updateChannel(csmFuel);
                break;
        }
    }

    private void setCommandStateOptions() {
        List<StateOption> commandTypeOptions = new ArrayList<>();
        CommandType[] ctValues = CommandType.values();
        for (int i = 0; i < ctValues.length; i++) {
            if (!UNRECOGNIZED.equals(ctValues[i].toString())) {
                StateOption co = new StateOption(Integer.toString(ctValues[i].getNumber()), ctValues[i].toString());
                commandTypeOptions.add(co);
            }
        }
        mmsop.setStateOptions(new ChannelUID(thing.getUID(), GROUP_COMMAND, OH_CHANNEL_CMD_NAME), commandTypeOptions);
        List<StateOption> commandStateOptions = new ArrayList<>();
        CommandState[] csValues = CommandState.values();
        for (int j = 0; j < csValues.length; j++) {
            if (!UNRECOGNIZED.equals(csValues[j].toString())) {
                StateOption so = new StateOption(Integer.toString(csValues[j].getNumber()), csValues[j].toString());
                commandStateOptions.add(so);
            }
        }
        mmsop.setStateOptions(new ChannelUID(thing.getUID(), GROUP_COMMAND, OH_CHANNEL_CMD_STATE), commandStateOptions);
    }

    /**
     * Vehicle Actions
     */
    @Override
    public Collection<Class<? extends ThingHandlerService>> getServices() {
        return Collections.singleton(VehicleActions.class);
    }

    public void sendPoi(JSONObject poi) {
        AccountHandler localAccountHandler = accountHandler;
        if (localAccountHandler == null) {
            logger.warn("Sending POI not possible without active account");
            return;
        }
        localAccountHandler.sendPoi(config.vin, poi);
    }

    /**
     * Triggers an immediate update for this vehicle, outside the regular refresh interval
     */
    public void forceUpdate() {
        AccountHandler localAccountHandler = accountHandler;
        if (localAccountHandler == null) {
            logger.trace("Force update not possible without active account");
            return;
        }
        localAccountHandler.forceUpdate(config.vin);
    }
}

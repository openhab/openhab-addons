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
package org.openhab.binding.pleos.internal.handler;

import static org.openhab.binding.pleos.internal.PleosBindingConstants.*;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.stream.Collectors;

import javax.measure.Unit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.pleos.internal.api.PleosApiClient;
import org.openhab.binding.pleos.internal.api.PleosApiException;
import org.openhab.binding.pleos.internal.api.model.PleosVehicleModels.BatteryResponse;
import org.openhab.binding.pleos.internal.api.model.PleosVehicleModels.BatteryResponse.BatteryData;
import org.openhab.binding.pleos.internal.api.model.PleosVehicleModels.BatteryResponse.ChargeInfo;
import org.openhab.binding.pleos.internal.api.model.PleosVehicleModels.BatteryResponse.TargetSoC;
import org.openhab.binding.pleos.internal.api.model.PleosVehicleModels.DrivingResponse;
import org.openhab.binding.pleos.internal.api.model.PleosVehicleModels.DrivingResponse.DrivingData;
import org.openhab.binding.pleos.internal.api.model.PleosVehicleModels.DrivingResponse.IgnitionDetail;
import org.openhab.binding.pleos.internal.api.model.PleosVehicleModels.DrivingResponse.IgnitionInfo;
import org.openhab.binding.pleos.internal.api.model.PleosVehicleModels.DrivingResponse.OdometerInfo;
import org.openhab.binding.pleos.internal.api.model.PleosVehicleModels.DrivingResponse.TransmissionInfo;
import org.openhab.binding.pleos.internal.api.model.PleosVehicleModels.FreezerResponse;
import org.openhab.binding.pleos.internal.api.model.PleosVehicleModels.FreezerResponse.FreezerData;
import org.openhab.binding.pleos.internal.api.model.PleosVehicleModels.FreezerResponse.FreezerInfo;
import org.openhab.binding.pleos.internal.api.model.PleosVehicleModels.LeftRightRow;
import org.openhab.binding.pleos.internal.api.model.PleosVehicleModels.LocationResponse;
import org.openhab.binding.pleos.internal.api.model.PleosVehicleModels.LocationResponse.GpsLocation;
import org.openhab.binding.pleos.internal.api.model.PleosVehicleModels.LocationResponse.LocationData;
import org.openhab.binding.pleos.internal.api.model.PleosVehicleModels.PowertrainResponse;
import org.openhab.binding.pleos.internal.api.model.PleosVehicleModels.PowertrainResponse.DistanceInfo;
import org.openhab.binding.pleos.internal.api.model.PleosVehicleModels.PowertrainResponse.EngineInfo;
import org.openhab.binding.pleos.internal.api.model.PleosVehicleModels.PowertrainResponse.PowertrainData;
import org.openhab.binding.pleos.internal.api.model.PleosVehicleModels.VehicleStatusResponse;
import org.openhab.binding.pleos.internal.api.model.PleosVehicleModels.VehicleStatusResponse.ClimateControl;
import org.openhab.binding.pleos.internal.api.model.PleosVehicleModels.VehicleStatusResponse.SeatInfo;
import org.openhab.binding.pleos.internal.api.model.PleosVehicleModels.VehicleStatusResponse.TireRow;
import org.openhab.binding.pleos.internal.api.model.PleosVehicleModels.VehicleStatusResponse.ValueWithUnit;
import org.openhab.binding.pleos.internal.api.model.PleosVehicleModels.VehicleStatusResponse.VehicleStatusData;
import org.openhab.binding.pleos.internal.api.model.PleosVehicleModels.VehicleStatusResponse.WindshieldInfo;
import org.openhab.binding.pleos.internal.api.model.PleosVehicleModels.VehiclesResponse;
import org.openhab.binding.pleos.internal.api.model.PleosVehicleModels.VehiclesResponse.VehicleInfo;
import org.openhab.binding.pleos.internal.api.model.PleosVehicleModels.VehiclesResponse.VehiclesData;
import org.openhab.binding.pleos.internal.config.PleosVehicleConfiguration;
import org.openhab.binding.pleos.internal.model.VehicleType;
import org.openhab.core.library.CoreItemFactory;
import org.openhab.core.library.types.DateTimeType;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.PointType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.library.unit.ImperialUnits;
import org.openhab.core.library.unit.MetricPrefix;
import org.openhab.core.library.unit.SIUnits;
import org.openhab.core.library.unit.Units;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.Channel;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.BaseThingHandler;
import org.openhab.core.thing.binding.builder.ChannelBuilder;
import org.openhab.core.thing.binding.builder.ThingBuilder;
import org.openhab.core.thing.type.ChannelTypeUID;
import org.openhab.core.types.Command;
import org.openhab.core.types.RefreshType;
import org.openhab.core.types.State;
import org.openhab.core.types.UnDefType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.JsonElement;

/**
 * The {@link PleosVehicleHandler} cyclically retrieves vehicle data via the bridge's
 * {@link PleosApiClient} and updates the openHAB channels.
 *
 * @author Stephan Sandmann - Initial contribution
 * @author Marcus Better - Idea for createDynamicChannels and channelBuilder
 */
@NonNullByDefault
public class PleosVehicleHandler extends BaseThingHandler {

    private final Logger logger = LoggerFactory.getLogger(PleosVehicleHandler.class);

    private String vin = "";
    private volatile VehicleType vehicleType = VehicleType.UNKNOWN;

    private final Map<String, State> channelStateCache = new ConcurrentHashMap<>();

    private static final long REFRESH_DEBOUNCE_MS = 250;
    private final AtomicInteger refreshGeneration = new AtomicInteger();
    private volatile boolean active;
    private @Nullable ScheduledFuture<?> pendingRefresh;
    private boolean refreshRunning = false;
    private boolean refreshQueued = false;
    private final Object refreshLock = new Object();

    public PleosVehicleHandler(Thing thing) {
        super(thing);
    }

    @Override
    public void initialize() {
        logger.debug("Initializing Pleos Vehicle Handler for Thing: {}", getThing().getUID());
        synchronized (this) {
            active = false;
            cancelPendingRefresh();
        }

        channelStateCache.clear();
        PleosVehicleConfiguration config = getConfigAs(PleosVehicleConfiguration.class);
        String configuredVin = config.vin;
        if (configuredVin == null || configuredVin.isBlank()) {
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "@text/vehicle-handler.initialize.missing-vin");
            return;
        }
        this.vin = configuredVin.trim();

        Map<String, String> existingProps = getThing().getProperties();
        String cachedVin = existingProps.get(PROPERTY_VIN);

        if (this.vin.equalsIgnoreCase(cachedVin)) {
            this.vehicleType = VehicleType.fromApiValue(getThing().getProperties().get(PROPERTY_VEHICLE_TYPE));
        } else {
            this.vehicleType = VehicleType.UNKNOWN;
            List.of(PROPERTY_VIN, PROPERTY_VEHICLE_TYPE, PROPERTY_MODEL_NAME, PROPERTY_MODEL_CODE).stream()
                    .filter(existingProps::containsKey).forEach(key -> updateProperty(key, null));
        }
        if (this.vehicleType != VehicleType.UNKNOWN) {
            createDynamicChannels();
        }

        PleosAccountHandler accountHandler = getAccountHandler();
        if (accountHandler == null) {
            updateStatus(ThingStatusDetail.BRIDGE_OFFLINE);
            return;
        }

        updateStatus(ThingStatus.UNKNOWN);
        synchronized (this) {
            active = true;
            scheduleRefresh("initialize");
        }
    }

    @Override
    public void dispose() {
        logger.debug("Disposing PleosVehicleHandler – cancelling pending refresh");
        synchronized (this) {
            active = false;
            cancelPendingRefresh();
        }
        channelStateCache.clear();
        super.dispose();
    }

    @Override
    public void handleCommand(ChannelUID channelUID, Command command) {
        if (command instanceof RefreshType) {
            scheduleRefresh("refresh-command");
        }
    }

    public void refreshVehicleData() {
        scheduleRefresh("periodic");
    }

    private synchronized void cancelPendingRefresh() {
        refreshGeneration.incrementAndGet();
        ScheduledFuture<?> job = pendingRefresh;
        if (job != null && !job.isDone()) {
            job.cancel(false);
        }
        pendingRefresh = null;
        refreshRunning = false;
        refreshQueued = false;
    }

    /**
     * Schedule a refresh with a small debounce delay. The {@code cause} string is only used for logging.
     */
    private synchronized void scheduleRefresh(String cause) {
        if (!active) {
            logger.trace("Handler is not active – ignoring refresh request ({})", cause);
            return;
        }
        ScheduledFuture<?> job = pendingRefresh;
        // If a refresh is already queued we keep the first one.
        if (refreshRunning || (job != null && !job.isDone())) {
            refreshQueued = true;
            logger.trace("Refresh already running or scheduled – coalescing request ({})", cause);
            return;
        }
        int generation = refreshGeneration.get();
        logger.debug("Scheduling vehicle refresh ({})", cause);
        pendingRefresh = scheduler.schedule(() -> runRefresh(generation), REFRESH_DEBOUNCE_MS, TimeUnit.MILLISECONDS);
    }

    private void runRefresh(int generation) {
        synchronized (this) {
            if (!active || generation != refreshGeneration.get()) {
                return;
            }
            pendingRefresh = null;
            refreshRunning = true;
            refreshQueued = false;
        }

        try {
            PleosAccountHandler accountHandler = getAccountHandler();
            if (accountHandler == null) {
                synchronized (this) {
                    if (active && generation == refreshGeneration.get()) {
                        updateStatus(ThingStatusDetail.BRIDGE_OFFLINE);
                    }
                }
                return;
            }

            PleosApiClient apiClient = accountHandler.getApiClient();
            if (apiClient == null) {
                synchronized (this) {
                    if (active && generation == refreshGeneration.get() && accountHandler.getApiClient() == null) {
                        updateStatus(ThingStatusDetail.BRIDGE_OFFLINE);
                    }
                }
                return;
            }

            synchronized (refreshLock) {
                try {
                    if (!isRefreshValid(accountHandler, apiClient, generation)) {
                        return;
                    }
                    doRefreshVehicleData(accountHandler, apiClient, generation);
                } catch (PleosApiException e) {
                    runIfRefreshValid(accountHandler, apiClient, generation,
                            () -> handleApiException(accountHandler, apiClient, e));
                } catch (Exception e) {
                    runIfRefreshValid(accountHandler, apiClient, generation, () -> {
                        logger.error("Unexpected error while refreshing vehicle data", e);
                        updateStatus(ThingStatusDetail.COMMUNICATION_ERROR, e.getMessage());
                    });
                }
            }
        } finally {
            synchronized (this) {
                if (generation == refreshGeneration.get()) {
                    refreshRunning = false;
                    if (active && refreshQueued) {
                        refreshQueued = false;
                        logger.debug("Scheduling coalesced follow-up vehicle refresh");
                        pendingRefresh = scheduler.schedule(() -> runRefresh(generation), REFRESH_DEBOUNCE_MS,
                                TimeUnit.MILLISECONDS);
                    }
                }
            }
        }
    }

    /**
     * Retrieves all relevant endpoints for this vehicle.
     */
    private void doRefreshVehicleData(PleosAccountHandler accountHandler, PleosApiClient apiClient, int generation)
            throws PleosApiException {
        // If the car was added manually without using discovery, we determine the VehicleType on a one‑time basis.
        if (vehicleType == VehicleType.UNKNOWN && !resolveVehicleMetadata(accountHandler, apiClient, generation)) {
            return;
        }

        // --------------------------------------------------------------------
        // Fetch Driving first so sleepMode is known for this poll cycle before
        // evaluating zero values from Battery and Powertrain endpoints.
        // Each endpoint is called in its own try/catch so that a 4045
        // “no data available” does NOT abort the remaining updates.
        // --------------------------------------------------------------------
        AtomicBoolean vehicleAsleep = new AtomicBoolean(false);
        List<EndpointTask> tasks = new ArrayList<>(6);
        tasks.add(() -> fetchAndUpdate(accountHandler, apiClient, generation, "Driving",
                () -> apiClient.getOperationStatus(vin), resp -> updateDrivingStatus(resp, vehicleAsleep)));
        if (vehicleType.supportsCharging()) {
            tasks.add(() -> fetchAndUpdate(accountHandler, apiClient, generation, "Battery",
                    () -> apiClient.getBatteryStatus(vin), resp -> updateBatteryStatus(resp, vehicleAsleep.get())));
        }
        tasks.add(() -> fetchAndUpdate(accountHandler, apiClient, generation, "Powertrain",
                () -> apiClient.getPowertrainStatus(vin), resp -> updatePowertrainStatus(resp, vehicleAsleep.get())));
        tasks.add(() -> fetchAndUpdate(accountHandler, apiClient, generation, "Location",
                () -> apiClient.getLocationInfo(vin), this::updateLocationStatus));
        tasks.add(() -> fetchAndUpdate(accountHandler, apiClient, generation, "Vehicle-status",
                () -> apiClient.getVehicleStatus(vin), this::updateVehicleStatus));
        // Freezer is an optional feature; 4045 (no data) is expected if not equipped
        tasks.add(() -> fetchAndUpdate(accountHandler, apiClient, generation, "Freezer",
                () -> apiClient.getFreezerStatus(vin), this::updateFreezerStatus));

        boolean anyEndpointAllowed = false;
        for (EndpointTask task : tasks) {
            EndpointOutcome outcome = task.run();
            if (outcome == EndpointOutcome.INVALID) {
                return;
            }
            if (outcome == EndpointOutcome.ALLOWED) {
                anyEndpointAllowed = true;
            }
        }

        final boolean allowed = anyEndpointAllowed;
        runIfRefreshValid(accountHandler, apiClient, generation, () -> {
            if (!allowed) {
                updateStatus(ThingStatusDetail.AUTHORIZATION_PENDING,
                        "@text/vehicle-handler.status.missing-vehicle-consent");
                return;
            }

            if (getThing().getStatus() != ThingStatus.ONLINE) {
                updateStatus(ThingStatus.ONLINE);
            }
        });
    }

    private enum EndpointOutcome {
        ALLOWED,
        PERMISSION_DENIED,
        INVALID
    }

    @FunctionalInterface
    private interface EndpointTask {
        EndpointOutcome run() throws PleosApiException;
    }

    @FunctionalInterface
    private interface EndpointSupplier<T> {
        T get() throws PleosApiException;
    }

    private <T> EndpointOutcome fetchAndUpdate(PleosAccountHandler accountHandler, PleosApiClient apiClient,
            int generation, String endpointName, EndpointSupplier<T> fetcher, Consumer<T> updater)
            throws PleosApiException {
        if (!isRefreshValid(accountHandler, apiClient, generation)) {
            return EndpointOutcome.INVALID;
        }
        try {
            T response = fetcher.get();
            boolean published = runIfRefreshValid(accountHandler, apiClient, generation,
                    () -> updater.accept(response));
            return published ? EndpointOutcome.ALLOWED : EndpointOutcome.INVALID;
        } catch (PleosApiException e) {
            if (!isRefreshValid(accountHandler, apiClient, generation)) {
                return EndpointOutcome.INVALID;
            }
            if (e.isNoDataAvailable()) {
                logger.debug("{} endpoint for {} not available (4045): {}", endpointName, vin, e.getMessage());
                return EndpointOutcome.ALLOWED;
            }
            if (e.isPermissionDenied()) {
                logger.debug("{} endpoint for {} permission denied (403): {}", endpointName, vin, e.getMessage());
                return EndpointOutcome.PERMISSION_DENIED;
            }
            throw e;
        }
    }

    private boolean isRefreshValid(PleosAccountHandler accountHandler, PleosApiClient apiClient, int generation) {
        return active && generation == refreshGeneration.get() && accountHandler.isCurrentClient(apiClient);
    }

    private boolean runIfRefreshValid(PleosAccountHandler accountHandler, PleosApiClient apiClient, int generation,
            Runnable action) {
        boolean[] executed = { false };
        accountHandler.runIfCurrentClient(apiClient, () -> {
            synchronized (this) {
                if (active && generation == refreshGeneration.get()) {
                    action.run();
                    executed[0] = true;
                }
            }
        });
        return executed[0];
    }

    private void handleApiException(PleosAccountHandler accountHandler, PleosApiClient apiClient, PleosApiException e) {
        if (e.isAuthError()) {
            String msg = e.getMessage();
            if (accountHandler.handleFatalAuthError(apiClient, msg != null ? msg : "Authentication failed", false)) {
                updateStatus(ThingStatusDetail.BRIDGE_OFFLINE, msg);
            }
        } else if (e.isPermissionDenied()) {
            // 403 / 5006 on vehicle-data endpoints affects ONLY this vehicle -> Account polling stays alive!
            logger.debug("Vehicle {} permission denied: {}", vin, e.getMessage());
            updateStatus(ThingStatusDetail.AUTHORIZATION_PENDING,
                    "@text/vehicle-handler.status.missing-vehicle-consent");
        } else if (e.isUnregisteredVehicle()) {
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, e.getMessage());
        } else if (e.isNoDataAvailable()) {
            // Car is registered but has not yet transmitted any telematics data -> Thing remains ONLINE
            logger.debug("No telematics data available yet for VIN {} (code 4045).", vin);
            if (getThing().getStatus() != ThingStatus.ONLINE) {
                updateStatus(ThingStatus.ONLINE);
            }
        } else if (e.isInvalidParameter()) {
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "@text/vehicle-handler.status.invalid-vin");
        } else {
            updateStatus(ThingStatusDetail.COMMUNICATION_ERROR, e.getMessage());
        }
    }

    private boolean resolveVehicleMetadata(PleosAccountHandler accountHandler, PleosApiClient apiClient, int generation)
            throws PleosApiException {
        try {
            VehiclesResponse resp = apiClient.getVehicles();
            VehiclesData data = resp.data();
            List<VehicleInfo> vehicles = data != null ? data.vehicles() : null;
            if (vehicles == null) {
                return isRefreshValid(accountHandler, apiClient, generation);
            }
            VehicleInfo matched = null;
            for (VehicleInfo info : vehicles) {
                if (vin.equalsIgnoreCase(info.vin())) {
                    matched = info;
                    break;
                }
            }
            if (matched == null) {
                return isRefreshValid(accountHandler, apiClient, generation);
            }
            VehicleType detected = VehicleType.fromApiValue(matched.type());
            String sellname = matched.sellname();
            String modelCode = matched.name();
            return runIfRefreshValid(accountHandler, apiClient, generation, () -> {
                this.vehicleType = detected;

                Map<String, String> props = new HashMap<>(getThing().getProperties());
                props.put(PROPERTY_VEHICLE_TYPE, detected.name());
                props.put(PROPERTY_VIN, this.vin);
                if (sellname != null && !sellname.isBlank()) {
                    props.put(PROPERTY_MODEL_NAME, sellname.trim());
                }
                if (modelCode != null && !modelCode.isBlank()) {
                    props.put(PROPERTY_MODEL_CODE, modelCode.trim());
                }
                updateProperties(props);
                createDynamicChannels();
            });
        } catch (PleosApiException e) {
            if (!isRefreshValid(accountHandler, apiClient, generation)) {
                return false;
            }
            if (e.isAuthError()) {
                throw e;
            }
            if (e.isPermissionDenied()) {
                logger.debug("Account consent missing while loading vehicle list: {}", e.getMessage());
                runIfRefreshValid(accountHandler, apiClient, generation, () -> {
                    if (accountHandler.handleFatalAuthError(apiClient,
                            "@text/account-handler.status.missing-account-consent", true)) {
                        updateStatus(ThingStatusDetail.BRIDGE_OFFLINE,
                                "@text/account-handler.status.missing-account-consent");
                    }
                });
                return false;
            }
            logger.debug("Could not reload vehicle metadata for {}: {}", vin, e.getMessage());
        }
        return true;
    }

    private void createDynamicChannels() {
        if (vehicleType == VehicleType.UNKNOWN) {
            return;
        }

        final Thing thing = getThing();
        final ThingUID thingUID = thing.getUID();
        final Set<ChannelUID> existingChannels = thing.getChannels().stream().map(Channel::getUID)
                .collect(Collectors.toUnmodifiableSet());

        final List<ChannelBuilder> channelsToAdd = new ArrayList<>();
        final List<ChannelUID> channelsToRemove = new ArrayList<>();

        // Clean up obsolete channels from the "vehicle" group if they were defined in previous versions
        final List<String> obsoleteVehicleChannelIds = List.of(CHANNEL_SOC, CHANNEL_CAPACITY, CHANNEL_CHARGING,
                CHANNEL_PLUGIN, CHANNEL_CHARGE_STATUS, CHANNEL_REMAIN_TIME, CHANNEL_TARGET_SOC_STANDARD,
                CHANNEL_TARGET_SOC_QUICK, CHANNEL_FUEL_LEVEL);
        for (String chId : obsoleteVehicleChannelIds) {
            ChannelUID oldUID = new ChannelUID(thingUID, GROUP_VEHICLE, chId);
            if (existingChannels.contains(oldUID)) {
                channelsToRemove.add(oldUID);
            }
        }

        if (vehicleType.supportsCharging()) {
            final List<ChannelBuilder> chargingChannels = List.of(
                    buildChannel(GROUP_CHARGING, CHANNEL_SOC, CoreItemFactory.NUMBER + ":Dimensionless",
                            CHANNEL_TYPE_SOC),
                    buildChannel(GROUP_CHARGING, CHANNEL_CAPACITY, CoreItemFactory.NUMBER + ":Energy",
                            CHANNEL_TYPE_BATTERY_CAPACITY),
                    buildChannel(GROUP_CHARGING, CHANNEL_CHARGING, CoreItemFactory.SWITCH,
                            CHANNEL_TYPE_CHARGING_BOOLEAN),
                    buildChannel(GROUP_CHARGING, CHANNEL_PLUGIN, CoreItemFactory.STRING,
                            CHANNEL_TYPE_CHARGE_PLUGIN_ENUM),
                    buildChannel(GROUP_CHARGING, CHANNEL_CHARGE_STATUS, CoreItemFactory.STRING,
                            CHANNEL_TYPE_CHARGE_STATUS_ENUM),
                    buildChannel(GROUP_CHARGING, CHANNEL_REMAIN_TIME, CoreItemFactory.NUMBER + ":Time",
                            CHANNEL_TYPE_REMAIN_TIME),
                    buildChannel(GROUP_CHARGING, CHANNEL_TARGET_SOC_STANDARD, CoreItemFactory.NUMBER + ":Dimensionless",
                            CHANNEL_TYPE_TARGET_SOC_STANDARD),
                    buildChannel(GROUP_CHARGING, CHANNEL_TARGET_SOC_QUICK, CoreItemFactory.NUMBER + ":Dimensionless",
                            CHANNEL_TYPE_TARGET_SOC_QUICK));

            for (ChannelBuilder cb : chargingChannels) {
                Channel ch = cb.build();
                if (!existingChannels.contains(ch.getUID())) {
                    channelsToAdd.add(cb);
                }
            }
        } else {
            thing.getChannelsOfGroup(GROUP_CHARGING).stream().map(Channel::getUID).forEach(channelsToRemove::add);
        }

        if (vehicleType.supportsFuel()) {
            ChannelBuilder fuelChannel = buildChannel(GROUP_FUEL, CHANNEL_FUEL_LEVEL,
                    CoreItemFactory.NUMBER + ":Dimensionless", CHANNEL_TYPE_FUEL_LEVEL);
            Channel ch = fuelChannel.build();
            if (!existingChannels.contains(ch.getUID())) {
                channelsToAdd.add(fuelChannel);
            }
        } else {
            thing.getChannelsOfGroup(GROUP_FUEL).stream().map(Channel::getUID).forEach(channelsToRemove::add);
        }

        if (!channelsToAdd.isEmpty() || !channelsToRemove.isEmpty()) {
            final ThingBuilder thingBuilder = editThing();
            channelsToRemove.forEach(thingBuilder::withoutChannel);
            channelsToAdd.stream().map(ChannelBuilder::build).forEach(thingBuilder::withChannel);
            updateThing(thingBuilder.build());
        }
    }

    private ChannelBuilder buildChannel(String group, String channelId, String itemType, String channelTypeId) {
        ChannelUID channelUID = new ChannelUID(getThing().getUID(), group, channelId);
        ChannelTypeUID channelTypeUID = new ChannelTypeUID(BINDING_ID, channelTypeId);
        return ChannelBuilder.create(channelUID, itemType).withType(channelTypeUID);
    }

    void updateBatteryStatus(BatteryResponse response) {
        updateBatteryStatus(response, false);
    }

    private void updateBatteryStatus(BatteryResponse response, boolean vehicleAsleep) {
        BatteryData data = response.data();
        ChargeInfo charge = data != null ? data.charge() : null;
        if (charge == null) {
            logger.debug("BatteryResponse contained no charge info, keeping existing channel states");
            return;
        }

        // The API reports 0.0 for stateOfCharge while sleepMode is "on"; allow 0% when awake.
        updateQuantityChannel(GROUP_CHARGING, CHANNEL_SOC, charge.stateOfCharge(), Units.PERCENT, vehicleAsleep);
        String rawCapacity = charge.batteryCapacity();
        if (rawCapacity != null && !rawCapacity.isBlank()) {
            logger.debug("Received raw batteryCapacity value '{}' for VIN {} (conversion pending verification)",
                    rawCapacity, vin);
        }
        // Keep capacity UNDEF until the raw API unit (e.g., Wh vs. kJ) is confirmed with a real vehicle response
        updateChannel(GROUP_CHARGING, CHANNEL_CAPACITY, UnDefType.UNDEF);

        Boolean charging = charge.charging();
        updateChannelIfValid(GROUP_CHARGING, CHANNEL_CHARGING,
                charging != null ? OnOffType.from(charging) : UnDefType.UNDEF);

        String pluginRaw = charge.plugin();
        updateChannelIfValid(GROUP_CHARGING, CHANNEL_PLUGIN,
                pluginRaw != null ? new StringType(switch (pluginRaw.toLowerCase(Locale.ROOT)) {
                    case "connected" -> "PLUGGED";
                    case "invalid" -> "INVALID";
                    default -> "UNPLUGGED";
                }) : UnDefType.UNDEF);

        String statusRaw = charge.status();
        updateChannelIfValid(GROUP_CHARGING, CHANNEL_CHARGE_STATUS,
                statusRaw != null ? new StringType(switch (statusRaw.toLowerCase(Locale.ROOT)) {
                    case "charging" -> "CHARGING_AC";
                    case "fastcharging" -> "CHARGING_DC";
                    case "finished" -> "FINISHED";
                    case "reservedcharging" -> "WAITING_SCHEDULE";
                    default -> "NOT_CHARGING";
                }) : UnDefType.UNDEF);

        updateChannelIfValid(GROUP_CHARGING, CHANNEL_REMAIN_TIME,
                parseQuantityOrUndef(charge.remainTime(), Units.MINUTE));

        TargetSoC target = charge.targetStateOfCharge();
        updateQuantityChannel(GROUP_CHARGING, CHANNEL_TARGET_SOC_STANDARD, target != null ? target.standard() : null,
                Units.PERCENT, vehicleAsleep);
        updateQuantityChannel(GROUP_CHARGING, CHANNEL_TARGET_SOC_QUICK, target != null ? target.quick() : null,
                Units.PERCENT, vehicleAsleep);
    }

    private void updatePowertrainStatus(PowertrainResponse response, boolean vehicleAsleep) {
        PowertrainData data = response.data();
        if (data == null) {
            logger.debug("PowertrainResponse contained no data, keeping existing channel states");
            return;
        }

        EngineInfo engine = data.engine();
        if (vehicleType.supportsFuel() && engine != null) {
            updateQuantityChannel(GROUP_FUEL, CHANNEL_FUEL_LEVEL, engine.fuelLevel(), Units.PERCENT, vehicleAsleep);
        }

        List<DistanceInfo> distances = data.distanceToEmpties();
        if (distances != null && !distances.isEmpty()) {
            DistanceInfo primary = distances.get(0);
            Unit<?> distUnit = parseDistanceUnit(primary.unit());
            if (distUnit != null) {
                updateQuantityChannel(GROUP_VEHICLE, CHANNEL_DISTANCE_TO_EMPTY, primary.value(), distUnit,
                        vehicleAsleep);
            } else {
                logger.debug("Unsupported or missing distance unit for distanceToEmpty: {}", primary.unit());
                updateChannelValidated(GROUP_VEHICLE, CHANNEL_DISTANCE_TO_EMPTY, null);
            }

            String rawType = primary.type();
            if (rawType != null && !rawType.isBlank()) {
                String upper = rawType.toUpperCase(Locale.ROOT);
                // Normalize API value "ICE" to the channel option "GASOLINE"
                updateChannelIfValid(GROUP_VEHICLE, CHANNEL_DISTANCE_TYPE,
                        new StringType("ICE".equals(upper) ? "GASOLINE" : upper));
            } else {
                updateChannelIfValid(GROUP_VEHICLE, CHANNEL_DISTANCE_TYPE, UnDefType.UNDEF);
            }
        }
    }

    private void updateLocationStatus(LocationResponse response) {
        LocationData data = response.data();
        if (data == null) {
            logger.debug("LocationResponse contained no data, keeping existing channel states");
            return;
        }

        updateChannelIfValid(GROUP_VEHICLE, CHANNEL_LOCATION_LAST_UPDATE, parseDateTimeOrUndef(data.timestamp()));

        GpsLocation loc = data.location();
        if (loc == null) {
            logger.debug("LocationResponse contained no location info, keeping existing channel states");
            return;
        }

        Double lat = parseDouble(loc.latitude());
        Double lon = parseDouble(loc.longitude());
        Double alt = parseDouble(loc.altitude());

        if (lat != null && lon != null && (lat != 0.0 || lon != 0.0)) {
            updateChannelIfValid(GROUP_VEHICLE, CHANNEL_LATITUDE, new DecimalType(lat));
            updateChannelIfValid(GROUP_VEHICLE, CHANNEL_LONGITUDE, new DecimalType(lon));
            if (alt != null) {
                updateChannelIfValid(GROUP_VEHICLE, CHANNEL_ALTITUDE, new QuantityType<>(alt, SIUnits.METRE));
                updateChannelIfValid(GROUP_VEHICLE, CHANNEL_LOCATION,
                        new PointType(new DecimalType(lat), new DecimalType(lon), new DecimalType(alt)));
            } else {
                updateChannelIfValid(GROUP_VEHICLE, CHANNEL_ALTITUDE, UnDefType.UNDEF);
                updateChannelIfValid(GROUP_VEHICLE, CHANNEL_LOCATION,
                        new PointType(new DecimalType(lat), new DecimalType(lon)));
            }
        } else {
            updateChannelIfValid(GROUP_VEHICLE, CHANNEL_LATITUDE, UnDefType.UNDEF);
            updateChannelIfValid(GROUP_VEHICLE, CHANNEL_LONGITUDE, UnDefType.UNDEF);
            updateChannelIfValid(GROUP_VEHICLE, CHANNEL_ALTITUDE, UnDefType.UNDEF);
            updateChannelIfValid(GROUP_VEHICLE, CHANNEL_LOCATION, UnDefType.UNDEF);
        }

        updateChannelIfValid(GROUP_VEHICLE, CHANNEL_SPEED, toSpeedOrUndef(loc));

        Double heading = parseDouble(loc.heading());
        updateChannelIfValid(GROUP_VEHICLE, CHANNEL_HEADING,
                heading != null ? new QuantityType<>(heading.intValue(), Units.DEGREE_ANGLE) : UnDefType.UNDEF);
    }

    private void updateDrivingStatus(DrivingResponse response, AtomicBoolean vehicleAsleep) {
        DrivingData data = response.data();
        if (data == null) {
            logger.debug("DrivingResponse contained no location info, keeping existing channel states");
            return;
        }

        String sleepMode = data.sleepMode();
        boolean asleep = "on".equalsIgnoreCase(sleepMode);
        vehicleAsleep.set(asleep);
        updateChannelIfValid(GROUP_VEHICLE, CHANNEL_SLEEP_MODE,
                sleepMode != null ? new StringType(sleepMode.toUpperCase(Locale.ROOT)) : UnDefType.UNDEF);

        IgnitionInfo ignition = data.ignition();
        if (ignition != null) {
            String ignStatus = ignition.status();
            updateChannelIfValid(GROUP_VEHICLE, CHANNEL_IGNITION,
                    ignStatus != null ? new StringType(ignStatus.toUpperCase(Locale.ROOT)) : UnDefType.UNDEF);

            List<IgnitionDetail> details = ignition.ignitionDetails();
            if (details != null) {
                for (IgnitionDetail detail : details) {
                    String type = detail.type();
                    if (type == null) {
                        continue;
                    }
                    OnOffType state = OnOffType.from("on".equalsIgnoreCase(detail.status()));
                    switch (type.toLowerCase(Locale.ROOT)) {
                        case "acc" -> updateChannelIfValid(GROUP_VEHICLE, CHANNEL_IGNITION_ACC, state);
                        case "ign1" -> updateChannelIfValid(GROUP_VEHICLE, CHANNEL_IGNITION_IGN1, state);
                        case "ign3" -> updateChannelIfValid(GROUP_VEHICLE, CHANNEL_IGNITION_IGN3, state);
                        default -> {
                        }
                    }
                }
            }
        }

        OdometerInfo odo = data.odometer();
        if (odo != null) {
            Unit<?> odoUnit = parseDistanceUnit(odo.unit());
            if (odoUnit != null) {
                updateQuantityChannel(GROUP_VEHICLE, CHANNEL_ODOMETER, odo.value(), odoUnit, asleep);
            } else {
                logger.debug("Unsupported or missing odometer unit: {}", odo.unit());
                updateChannelValidated(GROUP_VEHICLE, CHANNEL_ODOMETER, null);
            }
        }

        TransmissionInfo trans = data.transmission();
        Boolean parking = trans != null ? trans.parkingPosition() : null;
        updateChannelIfValid(GROUP_VEHICLE, CHANNEL_PARKING_POSITION,
                parking != null ? OnOffType.from(parking) : UnDefType.UNDEF);

        updateChannelIfValid(GROUP_VEHICLE, CHANNEL_LAST_UPDATE, parseDateTimeOrUndef(data.timestamp()));
    }

    private void updateVehicleStatus(VehicleStatusResponse response) {
        VehicleStatusData data = response.data();
        if (data == null) {
            logger.debug("VehicleStatusResponse contained no data, keeping existing channel states");
            return;
        }

        List<LeftRightRow<String>> doors = data.doors();
        LeftRightRow<String> frontDoors = (doors != null && !doors.isEmpty()) ? doors.get(0) : null;
        LeftRightRow<String> rearDoors = (doors != null && doors.size() > 1) ? doors.get(1) : null;

        updateChannelIfValid(GROUP_DOORS, CHANNEL_DOOR_FRONT_LEFT,
                toUpperStringOrUndef(frontDoors != null ? frontDoors.left() : null));
        updateChannelIfValid(GROUP_DOORS, CHANNEL_DOOR_FRONT_RIGHT,
                toUpperStringOrUndef(frontDoors != null ? frontDoors.right() : null));
        updateChannelIfValid(GROUP_DOORS, CHANNEL_DOOR_REAR_LEFT,
                toUpperStringOrUndef(rearDoors != null ? rearDoors.left() : null));
        updateChannelIfValid(GROUP_DOORS, CHANNEL_DOOR_REAR_RIGHT,
                toUpperStringOrUndef(rearDoors != null ? rearDoors.right() : null));
        updateChannelIfValid(GROUP_DOORS, CHANNEL_HOOD, toUpperStringOrUndef(data.hood()));
        updateChannelIfValid(GROUP_DOORS, CHANNEL_TRUNK, toUpperStringOrUndef(data.trunk()));
        updateChannelIfValid(GROUP_DOORS, CHANNEL_SUNROOF, toUpperStringOrUndef(data.sunroof()));

        List<TireRow> tires = data.tire();
        updateTireRow(tires != null && !tires.isEmpty() ? tires.get(0) : null, CHANNEL_TIRE_PRESSURE_FRONT_LEFT,
                CHANNEL_TIRE_PRESSURE_FRONT_RIGHT);
        updateTireRow(tires != null && tires.size() > 1 ? tires.get(1) : null, CHANNEL_TIRE_PRESSURE_REAR_LEFT,
                CHANNEL_TIRE_PRESSURE_REAR_RIGHT);

        List<String> warnings = data.warnings();
        if (warnings != null) {
            updateChannelIfValid(GROUP_WARNINGS, CHANNEL_WARNING_LOW_FUEL,
                    OnOffType.from(warnings.contains("lowFuel")));
            updateChannelIfValid(GROUP_WARNINGS, CHANNEL_WARNING_SMARTKEY_BATTERY,
                    OnOffType.from(warnings.contains("smartKeyBattery")));
            updateChannelIfValid(GROUP_WARNINGS, CHANNEL_WARNING_WASH_FLUID,
                    OnOffType.from(warnings.contains("washFluid")));
            updateChannelIfValid(GROUP_WARNINGS, CHANNEL_WARNING_BRAKE_OIL,
                    OnOffType.from(warnings.contains("brakeOil")));
            updateChannelIfValid(GROUP_WARNINGS, CHANNEL_WARNING_ENGINE_OIL,
                    OnOffType.from(warnings.contains("engineOil")));
            updateChannelIfValid(GROUP_WARNINGS, CHANNEL_WARNING_LAMP_HEADLAMP,
                    OnOffType.from(warnings.contains("frontHeadLamp")));
            updateChannelIfValid(GROUP_WARNINGS, CHANNEL_WARNING_LAMP_TURN_FRONT_LEFT,
                    OnOffType.from(warnings.contains("frontLeftTurnSignal")));
            updateChannelIfValid(GROUP_WARNINGS, CHANNEL_WARNING_LAMP_TURN_FRONT_RIGHT,
                    OnOffType.from(warnings.contains("frontRightTurnSignal")));
            updateChannelIfValid(GROUP_WARNINGS, CHANNEL_WARNING_LAMP_STOP_REAR_LEFT,
                    OnOffType.from(warnings.contains("rearLeftStopLamp")));
            updateChannelIfValid(GROUP_WARNINGS, CHANNEL_WARNING_LAMP_STOP_REAR_RIGHT,
                    OnOffType.from(warnings.contains("rearRightStopLamp")));
            updateChannelIfValid(GROUP_WARNINGS, CHANNEL_WARNING_LAMP_TURN_REAR_LEFT,
                    OnOffType.from(warnings.contains("rearLeftTurnSignal")));
            updateChannelIfValid(GROUP_WARNINGS, CHANNEL_WARNING_LAMP_TURN_REAR_RIGHT,
                    OnOffType.from(warnings.contains("rearRightTurnSignal")));

            updateChannelIfValid(GROUP_TIRES, CHANNEL_TIRE_WARNING_FL,
                    OnOffType.from(warnings.contains("tirePressureFrontLeft")));
            updateChannelIfValid(GROUP_TIRES, CHANNEL_TIRE_WARNING_FR,
                    OnOffType.from(warnings.contains("tirePressureFrontRight")));
            updateChannelIfValid(GROUP_TIRES, CHANNEL_TIRE_WARNING_RL,
                    OnOffType.from(warnings.contains("tirePressureRearLeft")));
            updateChannelIfValid(GROUP_TIRES, CHANNEL_TIRE_WARNING_RR,
                    OnOffType.from(warnings.contains("tirePressureRearRight")));
            updateChannelIfValid(GROUP_TIRES, CHANNEL_TIRE_WARNING_LOW_GENERIC,
                    OnOffType.from(warnings.contains("tirePressureLow")));
        }

        ClimateControl climate = data.climateControl();
        if (climate != null) {
            updateChannelIfValid(GROUP_CLIMATE, CHANNEL_CLIMATE_MODE, toUpperStringOrUndef(climate.mode()));
            updateChannelIfValid(GROUP_CLIMATE, CHANNEL_CLIMATE_STATUS,
                    climate.status() != null ? OnOffType.from("on".equalsIgnoreCase(climate.status()))
                            : UnDefType.UNDEF);
            Integer speed = climate.speed();
            updateChannelIfValid(GROUP_CLIMATE, CHANNEL_CLIMATE_SPEED,
                    speed != null ? new DecimalType(speed) : UnDefType.UNDEF);
            updateChannelIfValid(GROUP_CLIMATE, CHANNEL_CLIMATE_TARGET_TEMP,
                    toTemperatureOrUndef(climate.temperature()));
        }

        WindshieldInfo windshield = data.windshield();
        updateChannelIfValid(GROUP_CLIMATE, CHANNEL_WINDSHIELD_HEATER,
                (windshield != null && windshield.defrost() != null)
                        ? OnOffType.from("on".equalsIgnoreCase(windshield.defrost()))
                        : UnDefType.UNDEF);

        updateChannelIfValid(GROUP_CLIMATE, CHANNEL_STEERING_WHEEL_HEATER,
                data.steeringWheelHeat() != null ? OnOffType.from("on".equalsIgnoreCase(data.steeringWheelHeat()))
                        : UnDefType.UNDEF);

        updateChannelIfValid(GROUP_CLIMATE, CHANNEL_OUTSIDE_TEMPERATURE,
                toTemperatureOrUndef(data.outsideTemperature()));

        List<LeftRightRow<SeatInfo>> seats = data.seats();
        LeftRightRow<SeatInfo> frontSeats = (seats != null && !seats.isEmpty()) ? seats.get(0) : null;
        LeftRightRow<SeatInfo> rearSeats = (seats != null && seats.size() > 1) ? seats.get(1) : null;

        updateSeatSide(frontSeats != null ? frontSeats.left() : null, CHANNEL_SEAT_FRONT_LEFT_HEAT,
                CHANNEL_SEAT_FRONT_LEFT_VENT);
        updateSeatSide(frontSeats != null ? frontSeats.right() : null, CHANNEL_SEAT_FRONT_RIGHT_HEAT,
                CHANNEL_SEAT_FRONT_RIGHT_VENT);
        updateSeatSide(rearSeats != null ? rearSeats.left() : null, CHANNEL_SEAT_REAR_LEFT_HEAT,
                CHANNEL_SEAT_REAR_LEFT_VENT);
        updateSeatSide(rearSeats != null ? rearSeats.right() : null, CHANNEL_SEAT_REAR_RIGHT_HEAT,
                CHANNEL_SEAT_REAR_RIGHT_VENT);
    }

    private void updateFreezerStatus(FreezerResponse response) {
        FreezerData data = response.data();
        FreezerInfo freezer = data != null ? data.freezer() : null;
        if (freezer == null) {
            logger.debug("FreezerResponse contained no freezer info, keeping existing channel states");
            return;
        }
        String status = freezer.status();
        updateChannelIfValid(GROUP_FREEZER, CHANNEL_FREEZER_ACTIVE,
                status != null ? OnOffType.from("on".equalsIgnoreCase(status)) : UnDefType.UNDEF);
        Double temp = freezer.temperature();
        updateChannelIfValid(GROUP_FREEZER, CHANNEL_FREEZER_TEMPERATURE,
                temp != null ? new QuantityType<>(temp, SIUnits.CELSIUS) : UnDefType.UNDEF);
    }

    private void updateChannelIfValid(String groupId, String channelId, State state) {
        updateChannelValidated(groupId, channelId, state != UnDefType.UNDEF ? state : null);
    }

    private void updateQuantityChannel(String groupId, String channelId, @Nullable String raw, Unit<?> unit,
            boolean ignoreZero) {
        updateQuantityChannel(groupId, channelId, parseDouble(raw), unit, ignoreZero);
    }

    private void updateQuantityChannel(String groupId, String channelId, @Nullable Double val, Unit<?> unit,
            boolean ignoreZero) {
        if (val != null && (ignoreZero ? val > 0.0 : val >= 0.0)) {
            updateChannelValidated(groupId, channelId, new QuantityType<>(val, unit));
        } else {
            updateChannelValidated(groupId, channelId, null);
        }
    }

    private void updateChannelValidated(String groupId, String channelId, @Nullable State validState) {
        String fullChannelId = groupId + "#" + channelId;
        if (validState != null) {
            updateChannel(groupId, channelId, validState);
        } else if (!channelStateCache.containsKey(fullChannelId)) {
            updateChannel(groupId, channelId, UnDefType.UNDEF);
        } else {
            logger.debug("Ignoring null/invalid value for {}", fullChannelId);
        }
    }

    private void updateChannel(String groupId, String channelId, State state) {
        String fullChannelId = groupId + "#" + channelId;
        State previous = channelStateCache.put(fullChannelId, state);
        if (!state.equals(previous)) {
            updateState(new ChannelUID(getThing().getUID(), groupId, channelId), state);
        }
    }

    static @Nullable Unit<?> parseDistanceUnit(@Nullable String rawUnit) {
        if (rawUnit == null) {
            return null;
        }
        return switch (rawUnit.trim().toLowerCase(Locale.ROOT)) {
            case "km", "kilometer", "kilometers", "kilometre", "kilometres" -> MetricPrefix.KILO(SIUnits.METRE);
            case "m", "meter", "meters", "metre", "metres" -> SIUnits.METRE;
            case "mi", "mile", "miles" -> ImperialUnits.MILE;
            case "ft", "foot", "feet" -> ImperialUnits.FOOT;
            default -> null;
        };
    }

    static @Nullable Unit<?> parseSpeedUnit(@Nullable String rawUnit) {
        if (rawUnit == null || rawUnit.isBlank()) {
            // Fallback for plain values without an explicit unit
            return SIUnits.KILOMETRE_PER_HOUR;
        }
        return switch (rawUnit.trim().toLowerCase(Locale.ROOT)) {
            case "km/h", "kmh", "kph" -> SIUnits.KILOMETRE_PER_HOUR;
            case "mph", "mi/h" -> ImperialUnits.MILES_PER_HOUR;
            case "m/s", "mps" -> Units.METRE_PER_SECOND;
            default -> null;
        };
    }

    static State toSpeedOrUndef(@Nullable GpsLocation loc) {
        if (loc == null) {
            return UnDefType.UNDEF;
        }
        Double val = parseDouble(loc.extractRawSpeed());
        if (val == null) {
            return UnDefType.UNDEF;
        }
        Unit<?> unit = parseSpeedUnit(loc.extractSpeedUnit());
        return unit != null ? new QuantityType<>(val, unit) : UnDefType.UNDEF;
    }

    private void updateTireRow(@Nullable TireRow row, String leftChannel, String rightChannel) {
        String unit = row != null ? row.unit() : null;
        if (row == null || unit == null) {
            updateChannelIfValid(GROUP_TIRES, leftChannel, UnDefType.UNDEF);
            updateChannelIfValid(GROUP_TIRES, rightChannel, UnDefType.UNDEF);
            return;
        }
        String apiUnit = unit.toLowerCase(Locale.ROOT);
        Unit<?> uomUnit = switch (apiUnit) {
            case "kpa" -> MetricPrefix.KILO(SIUnits.PASCAL);
            case "psi" -> ImperialUnits.POUND_FORCE_SQUARE_INCH;
            default -> Units.BAR;
        };
        updateChannelIfValid(GROUP_TIRES, leftChannel, formatTireValue(row.left(), apiUnit, uomUnit));
        updateChannelIfValid(GROUP_TIRES, rightChannel, formatTireValue(row.right(), apiUnit, uomUnit));
    }

    static State formatTireValue(@Nullable Double raw, String apiUnit, Unit<?> uomUnit) {
        // 255 is the API sentinel value for an unavailable tire pressure sensor; <= 0 is an API sleep dummy
        if (raw == null || raw <= 0.0 || raw == 255.0) {
            return UnDefType.UNDEF;
        }
        // Pleos API reports kPa in steps of 5 and bar in tenths
        double scaled = switch (apiUnit) {
            case "kpa" -> raw * 5.0;
            case "bar" -> raw / 10.0;
            default -> raw;
        };
        return new QuantityType<>(scaled, uomUnit);
    }

    private void updateSeatSide(@Nullable SeatInfo seat, String heatChannel, String ventChannel) {
        updateChannelIfValid(GROUP_SEATS, heatChannel, resolveSeatLevel(seat != null ? seat.heat() : null));
        updateChannelIfValid(GROUP_SEATS, ventChannel, resolveSeatLevel(seat != null ? seat.ventilation() : null));
    }

    // Pleos API may return seat levels either as numeric codes (0-3) or as strings
    static State resolveSeatLevel(@Nullable JsonElement element) {
        if (element == null || element.isJsonNull() || !element.isJsonPrimitive()) {
            return UnDefType.UNDEF;
        }
        var primitive = element.getAsJsonPrimitive();
        if (primitive.isNumber()) {
            return new StringType(switch (primitive.getAsInt()) {
                case 1 -> "LOW";
                case 2 -> "MIDDLE";
                case 3 -> "HIGH";
                default -> "OFF";
            });
        }
        if (primitive.isString()) {
            return new StringType(switch (primitive.getAsString().toUpperCase(Locale.ROOT).trim()) {
                case "LOW", "1" -> "LOW";
                case "MIDDLE", "MID", "MEDIUM", "2" -> "MIDDLE";
                case "HIGH", "3" -> "HIGH";
                default -> "OFF";
            });
        }
        return UnDefType.UNDEF;
    }

    static State toTemperatureOrUndef(@Nullable ValueWithUnit temp) {
        if (temp == null) {
            return UnDefType.UNDEF;
        }
        Double val = temp.value();
        if (val == null) {
            return UnDefType.UNDEF;
        }
        Unit<?> unit = "F".equalsIgnoreCase(temp.unit()) ? ImperialUnits.FAHRENHEIT : SIUnits.CELSIUS;
        return new QuantityType<>(val, unit);
    }

    private State toUpperStringOrUndef(@Nullable String raw) {
        return (raw != null && !raw.isBlank()) ? new StringType(raw.toUpperCase(Locale.ROOT)) : UnDefType.UNDEF;
    }

    private State parseQuantityOrUndef(@Nullable String raw, Unit<?> unit) {
        Double val = parseDouble(raw);
        return val != null ? new QuantityType<>(val, unit) : UnDefType.UNDEF;
    }

    static @Nullable Double parseDouble(@Nullable String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        // Pleos API uses "-" to indicate an unavailable numeric value
        if (trimmed.isEmpty() || "-".equals(trimmed)) {
            return null;
        }
        try {
            return Double.parseDouble(trimmed);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private State parseDateTimeOrUndef(@Nullable String rawTimestamp) {
        if (rawTimestamp == null || rawTimestamp.isBlank()) {
            return UnDefType.UNDEF;
        }
        try {
            return new DateTimeType(rawTimestamp);
        } catch (IllegalArgumentException e) {
            return UnDefType.UNDEF;
        }
    }

    private @Nullable PleosAccountHandler getAccountHandler() {
        Bridge bridge = getBridge();
        if (bridge != null && bridge.getHandler() instanceof PleosAccountHandler handler) {
            return handler;
        }
        return null;
    }
}

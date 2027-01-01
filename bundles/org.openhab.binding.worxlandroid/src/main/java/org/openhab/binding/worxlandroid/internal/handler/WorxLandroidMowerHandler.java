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
package org.openhab.binding.worxlandroid.internal.handler;

import static org.openhab.binding.worxlandroid.internal.WorxLandroidBindingConstants.*;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Collection;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.IntStream;

import javax.measure.Unit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.worxlandroid.internal.api.WebApiException;
import org.openhab.binding.worxlandroid.internal.api.dto.ProductItemStatus;
import org.openhab.binding.worxlandroid.internal.cloud.PositecApiException;
import org.openhab.binding.worxlandroid.internal.codes.WorxLandroidActionCodes;
import org.openhab.binding.worxlandroid.internal.codes.WorxLandroidDayCodes;
import org.openhab.binding.worxlandroid.internal.codes.WorxLandroidModeCodes;
import org.openhab.binding.worxlandroid.internal.codes.WorxLandroidStatusCodes;
import org.openhab.binding.worxlandroid.internal.config.MowerConfiguration;
import org.openhab.binding.worxlandroid.internal.model.AutoScheduleState;
import org.openhab.binding.worxlandroid.internal.model.DeviceCapability;
import org.openhab.binding.worxlandroid.internal.model.FirmwareState;
import org.openhab.binding.worxlandroid.internal.model.LawnState;
import org.openhab.binding.worxlandroid.internal.model.LocationState;
import org.openhab.binding.worxlandroid.internal.model.ModuleState;
import org.openhab.binding.worxlandroid.internal.model.MowerSnapshot;
import org.openhab.binding.worxlandroid.internal.model.ScheduleModel;
import org.openhab.binding.worxlandroid.internal.model.ScheduleSlot;
import org.openhab.binding.worxlandroid.internal.model.WarrantyState;
import org.openhab.binding.worxlandroid.internal.model.ZoneState;
import org.openhab.binding.worxlandroid.internal.protocol.Protocol1Codec;
import org.openhab.binding.worxlandroid.internal.protocol.ProtocolCodec;
import org.openhab.binding.worxlandroid.internal.protocol.ProtocolCodecFactory;
import org.openhab.binding.worxlandroid.internal.protocol.ScheduleCodec;
import org.openhab.binding.worxlandroid.internal.protocol.ScheduleCodec.ScheduleWindow;
import org.openhab.core.i18n.TimeZoneProvider;
import org.openhab.core.library.types.DateTimeType;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.PointType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.library.unit.MetricPrefix;
import org.openhab.core.library.unit.SIUnits;
import org.openhab.core.library.unit.Units;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.binding.BaseThingHandler;
import org.openhab.core.thing.binding.ThingHandlerService;
import org.openhab.core.thing.binding.builder.ThingBuilder;
import org.openhab.core.types.Command;
import org.openhab.core.types.RefreshType;
import org.openhab.core.types.State;
import org.openhab.core.types.UnDefType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonSyntaxException;

/**
 * The {@link WorxLandroidMowerHandler} manages a single Positec mower Thing,
 * updating channels from
 * immutable {@link MowerSnapshot} states and dispatching commands through
 * {@link ProtocolCodec}.
 *
 * @author Nils Billing - Initial contribution
 * @author Pauli Anttila - Thread-safe MowerSnapshot, ProtocolCodec, and
 *         unit-safe command handling
 */
@NonNullByDefault
public class WorxLandroidMowerHandler extends BaseThingHandler implements ThingHandlerHelper {
    private static final String POLL_PAYLOAD = "{\"cmd\":0}";
    private static final int INITIAL_RETRY_DELAY_SECONDS = 15;
    private static final int MAX_RETRY_DELAY_SECONDS = 300;
    private static final int RATE_LIMIT_RETRY_DELAY_SECONDS = 900;
    private static final DateTimeFormatter HH_MM = DateTimeFormatter.ofPattern("HH:mm");
    private static final List<Integer> MULTI_ZONE_DISABLED = List.of(0, 0, 0, 0);
    private static final List<Integer> MULTI_ZONE_DEFAULT_ENABLE = List.of(1, 0, 0, 0);
    private static final Set<WorxLandroidStatusCodes> ZONE_START_PENDING_STATES = EnumSet.of(
            WorxLandroidStatusCodes.HOME, WorxLandroidStatusCodes.START_SEQUENCE, WorxLandroidStatusCodes.LEAVING_HOME,
            WorxLandroidStatusCodes.SEARCHING_ZONE);

    private final Logger logger = LoggerFactory.getLogger(WorxLandroidMowerHandler.class);
    private final TimeZoneProvider timeZoneProvider;
    private final AtomicReference<@Nullable MowerSnapshot> snapshotRef = new AtomicReference<>();
    private final Object lifecycleLock = new Object();
    private final AtomicLong nextGeneration = new AtomicLong(0);

    private volatile long activeGeneration = 0;
    private volatile ProtocolCodec codec;
    private volatile @Nullable Future<?> initJob;
    private volatile @Nullable ScheduledFuture<?> initRetryJob;
    private volatile @Nullable ScheduledFuture<?> refreshJob;
    private volatile @Nullable ScheduledFuture<?> pollingJob;
    private volatile @Nullable ScheduledFuture<?> zoneStartJob;
    private volatile @Nullable ScheduledFuture<?> offlineRecoveryJob;
    private volatile String subscribedTopic = "";
    private int lastEnabledTimeExtension = 0;
    private @Nullable List<Integer> savedZoneMeters;
    private @Nullable List<Integer> pendingRestoreZoneMeters;

    public WorxLandroidMowerHandler(Thing thing, TimeZoneProvider timeZoneProvider) {
        this(thing, timeZoneProvider, ProtocolCodecFactory.forProtocol(0));
    }

    public WorxLandroidMowerHandler(Thing thing, TimeZoneProvider timeZoneProvider, ProtocolCodec codec) {
        super(thing);
        this.timeZoneProvider = timeZoneProvider;
        this.codec = codec;
    }

    @Override
    public Collection<Class<? extends ThingHandlerService>> getServices() {
        return Set.of(WorxLandroidActions.class);
    }

    @Override
    public void initialize() {
        MowerConfiguration config = getConfigAs(MowerConfiguration.class);
        synchronized (lifecycleLock) {
            activeGeneration = 0;
            stopInitJobLocked();
            stopInitRetryJobLocked();
            stopScheduledJobsLocked();

            if (config.serialNumber.isBlank()) {
                updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "@text/conf-error-no-serial");
                return;
            }

            long generation = nextGeneration.incrementAndGet();
            activeGeneration = generation;
            Bridge bridge = getBridge();
            WorxLandroidBridgeHandler bridgeHandler = getBridgeHandler(bridge, WorxLandroidBridgeHandler.class);
            if (bridge != null && bridge.getStatus() == ThingStatus.ONLINE && bridgeHandler != null) {
                initJob = scheduler
                        .submit(() -> initializeData(generation, bridgeHandler, config, INITIAL_RETRY_DELAY_SECONDS));
            } else {
                updateStatus(ThingStatusDetail.BRIDGE_OFFLINE, "");
            }
        }
    }

    @Override
    public void dispose() {
        synchronized (lifecycleLock) {
            activeGeneration = 0;
            stopInitJobLocked();
            stopInitRetryJobLocked();
            stopScheduledJobsLocked();
        }
        restorePendingZonesIfNeeded();
        unsubscribeFromBridge();
        snapshotRef.set(null);
        super.dispose();
    }

    private boolean isActive(long generation) {
        return generation != 0 && activeGeneration == generation;
    }

    private void stopInitJobLocked() {
        Future<?> job = initJob;
        if (job != null) {
            job.cancel(true);
            initJob = null;
        }
    }

    private void stopInitRetryJobLocked() {
        ScheduledFuture<?> job = initRetryJob;
        if (job != null) {
            job.cancel(true);
            initRetryJob = null;
        }
    }

    public String getSerialNumber() {
        return getConfigAs(MowerConfiguration.class).serialNumber;
    }

    private void stopScheduledJobsLocked() {
        ScheduledFuture<?> job = refreshJob;
        if (job != null) {
            job.cancel(true);
            refreshJob = null;
        }

        job = pollingJob;
        if (job != null) {
            job.cancel(true);
            pollingJob = null;
        }

        job = zoneStartJob;
        if (job != null) {
            job.cancel(true);
            zoneStartJob = null;
        }

        job = offlineRecoveryJob;
        if (job != null) {
            job.cancel(true);
            offlineRecoveryJob = null;
        }
    }

    private void unsubscribeFromBridge() {
        String topic = subscribedTopic;
        subscribedTopic = "";
        if (!topic.isEmpty()) {
            WorxLandroidBridgeHandler bridgeHandler = findBridgeHandler(getBridge(), WorxLandroidBridgeHandler.class);
            if (bridgeHandler != null) {
                bridgeHandler.unsubscribeMower(topic);
            }
        }
    }

    private void restorePendingZonesIfNeeded() {
        List<Integer> restore = pendingRestoreZoneMeters;
        MowerSnapshot snapshot = snapshotRef.get();
        if (restore != null && snapshot != null) {
            pendingRestoreZoneMeters = null;
            publishCommand(snapshot, codec.encodeZones(restore), false);
        }
    }

    private void initializeData(long generation, WorxLandroidBridgeHandler bridgeHandler, MowerConfiguration config,
            int retryDelaySeconds) {
        if (!isActive(generation)) {
            return;
        }
        logger.debug("Initializing WorxLandroidMowerHandler for serial number '{}'", config.serialNumber);
        try {
            ProductItemStatus product = bridgeHandler.retrieveDeviceStatus(config.serialNumber);
            if (!isActive(generation) || product == null) {
                return;
            }
            ProtocolCodec resolvedCodec = ProtocolCodecFactory.forProtocol(product.protocol);
            MowerSnapshot snapshot = resolvedCodec.decodeFromRest(product, bridgeHandler.getCloudType(),
                    timeZoneProvider.getTimeZone(), snapshotRef.get());
            snapshot = enrichFirmwareInfo(bridgeHandler, snapshot);
            if (!isActive(generation)) {
                return;
            }
            setChannelsAndProperties(snapshot, bridgeHandler.getCloudType().getVendorName());

            synchronized (lifecycleLock) {
                if (!isActive(generation)) {
                    return;
                }
                stopInitRetryJobLocked();
                unsubscribeFromBridge();
                this.codec = resolvedCodec;
                snapshotRef.set(snapshot);
                rememberTimeExtension(snapshot);
                updateChannelsFromSnapshot(snapshot);

                if (!snapshot.commandOutTopic().isBlank()) {
                    subscribedTopic = snapshot.commandOutTopic();
                    bridgeHandler.subscribeMower(snapshot.commandOutTopic(),
                            payload -> onMqttMessage(generation, config, payload));
                }
                updateChannelOnOff(GROUP_AWS, CHANNEL_CONNECTED, bridgeHandler.isMqttConnected());
                updateStatus(snapshot.online() ? ThingStatus.ONLINE : ThingStatus.OFFLINE);
                startScheduledJobsLocked(generation, bridgeHandler, config);
            }
        } catch (PositecApiException e) {
            synchronized (lifecycleLock) {
                if (!isActive(generation)) {
                    return;
                }
                logger.warn("Failed to initialize mower {} ({}): {}", config.serialNumber, getThing().getUID(),
                        e.getMessage());
                updateStatus(ThingStatusDetail.COMMUNICATION_ERROR, e.getMessage());
                if (!e.isAuthError() && !e.isNotFound()) {
                    int delay = e.isRateLimited() ? RATE_LIMIT_RETRY_DELAY_SECONDS : retryDelaySeconds;
                    scheduleInitRetryLocked(generation, config, delay);
                }
            }
        } catch (WebApiException e) {
            synchronized (lifecycleLock) {
                if (!isActive(generation)) {
                    return;
                }
                logger.warn("Failed to initialize mower {} ({}): {}", config.serialNumber, getThing().getUID(),
                        e.getMessage());
                updateStatus(ThingStatusDetail.COMMUNICATION_ERROR, e.getMessage());
                scheduleInitRetryLocked(generation, config, retryDelaySeconds);
            }
        }
    }

    private void scheduleInitRetryLocked(long generation, MowerConfiguration config, int delaySeconds) {
        if (!isActive(generation)) {
            return;
        }
        stopInitRetryJobLocked();
        int nextDelay = Math.min(delaySeconds * 2, MAX_RETRY_DELAY_SECONDS);
        logger.debug("Scheduling mower {} initialization retry in {} seconds", getThing().getUID(), delaySeconds);
        initRetryJob = scheduler.schedule(() -> {
            if (!isActive(generation)) {
                return;
            }
            Bridge bridge = getBridge();
            WorxLandroidBridgeHandler bridgeHandler = getBridgeHandler(bridge, WorxLandroidBridgeHandler.class);
            if (isActive(generation) && bridge != null && bridge.getStatus() == ThingStatus.ONLINE
                    && bridgeHandler != null) {
                initializeData(generation, bridgeHandler, config, nextDelay);
            }
        }, delaySeconds, TimeUnit.SECONDS);
    }

    private void setChannelsAndProperties(MowerSnapshot snapshot, String vendorName) {
        ThingBuilder thingBuilder = editThing();
        Set<ChannelUID> toRemove = new HashSet<>();

        if (!snapshot.hasCapability(DeviceCapability.LOCK)) {
            toRemove.add(getChannelUID(GROUP_COMMON, CHANNEL_LOCK));
        }
        if (!snapshot.hasCapability(DeviceCapability.RAIN_DELAY)) {
            toRemove.add(getChannelUID(GROUP_RAIN, CHANNEL_DELAY));
        }
        if (!snapshot.hasCapability(DeviceCapability.RAIN_SENSOR)) {
            toRemove.addAll(getChannelUIDs(GROUP_RAIN, Set.of(CHANNEL_RAIN_STATE, CHANNEL_RAIN_COUNTER)));
        }
        if (!snapshot.hasCapability(DeviceCapability.MULTI_ZONE)) {
            toRemove.add(getChannelUID(GROUP_MULTI_ZONES, CHANNEL_ENABLE));
            toRemove.add(getChannelUID(GROUP_MULTI_ZONES, CHANNEL_LAST_ZONE));
            IntStream.range(0, ZoneState.P0_ZONE_COUNT).forEach(
                    index -> toRemove.add(getChannelUID(GROUP_MULTI_ZONES, CHANNEL_PREFIX_ZONE.formatted(index + 1))));
            IntStream.range(0, ZoneState.P0_ALLOCATION_COUNT).forEach(index -> toRemove
                    .add(getChannelUID(GROUP_MULTI_ZONES, CHANNEL_PREFIX_ALLOCATION.formatted(index))));
        }
        if (!snapshot.hasCapability(DeviceCapability.ONE_TIME_SCHEDULE)) {
            toRemove.addAll(getChannelUIDs(GROUP_ONE_TIME, Set.of(CHANNEL_DURATION, CHANNEL_EDGECUT)));
        }
        if (!snapshot.hasCapability(DeviceCapability.PARTY_MODE)) {
            toRemove.add(getChannelUID(GROUP_SCHEDULE, CHANNEL_MODE));
        }
        if (snapshot.protocol() != 0) {
            toRemove.add(getChannelUID(GROUP_SCHEDULE, CHANNEL_TIME_EXTENSION));
        }
        if (!snapshot.hasCapability(DeviceCapability.TWO_SLOT_SCHEDULE)) {
            EnumSet.allOf(WorxLandroidDayCodes.class).stream()
                    .map(dayCode -> "%s2".formatted(dayCode.getDescription().toLowerCase(Locale.ROOT)))
                    .forEach(groupName -> toRemove.addAll(getChannelUIDs(groupName,
                            Set.of(CHANNEL_ENABLE, CHANNEL_DURATION, CHANNEL_EDGECUT, CHANNEL_TIME))));
        }
        if (!snapshot.hasCapability(DeviceCapability.TORQUE)) {
            toRemove.add(getChannelUID(GROUP_MODULES, CHANNEL_TORQUE));
        }
        if (!snapshot.hasCapability(DeviceCapability.ACS)) {
            toRemove.add(getChannelUID(GROUP_MODULES, CHANNEL_ACS));
        }
        if (!snapshot.hasCapability(DeviceCapability.OFF_LIMITS)) {
            toRemove.addAll(getChannelUIDs(GROUP_MODULES, Set.of(CHANNEL_OFF_LIMITS, CHANNEL_OFF_LIMITS_SHORTCUT)));
        }
        if (!snapshot.hasCapability(DeviceCapability.POSITION_LIGHT)) {
            toRemove.add(getChannelUID(GROUP_MODULES, CHANNEL_POSITION_LIGHT));
        }
        if (!snapshot.hasCapability(DeviceCapability.CUTTING_HEIGHT)) {
            toRemove.add(getChannelUID(GROUP_MODULES, CHANNEL_CUTTING_HEIGHT));
        }
        if (!snapshot.hasCapability(DeviceCapability.BORDER_CUT_SETTINGS)) {
            toRemove.addAll(getChannelUIDs(GROUP_MODULES, Set.of(CHANNEL_CUT_OVER_BORDER, CHANNEL_BORDER_DISTANCE)));
        }
        if (!snapshot.hasCapability(DeviceCapability.GPS)) {
            toRemove.add(getChannelUID(GROUP_LOCATION, CHANNEL_GPS));
        }
        if (!snapshot.hasCapability(DeviceCapability.AUTO_SCHEDULE)) {
            toRemove.addAll(getChannelUIDs(GROUP_AUTO_SCHEDULE,
                    Set.of(CHANNEL_ENABLE, CHANNEL_AUTO_BOOST, CHANNEL_AUTO_EXCLUDE_NIGHTS, CHANNEL_AUTO_IRRIGATION)));
        }

        toRemove.forEach(thingBuilder::withoutChannel);
        updateThing(thingBuilder.build());

        Map<String, String> properties = new HashMap<>();
        properties.put(Thing.PROPERTY_MAC_ADDRESS, snapshot.macAddress());
        properties.put(Thing.PROPERTY_VENDOR, vendorName);
        properties.put(Thing.PROPERTY_FIRMWARE_VERSION, snapshot.firmwareVersion());
        properties.put("productId", snapshot.id());
        properties.put("protocol", Integer.toString(snapshot.protocol()));
        properties.put("language", snapshot.language());
        properties.put("timeZone", snapshot.timeZone().getId());
        properties.put("mqtt_endpoint", snapshot.mqttEndpoint());
        if (!snapshot.uuid().isBlank()) {
            properties.put("uuid", snapshot.uuid());
        }

        WarrantyState warranty = snapshot.warranty();
        properties.put("warrantyRegistered", Boolean.toString(warranty.registered()));
        Instant expiresAt = warranty.expiresAt();
        if (expiresAt != null) {
            properties.put("warrantyExpiresAt", expiresAt.toString());
        }
        Boolean expired = warranty.expired();
        if (expired != null) {
            properties.put("warrantyExpired", expired.toString());
        }

        LawnState lawn = snapshot.lawn();
        if (lawn.sizeSqm() > 0) {
            properties.put("lawnSize", String.format(Locale.ROOT, "%.0f m\u00B2", lawn.sizeSqm()));
        }
        if (lawn.perimeterMeters() > 0) {
            properties.put("lawnPerimeter", String.format(Locale.ROOT, "%.0f m", lawn.perimeterMeters()));
        }

        updateProperties(properties);
    }

    private void startScheduledJobsLocked(long generation, WorxLandroidBridgeHandler bridgeHandler,
            MowerConfiguration config) {
        stopScheduledJobsLocked();
        if (config.refreshStatusInterval > 0) {
            refreshJob = scheduler.scheduleWithFixedDelay(() -> {
                if (!isActive(generation)) {
                    return;
                }
                try {
                    ProductItemStatus product = bridgeHandler.retrieveDeviceStatus(config.serialNumber);
                    if (!isActive(generation)) {
                        return;
                    }
                    updateChannelDateTime(GROUP_COMMON, CHANNEL_ONLINE_TIMESTAMP, Instant.now());
                    boolean isOnline = product != null && product.online;
                    updateChannelOnOff(GROUP_COMMON, CHANNEL_ONLINE, isOnline);
                    snapshotRef.updateAndGet(
                            current -> current != null && current.online() != isOnline ? current.withOnline(isOnline)
                                    : current);
                    updateStatus(isOnline ? ThingStatus.ONLINE : ThingStatus.OFFLINE);
                } catch (WebApiException e) {
                    logger.debug("Refreshing Thing {} failed, handler might be OFFLINE", config.serialNumber);
                }
            }, 3, config.refreshStatusInterval, TimeUnit.SECONDS);
        }

        if (config.pollingInterval > 0) {
            pollingJob = scheduler.scheduleWithFixedDelay(() -> {
                if (!isActive(generation)) {
                    return;
                }
                MowerSnapshot current = snapshotRef.get();
                if (current != null) {
                    publishCommand(current, POLL_PAYLOAD, true);
                }
            }, 5, config.pollingInterval, TimeUnit.SECONDS);
        }
    }

    @Override
    public void bridgeStatusChanged(ThingStatusInfo bridgeStatusInfo) {
        synchronized (lifecycleLock) {
            if (activeGeneration == 0) {
                return;
            }
            long generation = nextGeneration.incrementAndGet();
            activeGeneration = generation;
            stopInitJobLocked();
            stopInitRetryJobLocked();
            stopScheduledJobsLocked();
            if (bridgeStatusInfo.getStatus() == ThingStatus.ONLINE) {
                MowerConfiguration config = getConfigAs(MowerConfiguration.class);
                if (config.serialNumber.isBlank()) {
                    updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "@text/conf-error-no-serial");
                    return;
                }
                WorxLandroidBridgeHandler bridgeHandler = getBridgeHandler(getBridge(),
                        WorxLandroidBridgeHandler.class);
                if (bridgeHandler != null) {
                    initJob = scheduler.submit(
                            () -> initializeData(generation, bridgeHandler, config, INITIAL_RETRY_DELAY_SECONDS));
                }
            } else {
                updateChannelOnOff(GROUP_AWS, CHANNEL_CONNECTED, false);
                updateStatus(ThingStatusDetail.BRIDGE_OFFLINE, "");
            }
        }
    }

    public void onDeviceRefreshed(ProductItemStatus product) {
        if (activeGeneration == 0) {
            return;
        }
        updateChannelDateTime(GROUP_COMMON, CHANNEL_ONLINE_TIMESTAMP, Instant.now());
        boolean isOnline = product.online;
        updateChannelOnOff(GROUP_COMMON, CHANNEL_ONLINE, isOnline);
        snapshotRef.updateAndGet(
                current -> current != null && current.online() != isOnline ? current.withOnline(isOnline) : current);
        updateStatus(isOnline ? ThingStatus.ONLINE : ThingStatus.OFFLINE);
    }

    public void onMqttConnectionChanged(boolean connected) {
        if (activeGeneration == 0) {
            return;
        }
        updateChannelOnOff(GROUP_AWS, CHANNEL_CONNECTED, connected);
    }

    @Override
    public void handleCommand(ChannelUID channelUID, Command command) {
        if (command instanceof RefreshType) {
            MowerSnapshot current = snapshotRef.get();
            if (current != null) {
                refreshChannelGroup(current, channelUID.getGroupId());
            }
            return;
        }
        WorxLandroidBridgeHandler bridgeHandler = getBridgeHandler(getBridge(), WorxLandroidBridgeHandler.class);
        if (bridgeHandler == null) {
            logger.error("No bridgeHandler available for {}", getThing().getUID());
            return;
        }
        if (!isOnline()) {
            logger.warn("handleCommand mower: {} is offline!", getThing().getUID());
            return;
        }
        MowerSnapshot snapshot = snapshotRef.get();
        if (snapshot == null) {
            return;
        }
        dispatchCommand(snapshot, channelUID.getGroupId(), channelUID.getIdWithoutGroup(), command);
    }

    void dispatchCommand(MowerSnapshot snapshot, @Nullable String groupId, String channelId, Command command) {
        try {
            if (GROUP_MULTI_ZONES.equals(groupId)) {
                handleMultiZonesCommand(snapshot, channelId, command);
            } else if (GROUP_AWS.equals(groupId)) {
                handleAwsCommand(snapshot, channelId);
            } else if (GROUP_SCHEDULE.equals(groupId)) {
                handleScheduleCommand(snapshot, channelId, command);
            } else if (GROUP_ONE_TIME.equals(groupId)) {
                handleOneTimeSchedule(snapshot, channelId, command);
            } else if (GROUP_COMMON.equals(groupId)) {
                handleCommonGroup(snapshot, channelId, command);
            } else if (GROUP_MODULES.equals(groupId)) {
                handleModulesCommand(snapshot, channelId, command);
            } else if (GROUP_FIRMWARE.equals(groupId)) {
                handleFirmwareCommand(snapshot, channelId, command);
            } else if (GROUP_AUTO_SCHEDULE.equals(groupId)) {
                handleAutoScheduleCommand(snapshot, channelId, command);
            } else if (groupId != null && groupId.contains("day")) {
                handleDayScheduleCommand(snapshot, groupId, channelId, command);
            } else if (CHANNEL_DELAY.equals(channelId)) {
                int minutes = commandToInt(command, Units.MINUTE);
                publishCommand(snapshot, codec.encodeRainDelay(minutes), false);
            } else if (CHANNEL_BLADE_TIME.equals(channelId) || CHANNEL_CHARGE_CYCLES.equals(channelId)) {
                resetStat(channelId, snapshot.serialNumber());
            } else {
                logger.debug("Command for channel {}:{} not supported: {}", groupId, channelId, command);
            }
        } catch (NumberFormatException e) {
            logger.warn("Ignoring invalid numeric command '{}' on channel {}:{}", command, groupId, channelId);
        }
    }

    private void handleAwsCommand(MowerSnapshot snapshot, String channelId) {
        if (CHANNEL_POLL.equals(channelId)) {
            publishCommand(snapshot, POLL_PAYLOAD, true);
            updateChannelOnOff(GROUP_AWS, CHANNEL_POLL, false);
        } else {
            logger.warn("No action identified on channel {}", channelId);
        }
    }

    private void handleCommonGroup(MowerSnapshot snapshot, String channelId, Command command) {
        if (CHANNEL_ACTION.equals(channelId)) {
            try {
                WorxLandroidActionCodes actionCode = WorxLandroidActionCodes
                        .valueOf(command.toString().toUpperCase(Locale.ROOT));
                String payload = actionCode == WorxLandroidActionCodes.EDGE_CUT ? codec.encodeEdgeCut()
                        : codec.encodeAction(actionCode);
                publishCommand(snapshot, payload, false);
            } catch (IllegalArgumentException e) {
                logger.warn("Unsupported action command '{}' on {}", command, getThing().getUID());
            }
        } else if (CHANNEL_LOCK.equals(channelId)) {
            publishCommand(snapshot, codec.encodeLock(OnOffType.ON.equals(command)), false);
        } else if (CHANNEL_ENABLE.equals(channelId)) {
            boolean enable = OnOffType.ON.equals(command);
            ScheduleModel updated = snapshot.protocol() == 0
                    ? snapshot.schedule().withTimeExtension(enable ? lastEnabledTimeExtension : -100)
                    : snapshot.schedule().withEnabled(enable);
            publishCommand(snapshot,
                    codec.encodeSchedule(updated, snapshot.hasCapability(DeviceCapability.TWO_SLOT_SCHEDULE)), false);
        } else {
            logger.warn("No action identified for command {} on channel {}", command, channelId);
        }
    }

    private void handleOneTimeSchedule(MowerSnapshot snapshot, String channelId, Command command) {
        if (CHANNEL_DURATION.equals(channelId)) {
            int minutes = commandToInt(command, Units.MINUTE);
            publishCommand(snapshot, codec.encodeOneTimeSchedule(false, minutes), false);
        } else if (CHANNEL_EDGECUT.equals(channelId)) {
            publishCommand(snapshot, codec.encodeOneTimeSchedule(OnOffType.ON.equals(command), 0), false);
        } else {
            logger.warn("No action identified for command {} on channel {}", command, channelId);
        }
    }

    private void handleScheduleCommand(MowerSnapshot snapshot, String channelId, Command command) {
        if (CHANNEL_MODE.equals(channelId)) {
            try {
                WorxLandroidModeCodes modeCode = WorxLandroidModeCodes
                        .valueOf(command.toString().toUpperCase(Locale.ROOT));
                publishCommand(snapshot, codec.encodePartyMode(modeCode == WorxLandroidModeCodes.PARTY), false);
            } catch (IllegalArgumentException e) {
                logger.warn("Unsupported schedule mode '{}' on {}", command, getThing().getUID());
            }
        } else if (CHANNEL_TIME_EXTENSION.equals(channelId)) {
            int percent = commandToInt(command, Units.PERCENT);
            ScheduleModel updated = snapshot.schedule().withTimeExtension(percent);
            publishCommand(snapshot,
                    codec.encodeSchedule(updated, snapshot.hasCapability(DeviceCapability.TWO_SLOT_SCHEDULE)), false);
        } else {
            logger.warn("No action identified for command {} on channel {}", command, channelId);
        }
    }

    private void handleMultiZonesCommand(MowerSnapshot snapshot, String channelId, Command command) {
        if (snapshot.protocol() != 0) {
            logger.warn("Legacy multi-zone channel '{}' is not supported on Protocol {} mowers", channelId,
                    snapshot.protocol());
            return;
        }
        ZoneState zones = snapshot.zones();
        if (CHANNEL_ENABLE.equals(channelId)) {
            boolean enable = OnOffType.ON.equals(command);
            List<Integer> targetMeters;
            if (!enable) {
                if (zones.isMultiZoneEnabled()) {
                    savedZoneMeters = zones.startingPoints();
                }
                targetMeters = MULTI_ZONE_DISABLED;
            } else {
                List<Integer> saved = savedZoneMeters;
                targetMeters = saved != null && !saved.isEmpty() ? saved : MULTI_ZONE_DEFAULT_ENABLE;
            }
            publishCommand(snapshot, codec.encodeZones(targetMeters), false);
        } else if (channelId.startsWith("zone-")) {
            int zoneIndex = Integer.parseInt(channelId.split("-")[1]) - 1;
            int meters = commandToInt(command, SIUnits.METRE);
            List<Integer> updated = zones.withUpdatedStartingPoint(zoneIndex, meters);
            publishCommand(snapshot, codec.encodeZones(updated), false);
        } else if (channelId.startsWith("allocation-")) {
            int allocationIndex = Integer.parseInt(channelId.split("-")[1]);
            int zone = commandToInt(command, Units.ONE);
            List<Integer> updated = zones.withUpdatedAllocation(allocationIndex, zone);
            publishCommand(snapshot, codec.encodeZoneAllocations(updated), false);
        } else if (CHANNEL_LAST_ZONE.equals(channelId)) {
            startZoneImmediately(snapshot, commandToInt(command, Units.ONE));
        } else {
            logger.warn("No action identified for command {} on channel {}", command, channelId);
        }
    }

    private void startZoneImmediately(MowerSnapshot snapshot, int zoneIndex) {
        if (snapshot.statusCode() != WorxLandroidStatusCodes.HOME) {
            logger.warn("Zone can only be started when mower is HOME (current status: {})", snapshot.statusCode());
            return;
        }
        List<Integer> currentMeters = snapshot.zones().startingPoints();
        if (zoneIndex < 0 || zoneIndex >= currentMeters.size() || currentMeters.get(zoneIndex) <= 0) {
            logger.warn("Zone {} is not defined or has distance 0m", zoneIndex);
            return;
        }
        int targetMeter = currentMeters.get(zoneIndex);
        pendingRestoreZoneMeters = currentMeters;
        publishCommand(snapshot, codec.encodeZones(List.of(targetMeter, targetMeter, targetMeter, targetMeter)), false);
        long generation = activeGeneration;
        synchronized (lifecycleLock) {
            if (!isActive(generation)) {
                return;
            }
            ScheduledFuture<?> existing = zoneStartJob;
            if (existing != null) {
                existing.cancel(false);
            }
            zoneStartJob = scheduler.schedule(() -> {
                if (!isActive(generation)) {
                    return;
                }
                MowerSnapshot latest = snapshotRef.get();
                if (latest != null) {
                    publishCommand(latest, codec.encodeAction(WorxLandroidActionCodes.START), false);
                }
            }, 2, TimeUnit.SECONDS);
        }
    }

    private void handleDayScheduleCommand(MowerSnapshot snapshot, String groupId, String channelId, Command command) {
        boolean isSlot2 = groupId.endsWith("2");
        int slotIndex = isSlot2 ? 1 : 0;
        String dayName = isSlot2 ? groupId.substring(0, groupId.length() - 1) : groupId;
        WorxLandroidDayCodes dayCode;
        try {
            dayCode = WorxLandroidDayCodes.valueOf(dayName.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            logger.warn("Unknown schedule day group '{}'", groupId);
            return;
        }

        Optional<ScheduleSlot> maybeSlot = snapshot.schedule().getSlot(dayCode.code, slotIndex);
        ScheduleSlot current = maybeSlot.isPresent() ? maybeSlot.get()
                : new ScheduleSlot(dayCode.code, slotIndex, LocalTime.MIDNIGHT, 0, false, List.of(), false);

        ScheduleSlot updated;
        if (CHANNEL_ENABLE.equals(channelId)) {
            boolean enable = OnOffType.ON.equals(command);
            updated = enable && current.durationMinutes() == 0 ? current.withDuration(30).withEnabled(true)
                    : current.withEnabled(enable);
        } else if (CHANNEL_TIME.equals(channelId)) {
            LocalTime startTime = parseTimeCommand(command, snapshot);
            if (startTime == null) {
                logger.warn("Incorrect time command {} on channel {}:{}", command, groupId, channelId);
                return;
            }
            updated = current.withStartTime(startTime);
        } else if (CHANNEL_DURATION.equals(channelId)) {
            int minutes = commandToInt(command, Units.MINUTE);
            updated = current.withDuration(minutes).withEnabled(minutes > 0);
        } else if (CHANNEL_EDGECUT.equals(channelId)) {
            updated = current.withEdgecut(OnOffType.ON.equals(command));
        } else {
            logger.warn("Unsupported schedule channel {}:{}", groupId, channelId);
            return;
        }

        ScheduleModel updatedSchedule = snapshot.schedule().withUpdatedSlot(updated);
        publishCommand(snapshot,
                codec.encodeSchedule(updatedSchedule, snapshot.hasCapability(DeviceCapability.TWO_SLOT_SCHEDULE)),
                false);
    }

    private @Nullable LocalTime parseTimeCommand(Command command, MowerSnapshot snapshot) {
        if (command instanceof DateTimeType dateTime) {
            return dateTime.getInstant().atZone(snapshot.timeZone()).toLocalTime().withSecond(0).withNano(0);
        }
        if (command instanceof StringType stringType) {
            try {
                return LocalTime.parse(stringType.toString(), HH_MM);
            } catch (DateTimeParseException e) {
                return null;
            }
        }
        return null;
    }

    static int commandToInt(Command command, Unit<?> targetUnit) {
        if (command instanceof QuantityType<?> quantity) {
            QuantityType<?> converted = quantity.toUnit(targetUnit);
            return converted != null ? (int) Math.round(converted.doubleValue())
                    : (int) Math.round(quantity.doubleValue());
        }
        if (command instanceof DecimalType decimal) {
            return (int) Math.round(decimal.doubleValue());
        }
        return (int) Math.round(Double.parseDouble(command.toString().trim()));
    }

    private void onMqttMessage(long generation, MowerConfiguration config, String messagePayload) {
        if (!isActive(generation)) {
            return;
        }
        logger.debug("onMessage: {}", messagePayload);
        MowerSnapshot previous = snapshotRef.get();
        WorxLandroidBridgeHandler bridgeHandler = getBridgeHandler(getBridge(), WorxLandroidBridgeHandler.class);
        if (previous == null || bridgeHandler == null) {
            return;
        }
        try {
            JsonElement parsed = JsonParser.parseString(messagePayload);
            if (!parsed.isJsonObject()) {
                return;
            }
            boolean wasOffline = !previous.online();
            MowerSnapshot updated = codec.decodeFromMqtt(parsed.getAsJsonObject(), previous,
                    bridgeHandler.getCloudType());
            if (wasOffline) {
                updated = updated.withOnline(true);
            }
            snapshotRef.set(updated);
            rememberTimeExtension(updated);
            checkPendingZoneRestore(updated);
            updateChannelsFromSnapshot(updated);
            if (wasOffline) {
                updateStatus(ThingStatus.ONLINE);
                scheduleOfflineRecoveryRefresh(generation, config, bridgeHandler);
            }
        } catch (JsonSyntaxException e) {
            logger.warn("Error parsing incoming MQTT message: {}", e.getMessage());
        }
    }

    private void scheduleOfflineRecoveryRefresh(long generation, MowerConfiguration config,
            WorxLandroidBridgeHandler bridgeHandler) {
        synchronized (lifecycleLock) {
            if (!isActive(generation) || offlineRecoveryJob != null) {
                return;
            }
            offlineRecoveryJob = scheduler.schedule(() -> {
                offlineRecoveryJob = null;
                if (isActive(generation)) {
                    initializeData(generation, bridgeHandler, config, INITIAL_RETRY_DELAY_SECONDS);
                }
            }, 2, TimeUnit.SECONDS);
        }
    }

    private void checkPendingZoneRestore(MowerSnapshot snapshot) {
        List<Integer> restore = pendingRestoreZoneMeters;
        if (restore != null && !ZONE_START_PENDING_STATES.contains(snapshot.statusCode())) {
            pendingRestoreZoneMeters = null;
            publishCommand(snapshot, codec.encodeZones(restore), false);
        }
    }

    private void rememberTimeExtension(MowerSnapshot snapshot) {
        int ext = snapshot.schedule().timeExtension();
        if (ext != -100) {
            lastEnabledTimeExtension = ext;
        }
    }

    private void refreshChannelGroup(MowerSnapshot snapshot, @Nullable String groupId) {
        if (groupId == null) {
            updateChannelsFromSnapshot(snapshot);
        } else if (GROUP_COMMON.equals(groupId)) {
            updateChannelEnum(GROUP_COMMON, CHANNEL_STATUS_CODE, snapshot.statusCode());
            updateChannelEnum(GROUP_COMMON, CHANNEL_ERROR_CODE, snapshot.errorCode());
            updateChannelOnOff(GROUP_COMMON, CHANNEL_ONLINE, snapshot.online());
            updateChannelOnOff(GROUP_COMMON, CHANNEL_ENABLE, snapshot.schedule().enabled());
            if (snapshot.hasCapability(DeviceCapability.LOCK)) {
                updateChannelOnOff(GROUP_COMMON, CHANNEL_LOCK, snapshot.locked());
            }
        } else if (GROUP_ORIENTATION.equals(groupId)) {
            updateChannelQuantity(GROUP_ORIENTATION, CHANNEL_PITCH, snapshot.orientation().pitch(), Units.DEGREE_ANGLE);
            updateChannelQuantity(GROUP_ORIENTATION, CHANNEL_ROLL, snapshot.orientation().roll(), Units.DEGREE_ANGLE);
            updateChannelQuantity(GROUP_ORIENTATION, CHANNEL_YAW, snapshot.orientation().yaw(), Units.DEGREE_ANGLE);
        } else if (GROUP_BATTERY.equals(groupId)) {
            updateChannelDecimal(GROUP_BATTERY, CHANNEL_CHARGE_CYCLES, snapshot.battery().getCurrentCycles());
            updateChannelDecimal(GROUP_BATTERY, CHANNEL_CHARGE_CYCLES_TOTAL, snapshot.battery().totalCycles());
            updateChannelQuantity(GROUP_BATTERY, CHANNEL_TEMPERATURE, snapshot.battery().temperature(),
                    SIUnits.CELSIUS);
            updateChannelQuantity(GROUP_BATTERY, CHANNEL_VOLTAGE, snapshot.battery().voltage(), Units.VOLT);
            updateChannelDecimal(GROUP_BATTERY, CHANNEL_LEVEL, snapshot.battery().level());
            Boolean charging = snapshot.battery().charging();
            if (charging != null) {
                updateChannelOnOff(GROUP_BATTERY, CHANNEL_CHARGING, charging);
            }
        } else if (GROUP_METRICS.equals(groupId)) {
            updateChannelQuantity(GROUP_METRICS, CHANNEL_BLADE_TIME, snapshot.metrics().getCurrentBladeTime(),
                    Units.MINUTE);
            updateChannelQuantity(GROUP_METRICS, CHANNEL_BLADE_TIME_TOTAL, snapshot.metrics().totalBladeTime(),
                    Units.MINUTE);
            updateChannelQuantity(GROUP_METRICS, CHANNEL_DISTANCE, snapshot.metrics().totalDistance(), SIUnits.METRE);
            updateChannelQuantity(GROUP_METRICS, CHANNEL_TOTAL_TIME, snapshot.metrics().totalWorkTime(), Units.MINUTE);
        } else if (GROUP_RAIN.equals(groupId)) {
            if (snapshot.hasCapability(DeviceCapability.RAIN_SENSOR)) {
                Boolean raining = snapshot.rain().raining();
                if (raining != null) {
                    updateChannelOnOff(GROUP_RAIN, CHANNEL_RAIN_STATE, raining);
                }
                updateChannelQuantity(GROUP_RAIN, CHANNEL_RAIN_COUNTER, snapshot.rain().counterMinutes(), Units.MINUTE);
            }
            if (snapshot.hasCapability(DeviceCapability.RAIN_DELAY)) {
                updateChannelQuantity(GROUP_RAIN, CHANNEL_DELAY, snapshot.rain().delayMinutes(), Units.MINUTE);
            }
        } else if (GROUP_WIFI.equals(groupId)) {
            updateChannelQuantity(GROUP_WIFI, CHANNEL_RSSI, snapshot.rssi(), Units.DECIBEL_MILLIWATTS);
            updateChannelDecimal(GROUP_WIFI, CHANNEL_WIFI_QUALITY, snapshot.getWifiQuality());
        } else if (GROUP_CONFIG.equals(groupId)) {
            Instant updated = snapshot.lastUpdated();
            if (updated != null) {
                updateChannelDateTime(GROUP_CONFIG, CHANNEL_TIMESTAMP, updated);
            }
            updateChannelDecimal(GROUP_CONFIG, CHANNEL_COMMAND, snapshot.lastCommand());
        } else if (GROUP_AWS.equals(groupId)) {
            WorxLandroidBridgeHandler bridgeHandler = findBridgeHandler(getBridge(), WorxLandroidBridgeHandler.class);
            updateChannelOnOff(GROUP_AWS, CHANNEL_CONNECTED, bridgeHandler != null && bridgeHandler.isMqttConnected());
        } else if (GROUP_MULTI_ZONES.equals(groupId)) {
            if (snapshot.hasCapability(DeviceCapability.MULTI_ZONE)) {
                ZoneState zones = snapshot.zones();
                updateChannelOnOff(GROUP_MULTI_ZONES, CHANNEL_ENABLE, zones.isMultiZoneEnabled());
                updateChannelDecimal(GROUP_MULTI_ZONES, CHANNEL_LAST_ZONE, zones.getCurrentZone().orElse(null));
                for (int i = 0; i < Math.min(ZoneState.P0_ZONE_COUNT, zones.startingPoints().size()); i++) {
                    updateChannelQuantity(GROUP_MULTI_ZONES, CHANNEL_PREFIX_ZONE.formatted(i + 1),
                            zones.startingPoints().get(i), SIUnits.METRE);
                }
                for (int i = 0; i < Math.min(ZoneState.P0_ALLOCATION_COUNT, zones.allocations().size()); i++) {
                    updateChannelDecimal(GROUP_MULTI_ZONES, CHANNEL_PREFIX_ALLOCATION.formatted(i),
                            zones.allocations().get(i));
                }
            }
        } else if (GROUP_SCHEDULE.equals(groupId) || GROUP_ONE_TIME.equals(groupId) || groupId.contains("day")) {
            updateScheduleChannels(snapshot);
        } else {
            updateExtendedChannels(snapshot);
        }
    }

    private void updateChannelsFromSnapshot(MowerSnapshot snapshot) {
        updateChannelQuantity(GROUP_ORIENTATION, CHANNEL_PITCH, snapshot.orientation().pitch(), Units.DEGREE_ANGLE);
        updateChannelQuantity(GROUP_ORIENTATION, CHANNEL_ROLL, snapshot.orientation().roll(), Units.DEGREE_ANGLE);
        updateChannelQuantity(GROUP_ORIENTATION, CHANNEL_YAW, snapshot.orientation().yaw(), Units.DEGREE_ANGLE);
        updateChannelEnum(GROUP_COMMON, CHANNEL_STATUS_CODE, snapshot.statusCode());
        updateChannelEnum(GROUP_COMMON, CHANNEL_ERROR_CODE, snapshot.errorCode());
        updateChannelOnOff(GROUP_COMMON, CHANNEL_ONLINE, snapshot.online());
        updateChannelOnOff(GROUP_COMMON, CHANNEL_ENABLE, snapshot.schedule().enabled());

        if (snapshot.hasCapability(DeviceCapability.LOCK)) {
            updateChannelOnOff(GROUP_COMMON, CHANNEL_LOCK, snapshot.locked());
        }

        updateChannelDecimal(GROUP_BATTERY, CHANNEL_CHARGE_CYCLES, snapshot.battery().getCurrentCycles());
        updateChannelDecimal(GROUP_BATTERY, CHANNEL_CHARGE_CYCLES_TOTAL, snapshot.battery().totalCycles());
        updateChannelQuantity(GROUP_BATTERY, CHANNEL_TEMPERATURE, snapshot.battery().temperature(), SIUnits.CELSIUS);
        updateChannelQuantity(GROUP_BATTERY, CHANNEL_VOLTAGE, snapshot.battery().voltage(), Units.VOLT);
        updateChannelDecimal(GROUP_BATTERY, CHANNEL_LEVEL, snapshot.battery().level());
        Boolean charging = snapshot.battery().charging();
        if (charging != null) {
            updateChannelOnOff(GROUP_BATTERY, CHANNEL_CHARGING, charging);
        }

        updateChannelQuantity(GROUP_METRICS, CHANNEL_BLADE_TIME, snapshot.metrics().getCurrentBladeTime(),
                Units.MINUTE);
        updateChannelQuantity(GROUP_METRICS, CHANNEL_BLADE_TIME_TOTAL, snapshot.metrics().totalBladeTime(),
                Units.MINUTE);
        updateChannelQuantity(GROUP_METRICS, CHANNEL_DISTANCE, snapshot.metrics().totalDistance(), SIUnits.METRE);
        updateChannelQuantity(GROUP_METRICS, CHANNEL_TOTAL_TIME, snapshot.metrics().totalWorkTime(), Units.MINUTE);

        if (snapshot.hasCapability(DeviceCapability.RAIN_SENSOR)) {
            Boolean raining = snapshot.rain().raining();
            if (raining != null) {
                updateChannelOnOff(GROUP_RAIN, CHANNEL_RAIN_STATE, raining);
            }
            updateChannelQuantity(GROUP_RAIN, CHANNEL_RAIN_COUNTER, snapshot.rain().counterMinutes(), Units.MINUTE);
        }
        if (snapshot.hasCapability(DeviceCapability.RAIN_DELAY)) {
            updateChannelQuantity(GROUP_RAIN, CHANNEL_DELAY, snapshot.rain().delayMinutes(), Units.MINUTE);
        }

        updateChannelQuantity(GROUP_WIFI, CHANNEL_RSSI, snapshot.rssi(), Units.DECIBEL_MILLIWATTS);
        updateChannelDecimal(GROUP_WIFI, CHANNEL_WIFI_QUALITY, snapshot.getWifiQuality());

        Instant updated = snapshot.lastUpdated();
        if (updated != null) {
            updateChannelDateTime(GROUP_CONFIG, CHANNEL_TIMESTAMP, updated);
        }
        updateChannelDecimal(GROUP_CONFIG, CHANNEL_COMMAND, snapshot.lastCommand());

        if (snapshot.hasCapability(DeviceCapability.MULTI_ZONE)) {
            ZoneState zones = snapshot.zones();
            updateChannelOnOff(GROUP_MULTI_ZONES, CHANNEL_ENABLE, zones.isMultiZoneEnabled());
            updateChannelDecimal(GROUP_MULTI_ZONES, CHANNEL_LAST_ZONE, zones.getCurrentZone().orElse(null));
            for (int i = 0; i < Math.min(ZoneState.P0_ZONE_COUNT, zones.startingPoints().size()); i++) {
                updateChannelQuantity(GROUP_MULTI_ZONES, CHANNEL_PREFIX_ZONE.formatted(i + 1),
                        zones.startingPoints().get(i), SIUnits.METRE);
            }
            for (int i = 0; i < Math.min(ZoneState.P0_ALLOCATION_COUNT, zones.allocations().size()); i++) {
                updateChannelDecimal(GROUP_MULTI_ZONES, CHANNEL_PREFIX_ALLOCATION.formatted(i),
                        zones.allocations().get(i));
            }
        }

        updateScheduleChannels(snapshot);
        updateExtendedChannels(snapshot);
        thing.setProperty(Thing.PROPERTY_FIRMWARE_VERSION, snapshot.firmwareVersion());
    }

    private MowerSnapshot enrichFirmwareInfo(WorxLandroidBridgeHandler bridgeHandler, MowerSnapshot snapshot) {
        try {
            JsonObject fwInfo = bridgeHandler.getFirmwareUpgradeInfo(snapshot.serialNumber());
            if (fwInfo != null) {
                String latest = null;
                if (fwInfo.has("product") && fwInfo.get("product").isJsonObject()) {
                    JsonObject prod = fwInfo.getAsJsonObject("product");
                    if (prod.has("version") && !prod.get("version").isJsonNull()) {
                        latest = prod.get("version").getAsString();
                    }
                }
                boolean updateAvailable = fwInfo.has("has_ota_upgrade")
                        && fwInfo.get("has_ota_upgrade").isJsonPrimitive()
                        && fwInfo.get("has_ota_upgrade").getAsBoolean();
                FirmwareState currentFw = snapshot.firmware();
                return snapshot.toBuilder().firmware(
                        new FirmwareState(currentFw.version(), currentFw.autoUpgrade(), latest, updateAvailable))
                        .build();
            }
        } catch (PositecApiException e) {
            logger.debug("Could not retrieve firmware upgrade info for {}: {}", snapshot.serialNumber(),
                    e.getMessage());
        }
        return snapshot;
    }

    private void handleModulesCommand(MowerSnapshot snapshot, String channelId, Command command) {
        ModuleState modules = snapshot.modules();
        if (CHANNEL_TORQUE.equals(channelId)) {
            publishCommand(snapshot, codec.encodeTorque(commandToInt(command, Units.PERCENT)), false);
        } else if (CHANNEL_ACS.equals(channelId)) {
            publishCommand(snapshot, codec.encodeAcs(OnOffType.ON.equals(command)), false);
        } else if (CHANNEL_OFF_LIMITS.equals(channelId)) {
            boolean shortcut = Boolean.TRUE.equals(modules.offLimitsShortcut());
            publishCommand(snapshot, codec.encodeOffLimits(OnOffType.ON.equals(command), shortcut), false);
        } else if (CHANNEL_OFF_LIMITS_SHORTCUT.equals(channelId)) {
            boolean enabled = Boolean.TRUE.equals(modules.offLimitsEnabled());
            publishCommand(snapshot, codec.encodeOffLimits(enabled, OnOffType.ON.equals(command)), false);
        } else if (CHANNEL_POSITION_LIGHT.equals(channelId)) {
            publishCommand(snapshot, codec.encodePositionLight(OnOffType.ON.equals(command)), false);
        } else if (CHANNEL_CUTTING_HEIGHT.equals(channelId)) {
            int heightMm = commandToInt(command, MetricPrefix.MILLI(SIUnits.METRE));
            publishCommand(snapshot, codec.encodeCuttingHeight(heightMm), false);
        } else if (CHANNEL_CUT_OVER_BORDER.equals(channelId) && codec instanceof Protocol1Codec p1) {
            publishCommand(snapshot, p1.encodeBorderCutSettings(snapshot.rawCfg(), OnOffType.ON.equals(command), null),
                    false);
        } else if (CHANNEL_BORDER_DISTANCE.equals(channelId) && codec instanceof Protocol1Codec p1) {
            int distMm = commandToInt(command, MetricPrefix.MILLI(SIUnits.METRE));
            try {
                publishCommand(snapshot, p1.encodeBorderCutSettings(snapshot.rawCfg(), null, distMm), false);
            } catch (IllegalArgumentException e) {
                logger.warn("Invalid border distance {}: {}", distMm, e.getMessage());
            }
        } else {
            logger.warn("Unsupported module command {} on channel {}", command, channelId);
        }
    }

    private void handleFirmwareCommand(MowerSnapshot snapshot, String channelId, Command command) {
        if (CHANNEL_FIRMWARE_AUTO_UPGRADE.equals(channelId)) {
            JsonObject body = new JsonObject();
            body.addProperty("firmware_auto_upgrade", OnOffType.ON.equals(command));
            updateProductItemRest(snapshot.serialNumber(), body.toString());
        }
    }

    private void handleAutoScheduleCommand(MowerSnapshot snapshot, String channelId, Command command) {
        JsonObject body = new JsonObject();
        if (CHANNEL_ENABLE.equals(channelId)) {
            body.addProperty("auto_schedule", OnOffType.ON.equals(command));
        } else {
            JsonObject settings = new JsonObject();
            if (CHANNEL_AUTO_BOOST.equals(channelId)) {
                int boost = Math.max(0, Math.min(2, commandToInt(command, Units.ONE)));
                settings.addProperty("boost", boost);
            } else if (CHANNEL_AUTO_IRRIGATION.equals(channelId)) {
                settings.addProperty("irrigation", OnOffType.ON.equals(command));
            } else if (CHANNEL_AUTO_EXCLUDE_NIGHTS.equals(channelId)) {
                JsonObject excl = new JsonObject();
                excl.addProperty("exclude_nights", OnOffType.ON.equals(command));
                settings.add("exclusion_scheduler", excl);
            } else {
                return;
            }
            body.add("auto_schedule_settings", settings);
        }
        updateProductItemRest(snapshot.serialNumber(), body.toString());
    }

    private void updateProductItemRest(String serialNumber, String jsonBody) {
        WorxLandroidBridgeHandler bridgeHandler = getBridgeHandler(getBridge(), WorxLandroidBridgeHandler.class);
        if (bridgeHandler == null) {
            return;
        }
        scheduler.execute(() -> {
            try {
                bridgeHandler.updateProductItem(serialNumber, jsonBody);
            } catch (PositecApiException e) {
                logger.warn("Failed to update product item {} via REST: {}", serialNumber, e.getMessage());
            }
        });
    }

    private void updateExtendedChannels(MowerSnapshot snapshot) {
        ModuleState modules = snapshot.modules();
        if (snapshot.hasCapability(DeviceCapability.TORQUE)) {
            updateChannelQuantity(GROUP_MODULES, CHANNEL_TORQUE, modules.torque(), Units.PERCENT);
        }
        if (snapshot.hasCapability(DeviceCapability.ACS) && modules.acsEnabled() != null) {
            updateChannelOnOff(GROUP_MODULES, CHANNEL_ACS, Boolean.TRUE.equals(modules.acsEnabled()));
        }
        if (snapshot.hasCapability(DeviceCapability.OFF_LIMITS)) {
            if (modules.offLimitsEnabled() != null) {
                updateChannelOnOff(GROUP_MODULES, CHANNEL_OFF_LIMITS, Boolean.TRUE.equals(modules.offLimitsEnabled()));
            }
            if (modules.offLimitsShortcut() != null) {
                updateChannelOnOff(GROUP_MODULES, CHANNEL_OFF_LIMITS_SHORTCUT,
                        Boolean.TRUE.equals(modules.offLimitsShortcut()));
            }
        }
        if (snapshot.hasCapability(DeviceCapability.POSITION_LIGHT) && modules.positionLightEnabled() != null) {
            updateChannelOnOff(GROUP_MODULES, CHANNEL_POSITION_LIGHT,
                    Boolean.TRUE.equals(modules.positionLightEnabled()));
        }
        if (snapshot.hasCapability(DeviceCapability.CUTTING_HEIGHT)) {
            updateChannelQuantity(GROUP_MODULES, CHANNEL_CUTTING_HEIGHT, modules.cuttingHeightMm(),
                    MetricPrefix.MILLI(SIUnits.METRE));
        }
        if (snapshot.hasCapability(DeviceCapability.BORDER_CUT_SETTINGS)) {
            if (modules.cutOverBorder() != null) {
                updateChannelOnOff(GROUP_MODULES, CHANNEL_CUT_OVER_BORDER,
                        Boolean.TRUE.equals(modules.cutOverBorder()));
            }
            updateChannelQuantity(GROUP_MODULES, CHANNEL_BORDER_DISTANCE, modules.borderDistanceMm(),
                    MetricPrefix.MILLI(SIUnits.METRE));
        }

        if (snapshot.hasCapability(DeviceCapability.GPS)) {
            LocationState loc = snapshot.location();
            Double lat = loc.latitude();
            Double lon = loc.longitude();
            if (loc.isValid() && lat != null && lon != null) {
                updateIfActive(GROUP_LOCATION, CHANNEL_GPS, new PointType(new DecimalType(lat), new DecimalType(lon)));
            }
        }

        FirmwareState fw = snapshot.firmware();
        updateChannelString(GROUP_FIRMWARE, CHANNEL_FIRMWARE_LATEST, fw.latestVersion());
        updateChannelOnOff(GROUP_FIRMWARE, CHANNEL_FIRMWARE_UPDATE_AVAILABLE, fw.updateAvailable());
        updateChannelOnOff(GROUP_FIRMWARE, CHANNEL_FIRMWARE_AUTO_UPGRADE, fw.autoUpgrade());

        if (snapshot.hasCapability(DeviceCapability.AUTO_SCHEDULE)) {
            AutoScheduleState auto = snapshot.autoSchedule();
            updateChannelOnOff(GROUP_AUTO_SCHEDULE, CHANNEL_ENABLE, auto.enabled());
            updateChannelDecimal(GROUP_AUTO_SCHEDULE, CHANNEL_AUTO_BOOST, auto.boost());
            if (auto.excludeNights() != null) {
                updateChannelOnOff(GROUP_AUTO_SCHEDULE, CHANNEL_AUTO_EXCLUDE_NIGHTS,
                        Boolean.TRUE.equals(auto.excludeNights()));
            }
            if (auto.irrigation() != null) {
                updateChannelOnOff(GROUP_AUTO_SCHEDULE, CHANNEL_AUTO_IRRIGATION,
                        Boolean.TRUE.equals(auto.irrigation()));
            }
        }
    }

    // --- Thing Action entry points ---

    public void startOneTimeSchedule(int durationMinutes, boolean borderCut) {
        MowerSnapshot snapshot = snapshotRef.get();
        if (snapshot != null) {
            publishCommand(snapshot, codec.encodeOneTimeSchedule(borderCut, durationMinutes), false);
        }
    }

    public void edgeCut() {
        MowerSnapshot snapshot = snapshotRef.get();
        if (snapshot != null) {
            publishCommand(snapshot, codec.encodeEdgeCut(), false);
        }
    }

    public void resetBladeCounter() {
        MowerSnapshot snapshot = snapshotRef.get();
        if (snapshot != null) {
            resetStat(CHANNEL_BLADE_TIME, snapshot.serialNumber());
        }
    }

    public void resetBatteryCounter() {
        MowerSnapshot snapshot = snapshotRef.get();
        if (snapshot != null) {
            resetStat(CHANNEL_CHARGE_CYCLES, snapshot.serialNumber());
        }
    }

    public void startFirmwareUpgrade() {
        MowerSnapshot snapshot = snapshotRef.get();
        WorxLandroidBridgeHandler bridgeHandler = getBridgeHandler(getBridge(), WorxLandroidBridgeHandler.class);
        if (snapshot != null && bridgeHandler != null) {
            scheduler.execute(() -> {
                try {
                    bridgeHandler.startFirmwareUpgrade(snapshot.serialNumber());
                } catch (PositecApiException e) {
                    logger.warn("Failed to start firmware upgrade for {}: {}", snapshot.serialNumber(), e.getMessage());
                }
            });
        }
    }

    public void setZone(int zoneIndex) {
        MowerSnapshot snapshot = snapshotRef.get();
        if (snapshot == null) {
            return;
        }
        if (snapshot.protocol() != 0) {
            logger.warn("setZone is only supported on Protocol 0 multi-zone mowers");
            return;
        }
        Optional<List<Integer>> rotated = snapshot.zones().rotateAllocationsForZone(zoneIndex);
        if (rotated.isPresent()) {
            publishCommand(snapshot, codec.encodeZoneAllocations(rotated.get()), false);
        } else {
            logger.warn("Cannot select zone {}: zone is not defined or has 0% allocation", zoneIndex);
        }
    }

    public void setZoneCuttingHeight(int zoneId, int heightMm) {
        MowerSnapshot snapshot = snapshotRef.get();
        if (snapshot != null && codec instanceof Protocol1Codec p1) {
            try {
                publishCommand(snapshot, p1.encodeZoneCuttingHeight(snapshot.rawCfg(), zoneId, heightMm), false);
            } catch (IllegalArgumentException e) {
                logger.warn("Cannot set cutting height for RTK zone {}: {}", zoneId, e.getMessage());
            }
        } else {
            logger.warn("setZoneCuttingHeight is only supported on Protocol 1 RTK mowers");
        }
    }

    public void sendRawCommand(String jsonPayload) {
        MowerSnapshot snapshot = snapshotRef.get();
        if (snapshot != null) {
            try {
                JsonParser.parseString(jsonPayload).getAsJsonObject();
                publishCommand(snapshot, jsonPayload, false);
            } catch (JsonSyntaxException | IllegalStateException e) {
                logger.warn("Ignoring invalid JSON raw command '{}': {}", jsonPayload, e.getMessage());
            }
        }
    }

    private void updateScheduleChannels(MowerSnapshot snapshot) {
        ScheduleModel schedule = snapshot.schedule();
        if (snapshot.hasCapability(DeviceCapability.PARTY_MODE)) {
            updateChannelEnum(GROUP_SCHEDULE, CHANNEL_MODE,
                    schedule.partyMode() ? WorxLandroidModeCodes.PARTY : WorxLandroidModeCodes.NORMAL);
        }
        if (snapshot.protocol() == 0) {
            updateChannelQuantity(GROUP_SCHEDULE, CHANNEL_TIME_EXTENSION, schedule.timeExtension(), Units.PERCENT);
        }

        if (snapshot.hasCapability(DeviceCapability.ONE_TIME_SCHEDULE)) {
            updateChannelOnOff(GROUP_ONE_TIME, CHANNEL_EDGECUT, schedule.oneTimeEdgecut());
            updateChannelQuantity(GROUP_ONE_TIME, CHANNEL_DURATION, schedule.oneTimeDuration(), Units.MINUTE);
        }

        ZonedDateTime now = ZonedDateTime.now(snapshot.timeZone());
        LocalDate today = now.toLocalDate();
        boolean twoSlots = snapshot.hasCapability(DeviceCapability.TWO_SLOT_SCHEDULE);

        for (WorxLandroidDayCodes dayCode : WorxLandroidDayCodes.values()) {
            String baseGroup = dayCode.getDescription().toLowerCase(Locale.ROOT);
            updateDaySlotChannels(baseGroup, schedule.getSlot(dayCode.code, 0).orElse(null), today, snapshot);
            if (twoSlots) {
                updateDaySlotChannels(baseGroup + "2", schedule.getSlot(dayCode.code, 1).orElse(null), today, snapshot);
            }
        }

        Optional<ScheduleWindow> nextWindow = ScheduleCodec.findNextWindow(schedule, now);
        if (nextWindow.isPresent()) {
            updateChannelDateTime(GROUP_SCHEDULE, CHANNEL_START, nextWindow.get().start());
            updateChannelDateTime(GROUP_SCHEDULE, CHANNEL_STOP, nextWindow.get().stop());
        } else {
            updateIfActive(GROUP_SCHEDULE, CHANNEL_START, UnDefType.NULL);
            updateIfActive(GROUP_SCHEDULE, CHANNEL_STOP, UnDefType.NULL);
        }
    }

    private void updateDaySlotChannels(String groupId, @Nullable ScheduleSlot slot, LocalDate referenceDate,
            MowerSnapshot snapshot) {
        if (slot == null) {
            updateChannelOnOff(groupId, CHANNEL_ENABLE, false);
            updateChannelQuantity(groupId, CHANNEL_DURATION, 0, Units.MINUTE);
            updateChannelOnOff(groupId, CHANNEL_EDGECUT, false);
            return;
        }
        updateChannelOnOff(groupId, CHANNEL_ENABLE, slot.isActive());
        updateChannelDateTime(groupId, CHANNEL_TIME,
                ZonedDateTime.of(referenceDate, slot.startTime(), snapshot.timeZone()));
        updateChannelQuantity(groupId, CHANNEL_DURATION, slot.durationMinutes(), Units.MINUTE);
        updateChannelOnOff(groupId, CHANNEL_EDGECUT, slot.edgecut());
    }

    private void publishCommand(MowerSnapshot snapshot, String payload, boolean acceptAnyResponseId) {
        WorxLandroidBridgeHandler bridgeHandler = getBridgeHandler(getBridge(), WorxLandroidBridgeHandler.class);
        if (bridgeHandler == null || snapshot.commandInTopic().isBlank()) {
            return;
        }
        bridgeHandler.publishCommand(snapshot.commandInTopic(), snapshot.protocol(), snapshot.serialNumber(),
                snapshot.uuid(), snapshot.timeZone(), payload, acceptAnyResponseId);
    }

    private void resetStat(String channelId, String serialNumber) {
        WorxLandroidBridgeHandler bridgeHandler = getBridgeHandler(getBridge(), WorxLandroidBridgeHandler.class);
        if (bridgeHandler != null) {
            long generation = activeGeneration;
            scheduler.execute(() -> {
                if (!isActive(generation)) {
                    return;
                }
                logger.debug("Resetting {}", channelId);
                if (CHANNEL_BLADE_TIME.equals(channelId)) {
                    bridgeHandler.resetBladeTime(serialNumber);
                } else {
                    bridgeHandler.resetBatteryCycles(serialNumber);
                }
            });
        }
    }

    @Override
    public boolean isLinked(ChannelUID channelUID) {
        return super.isLinked(channelUID);
    }

    @Override
    public void updateState(ChannelUID channelUID, State state) {
        super.updateState(channelUID, state);
    }

    @Override
    public void updateStatus(ThingStatusDetail statusDetail, @Nullable String description) {
        super.updateStatus(statusDetail, description);
    }
}

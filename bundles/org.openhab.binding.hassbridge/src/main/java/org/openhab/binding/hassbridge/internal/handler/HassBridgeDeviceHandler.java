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
package org.openhab.binding.hassbridge.internal.handler;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.hassbridge.internal.HassBridgeChannelFactory;
import org.openhab.binding.hassbridge.internal.HassBridgeDynamicCommandDescriptionProvider;
import org.openhab.binding.hassbridge.internal.HassBridgeDynamicStateDescriptionProvider;
import org.openhab.binding.hassbridge.internal.api.dto.EntityState;
import org.openhab.binding.hassbridge.internal.config.HassBridgeDeviceConfiguration;
import org.openhab.binding.hassbridge.internal.entity.EntityContext;
import org.openhab.binding.hassbridge.internal.entity.EntityId;
import org.openhab.binding.hassbridge.internal.entity.EntityType;
import org.openhab.binding.hassbridge.internal.entity.ParsedData;
import org.openhab.binding.hassbridge.internal.entity.impl.WeatherEntity;
import org.openhab.binding.hassbridge.internal.registry.EntityRegistryEntry;
import org.openhab.binding.hassbridge.internal.util.EntityUtils;
import org.openhab.binding.hassbridge.internal.util.HassBridgeEntityFilter;
import org.openhab.core.library.types.StringType;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.Channel;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.binding.BaseThingHandler;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.thing.binding.builder.ThingBuilder;
import org.openhab.core.thing.type.ChannelKind;
import org.openhab.core.types.Command;
import org.openhab.core.types.CommandOption;
import org.openhab.core.types.RefreshType;
import org.openhab.core.types.State;
import org.openhab.core.types.StateDescriptionFragment;
import org.openhab.core.types.StateOption;
import org.openhab.core.types.TimeSeries;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.Gson;

/**
 * Handles communication for Home Assistant devices or entity groupings,
 * auto-populating initial channels from device or standalone entity configurations,
 * updating states, and providing dynamic state options via {@link HassBridgeDynamicStateDescriptionProvider}.
 *
 * @author Jimmy Tanagra - Initial contribution
 * @author Arne Seime - Relay Home Assistant availability as Thing status
 */
@NonNullByDefault
public class HassBridgeDeviceHandler extends BaseThingHandler {

    public static final String CONFIG_ENTITY_ID = "entityId";
    public static final String CONFIG_ATTRIBUTE = "attribute";
    public static final String CONFIG_AUTO_CREATED = "autoCreated";

    private static final Gson GSON = new Gson();

    private final Logger logger = LoggerFactory.getLogger(HassBridgeDeviceHandler.class);

    private final HassBridgeDynamicStateDescriptionProvider stateDescriptionProvider;
    private final HassBridgeDynamicCommandDescriptionProvider commandDescriptionProvider;

    // Maps entityId -> Set of channel UIDs configured for it
    // Replaced as a whole, never modified in place, so readers see either the previous or the new mappings
    private volatile Map<String, Set<ChannelUID>> entityToChannelsMap = Map.of();
    // Orders the publication of channel states: a replay of a cached state reads the cache under this lock, and the
    // bridge caches every state before it dispatches it, so a replay cannot publish a state older than a live update
    private final Object channelStateLock = new Object();
    // Entity ID -> sequence number of its latest state update; asynchronous results such as fetched images are only
    // published for the latest one
    private final Map<String, Long> latestStateUpdates = new ConcurrentHashMap<>();
    private final AtomicLong stateUpdateSequence = new AtomicLong();

    private final Object registeredBridgeHandlerLock = new Object();
    // Serializes bridge registration and unregistration with dispose so a disposed handler cannot remain registered.
    // Bridge calls must not hold registeredBridgeHandlerLock because reconciliation calls getRequiredEntityIds(),
    // which acquires that lock.
    private final Object deviceHandlerRegistrationLock = new Object();
    private @Nullable HassBridgeBridgeHandler registeredBridgeHandler;
    private final Set<String> requiredEntityIds = new HashSet<>();

    private Set<String> lastLoggedMissingEntities = Set.of();

    private final AtomicBoolean isBuildingChannels = new AtomicBoolean(false);
    private final AtomicReference<ChannelBuildRequest> pendingChannelBuild = new AtomicReference<>(
            ChannelBuildRequest.NONE);
    private volatile boolean channelsInitialized = false;
    private volatile boolean disposed = false;

    public HassBridgeDeviceHandler(Thing thing, HassBridgeDynamicStateDescriptionProvider stateDescriptionProvider,
            HassBridgeDynamicCommandDescriptionProvider commandDescriptionProvider) {
        super(thing);
        this.stateDescriptionProvider = stateDescriptionProvider;
        this.commandDescriptionProvider = commandDescriptionProvider;
    }

    @Override
    public void initialize() {
        this.disposed = false;
        HassBridgeBridgeHandler bridgeHandler = getBridgeHandler();
        if (bridgeHandler == null) {
            updateStatus(ThingStatus.OFFLINE, ThingStatusDetail.BRIDGE_UNINITIALIZED,
                    "Home Assistant bridge is not available");
            return;
        }
        buildChannels(true);
    }

    @Override
    public void dispose() {
        synchronized (this) {
            this.disposed = true;
        }
        this.channelsInitialized = false;

        HassBridgeBridgeHandler handlerToUnregister = null;
        try {
            synchronized (this.deviceHandlerRegistrationLock) {
                synchronized (this.registeredBridgeHandlerLock) {
                    handlerToUnregister = registeredBridgeHandler;
                    registeredBridgeHandler = null;
                    requiredEntityIds.clear();
                    entityToChannelsMap = Map.of();
                }

                if (handlerToUnregister != null) {
                    handlerToUnregister.unregisterDeviceHandler(this);
                }
            }

            stateDescriptionProvider.removeThing(getThing().getUID());
            commandDescriptionProvider.removeThing(getThing().getUID());
        } finally {
            super.dispose();
        }
    }

    @Override
    public void bridgeStatusChanged(ThingStatusInfo bridgeStatusInfo) {
        if (getCallback() == null) {
            return;
        }
        HassBridgeBridgeHandler bridgeHandler = getBridgeHandler();
        if (bridgeStatusInfo.getStatus() == ThingStatus.ONLINE && bridgeHandler != null) {
            buildChannels(false);
        } else {
            // Under the same lock as updateAvailabilityStatus(): the bridge marks its snapshot incomplete before it
            // goes offline, so a concurrent availability update either finished before this one or skips the update.
            synchronized (this) {
                updateStatus(ThingStatus.OFFLINE, ThingStatusDetail.BRIDGE_OFFLINE);
            }
        }
    }

    /**
     * Called by {@link HassBridgeBridgeHandler} when the entity/device registry snapshots are updated.
     */
    public void onRegistryUpdated() {
        if (getCallback() == null) {
            return;
        }
        buildChannels(false);
    }

    @Override
    public void channelLinked(ChannelUID channelUID) {
        // Do not delegate to BaseThingHandler:
        // its default implementation sends RefreshType, which requests a HA update.
        Channel channel = getThing().getChannel(channelUID);
        String entityId = channel == null ? null : getConfiguredEntityId(channel);
        if (entityId != null) {
            replayCachedEntityState(entityId);
        }
    }

    /**
     * Publishes the last known state of an entity again without requesting an update from Home Assistant.
     */
    private void replayCachedEntityState(String entityId) {
        if (disposed || getCallback() == null) {
            return;
        }
        HassBridgeBridgeHandler bridgeHandler = getBridgeHandler();
        if (bridgeHandler == null) {
            return;
        }
        synchronized (channelStateLock) {
            EntityState cachedState = bridgeHandler.getCachedEntityState(entityId);
            if (cachedState != null) {
                applyEntityStateLocked(cachedState, this::refreshChannelData);
            }
        }
    }

    public void onEntityStateUpdate(EntityState entityState) {
        applyEntityState(entityState, this::dispatchChannelData);
    }

    /**
     * Applies a state snapshot without treating it as a live event or triggering stateless event channels.
     */
    public void onEntityStateSnapshot(EntityState entityState) {
        applyEntityState(entityState, this::refreshChannelData);
    }

    /**
     * Reconciles channels after the initial Home Assistant entity-state snapshot is complete.
     */
    public void onEntityStateSnapshotComplete() {
        if (getCallback() != null) {
            buildChannels(false);
        }
    }

    /**
     * Called by {@link HassBridgeBridgeHandler} after Home Assistant removed entities of this Thing from its state
     * machine, so the Thing status no longer counts their last states.
     */
    public void onEntityStatesRemoved() {
        if (disposed || getCallback() == null) {
            return;
        }
        updateAvailabilityStatus();
    }

    /**
     * Applies a forecast update without modifying the cached entity state or dispatching current conditions.
     */
    public void onWeatherForecast(String entityId, String forecastType, List<Map<String, Object>> forecast) {
        if (getCallback() == null || !entityToChannelsMap.containsKey(entityId)) {
            return;
        }
        HassBridgeBridgeHandler bridgeHandler = getBridgeHandler();
        EntityState entityState = bridgeHandler == null ? null : bridgeHandler.getCachedEntityState(entityId);
        if (entityState == null) {
            return;
        }
        EntityType entityType = bridgeHandler.getEntityTypeByDomain("weather");
        if (!(entityType instanceof WeatherEntity weatherEntity)) {
            return;
        }
        Map<String, ParsedData> parsedForecast = weatherEntity.parseForecast(entityState, forecastType, forecast);
        for (ChannelUID channelUID : entityToChannelsMap.getOrDefault(entityId, Set.of())) {
            Channel channel = getThing().getChannel(channelUID);
            ParsedData data = channel == null ? null : parsedForecast.get(getAttribute(channel));
            if (channel != null && data != null) {
                dispatchChannelData(channel, data);
            }
        }
    }

    private void applyEntityState(EntityState entityState, BiConsumer<Channel, ParsedData> channelDataDispatcher) {
        if (disposed || getCallback() == null) {
            return;
        }
        // Rebuild if initialization was deferred or this required entity is not mapped yet.
        if (!channelsInitialized || !entityToChannelsMap.containsKey(entityState.entityId())) {
            buildChannels(false);
        }

        synchronized (channelStateLock) {
            applyEntityStateLocked(entityState, channelDataDispatcher);
        }
    }

    private void applyEntityStateLocked(EntityState entityState,
            BiConsumer<Channel, ParsedData> channelDataDispatcher) {
        if (disposed || !entityToChannelsMap.containsKey(entityState.entityId())) {
            return;
        }

        updateAvailabilityStatus();
        applyStateUpdates(entityState, channelDataDispatcher);
    }

    /**
     * Derives the Thing status from the cached states of the mapped entities. The Thing is ONLINE once any of them has
     * a state other than {@code unavailable}, and OFFLINE when Home Assistant reports all known ones as
     * {@code unavailable}, which happens when the integration or device providing them is down. {@code unknown} means
     * the entity is available but has no value yet, so it counts as available. The status is only derived from a
     * complete entity state snapshot of a connected bridge: until the bridge has received the snapshot, a
     * Thing without a status yet waits for entity states and any other Thing keeps its status, and the bridge
     * completing the snapshot triggers a new evaluation.
     */
    private void updateAvailabilityStatus() {
        HassBridgeBridgeHandler bridgeHandler = getBridgeHandler();
        if (bridgeHandler == null) {
            return;
        }
        // Entity events can reach this handler while it is shut down: the framework marks the Thing UNINITIALIZED
        // before calling dispose() and keeps the callback until after it returns. When other device Things are
        // disposed first, the bridge re-subscribes and Home Assistant answers with a snapshot that lands in exactly
        // that window. A handler that is still registered only sees UNINITIALIZED then, as the framework sets
        // INITIALIZING before initialize(), so neither case may bring back a status for a Thing that is shutting down.
        synchronized (this) {
            ThingStatus status = getThing().getStatus();
            if (disposed || status == ThingStatus.UNINITIALIZED) {
                return;
            }
            if (!bridgeHandler.isEntityStateSnapshotComplete()) {
                // The cache may be filled only partially, for example while the initial snapshot after a reconnect is
                // being cached, or hold the last states of a disconnected bridge, whose status bridgeStatusChanged()
                // sets.
                if (status == ThingStatus.INITIALIZING || status == ThingStatus.UNKNOWN) {
                    updateStatus(ThingStatus.OFFLINE, ThingStatusDetail.CONFIGURATION_PENDING,
                            "Waiting for Home Assistant entity states");
                }
                return;
            }
            // Read the cache under the same lock as the status update: the bridge caches a state before dispatching
            // it, so the thread that publishes last has also read the latest states, and a replay that read the cache
            // earlier cannot publish an older status after a live update.
            List<EntityState> cachedStates = entityToChannelsMap.keySet().stream() //
                    .map(bridgeHandler::getCachedEntityState) //
                    .filter(Objects::nonNull) //
                    .toList();
            if (cachedStates.stream().anyMatch(entityState -> !entityState.isUnavailable())) {
                updateStatus(ThingStatus.ONLINE);
            } else if (cachedStates.isEmpty()) {
                updateStatus(ThingStatus.OFFLINE, ThingStatusDetail.CONFIGURATION_PENDING,
                        "Waiting for Home Assistant entity states");
            } else {
                updateStatus(ThingStatus.OFFLINE, ThingStatusDetail.COMMUNICATION_ERROR,
                        "All Home Assistant entities are unavailable");
            }
        }
    }

    @Override
    public void handleCommand(ChannelUID channelUID, Command command) {
        if (getCallback() == null) {
            return;
        }
        Channel channel = getThing().getChannel(channelUID);
        if (channel == null) {
            return;
        }

        if (command instanceof RefreshType) {
            handleRefreshCommand(channel);
            return;
        }

        Object entityIdConfig = channel.getConfiguration().get(CONFIG_ENTITY_ID);
        if (entityIdConfig instanceof String entityId && !entityId.isBlank()) {
            String attribute = getAttribute(channel);
            executeEntityCommand(entityId, attribute, command);
        }
    }

    private void handleRefreshCommand(Channel channel) {
        String entityId = getConfiguredEntityId(channel);
        if (entityId == null) {
            return;
        }

        HassBridgeBridgeHandler bridgeHandler = getBridgeHandler();
        if (bridgeHandler == null) {
            return;
        }

        // Ask Home Assistant to update the entity; the resulting state arrives through the WebSocket subscription.
        bridgeHandler.requestEntityRefresh(entityId);
    }

    private @Nullable String getConfiguredEntityId(Channel channel) {
        Object entityIdConfig = channel.getConfiguration().get(CONFIG_ENTITY_ID);
        return entityIdConfig instanceof String entityId && !entityId.isBlank() ? entityId : null;
    }

    /**
     * Builds channels for the Thing by discovering entities of the configured deviceId
     * and configure channels based on cached entity states.
     *
     * If forceRebuild is true, existing auto-created channels will be removed and rebuilt.
     *
     * @param forceRebuild whether to force a rebuild of channels
     */
    private void buildChannels(boolean forceRebuild) {
        if (disposed || getCallback() == null) {
            return;
        }
        if (!isBuildingChannels.compareAndSet(false, true)) {
            requestChannelBuild(forceRebuild);
            return;
        }

        try {
            HassBridgeBridgeHandler bridgeHandler = getBridgeHandler();
            if (bridgeHandler == null) {
                updateStatus(ThingStatus.OFFLINE, ThingStatusDetail.BRIDGE_UNINITIALIZED);
                return;
            }

            HassBridgeDeviceConfiguration config = getConfigAs(HassBridgeDeviceConfiguration.class);
            boolean hasDeviceId = config.deviceId instanceof String deviceId && !deviceId.isBlank();
            boolean hasEntityIds = config.entityIds.stream().anyMatch(entityId -> !entityId.isBlank());

            if ((hasDeviceId || hasEntityIds) && !bridgeHandler.isRegistryLoaded()) {
                updateStatus(ThingStatus.OFFLINE, ThingStatusDetail.CONFIGURATION_PENDING,
                        "Waiting for Home Assistant registry snapshots");
                return;
            }

            // 1. Resolve raw candidate entity IDs configured via Thing configuration (pre-filter)
            Set<String> allCandidateEntityIds = getAllConfiguredEntityIds(bridgeHandler, config);

            // 2. Filter raw candidates in-memory using HassBridgeEntityFilter (post-filter)
            Set<String> filteredEntityIds = filterEntities(allCandidateEntityIds, bridgeHandler, config);

            // 3. Combine allowed configured entity IDs with entity IDs from existing manually created channels
            Set<String> targetEntityIds = new HashSet<>(filteredEntityIds);
            for (Channel channel : getThing().getChannels()) {
                if (!isChannelAutoCreated(channel) //
                        && channel.getConfiguration().get(CONFIG_ENTITY_ID) instanceof String entityId //
                        && !entityId.isBlank()) {
                    targetEntityIds.add(entityId);
                }
            }

            ThingBuilder builder = editThing();
            boolean modified = false;
            Set<ChannelUID> activeUids = new HashSet<>();

            // 4. Reconcile existing channels (remove obsolete auto-created channels)
            for (Channel channel : getThing().getChannels()) {
                boolean isAuto = isChannelAutoCreated(channel);
                String channelEntityId = (String) channel.getConfiguration().get(CONFIG_ENTITY_ID);
                ChannelUID channelUID = channel.getUID();

                if (forceRebuild && isAuto) {
                    // Hard rebuild: strip existing auto-created channels
                    builder.withoutChannel(channelUID);
                    stateDescriptionProvider.removeChannel(channelUID);
                    commandDescriptionProvider.removeChannel(channelUID);
                    modified = true;
                } else if (isAuto && channelEntityId != null && !filteredEntityIds.contains(channelEntityId)) {
                    // Dynamic sync: auto-created channel entity is no longer configured/allowed -> drop channel
                    builder.withoutChannel(channelUID);
                    stateDescriptionProvider.removeChannel(channelUID);
                    commandDescriptionProvider.removeChannel(channelUID);
                    modified = true;
                } else {
                    activeUids.add(channelUID);
                }
            }

            // 5. Build candidate channels for active configured entities
            if (!filteredEntityIds.isEmpty()) {
                // Defer if HA hasn't delivered state snapshots yet
                Set<String> missingEntityStates = filteredEntityIds.stream()
                        .filter(entityId -> bridgeHandler.getCachedEntityState(entityId) == null)
                        .filter(entityId -> bridgeHandler.getRegistry().getEntity(entityId).isPresent())
                        .collect(Collectors.toSet());
                if (!bridgeHandler.isEntityStateSnapshotComplete() && !missingEntityStates.isEmpty()) {
                    if (modified) {
                        updateThing(builder.build());
                    }

                    // Register required entity IDs with the bridge so it knows to track/fetch them
                    syncRegistrations(bridgeHandler, targetEntityIds, Set.of());

                    updateStatus(ThingStatus.OFFLINE, ThingStatusDetail.CONFIGURATION_PENDING,
                            "Waiting for Home Assistant entity states");
                    return;
                }

                List<EntityState> allCandidateEntityStates = allCandidateEntityIds.stream() //
                        .map(bridgeHandler::getCachedEntityState) //
                        .filter(Objects::nonNull) //
                        .toList();

                // Pass all candidate states to factory so prefix calculation runs on the full set
                // so label prefix inference is consistent and not affected by filtering.
                List<Channel> candidateChannels = HassBridgeChannelFactory.buildChannels(allCandidateEntityStates,
                        getThing().getUID(), getThing().getLabel(), config.channelIdPrefixToStrip, bridgeHandler);

                for (Channel candidate : candidateChannels) {
                    Object entityIdObj = candidate.getConfiguration().get(CONFIG_ENTITY_ID);
                    // Finally we refer back to filteredEntityIds to ensure only allowed entities are added to the Thing
                    if (entityIdObj instanceof String channelEntityId && filteredEntityIds.contains(channelEntityId)) {
                        if (!activeUids.contains(candidate.getUID())) {
                            builder.withChannel(candidate);
                            activeUids.add(candidate.getUID());
                            modified = true;
                        }
                    }
                }
            }

            if (modified) {
                updateThing(builder.build());
            }

            // 6. Map active channels to entity IDs
            Map<String, Set<ChannelUID>> newEntityToChannelsMap = buildEntityMappings();

            if (disposed) {
                return;
            }

            // 7. Synchronize entity handler registrations and notify bridge of mapping changes
            syncRegistrations(bridgeHandler, targetEntityIds, newEntityToChannelsMap.keySet());

            this.entityToChannelsMap = Map.copyOf(newEntityToChannelsMap);

            if (entityToChannelsMap.isEmpty()) {
                if (filteredEntityIds.isEmpty()) {
                    if (hasDeviceId && !bridgeHandler.isRegistryLoaded()) {
                        updateStatus(ThingStatus.OFFLINE, ThingStatusDetail.CONFIGURATION_PENDING,
                                "Waiting for Home Assistant device registry snapshot");
                    } else {
                        updateStatus(ThingStatus.OFFLINE, ThingStatusDetail.CONFIGURATION_ERROR,
                                "Configured Home Assistant device or entity ID does not exist");
                    }
                } else {
                    updateStatus(ThingStatus.OFFLINE, ThingStatusDetail.CONFIGURATION_ERROR,
                            "No matching channels could be created for configured entities");
                }
            } else {
                this.channelsInitialized = true;

                // Identify missing/unresolved entity IDs from the filtered set
                Set<String> resolvedEntities = entityToChannelsMap.keySet();
                Set<String> missingEntities = filteredEntityIds.stream().filter(id -> !resolvedEntities.contains(id))
                        .collect(Collectors.toSet());

                if (!missingEntities.isEmpty()) {
                    if (!missingEntities.equals(lastLoggedMissingEntities)) {
                        logger.warn("Thing {} initialized with missing entity states: {}", getThing().getUID(),
                                missingEntities);
                        lastLoggedMissingEntities = missingEntities;
                    }
                } else {
                    lastLoggedMissingEntities = Set.of();
                }

                updateAvailabilityStatus();
                syncEntityStates(bridgeHandler);
            }
        } finally {
            isBuildingChannels.set(false);
            runPendingChannelBuild();
        }
    }

    private void requestChannelBuild(boolean forceRebuild) {
        ChannelBuildRequest requested = forceRebuild ? ChannelBuildRequest.FORCE : ChannelBuildRequest.NORMAL;
        pendingChannelBuild.accumulateAndGet(requested,
                (pending, next) -> pending == ChannelBuildRequest.FORCE || next == ChannelBuildRequest.FORCE
                        ? ChannelBuildRequest.FORCE
                        : ChannelBuildRequest.NORMAL);

        if (!isBuildingChannels.get()) {
            runPendingChannelBuild();
        }
    }

    private void runPendingChannelBuild() {
        ChannelBuildRequest requested = pendingChannelBuild.getAndSet(ChannelBuildRequest.NONE);
        if (requested != ChannelBuildRequest.NONE && !disposed && getCallback() != null) {
            buildChannels(requested == ChannelBuildRequest.FORCE);
        }
    }

    private enum ChannelBuildRequest {
        NONE,
        NORMAL,
        FORCE
    }

    /**
     * Resolves all raw candidate entity IDs from the configuration before filtering (pre-filter).
     * Glob patterns (e.g. "sensor.*bed*") in config.entityIds are matched and expanded
     * against the entity registry using HassBridgeEntityFilter.
     */
    private Set<String> getAllConfiguredEntityIds(HassBridgeBridgeHandler bridgeHandler,
            HassBridgeDeviceConfiguration config) {
        Set<String> rawEntityIds = new HashSet<>();

        if (config.deviceId instanceof String deviceId && !deviceId.isBlank()) {
            rawEntityIds.addAll(bridgeHandler.getEntitiesForDevice(deviceId.trim()));
        }

        Set<String> registryEntities = bridgeHandler.getRegistry().getEntities().stream()
                .map(EntityRegistryEntry::entityId).collect(Collectors.toSet());

        for (String entityIdOrPattern : config.entityIds) {
            if (entityIdOrPattern.isBlank()) {
                continue;
            }
            String trimmed = entityIdOrPattern.trim();
            if (trimmed.contains("*") || trimmed.contains("?")) {
                for (String knownEntityId : registryEntities) {
                    if (HassBridgeEntityFilter.matchesGlobOrEquals(trimmed, knownEntityId)) {
                        rawEntityIds.add(knownEntityId);
                    }
                }
            } else {
                rawEntityIds.add(trimmed);
            }
        }

        return rawEntityIds;
    }

    /**
     * Filters candidate entity IDs against device inclusion/exclusion rules (post-filter).
     */
    private Set<String> filterEntities(Set<String> candidateEntityIds, HassBridgeBridgeHandler bridgeHandler,
            HassBridgeDeviceConfiguration config) {
        Set<String> filteredEntityIds = new HashSet<>();
        for (String entityId : candidateEntityIds) {
            EntityRegistryEntry entityEntry = bridgeHandler.getRegistry().getEntity(entityId).orElse(null);

            // Skip entities that are explicitly disabled in Home Assistant
            if (entityEntry != null && entityEntry.isDisabled()) {
                logger.debug("Entity {} is disabled in Home Assistant, skipping for Thing {}", entityId,
                        getThing().getUID());
                continue;
            }

            if (HassBridgeEntityFilter.isEntityAllowedForDevice(entityId, entityEntry, config)) {
                filteredEntityIds.add(entityId);
            } else {
                logger.debug("Entity {} filtered out for Thing {}", entityId, getThing().getUID());
            }
        }
        return filteredEntityIds;
    }

    private boolean isChannelAutoCreated(Channel channel) {
        Object autoCreated = channel.getConfiguration().get(CONFIG_AUTO_CREATED);
        return Boolean.TRUE.equals(autoCreated) || "true".equalsIgnoreCase(String.valueOf(autoCreated));
    }

    private void syncRegistrations(HassBridgeBridgeHandler bridgeHandler, Set<String> targetEntityIds,
            Set<String> mappedEntityIds) {

        Set<String> requiredEntities = new HashSet<>(targetEntityIds);
        requiredEntities.addAll(mappedEntityIds);

        boolean bridgeChanged;
        boolean entitiesChanged;
        HassBridgeBridgeHandler oldBridgeHandler = null;

        synchronized (this.registeredBridgeHandlerLock) {
            if (disposed) {
                return;
            }

            bridgeChanged = !Objects.equals(registeredBridgeHandler, bridgeHandler);
            entitiesChanged = !this.requiredEntityIds.equals(requiredEntities);

            if (bridgeChanged) {
                oldBridgeHandler = registeredBridgeHandler;
                registeredBridgeHandler = bridgeHandler;
            }

            if (entitiesChanged) {
                this.requiredEntityIds.clear();
                this.requiredEntityIds.addAll(requiredEntities);
            }
        }

        synchronized (this.deviceHandlerRegistrationLock) {
            if (bridgeChanged && oldBridgeHandler != null) {
                oldBridgeHandler.unregisterDeviceHandler(this);
            }

            synchronized (this.registeredBridgeHandlerLock) {
                if (disposed || !Objects.equals(registeredBridgeHandler, bridgeHandler)) {
                    return;
                }
            }

            bridgeHandler.registerDeviceHandler(this, entitiesChanged);
        }
    }

    /**
     * Returns the set of Home Assistant entity IDs required by this handler.
     * Called by {@link HassBridgeBridgeHandler} during subscription reconciliation.
     *
     * @return set of required entity IDs
     */
    public Set<String> getRequiredEntityIds() {
        synchronized (this.registeredBridgeHandlerLock) {
            return Set.copyOf(requiredEntityIds);
        }
    }

    private Map<String, Set<ChannelUID>> buildEntityMappings() {
        Map<String, Set<ChannelUID>> newEntityToChannelsMap = new HashMap<>();
        for (Channel channel : getThing().getChannels()) {
            Object entityIdConfig = channel.getConfiguration().get(CONFIG_ENTITY_ID);
            if (entityIdConfig instanceof String entityId && !entityId.isBlank()) {
                if (EntityUtils.isValidEntityId(entityId)) {
                    Objects.requireNonNull(newEntityToChannelsMap.computeIfAbsent(entityId, k -> new HashSet<>()))
                            .add(channel.getUID());
                }
            }
        }
        return newEntityToChannelsMap;
    }

    private void syncEntityStates(HassBridgeBridgeHandler bridgeHandler) {
        synchronized (channelStateLock) {
            for (String entityId : entityToChannelsMap.keySet()) {
                EntityState state = bridgeHandler.getCachedEntityState(entityId);
                if (state != null) {
                    applyStateUpdates(state, this::refreshChannelData);
                }
            }
        }
    }

    private void applyStateUpdates(EntityState entityState, BiConsumer<Channel, ParsedData> channelDataDispatcher) {
        List<Channel> channels = entityToChannelsMap.getOrDefault(entityState.entityId(), Set.of()).stream() //
                .map(channelUID -> getThing().getChannel(channelUID)) //
                .filter(Objects::nonNull) //
                .toList();

        if (channels.isEmpty()) {
            return;
        }

        HassBridgeBridgeHandler bridgeHandler = getBridgeHandler();
        EntityType entityType = bridgeHandler != null ? bridgeHandler.getEntityType(entityState) : null;
        if (bridgeHandler == null || entityType == null) {
            return;
        }

        EntityContext context = createEntityContext(bridgeHandler, entityState, channels, channelDataDispatcher);

        // Process state updates
        Map<String, ParsedData> parsedStates = entityType.parseState(entityState, context);

        // All entities get a special "json_attributes" channel if any attribute is linked,
        // which contains a JSON string of all attributes
        if (!parsedStates.containsKey("json_attributes") && context.shouldProcessAttribute("json_attributes")) {
            String json = GSON.toJson(entityState.attributes());
            Map<String, ParsedData> newParsedStates = new HashMap<>(parsedStates);
            newParsedStates.put("json_attributes", new ParsedData.StateData(StringType.valueOf(json)));
            parsedStates = newParsedStates;
        }

        // Dispatch synchronous states
        for (Channel channel : channels) {
            String attribute = getAttribute(channel);
            ChannelUID channelUID = channel.getUID();

            ParsedData data = parsedStates.get(attribute);
            if (data != null) {
                channelDataDispatcher.accept(channel, data);
            }

            StateDescriptionFragment fragment = entityType.getStateDescriptionFragment(entityState, attribute, context);
            if (fragment != null) {
                applyStateDescriptionFragment(channelUID, fragment);
            }

            List<CommandOption> commandOptions = entityType.getCommandOptions(entityState, attribute, context);
            if (commandOptions != null) {
                commandDescriptionProvider.setCommandOptions(channelUID, commandOptions);
            }
        }
    }

    private boolean shouldDispatchChannel(Channel channel) {
        return channel.getKind() == ChannelKind.TRIGGER || isLinked(channel.getUID());
    }

    /**
     * Dispatches state updates, commands, channel trigger events, or time series data
     * to openHAB based on data type and dynamic channel configuration.
     */
    private void dispatchChannelData(Channel channel, ParsedData data) {
        if (!shouldDispatchChannel(channel)) {
            return;
        }

        switch (data) {
            case ParsedData.StateData(State newState) -> {
                if (channel.getKind() == ChannelKind.TRIGGER) {
                    triggerChannel(channel.getUID(), newState.toFullString());
                } else {
                    updateState(channel.getUID(), newState);
                }
            }
            case ParsedData.TimeSeriesData(TimeSeries timeSeries) -> sendTimeSeries(channel.getUID(), timeSeries);
        }
    }

    private void refreshChannelData(Channel channel, ParsedData data) {
        if (channel.getKind() != ChannelKind.TRIGGER) {
            dispatchChannelData(channel, data);
        }
    }

    private void applyStateDescriptionFragment(ChannelUID channelUID, StateDescriptionFragment fragment) {
        BigDecimal min = fragment.getMinimum();
        BigDecimal max = fragment.getMaximum();
        BigDecimal step = fragment.getStep();
        if (min != null || max != null || step != null) {
            stateDescriptionProvider.setRange(channelUID, min, max, step);
        }

        List<StateOption> options = fragment.getOptions();
        if (options != null) {
            stateDescriptionProvider.setStateOptions(channelUID, options);
        }

        String pattern = fragment.getPattern();
        if (pattern != null) {
            stateDescriptionProvider.setStatePattern(channelUID, pattern);
        }
    }

    private void executeEntityCommand(String entityId, String property, Command command) {
        HassBridgeBridgeHandler bridgeHandler = getBridgeHandler();
        if (bridgeHandler == null) {
            return;
        }

        EntityId parsedEntityId = EntityUtils.parseEntityId(entityId);
        if (parsedEntityId == null) {
            return;
        }

        // Don't derive entityType from entityState, because we may not have a cached state yet
        // (e.g., for a newly created entity).
        // Instead, get the entityType directly from the registry.
        EntityType entityType = bridgeHandler.getEntityTypeByDomain(parsedEntityId.domain());
        EntityState entityState = bridgeHandler.getCachedEntityState(entityId);

        EntityContext context = createEntityContext(bridgeHandler);

        entityType.toServiceCall(entityId, property, command, entityState, context)
                .ifPresent(bridgeHandler::callService);
    }

    /**
     * Constructs an {@link EntityContext} tailored for state updates on specific channels.
     */
    private EntityContext createEntityContext(HassBridgeBridgeHandler bridgeHandler, EntityState entityState,
            List<Channel> channels, BiConsumer<Channel, ParsedData> channelDataDispatcher) {
        Predicate<String> shouldProcessAttribute = attr -> channels.stream().filter(c -> attr.equals(getAttribute(c)))
                .anyMatch(this::shouldDispatchChannel);
        // Asynchronous results such as fetched images complete later on another thread. Publish them in the same
        // order as all other channel states, and only for the latest state update of the entity while its state is
        // still the cached one: a newer update, even one with an equal state, publishes its own result, so an older
        // fetch finishing last must not overwrite it, and a removed entity publishes nothing.
        String entityId = entityState.entityId();
        long sequence = stateUpdateSequence.incrementAndGet();
        latestStateUpdates.put(entityId, sequence);
        return new EntityContext(bridgeHandler, shouldProcessAttribute, (attribute, data) -> {
            synchronized (channelStateLock) {
                if (!disposed && Objects.equals(latestStateUpdates.get(entityId), sequence)
                        && entityState.equals(bridgeHandler.getCachedEntityState(entityId))) {
                    dispatchToCurrentAttributeChannels(entityId, channels, attribute, data, channelDataDispatcher);
                }
            }
        });
    }

    /**
     * Dispatches an asynchronous result to those of the channels that still belong to the entity and attribute: the
     * channels may have been remapped since the result was requested. The Thing and the mapping are updated one after
     * the other, so both must still assign the channel to the entity.
     */
    private void dispatchToCurrentAttributeChannels(String entityId, List<Channel> channels, String attribute,
            ParsedData data, BiConsumer<Channel, ParsedData> channelDataDispatcher) {
        Set<ChannelUID> entityChannels = entityToChannelsMap.getOrDefault(entityId, Set.of());
        for (Channel channel : channels) {
            Channel currentChannel = getThing().getChannel(channel.getUID());
            if (currentChannel != null && entityChannels.contains(currentChannel.getUID())
                    && entityId.equals(getConfiguredEntityId(currentChannel))
                    && attribute.equals(getAttribute(currentChannel))) {
                channelDataDispatcher.accept(currentChannel, data);
            }
        }
    }

    /**
     * Constructs a lightweight {@link EntityContext} for simple execution scenarios (e.g., commanding).
     */
    private EntityContext createEntityContext(@Nullable HassBridgeBridgeHandler bridgeHandler) {
        return new EntityContext(bridgeHandler, attr -> true, null);
    }

    private String getAttribute(Channel channel) {
        Object propertyConfig = channel.getConfiguration().get(CONFIG_ATTRIBUTE);
        return propertyConfig == null ? EntityType.PRIMARY_ATTR : String.valueOf(propertyConfig);
    }

    private @Nullable HassBridgeBridgeHandler getBridgeHandler() {
        if (getCallback() == null) {
            return null; // Prevents calling super.getBridge() when uninitialized/disposed, avoiding logger.warn
        }
        Bridge bridge = getBridge();
        return bridge != null && bridge.getHandler() instanceof HassBridgeBridgeHandler handler ? handler : null;
    }

    /**
     * Returns true if the channel is linked to an item, false otherwise.
     * Overrides the default implementation to prevent logging warnings when the handler is disposed or uninitialized.
     */
    @Override
    public boolean isLinked(ChannelUID channelUID) {
        ThingHandlerCallback callback = getCallback();
        if (disposed || callback == null) {
            return false;
        }
        return callback.isChannelLinked(channelUID);
    }
}

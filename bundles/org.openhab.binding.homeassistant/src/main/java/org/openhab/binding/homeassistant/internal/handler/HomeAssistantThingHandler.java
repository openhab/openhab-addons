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
package org.openhab.binding.homeassistant.internal.handler;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Predicate;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.homeassistant.internal.DiscoverComponents;
import org.openhab.binding.homeassistant.internal.DiscoverComponents.ComponentDiscovered;
import org.openhab.binding.homeassistant.internal.DiscoverComponents.ComponentIdentity;
import org.openhab.binding.homeassistant.internal.HaID;
import org.openhab.binding.homeassistant.internal.HandlerConfiguration;
import org.openhab.binding.homeassistant.internal.HomeAssistantBindingConstants;
import org.openhab.binding.homeassistant.internal.HomeAssistantChannelLinkageChecker;
import org.openhab.binding.homeassistant.internal.HomeAssistantPythonBridge;
import org.openhab.binding.homeassistant.internal.ImageDownload;
import org.openhab.binding.homeassistant.internal.actions.HomeAssistantInfraredThingActions;
import org.openhab.binding.homeassistant.internal.actions.HomeAssistantSirenThingActions;
import org.openhab.binding.homeassistant.internal.actions.HomeAssistantUpdateThingActions;
import org.openhab.binding.homeassistant.internal.component.AbstractComponent;
import org.openhab.binding.homeassistant.internal.component.ComponentFactory;
import org.openhab.binding.homeassistant.internal.component.Infrared;
import org.openhab.binding.homeassistant.internal.component.Siren;
import org.openhab.binding.homeassistant.internal.component.Update;
import org.openhab.binding.homeassistant.internal.exception.ConfigurationException;
import org.openhab.binding.mqtt.generic.AbstractMQTTThingHandler;
import org.openhab.binding.mqtt.generic.ChannelState;
import org.openhab.binding.mqtt.generic.MqttChannelStateDescriptionProvider;
import org.openhab.binding.mqtt.generic.MqttChannelTypeProvider;
import org.openhab.binding.mqtt.generic.tools.DelayedBatchProcessing;
import org.openhab.binding.mqtt.generic.utils.FutureCollector;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.i18n.UnitProvider;
import org.openhab.core.io.net.http.HttpClientFactory;
import org.openhab.core.io.transport.mqtt.MqttBrokerConnection;
import org.openhab.core.thing.Channel;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingTypeUID;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.BaseThingHandlerFactory;
import org.openhab.core.thing.binding.builder.ThingBuilder;
import org.openhab.core.thing.type.ChannelTypeRegistry;
import org.openhab.core.util.UIDUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;

/**
 * Handles HomeAssistant MQTT object things. Such an HA Object can have multiple HA Components with different instances
 * of those Components. This handler auto-discovers all available Components and Component Instances and
 * adds any new appearing components over time.<br>
 * <br>
 *
 * The specification does not cover the case of disappearing Components. This handler doesn't as well therefore.<br>
 * <br>
 *
 * A Component Instance equals a Channel Group and the Component parts equal Channels.<br>
 * <br>
 *
 * If a Components configuration changes, the known ChannelGroupType and ChannelTypes are replaced with the new ones.
 *
 * @author David Graeff - Initial contribution
 * @author Cody Cutrer - Resolve normalized component ID collisions
 * @author Cody Cutrer - Preserve discovery identities across lifecycle changes
 * @author Cody Cutrer - Refresh availability subscriptions after encoding changes
 * @author Cody Cutrer - Route infrared Thing actions to discovered emitters
 * @author Cody Cutrer - Persist configurations for components without channels
 * @author Cody Cutrer - Restore cached components safely across broker reconnects
 * @author Cody Cutrer - Route siren Thing actions to discovered sirens
 */
@NonNullByDefault
public class HomeAssistantThingHandler extends AbstractMQTTThingHandler
        implements ComponentDiscovered, Consumer<List<Object>>, HomeAssistantChannelLinkageChecker {
    private enum IdCandidate {
        DEFAULT,
        PLATFORM,
        DISCOVERY,
        UNIQUE
    }

    private static final String COMPONENT_IDS_PROPERTY = "componentIds";
    private final Map<String, String> assignedComponentIds = new HashMap<>();
    public static final String AVAILABILITY_CHANNEL = "availability";
    private static final Comparator<AbstractComponent<?>> COMPONENT_COMPARATOR = Comparator
            .comparing((AbstractComponent<?> component) -> component.hasGroup())
            .thenComparing(AbstractComponent::getName);

    private final Logger logger = LoggerFactory.getLogger(HomeAssistantThingHandler.class);

    protected final BaseThingHandlerFactory thingHandlerFactory;
    protected final MqttChannelTypeProvider channelTypeProvider;
    protected final MqttChannelStateDescriptionProvider stateDescriptionProvider;
    protected final ChannelTypeRegistry channelTypeRegistry;
    protected final HomeAssistantPythonBridge python;
    protected final UnitProvider unitProvider;
    private final HttpClientFactory httpClientFactory;
    private @Nullable ImageDownload imageDownload;
    public final int attributeReceiveTimeout;

    private record DiscoveryBatch(int generation, List<?> actions) {
    }

    protected final DelayedBatchProcessing<DiscoveryBatch> delayedProcessing;
    // A canceled task may already have drained its queue and be waiting to reconcile.
    private final AtomicInteger batchGeneration = new AtomicInteger();
    protected final DiscoverComponents discoverComponents;

    private final Gson gson;
    protected final Map<@Nullable String, AbstractComponent<?>> haComponents = new HashMap<>();
    protected final Map<@Nullable String, AbstractComponent<?>> haComponentsByUniqueId = new HashMap<>();
    protected final Map<ComponentIdentity, AbstractComponent<?>> haComponentsByDiscoveryId = new HashMap<>();
    private final Map<String, AbstractComponent<?>> representativesByUniqueId = new HashMap<>();
    protected final Map<ChannelUID, ChannelState> channelStates = new HashMap<>();

    protected HandlerConfiguration config = new HandlerConfiguration();
    private Set<HaID> discoveryHomeAssistantIDs = new HashSet<>();

    private boolean started;
    private volatile boolean disposed;
    private boolean restoreOnReconnect;
    private boolean infraredActionRegistered;
    private boolean updateActionRegistered;
    private boolean sirenActionRegistered;
    private @Nullable Update updateComponent;

    /**
     * Create a new thing handler for HomeAssistant MQTT components.
     * A channel type provider and a topic value receive timeout must be provided.
     *
     * @param thing The thing of this handler
     * @param channelTypeProvider A channel type provider
     * @param subscribeTimeout Timeout for the entire tree parsing and subscription. In milliseconds.
     * @param attributeReceiveTimeout The timeout per attribute field subscription. In milliseconds.
     */
    public HomeAssistantThingHandler(Thing thing, BaseThingHandlerFactory thingHandlerFactory,
            MqttChannelTypeProvider channelTypeProvider, MqttChannelStateDescriptionProvider stateDescriptionProvider,
            ChannelTypeRegistry channelTypeRegistry, Gson gson, HomeAssistantPythonBridge python,
            UnitProvider unitProvider, HttpClientFactory httpClientFactory, int subscribeTimeout,
            int attributeReceiveTimeout) {
        super(thing, subscribeTimeout);
        this.gson = gson;
        this.thingHandlerFactory = thingHandlerFactory;
        this.channelTypeProvider = channelTypeProvider;
        this.stateDescriptionProvider = stateDescriptionProvider;
        this.channelTypeRegistry = channelTypeRegistry;
        this.python = python;
        this.unitProvider = unitProvider;
        this.httpClientFactory = httpClientFactory;
        this.attributeReceiveTimeout = attributeReceiveTimeout;
        this.delayedProcessing = new DelayedBatchProcessing<>(attributeReceiveTimeout, this::acceptDiscoveryBatches,
                scheduler);
        this.discoverComponents = new DiscoverComponents(thing.getUID(), scheduler, this, this, this, gson, python,
                unitProvider);
    }

    private void queueDiscoveryActions(List<?> actions) {
        int generation = batchGeneration.get();
        if (!disposed && !actions.isEmpty()) {
            delayedProcessing.accept(new DiscoveryBatch(generation, actions));
        }
    }

    private void acceptDiscoveryBatches(List<DiscoveryBatch> batches) {
        synchronized (haComponents) {
            if (!disposed) {
                int generation = batchGeneration.get();
                List<Object> actions = new ArrayList<>();
                for (DiscoveryBatch batch : batches) {
                    if (batch.generation() == generation) {
                        actions.addAll(batch.actions());
                    }
                }
                accept(actions);
            }
        }
    }

    @Override
    public void initialize() {
        synchronized (haComponents) {
            batchGeneration.incrementAndGet();
            delayedProcessing.join();
            disposed = false;
        }
        started = false;
        restoreOnReconnect = false;
        assignedComponentIds.clear();
        assignedComponentIds.putAll(restoreComponentIds());

        config = getConfigAs(HandlerConfiguration.class);
        try {
            imageDownload = config.allowedOrigins.isEmpty() ? null
                    : new ImageDownload(httpClientFactory, config.allowedOrigins);
        } catch (IllegalArgumentException e) {
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "@text/offline.conf-error.invalid-allowed-origins");
            return;
        }
        discoverComponents.setImageDownload(imageDownload);
        if (config.topics.isEmpty()) {
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "@text/offline.conf-error.no-component-topics");
            return;
        }
        if (!validateTopics()) {
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "@text/offline.conf-error.only-one-device");
            return;
        }
        discoveryHomeAssistantIDs.addAll(HaID.fromConfig(config));

        ThingTypeUID typeID = getThing().getThingTypeUID();

        for (Channel channel : thing.getChannels()) {
            final String groupID = channel.getUID().getGroupId();
            if (groupID != null) {
                // Already restored component via another channel in the component?
                AbstractComponent<?> component = haComponents.get(groupID);
                if (component != null) {
                    continue;
                }
            }
            Configuration multiComponentChannelConfig = channel.getConfiguration();
            if (!multiComponentChannelConfig.containsKey("component")
                    || !multiComponentChannelConfig.containsKey("objectid")
                    || !multiComponentChannelConfig.containsKey("config")) {
                // Must be a secondary channel
                continue;
            }

            List<Configuration> flattenedConfig = flattenChannelConfiguration(multiComponentChannelConfig,
                    channel.getUID());
            for (Configuration channelConfig : flattenedConfig) {
                HaID haID = HaID.fromConfig(config.basetopic, channelConfig);

                if (!config.topics.contains(haID.getTopic())) {
                    // don't add a component for this channel that isn't configured on the thing
                    // anymore. It will disappear from the thing when the thing type is updated below
                    continue;
                }

                discoveryHomeAssistantIDs.add(haID);
                ThingUID thingUID = channel.getUID().getThingUID();
                String channelConfigurationJSON = (String) channelConfig.get("config");
                try {
                    List<AbstractComponent<?>> components = ComponentFactory.createComponent(thingUID, haID,
                            channelConfigurationJSON, this, this, this, scheduler, gson, python, unitProvider,
                            imageDownload);
                    if (!components.isEmpty() && typeID.equals(HomeAssistantBindingConstants.HOMEASSISTANT_DEVICE_THING)
                            || typeID.getBindingId().equals(HomeAssistantBindingConstants.LEGACY_BINDING_ID)) {
                        typeID = calculateThingTypeUID(components.getFirst());
                    }
                    components.forEach(component -> {
                        addComponent(component);
                    });
                } catch (ConfigurationException e) {
                    logger.warn("Cannot restore component {}: {}", thing, e.getMessage());
                }
            }
        }
        if (updateThingType(typeID)) {
            restoreComponentConfigs();
            restorePersistedDeviceConfigFromThingConfig();
            super.initialize();
        }
    }

    @Override
    public void dispose() {
        synchronized (haComponents) {
            disposed = true;
            batchGeneration.incrementAndGet();
            delayedProcessing.join();
        }
        discoveryHomeAssistantIDs.clear();
        removeStateDescriptions();
        // super.dispose() calls stop()
        super.dispose();
    }

    @Override
    public CompletableFuture<Void> unsubscribeAll() {
        // already unsubscribed everything by calling stop()
        return CompletableFuture.allOf();
    }

    /**
     * Start a background discovery for the configured HA MQTT object-id.
     */
    @Override
    protected CompletableFuture<@Nullable Void> start(MqttBrokerConnection connection) {
        logger.debug("Starting MQTT connection for {}", getThing().getUID());
        started = true;

        connection.setQos(1);
        updateStatus(ThingStatus.UNKNOWN);

        // Start all known components and channels within the components and put the Thing offline
        // if any subscribing failed ( == broker connection lost)
        List<AbstractComponent<?>> components;
        synchronized (haComponents) {
            components = List.copyOf(haComponents.values());
        }
        CompletableFuture<@Nullable Void> future = CompletableFuture.allOf(super.start(connection),
                components.stream().map(e -> e.start(connection, scheduler, attributeReceiveTimeout))
                        .reduce(CompletableFuture.completedFuture(null), (a, v) -> a.thenCompose(b -> v)) // reduce to
                                                                                                          // one
                        .exceptionally(e -> {
                            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, e.getMessage());
                            return null;
                        }));

        if (restoreOnReconnect) {
            restoreOnReconnect = false;
            restoreComponentConfigs();
            restorePersistedDeviceConfigFromThingConfig();
        }
        return future
                .thenCompose(b -> discoverComponents.startDiscovery(connection, 0, discoveryHomeAssistantIDs, this));
    }

    @Override
    protected void stop() {
        if (started) {
            discoverComponents.stopDiscovery();
        }
        List<AbstractComponent<?>> components;
        boolean stopping;
        synchronized (haComponents) {
            stopping = started || disposed;
            if (stopping) {
                if (!disposed) {
                    batchGeneration.incrementAndGet();
                    delayedProcessing.join();
                    restoreOnReconnect = true;
                }
                components = List.copyOf(haComponents.values());
            } else {
                components = List.of();
            }
        }
        if (stopping) {
            components.stream().map(AbstractComponent::stop) //
                    // we need to join all the stops, otherwise they might not be done when start is called
                    .collect(FutureCollector.allOf()).join();

            synchronized (haComponents) {
                haComponents.clear();
                haComponentsByUniqueId.clear();
                haComponentsByDiscoveryId.clear();
                representativesByUniqueId.clear();
                // Assignments survive broker reconnects; initialize() reloads them for a new configuration.
                channelStates.clear();
                updateComponent = null;
                started = false;
            }
        }
        super.stop();
    }

    @Override
    public @Nullable ChannelState getChannelState(ChannelUID channelUID) {
        synchronized (haComponents) { // sync whenever discoverComponents is started
            return channelStates.get(channelUID);
        }
    }

    /**
     * Callback of {@link DiscoverComponents}. Add to a delayed batch processor.
     */
    @Override
    public void componentDiscovered(HaID homeAssistantTopicID, AbstractComponent<?> component) {
        queueDiscoveryActions(List.of(component));
    }

    /**
     * Callback of {@link DiscoverComponents} for a device topic update.
     * Persists the full raw device config JSON on the Thing, so the handler can
     * restore device-originated components after restart and still reconcile
     * component removals/migrations when later discovery messages arrive.
     */
    @Override
    public void deviceConfigUpdated(HaID homeAssistantTopicID, String configPayload) {
        if (!config.deviceConfig.equals(configPayload)) {
            config.deviceConfig = configPayload;
            Configuration configuration = editConfiguration();
            configuration.put(HandlerConfiguration.PROPERTY_DEVICE_CONFIG, config.deviceConfig);
            updateConfiguration(configuration);
        }
    }

    @Override
    public void componentRemoved(ComponentIdentity identity) {
        queueDiscoveryActions(List.of(identity));
    }

    /**
     * Reconcile the latest discovery action for each component in a batch.
     */
    @Override
    public void accept(List<Object> actions) {
        Map<ComponentIdentity, Object> latestActions = new LinkedHashMap<>();
        for (Object item : actions) {
            if (item instanceof AbstractComponent<?> component) {
                ComponentIdentity identity = component.getDiscoveryIdentity();
                // A fresh config also supersedes an earlier removal of its originating device topic.
                latestActions.remove(new ComponentIdentity(identity.source(), identity.source()));
                latestActions.put(identity, component);
            } else if (item instanceof ComponentIdentity removedComponent) {
                latestActions.put(removedComponent, removedComponent);
            }
        }
        if (latestActions.isEmpty()) {
            return;
        }
        List<AbstractComponent<?>> discoveredComponents = new ArrayList<>();
        List<ComponentIdentity> removedComponents = new ArrayList<>();
        for (Object item : latestActions.values()) {
            if (item instanceof AbstractComponent<?> component) {
                discoveredComponents.add(component);
            } else if (item instanceof ComponentIdentity removedComponent) {
                removedComponents.add(removedComponent);
            }
        }
        reconcileComponents(discoveredComponents, removedComponents);
    }

    /**
     * Rebuilds affected merged channels from their individual members, keeping assigned IDs.
     */
    private void reconcileComponents(List<AbstractComponent<?>> discoveredComponents,
            List<ComponentIdentity> removedComponents) {
        synchronized (haComponents) {
            ThingTypeUID typeID = getThing().getThingTypeUID();
            Map<String, AbstractComponent<?>> replacements = new LinkedHashMap<>();
            Set<String> affectedIds = new HashSet<>();
            Set<String> removedUniqueIds = new HashSet<>();
            List<String> updatedTopics = new ArrayList<>(config.topics);

            for (AbstractComponent<?> discovered : discoveredComponents) {
                if (typeID.equals(HomeAssistantBindingConstants.HOMEASSISTANT_DEVICE_THING)
                        || typeID.getBindingId().equals(HomeAssistantBindingConstants.LEGACY_BINDING_ID)) {
                    typeID = calculateThingTypeUID(discovered);
                }
                AbstractComponent<?> known = haComponentsByDiscoveryId.get(discovered.getDiscoveryIdentity());
                if (known == null) {
                    known = haComponentsByUniqueId.get(discovered.getUniqueId());
                }
                boolean uniqueIdChanged = known != null && !known.getUniqueId().equals(discovered.getUniqueId());
                if (known != null && !uniqueIdChanged && known.getConfigHash() == discovered.getConfigHash()) {
                    known.setConfigSeen();
                    continue;
                }
                replacements.put(discovered.getUniqueId(), discovered);
                if (known != null) {
                    if (!known.getConfig().getEncoding().equals(discovered.getConfig().getEncoding())) {
                        List<String> previousTopics = known.getAvailabilityTopics();
                        discovered.getAvailabilityTopics().stream().filter(previousTopics::contains)
                                .forEach(this::removeAvailabilityTopic);
                    }
                    affectedIds.add(known.getComponentId());
                    if (uniqueIdChanged) {
                        removedUniqueIds.add(known.getUniqueId());
                    }
                    if (uniqueIdChanged || !known.getDefaultComponentId().equals(discovered.getDefaultComponentId())) {
                        assignedComponentIds.put(discovered.getUniqueId(), known.getComponentId());
                    }
                }
            }
            for (ComponentIdentity removed : removedComponents) {
                if (removed.source().equals(removed.component())) {
                    updatedTopics.remove(removed.source().getTopic());
                }
                AbstractComponent<?> known = haComponentsByDiscoveryId.get(removed);
                if (known != null) {
                    affectedIds.add(known.getComponentId());
                    removedUniqueIds.add(known.getUniqueId());
                }
            }

            List<AbstractComponent<?>> members = haComponentsByUniqueId.values().stream()
                    .filter(member -> affectedIds.contains(member.getComponentId())).toList();
            for (String id : affectedIds) {
                AbstractComponent<?> representative = haComponents.remove(id);
                if (representative != null) {
                    representative.stop();
                    if (representative.equals(updateComponent)) {
                        updateComponent = null;
                    }
                }
            }
            for (AbstractComponent<?> member : members) {
                haComponentsByUniqueId.remove(member.getUniqueId());
                haComponentsByDiscoveryId.remove(member.getDiscoveryIdentity());
                representativesByUniqueId.remove(member.getUniqueId());
                if (removedUniqueIds.contains(member.getUniqueId())
                        && !replacements.containsKey(member.getUniqueId())) {
                    assignedComponentIds.remove(member.getUniqueId());
                } else if (!replacements.containsKey(member.getUniqueId())) {
                    replacements.put(member.getUniqueId(), ComponentFactory.recreateComponent(member));
                }
            }

            MqttBrokerConnection connection = this.connection;
            for (AbstractComponent<?> replacement : replacements.values()) {
                if (addComponent(replacement) && connection != null) {
                    replacement.start(connection, scheduler, 0).exceptionally(e -> {
                        logger.warn("Failed to start component {}", replacement.getHaID(), e);
                        return null;
                    });
                }
            }
            Map<String, String> componentConfigs = new TreeMap<>();
            haComponentsByDiscoveryId.forEach((identity, component) -> {
                if (identity.source().equals(identity.component()) && component.getChannels().isEmpty()
                        && updatedTopics.contains(identity.source().getTopic())) {
                    componentConfigs.put(identity.source().getTopic("config"), component.getChannelConfigurationJson());
                }
            });
            String persistedComponentConfigs = componentConfigs.isEmpty() ? "" : gson.toJson(componentConfigs);
            if (!config.topics.equals(updatedTopics) || !config.componentConfigs.equals(persistedComponentConfigs)) {
                config.topics = List.copyOf(updatedTopics);
                config.componentConfigs = persistedComponentConfigs;
                Configuration configuration = editConfiguration();
                configuration.put(HandlerConfiguration.PROPERTY_TOPICS, config.topics);
                configuration.put(HandlerConfiguration.PROPERTY_COMPONENT_CONFIGS, config.componentConfigs);
                updateConfiguration(configuration);
            }
            updateThingType(typeID);
        }
    }

    public void sendInfrared(List<Integer> timings, @Nullable Integer modulation, int repeatCount,
            @Nullable String id) {
        Infrared emitter = selectActionComponent(Infrared.class, Infrared::isEmitter, id,
                id == null ? "The Thing has no infrared emitter" : "No infrared emitter with component ID " + id,
                "Specify an infrared emitter ID: ");
        emitter.send(timings, modulation, repeatCount).whenComplete((sent, error) -> {
            if (error != null || !Boolean.TRUE.equals(sent)) {
                logger.debug("Could not send infrared command for {}", getThing().getUID(), error);
            }
        });
    }

    public void turnOnSiren(@Nullable String tone, @Nullable Integer volume, @Nullable Integer duration,
            @Nullable String id) {
        Siren siren = selectActionComponent(Siren.class, Siren::hasTurnOnOptions, id,
                id == null ? "The Thing has no siren with turn-on options"
                        : "No siren with turn-on options has component ID " + id,
                "Specify a siren ID: ");
        siren.turnOn(tone, volume, duration).whenComplete((sent, error) -> {
            if (error != null || !Boolean.TRUE.equals(sent)) {
                logger.debug("Could not send siren command for {}", getThing().getUID(), error);
            }
        });
    }

    private <T extends AbstractComponent<?>> T selectActionComponent(Class<T> type, Predicate<T> eligible,
            @Nullable String id, String missingMessage, String ambiguousMessage) {
        List<T> candidates;
        synchronized (haComponents) {
            candidates = haComponents.values().stream().filter(type::isInstance).map(type::cast).filter(eligible)
                    .filter(component -> id == null || id.equals(component.getComponentId())).toList();
        }
        if (candidates.isEmpty()) {
            throw new IllegalArgumentException(missingMessage);
        }
        if (candidates.size() > 1) {
            throw new IllegalArgumentException(
                    ambiguousMessage + candidates.stream().map(AbstractComponent::getComponentId).sorted().toList());
        }
        return candidates.getFirst();
    }

    public void doUpdate() {
        Update updateComponent = this.updateComponent;
        if (updateComponent == null) {
            logger.warn(
                    "Received update command for Home Assistant device {}, but it does not have an update component.",
                    getThing().getUID());
        } else {
            updateComponent.doUpdate();
        }
    }

    @Override
    protected void updateThingStatus(boolean messageReceived, Optional<Boolean> availabilityTopicsSeen) {
        if (isAvailabilityPending()) {
            // retained availability messages are delivered some time after the subscription
            updateStatus(ThingStatus.UNKNOWN);
        } else if (availabilityTopicsSeen.orElse(messageReceived)) {
            updateStatus(ThingStatus.ONLINE);
        } else {
            updateStatus(ThingStatus.OFFLINE);
        }
    }

    private boolean updateThingType(ThingTypeUID typeID) {
        if (typeID.getBindingId().equals(HomeAssistantBindingConstants.LEGACY_BINDING_ID)) {
            // Thing type needs to be migrated from legacy binding id, but we haven't yet calculated a new thing type
            // with the proper binding id, so just skip it for now. As soon as we have a proper thing type, we'll
            // perform the migration.
            return true;
        }

        // if this is a dynamic type, then we update the type
        if (!HomeAssistantBindingConstants.HOMEASSISTANT_DEVICE_THING.equals(typeID)
                && !HomeAssistantBindingConstants.LEGACY_MQTT_HOMEASSISTANT_THING.equals(typeID)) {
            var thingTypeBuilder = channelTypeProvider.derive(typeID,
                    HomeAssistantBindingConstants.HOMEASSISTANT_DEVICE_THING);

            if (getThing().getThingTypeUID().equals(HomeAssistantBindingConstants.HOMEASSISTANT_DEVICE_THING)
                    || getThing().getThingTypeUID().getBindingId()
                            .equals(HomeAssistantBindingConstants.LEGACY_BINDING_ID)) {
                logger.debug("Migrating Home Assistant thing {} from generic type to dynamic type {}",
                        getThing().getUID(), typeID);

                // just create an empty thing type for now; channel configurations won't follow over
                // to the re-created Thing, so we need to re-discover them all anyway
                channelTypeProvider.putThingType(thingTypeBuilder.build());
                changeThingType(typeID, getConfig());
                return false;
            }
            synchronized (haComponents) { // sync whenever discoverComponents is started
                var sortedComponents = haComponents.values().stream().sorted(COMPONENT_COMPARATOR).toList();

                sortedComponents.stream().flatMap(c -> c.getChannelMap().values().stream()).map(c -> c.getChannelType())
                        .filter(Objects::nonNull).map(Objects::requireNonNull)
                        .forEach(channelTypeProvider::putChannelType);

                var channelGroupTypes = sortedComponents.stream().map(c -> c.getChannelGroupType(typeID.getId()))
                        .filter(Objects::nonNull).map(Objects::requireNonNull).toList();
                channelTypeProvider.updateChannelGroupTypesForPrefix(typeID.getId(), channelGroupTypes);

                var groupDefs = sortedComponents.stream().map(c -> c.getGroupDefinition(typeID.getId()))
                        .filter(Objects::nonNull).map(Objects::requireNonNull).toList();
                var channelDefs = sortedComponents.stream().map(AbstractComponent::getChannelDefinitions)
                        .flatMap(List::stream).toList();
                thingTypeBuilder.withChannelDefinitions(channelDefs).withChannelGroupDefinitions(groupDefs);
                channelTypeProvider.putThingType(thingTypeBuilder.build());

                removeStateDescriptions();
                sortedComponents.stream().forEach(c -> c.addStateDescriptions(stateDescriptionProvider));

                ThingBuilder thingBuilder = editThing().withChannels();
                sortedComponents.stream().map(AbstractComponent::getChannels).flatMap(List::stream)
                        .forEach(c -> thingBuilder.withChannel(c));

                channelStates.clear();
                sortedComponents.forEach(c -> c.getChannelStates(channelStates));

                Map<String, String> componentIds = new HashMap<>();
                representativesByUniqueId.forEach(
                        (uniqueId, representative) -> componentIds.put(uniqueId, representative.getComponentId()));
                thingBuilder.withProperty(COMPONENT_IDS_PROPERTY, gson.toJson(componentIds));
                updateThing(thingBuilder.build());
            }
        }
        return true;
    }

    private ThingTypeUID calculateThingTypeUID(AbstractComponent<?> component) {
        return new ThingTypeUID(HomeAssistantBindingConstants.BINDING_ID,
                HomeAssistantBindingConstants.HOMEASSISTANT_DEVICE_THING.getId() + "_"
                        + component.getConfig().getThingId(component.getHaID().objectID));
    }

    private boolean validateTopics() {
        boolean hasDeviceTopic = false;
        for (String topic : config.topics) {
            String[] parts = topic.split("/");
            if (parts.length == 0 || parts[0].isBlank()) {
                continue;
            }
            if (HomeAssistantBindingConstants.DEVICE_COMPONENT.equals(parts[0])) {
                if (hasDeviceTopic) {
                    return false;
                }
                hasDeviceTopic = true;
            }
        }
        return true;
    }

    private Map<String, String> restoreComponentIds() {
        String storedIds = thing.getProperties().get(COMPONENT_IDS_PROPERTY);
        if (storedIds == null) {
            return Map.of();
        }
        try {
            JsonElement parsed = JsonParser.parseString(storedIds);
            if (parsed.isJsonObject()) {
                Map<String, String> ids = new HashMap<>();
                parsed.getAsJsonObject().entrySet().forEach(entry -> {
                    JsonElement value = entry.getValue();
                    if (value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()
                            && value.getAsString().matches("[\\w-]+")) {
                        ids.put(entry.getKey(), value.getAsString());
                    }
                });
                return Map.copyOf(ids);
            }
        } catch (JsonParseException e) {
            logger.debug("Ignoring invalid persisted component IDs for {}", thing.getUID());
        }
        return Map.of();
    }

    private void restorePersistedDeviceConfigFromThingConfig() {
        String persistedPayload = config.deviceConfig;
        if (persistedPayload.isBlank()) {
            return;
        }

        List<HaID> deviceHaIDs = HaID.fromConfig(config).stream()
                .filter(id -> HomeAssistantBindingConstants.DEVICE_COMPONENT.equals(id.component)).toList();
        if (deviceHaIDs.size() != 1) {
            logger.debug("Ignoring persisted device config for thing {} because {} device topics are configured",
                    thing.getUID(), deviceHaIDs.size());
            return;
        }

        HaID haID = deviceHaIDs.getFirst();
        try {
            List<AbstractComponent<?>> components = ComponentFactory.createComponent(thing.getUID(), haID,
                    persistedPayload, this, this, this, scheduler, gson, python, unitProvider, imageDownload);
            if (!components.isEmpty()) {
                discoverComponents.restoreDeviceComponents(components);
                queueDiscoveryActions(components);
            }
        } catch (ConfigurationException e) {
            logger.debug("Ignoring invalid deviceConfig in thing {}: {}", thing.getUID(), e.getMessage());
        }
    }

    private void restoreComponentConfigs() {
        if (config.componentConfigs.isBlank()) {
            return;
        }
        JsonElement persisted;
        try {
            persisted = JsonParser.parseString(config.componentConfigs);
        } catch (JsonParseException e) {
            logger.debug("Ignoring invalid componentConfigs in Thing {}", thing.getUID());
            return;
        }
        if (!persisted.isJsonObject()) {
            return;
        }

        List<AbstractComponent<?>> restored = new ArrayList<>();
        for (HaID haID : HaID.fromConfig(config)) {
            JsonElement payload = persisted.getAsJsonObject().get(haID.getTopic("config"));
            if (HomeAssistantBindingConstants.DEVICE_COMPONENT.equals(haID.component) || payload == null
                    || !payload.isJsonPrimitive() || !payload.getAsJsonPrimitive().isString()) {
                continue;
            }
            try {
                ComponentFactory
                        .createComponent(thing.getUID(), haID, payload.getAsString(), this, this, this, scheduler, gson,
                                python, unitProvider, imageDownload)
                        .stream().filter(component -> component.getChannels().isEmpty()).forEach(restored::add);
            } catch (ConfigurationException e) {
                logger.debug("Cannot restore component {} on Thing {}", haID, thing.getUID());
            }
        }
        queueDiscoveryActions(restored);
    }

    @Override
    public void handleRemoval() {
        synchronized (haComponents) {
            channelTypeProvider.removeThingType(thing.getThingTypeUID());
            channelTypeProvider.removeChannelGroupTypesForPrefix(thing.getThingTypeUID().getId());
            removeStateDescriptions();
        }
        super.handleRemoval();
    }

    private void removeStateDescriptions() {
        thing.getChannels().stream().forEach(c -> stateDescriptionProvider.remove(c.getUID()));
    }

    private void releaseStateUpdated(Update.ReleaseState state) {
        Map<String, String> properties = editProperties();
        properties = state.appendToProperties(properties);
        updateProperties(properties);
    }

    // should only be called when it's safe to access haComponents
    private boolean addComponent(AbstractComponent<?> component) {
        component.registerAvailabilityTopics();
        String assignedId = assignedComponentIds.get(component.getUniqueId());
        component.setComponentId(selectComponentId(component, IdCandidate.DEFAULT));

        List<AbstractComponent<?>> conflicts = haComponents.values().stream()
                .filter(candidate -> candidate.getComponentId().equals(component.getComponentId())
                        || candidate.getDefaultComponentId().equals(component.getDefaultComponentId()))
                .toList();
        AbstractComponent<?> mergeTarget = conflicts.stream().filter(component::mergeable).findFirst().orElse(null);
        if (mergeTarget != null) {
            if (!assignedComponentIds.containsKey(mergeTarget.getUniqueId()) && assignedId != null) {
                haComponents.remove(mergeTarget.getComponentId());
                assignComponentId(mergeTarget, assignedId);
                reserveComponentId(mergeTarget);
            }
            component.setComponentId(mergeTarget.getComponentId());
            representativesByUniqueId.put(component.getUniqueId(), mergeTarget);
            if (assignedComponentIds.containsKey(mergeTarget.getUniqueId())) {
                assignedComponentIds.put(component.getUniqueId(), mergeTarget.getComponentId());
            }
            MqttBrokerConnection connection = this.connection;
            if (mergeTarget.merge(component) && connection != null) {
                mergeTarget.start(connection, scheduler, 0).exceptionally(e -> {
                    logger.warn("Failed to start component {}", mergeTarget.getHaID(), e);
                    return null;
                });
            }
            haComponentsByUniqueId.put(component.getUniqueId(), component);
            haComponentsByDiscoveryId.put(component.getDiscoveryIdentity(), component);
            return false;
        }

        if (!conflicts.isEmpty()) {
            conflicts.forEach(existing -> haComponents.remove(existing.getComponentId()));
            List<AbstractComponent<?>> allConflicts = new ArrayList<>(conflicts);
            allConflicts.add(component);
            for (AbstractComponent<?> conflicting : allConflicts) {
                boolean samePlatform = allConflicts.stream()
                        .filter(other -> other.getHaID().component.equals(conflicting.getHaID().component)).limit(2)
                        .count() > 1;
                assignComponentId(conflicting,
                        selectComponentId(conflicting, samePlatform ? IdCandidate.DISCOVERY : IdCandidate.PLATFORM));
            }
            conflicts.forEach(this::reserveComponentId);
        }
        reserveComponentId(component);
        representativesByUniqueId.put(component.getUniqueId(), component);
        haComponentsByUniqueId.put(component.getUniqueId(), component);
        haComponentsByDiscoveryId.put(component.getDiscoveryIdentity(), component);

        if (!infraredActionRegistered && component instanceof Infrared infrared && infrared.isEmitter()) {
            infraredActionRegistered = true;
            thingHandlerFactory.registerService(this, HomeAssistantInfraredThingActions.class);
        }
        if (!sirenActionRegistered && component instanceof Siren siren && siren.hasTurnOnOptions()) {
            sirenActionRegistered = true;
            thingHandlerFactory.registerService(this, HomeAssistantSirenThingActions.class);
        }
        if (component instanceof Update updateComponent) {
            this.updateComponent = updateComponent;
            updateComponent.setReleaseStateUpdateListener(this::releaseStateUpdated);
            if (!updateActionRegistered && updateComponent.isUpdatable()) {
                updateActionRegistered = true;
                thingHandlerFactory.registerService(this, HomeAssistantUpdateThingActions.class);
            }
        }
        return true;
    }

    private String selectComponentId(AbstractComponent<?> component, IdCandidate candidate) {
        // Preserve saved assignments unless an occupied ID requires the globally unique candidate.
        if (candidate != IdCandidate.UNIQUE) {
            String assignedId = assignedComponentIds.get(component.getUniqueId());
            if (assignedId != null) {
                return assignedId;
            }
        }
        return switch (candidate) {
            case DEFAULT -> component.getDefaultComponentId();
            case PLATFORM -> component.getDefaultComponentId() + "_" + component.getHaID().component;
            case DISCOVERY ->
                component.getDefaultComponentId() + "_" + UIDUtils.encode(component.getHaID().getTopic("config"));
            // The encoded unique ID cannot contain the ':' delimiter.
            case UNIQUE -> UIDUtils.encode(component.getHaID().getTopic("config") + ":" + component.getUniqueId());
        };
    }

    private void assignComponentId(AbstractComponent<?> representative, String id) {
        representative.setComponentId(id);
        assignedComponentIds.put(representative.getUniqueId(), id);
        representativesByUniqueId.forEach((uniqueId, owner) -> {
            if (owner.equals(representative)) {
                assignedComponentIds.put(uniqueId, id);
                AbstractComponent<?> member = haComponentsByUniqueId.get(uniqueId);
                if (member != null) {
                    member.setComponentId(id);
                }
            }
        });
    }

    private void reserveComponentId(AbstractComponent<?> component) {
        var pending = new ArrayDeque<AbstractComponent<?>>();
        pending.add(component);
        while (!pending.isEmpty()) {
            AbstractComponent<?> candidate = pending.removeFirst();
            AbstractComponent<?> existing = haComponents.remove(candidate.getComponentId());
            if (existing == null || (existing.getHaID().equals(candidate.getHaID())
                    && existing.getUniqueId().equals(candidate.getUniqueId()))) {
                haComponents.put(candidate.getComponentId(), candidate);
            } else {
                // Topic plus unique ID distinguishes overlapping device and individual discovery configs.
                // An unchanged ID can only collide with a component that has not yet been disambiguated.
                assignComponentId(existing, selectComponentId(existing, IdCandidate.UNIQUE));
                assignComponentId(candidate, selectComponentId(candidate, IdCandidate.UNIQUE));
                pending.add(existing);
                pending.add(candidate);
            }
        }
    }

    /**
     * Takes a Configuration where objectid and config are a list, and generates
     * multiple Configurations where there are single objects
     */
    private List<Configuration> flattenChannelConfiguration(Configuration multiComponentChannelConfig,
            ChannelUID channelUID) {
        Object component = multiComponentChannelConfig.get("component");
        Object nodeid = multiComponentChannelConfig.get("nodeid");
        if ((multiComponentChannelConfig.get("objectid") instanceof List<?> objectIds)
                && (multiComponentChannelConfig.get("config") instanceof List<?> configurations)) {
            if (objectIds.size() != configurations.size()) {
                logger.warn("objectid and config for channel {} do not have the same number of items; ignoring",
                        channelUID);
                return List.of();
            }
            List<Configuration> result = new ArrayList<>();
            Iterator<?> objectIdIterator = objectIds.iterator();
            Iterator<?> configIterator = configurations.iterator();
            while (objectIdIterator.hasNext()) {
                Configuration componentContext = new Configuration();
                componentContext.put("component", component);
                componentContext.put("nodeid", nodeid);
                componentContext.put("objectid", objectIdIterator.next());
                componentContext.put("config", configIterator.next());
                result.add(componentContext);
            }
            return result;
        } else {
            return List.of(multiComponentChannelConfig);
        }
    }

    // For testing
    Map<@Nullable String, AbstractComponent<?>> getComponents() {
        return haComponents;
    }

    // For components to check if a channel is linked before starting them
    @Override
    public boolean isChannelLinked(ChannelUID channelUID) {
        return isLinked(channelUID);
    }

    // A channel is newly linked; make sure it is started
    @Override
    public void channelLinked(ChannelUID channelUID) {
        MqttBrokerConnection connection = this.connection;
        // We haven't started at all yet.
        if (connection == null) {
            return;
        }
        synchronized (haComponents) {
            haComponents.forEach((id, component) -> {
                if (component.getChannels().stream().anyMatch(channel -> channel.getUID().equals(channelUID))) {
                    component.start(connection, scheduler, attributeReceiveTimeout).exceptionally(e -> {
                        updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, e.getMessage());
                        return null;
                    });
                }
            });
        }
        super.channelLinked(channelUID);
    }

    // Don't bother unsubscribing on unlink; it's a relatively rare operation during normal usage,
    // and a decent amount of effort to make sure there aren't other links before stopping them, and
    // making sure not to stop other channels that are still linked.
    // A disable/re-enable of the thing will clear the subscriptions.
}

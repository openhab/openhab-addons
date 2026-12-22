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

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.hassbridge.internal.HassBridgeBindingConstants;
import org.openhab.binding.hassbridge.internal.action.HassBridgeActions;
import org.openhab.binding.hassbridge.internal.api.HomeAssistantConnectionListener;
import org.openhab.binding.hassbridge.internal.api.HomeAssistantWebSocketClient;
import org.openhab.binding.hassbridge.internal.api.dto.CompressedEntityDiff;
import org.openhab.binding.hassbridge.internal.api.dto.CompressedEntityState;
import org.openhab.binding.hassbridge.internal.api.dto.EntityState;
import org.openhab.binding.hassbridge.internal.api.dto.EntityStateCompressedEvent;
import org.openhab.binding.hassbridge.internal.api.dto.HomeAssistantConfig;
import org.openhab.binding.hassbridge.internal.api.dto.ServiceCall;
import org.openhab.binding.hassbridge.internal.api.exception.CommunicationException;
import org.openhab.binding.hassbridge.internal.api.util.HomeAssistantWebSocketUriResolver;
import org.openhab.binding.hassbridge.internal.config.HassBridgeBridgeConfiguration;
import org.openhab.binding.hassbridge.internal.discovery.HassBridgeDiscoveryService;
import org.openhab.binding.hassbridge.internal.entity.EntityId;
import org.openhab.binding.hassbridge.internal.entity.EntityType;
import org.openhab.binding.hassbridge.internal.entity.EntityTypeRegistry;
import org.openhab.binding.hassbridge.internal.entity.impl.WeatherEntity;
import org.openhab.binding.hassbridge.internal.entity.util.ImageUtils;
import org.openhab.binding.hassbridge.internal.registry.HomeAssistantRegistry;
import org.openhab.binding.hassbridge.internal.util.EndpointUtils;
import org.openhab.binding.hassbridge.internal.util.EntityUtils;
import org.openhab.core.cache.ExpiringCacheMap;
import org.openhab.core.config.discovery.DiscoveryService;
import org.openhab.core.io.net.http.WebSocketFactory;
import org.openhab.core.library.types.RawType;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.binding.BaseBridgeHandler;
import org.openhab.core.thing.binding.ThingHandlerService;
import org.openhab.core.types.Command;
import org.osgi.framework.BundleContext;
import org.osgi.framework.FrameworkUtil;
import org.osgi.framework.ServiceRegistration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * The {@link HassBridgeBridgeHandler} maintains the WebSocket connection to a Home Assistant server,
 * requests initial entity/registry snapshots, subscribes to live state and registry events,
 * performs periodic 15-minute background registry polling, and dispatches updates.
 *
 * @author Jimmy Tanagra - Initial contribution
 * @author Arne Seime - Order entity snapshots and removals for Thing status
 */
@NonNullByDefault
public class HassBridgeBridgeHandler extends BaseBridgeHandler implements HomeAssistantConnectionListener {

    private static final long REGISTRY_POLLING_INTERVAL_MINUTES = 15;
    private static final long IMAGE_CACHE_EXPIRATION = Duration.ofMinutes(15).toMillis();

    private static final Set<String> BUTTON_DOMAINS = Set.of("button", "input_button");

    private final Logger logger = LoggerFactory.getLogger(HassBridgeBridgeHandler.class);
    private final WebSocketFactory webSocketFactory;
    private final HttpClient httpClient = HttpClient.newHttpClient();
    // Guards imageCache writes and latestImageRequests
    private final Object imageCacheLock = new Object();
    private final Map<String, Long> latestImageRequests = new HashMap<>();
    private long imageRequestSequence;
    private final Object deviceHandlersLock = new Object();
    private final Set<HassBridgeDeviceHandler> registeredDeviceHandlers = ConcurrentHashMap.newKeySet();
    private final Map<String, Set<HassBridgeDeviceHandler>> entityHandlers = new ConcurrentHashMap<>();
    private final Map<String, EntityState> lastKnownStates = new ConcurrentHashMap<>();
    // Guards the entity subscription fields, and orders completing the snapshot with invalidating it
    private final Object entityStateLock = new Object();
    private Set<String> subscribedEntityIds = Set.of();
    // Identifies the request for subscribedEntityIds. It changes with them, so a late snapshot of a replaced
    // subscription is recognised even when the same entity IDs have been requested again since.
    private long entitySubscriptionRequestId;
    // Changes whenever the cached entity states stop matching the subscription: a new set of entity IDs, or a lost or
    // new connection.
    private long entityStateGeneration;
    private volatile boolean entityStateSnapshotComplete;

    private final HomeAssistantRegistry registry = new HomeAssistantRegistry();
    private volatile boolean disposed;
    private volatile @Nullable HomeAssistantConfig haConfig;
    private volatile @Nullable JsonObject rawHaConfig;

    private volatile String restBaseUri = "";
    private volatile String accessToken = "";

    private @Nullable HomeAssistantWebSocketClient client;
    private @Nullable ScheduledFuture<?> registryPollingFuture;

    private @Nullable HassBridgeDiscoveryService discoveryService;
    private @Nullable ServiceRegistration<?> discoveryServiceRegistration;
    private final EntityTypeRegistry entityTypeRegistry = new EntityTypeRegistry();

    private static class CachedImage {
        private final @Nullable String lastUpdated;
        private final RawType rawType;

        CachedImage(@Nullable String lastUpdated, RawType rawType) {
            this.lastUpdated = lastUpdated;
            this.rawType = rawType;
        }

        public @Nullable String getLastUpdated() {
            return lastUpdated;
        }

        public RawType getRawType() {
            return rawType;
        }
    }

    private final ExpiringCacheMap<String, CachedImage> imageCache = new ExpiringCacheMap<>(IMAGE_CACHE_EXPIRATION);

    public HassBridgeBridgeHandler(Bridge bridge, WebSocketFactory webSocketFactory) {
        super(bridge);
        this.webSocketFactory = webSocketFactory;
    }

    @Override
    public void initialize() {
        synchronized (deviceHandlersLock) {
            disposed = false;
        }
        stopConnection();

        HassBridgeBridgeConfiguration config = getConfigAs(HassBridgeBridgeConfiguration.class);

        if (config.host.isBlank()) {
            Map<String, String> properties = editProperties();
            if (properties.containsKey(HassBridgeBindingConstants.ENDPOINT_PROPERTY)) {
                properties.remove(HassBridgeBindingConstants.ENDPOINT_PROPERTY);
                updateProperties(properties);
            }
            updateStatus(ThingStatus.OFFLINE, ThingStatusDetail.CONFIGURATION_ERROR,
                    "Home Assistant host must be configured");
            return;
        }

        if (config.token.isBlank()) {
            updateStatus(ThingStatus.OFFLINE, ThingStatusDetail.CONFIGURATION_ERROR,
                    "Home Assistant access token must be configured");
            return;
        }

        String serverEndpoint = EndpointUtils.normalizeEndpoint(config.host, config.port);
        Map<String, String> properties = editProperties();
        if (!serverEndpoint.equals(properties.get(HassBridgeBindingConstants.ENDPOINT_PROPERTY))) {
            properties.put(HassBridgeBindingConstants.ENDPOINT_PROPERTY, serverEndpoint);
            updateProperties(properties);
        }

        URI wsUri;
        try {
            wsUri = HomeAssistantWebSocketUriResolver.resolveWebSocketUri(config.host, config.port, config.secure);
        } catch (IllegalArgumentException e) {
            updateStatus(ThingStatus.OFFLINE, ThingStatusDetail.CONFIGURATION_ERROR, e.getMessage());
            return;
        }

        updateStatus(ThingStatus.UNKNOWN);
        restBaseUri = wsUri.toString().replaceFirst("^ws", "http").replaceFirst("/api/websocket$", ""); // IPv6
                                                                                                        // compatible
        accessToken = config.token;

        HomeAssistantWebSocketClient newClient = new HomeAssistantWebSocketClient(
                webSocketFactory.getCommonWebSocketClient(), config.token, this, scheduler);
        client = newClient;
        try {
            newClient.start(wsUri.toString());
        } catch (CommunicationException e) {
            updateStatus(ThingStatus.OFFLINE, ThingStatusDetail.COMMUNICATION_ERROR, e.getMessage());
        }
        registerDiscoveryService();
    }

    @Override
    public void dispose() {
        synchronized (deviceHandlersLock) {
            disposed = true;
        }
        stopConnection();
        unregisterDiscoveryService();
        registeredDeviceHandlers.clear();
        entityHandlers.clear();
        super.dispose();
    }

    private void stopConnection() {
        stopRegistryPolling();
        // Mark the snapshot incomplete before clearing the cache, so the device handlers never treat the empty cache
        // as a complete snapshot.
        invalidateEntityStates(true);
        registry.clear();
        lastKnownStates.clear();
        synchronized (imageCacheLock) {
            latestImageRequests.clear();
            imageCache.clear();
        }
        haConfig = null;
        rawHaConfig = null;
        restBaseUri = "";
        accessToken = "";
        HomeAssistantWebSocketClient localClient = client;
        if (localClient != null) {
            localClient.stop();
            client = null;
        }
    }

    @Override
    public void handleCommand(ChannelUID channelUID, Command command) {
        // The bridge itself does not expose any channels
    }

    @Override
    public Collection<Class<? extends ThingHandlerService>> getServices() {
        return Set.of(HassBridgeActions.class);
    }

    public HassBridgeBridgeConfiguration getBridgeConfiguration() {
        return getConfigAs(HassBridgeBridgeConfiguration.class);
    }

    public HomeAssistantRegistry getRegistry() {
        return registry;
    }

    public @Nullable HomeAssistantConfig getHaConfig() {
        return haConfig;
    }

    public @Nullable JsonObject getRawHaConfig() {
        return rawHaConfig;
    }

    public String getRestBaseUri() {
        return restBaseUri;
    }

    public void registerDeviceHandler(HassBridgeDeviceHandler handler, boolean entitiesChanged) {
        boolean added;
        synchronized (deviceHandlersLock) {
            if (disposed) {
                return;
            }
            added = registeredDeviceHandlers.add(handler);
        }
        if (added || entitiesChanged) {
            notifyEntityMappingsChanged();
        }
    }

    public void unregisterDeviceHandler(HassBridgeDeviceHandler handler) {
        if (registeredDeviceHandlers.remove(handler)) {
            notifyEntityMappingsChanged();
        }
    }

    public void notifyEntityMappingsChanged() {
        reconcileSubscriptions();
    }

    public synchronized void reconcileSubscriptions() {
        if (disposed) {
            return;
        }
        Map<String, Set<HassBridgeDeviceHandler>> newMap = new HashMap<>();
        for (HassBridgeDeviceHandler handler : registeredDeviceHandlers) {
            for (String entityId : handler.getRequiredEntityIds()) {
                Objects.requireNonNull(newMap.computeIfAbsent(entityId, k -> ConcurrentHashMap.newKeySet()))
                        .add(handler);
            }
        }

        entityHandlers.keySet().removeIf(entityId -> !newMap.containsKey(entityId));
        newMap.forEach((entityId, handlers) -> {
            Set<HassBridgeDeviceHandler> current = Objects
                    .requireNonNull(entityHandlers.computeIfAbsent(entityId, k -> ConcurrentHashMap.newKeySet()));
            current.retainAll(handlers);
            current.addAll(handlers);
        });

        syncEntitySubscriptions();
        syncWeatherForecastSubscriptions();
    }

    public void syncEntitySubscriptions() {
        Set<String> desiredEntityIds = Set.copyOf(entityHandlers.keySet());
        long requestId;
        synchronized (entityStateLock) {
            if (!subscribedEntityIds.equals(desiredEntityIds)) {
                subscribedEntityIds = desiredEntityIds;
                entitySubscriptionRequestId++;
                entityStateGeneration++;
                entityStateSnapshotComplete = false;
            }
            requestId = entitySubscriptionRequestId;
        }
        HomeAssistantWebSocketClient localClient = this.client;
        if (localClient != null && localClient.isConnected()) {
            localClient.updateEntitySubscriptions(desiredEntityIds, requestId);
        }
    }

    private void syncWeatherForecastSubscriptions() {
        HomeAssistantWebSocketClient localClient = this.client;
        if (localClient == null || !localClient.isConnected()) {
            return;
        }
        Map<String, Set<String>> desiredSubscriptions = new HashMap<>();
        for (String entityId : entityHandlers.keySet()) {
            EntityState state = lastKnownStates.get(entityId);
            if (state == null || !"weather".equals(state.getDomain())) {
                continue;
            }
            Set<String> forecastTypes = new java.util.HashSet<>();
            if (state.isSupportedFeature(WeatherEntity.FORECAST_DAILY)) {
                forecastTypes.add("daily");
            }
            if (state.isSupportedFeature(WeatherEntity.FORECAST_HOURLY)) {
                forecastTypes.add("hourly");
            }
            if (state.isSupportedFeature(WeatherEntity.FORECAST_TWICE_DAILY)) {
                forecastTypes.add("twice_daily");
            }
            if (!forecastTypes.isEmpty()) {
                desiredSubscriptions.put(entityId, forecastTypes);
            }
        }
        localClient.updateWeatherForecastSubscriptions(desiredSubscriptions);
    }

    public void sendRegistryListRequest() {
        HomeAssistantWebSocketClient localClient = this.client;
        if (localClient != null && localClient.isConnected()) {
            logger.debug("Requesting Home Assistant device and entity registries");
            localClient.sendRegistryListRequest();
        }
    }

    public void callService(ServiceCall serviceCall) {
        callService(serviceCall.domain(), serviceCall.service(), serviceCall.entityId(), serviceCall.serviceData());
    }

    public void callService(String domain, String service, @Nullable String entityId,
            @Nullable Map<String, Object> serviceData) {
        if (getThing().getStatus() != ThingStatus.ONLINE) {
            logger.warn("Ignoring service call {}.{} for entity {}: Bridge is offline", domain, service, entityId);
            return;
        }

        HomeAssistantWebSocketClient localClient = this.client;
        if (localClient == null || !localClient.isConnected()) {
            logger.warn("Ignoring service call {}.{} for entity {}: WebSocket disconnected", domain, service, entityId);
            return;
        }

        logger.debug("Executing HA service call -> Domain: {}, Service: {}, entityId: {}, Payload: {}", domain, service,
                entityId, serviceData == null ? null : "<redacted>");

        localClient.callService(domain, service, entityId, serviceData).whenComplete((result, throwable) -> {
            if (throwable != null) {
                logger.warn("Failed to execute HA service call {}.{} for {}: {}", domain, service, entityId,
                        throwable.getMessage(), throwable);
            }
        });
    }

    /**
     * Requests Home Assistant to refresh an entity. The updated state is delivered asynchronously through the
     * subscribed WebSocket state events.
     *
     * @param entityId the Home Assistant entity ID to refresh
     */
    public void requestEntityRefresh(String entityId) {
        EntityState cachedState = lastKnownStates.get(entityId);
        if (cachedState != null) {
            String imageSource = ImageUtils.extractImageSource(cachedState);
            if (imageSource != null) {
                imageCache.invalidate(imageSource);
            }
        }
        callService("homeassistant", "update_entity", entityId, null);
    }

    public void fetchImage(String pathOrUrl, @Nullable String imageLastUpdated, Consumer<RawType> consumer) {
        if (pathOrUrl.isBlank()) {
            return;
        }

        boolean isCacheable = imageLastUpdated != null && !imageLastUpdated.isBlank();

        if (isCacheable) {
            CachedImage cached = imageCache.refresh(pathOrUrl);
            if (cached != null && Objects.equals(cached.getLastUpdated(), imageLastUpdated)) {
                consumer.accept(cached.getRawType());
                return;
            }
        }

        String baseUri = restBaseUri;
        if (baseUri.isBlank()) {
            return;
        }

        URI baseUriObj;
        try {
            baseUriObj = URI.create(baseUri);
        } catch (IllegalArgumentException e) {
            logger.warn("Invalid base REST URI '{}': {}", baseUri, e.getMessage());
            return;
        }

        URI uri;
        if (pathOrUrl.startsWith("http://") || pathOrUrl.startsWith("https://")) {
            try {
                uri = URI.create(pathOrUrl);
            } catch (IllegalArgumentException e) {
                logger.warn("Invalid image URL '{}': {}", pathOrUrl, e.getMessage());
                return;
            }

            if (!hasSameOrigin(uri, baseUriObj)) {
                logger.warn(
                        "Rejecting image request to untrusted origin '{}'. Only URLs matching the configured Home Assistant origin ({}) are allowed.",
                        pathOrUrl, baseUri);
                return;
            }
        } else if (pathOrUrl.startsWith("/")) {
            try {
                uri = URI.create(baseUri + pathOrUrl);
            } catch (IllegalArgumentException e) {
                logger.warn("Invalid image path '{}': {}", pathOrUrl, e.getMessage());
                return;
            }
        } else {
            return;
        }

        HttpRequest.Builder builder = HttpRequest.newBuilder(uri).GET();
        if (!accessToken.isBlank()) {
            builder.header("Authorization", "Bearer " + accessToken);
        }

        long imageRequestId = isCacheable ? registerImageRequest(pathOrUrl) : -1;
        sendImageRequest(builder.build()).thenAccept(response -> {
            if (response.statusCode() / 100 == 2) {
                byte[] body = response.body();
                if (body != null && body.length > 0) {
                    String headerValue = response.headers().firstValue("Content-Type").orElse(null);
                    String contentType = "image/jpeg";
                    if (headerValue != null && !headerValue.isBlank()) {
                        String mime = headerValue.split(";")[0].trim();
                        if (!mime.isBlank()) {
                            contentType = mime;
                        }
                    }

                    RawType rawType = new RawType(body, contentType);

                    if (isCacheable) {
                        cacheImage(pathOrUrl, imageRequestId, new CachedImage(imageLastUpdated, rawType));
                    }

                    if (logger.isTraceEnabled()) {
                        String uriStr = uri.toString();
                        int queryIdx = uriStr.indexOf('?');
                        String cleanUri = (queryIdx != -1) ? uriStr.substring(0, queryIdx) + "?<redacted>" : uriStr;
                        logger.trace("Fetched Home Assistant image from {} ({} bytes, contentType={})", cleanUri,
                                body.length, contentType);
                    }

                    consumer.accept(rawType);
                }
            }
        }).whenComplete((response, error) -> {
            if (isCacheable) {
                releaseImageRequest(pathOrUrl, imageRequestId);
            }
            if (error != null) {
                logger.debug("Failed to fetch Home Assistant image from {}: {}", pathOrUrl, error.getMessage());
            }
        });
    }

    CompletableFuture<HttpResponse<byte[]>> sendImageRequest(HttpRequest request) {
        return httpClient.sendAsync(request, HttpResponse.BodyHandlers.ofByteArray());
    }

    private long registerImageRequest(String pathOrUrl) {
        synchronized (imageCacheLock) {
            long requestId = ++imageRequestSequence;
            latestImageRequests.put(pathOrUrl, requestId);
            return requestId;
        }
    }

    /**
     * Caches a fetched image, unless a newer request for the same source has been made since: responses can complete
     * in a different order than their requests, and an older response must not be served as the current image later.
     */
    private void cacheImage(String pathOrUrl, long requestId, CachedImage image) {
        synchronized (imageCacheLock) {
            if (latestImageRequests.remove(pathOrUrl, requestId)) {
                imageCache.put(pathOrUrl, () -> image);
            }
        }
    }

    /**
     * Forgets a request that completed without caching an image, unless a newer request for the same image replaced
     * it.
     */
    private void releaseImageRequest(String pathOrUrl, long requestId) {
        synchronized (imageCacheLock) {
            latestImageRequests.remove(pathOrUrl, requestId);
        }
    }

    private static boolean hasSameOrigin(URI uri, URI baseUri) {
        return uri.getScheme() != null && uri.getScheme().equalsIgnoreCase(baseUri.getScheme()) && uri.getHost() != null
                && uri.getHost().equalsIgnoreCase(baseUri.getHost()) && effectivePort(uri) == effectivePort(baseUri);
    }

    private static int effectivePort(URI uri) {
        if (uri.getPort() >= 0) {
            return uri.getPort();
        }
        return "https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80;
    }

    public void fetchImage(String pathOrUrl, Consumer<RawType> consumer) {
        fetchImage(pathOrUrl, null, consumer);
    }

    public void pressButton(String buttonIdOrEntityId) {
        EntityId parsed = parseAndValidateEntityId(buttonIdOrEntityId, "button", BUTTON_DOMAINS, "pressButton");
        if (parsed != null) {
            callService(parsed.domain(), "press", parsed.getFullId(), null);
        }
    }

    public void runScript(String scriptIdOrEntityId, @Nullable Map<String, Object> variables) {
        EntityId parsed = parseAndValidateEntityId(scriptIdOrEntityId, "script", Set.of("script"), "runScript");
        if (parsed != null) {
            callService("script", parsed.objectId(), null, variables);
        }
    }

    public void activateScene(String sceneIdOrEntityId) {
        EntityId parsed = parseAndValidateEntityId(sceneIdOrEntityId, "scene", Set.of("scene"), "activateScene");
        if (parsed != null) {
            callService("scene", "turn_on", parsed.getFullId(), null);
        }
    }

    private @Nullable EntityId parseAndValidateEntityId(String idOrEntityId, String defaultDomain,
            Set<String> expectedDomains, String methodName) {
        EntityId parsedEntityId = EntityUtils.parseEntityId(idOrEntityId, defaultDomain);
        if (parsedEntityId == null) {
            return null;
        }

        if (!expectedDomains.contains(parsedEntityId.domain())) {
            logger.warn("{} called with unexpected domain '{}' for entity '{}'. Expected one of {}.", methodName,
                    parsedEntityId.domain(), idOrEntityId, expectedDomains);
            return null;
        }

        return parsedEntityId;
    }

    public @Nullable EntityState getCachedEntityState(String entityId) {
        return lastKnownStates.get(entityId);
    }

    public boolean isEntityStateSnapshotComplete() {
        return entityStateSnapshotComplete;
    }

    private void invalidateEntityStates(boolean resetSubscription) {
        synchronized (entityStateLock) {
            if (resetSubscription) {
                subscribedEntityIds = Set.of();
                entitySubscriptionRequestId++;
            }
            entityStateGeneration++;
            entityStateSnapshotComplete = false;
        }
    }

    @Override
    public void onAuthenticated(String haVersion) {
        invalidateEntityStates(true);
        lastKnownStates.clear();
        registry.clear();
        haConfig = null;

        Map<String, String> properties = editProperties();
        boolean changed = false;

        if (!"Home Assistant".equals(properties.get(Thing.PROPERTY_VENDOR))) {
            properties.put(Thing.PROPERTY_VENDOR, "Home Assistant");
            changed = true;
        }
        if (!"Home Assistant Core".equals(properties.get(Thing.PROPERTY_MODEL_ID))) {
            properties.put(Thing.PROPERTY_MODEL_ID, "Home Assistant Core");
            changed = true;
        }
        if (!Objects.equals(haVersion, properties.get(Thing.PROPERTY_FIRMWARE_VERSION))) {
            properties.put(Thing.PROPERTY_FIRMWARE_VERSION, haVersion);
            changed = true;
        }

        if (changed) {
            updateProperties(properties);
        }

        updateStatus(ThingStatus.ONLINE);
        reconcileSubscriptions();
        startRegistryPolling();
    }

    @Override
    public void onAuthenticationFailed(String message) {
        stopRegistryPolling();
        updateStatus(ThingStatus.OFFLINE, ThingStatusDetail.CONFIGURATION_ERROR, message);
    }

    @Override
    public void onUnsupportedVersion(String message) {
        // Stop registry polling but leave the connection intact
        // so when HA is restarted due to an upgrade we will reconnect and retry
        stopRegistryPolling();
        updateStatus(ThingStatus.OFFLINE, ThingStatusDetail.CONFIGURATION_ERROR, message);
    }

    @Override
    public void onConnectionClosed(String reason) {
        // Before the bridge goes offline: the cache keeps the last states until the next snapshot, and device
        // handlers must not derive their status from them meanwhile.
        invalidateEntityStates(false);
        stopRegistryPolling();
        updateStatus(ThingStatus.OFFLINE, ThingStatusDetail.COMMUNICATION_ERROR, reason);
    }

    @Override
    public void onConnectionError(String message) {
        // Before the bridge goes offline: the cache keeps the last states until the next snapshot, and device
        // handlers must not derive their status from them meanwhile.
        invalidateEntityStates(false);
        stopRegistryPolling();
        updateStatus(ThingStatus.OFFLINE, ThingStatusDetail.COMMUNICATION_ERROR, message);
    }

    @Override
    public void onConfigSnapshot(HomeAssistantConfig config, JsonObject rawConfig) {
        this.haConfig = config;
        this.rawHaConfig = rawConfig;
    }

    @Override
    public void onDeviceRegistrySnapshot(List<JsonObject> devices) {
        registry.updateDeviceSnapshot(devices);
        HassBridgeDiscoveryService localDiscoveryService = discoveryService;
        if (localDiscoveryService != null) {
            localDiscoveryService.onRegistryUpdated();
        }
        notifyChildHandlersRegistryUpdated();
    }

    @Override
    public void onEntityRegistrySnapshot(List<JsonObject> entities) {
        registry.updateEntitySnapshot(entities);
        HassBridgeDiscoveryService localDiscoveryService = discoveryService;
        if (localDiscoveryService != null) {
            localDiscoveryService.onRegistryUpdated();
        }
        notifyChildHandlersRegistryUpdated();
    }

    private void notifyChildHandlersRegistryUpdated() {
        for (Thing childThing : getThing().getThings()) {
            if (childThing.getHandler() instanceof HassBridgeDeviceHandler deviceHandler) {
                deviceHandler.onRegistryUpdated();
            }
        }
    }

    public boolean isRegistryLoaded() {
        return registry.isLoaded();
    }

    public Set<String> getEntitiesForDevice(String deviceId) {
        if (deviceId.isBlank()) {
            return Set.of();
        }
        return registry.getEntityIdsForDevice(deviceId);
    }

    public EntityType getEntityType(EntityState state) {
        return getEntityTypeByDomain(state.getDomain());
    }

    public EntityType getEntityTypeByDomain(String domain) {
        return entityTypeRegistry.getByType(domain);
    }

    @Override
    public void onInitialEntityStates(long subscriptionRequestId, EntityStateCompressedEvent snapshot) {
        List<EntityState> states = toEntityStates(snapshot.a);
        long generation;
        synchronized (entityStateLock) {
            // The snapshot of a subscription that has been replaced since does not cover the entities requested now.
            if (subscriptionRequestId != entitySubscriptionRequestId) {
                logger.debug("Ignoring entity state snapshot of a replaced subscription");
                return;
            }
            generation = entityStateGeneration;
            Set<String> requestedEntityIds = subscribedEntityIds;
            // Replace the cached states of all requested entities: one missing from the snapshot no longer exists,
            // even if its removal happened while it was not subscribed. Cache the whole snapshot before dispatching
            // it, so device handlers that derive their Thing status from all of their entities never see it partly.
            Set<String> snapshotEntityIds = new HashSet<>();
            states.forEach(state -> snapshotEntityIds.add(state.entityId()));
            requestedEntityIds.stream().filter(entityId -> !snapshotEntityIds.contains(entityId))
                    .forEach(lastKnownStates::remove);
            states.forEach(state -> lastKnownStates.put(state.entityId(), state));
        }
        // Initial subscription states are snapshots, not live transitions; don't fire stateless trigger channels.
        syncWeatherForecastSubscriptions();
        states.forEach(this::dispatchSnapshot);
        synchronized (entityStateLock) {
            if (generation != entityStateGeneration) {
                return;
            }
            entityStateSnapshotComplete = true;
        }
        registeredDeviceHandlers.forEach(HassBridgeDeviceHandler::onEntityStateSnapshotComplete);
    }

    private List<EntityState> toEntityStates(@Nullable Map<String, CompressedEntityState> compressedStates) {
        if (compressedStates == null) {
            return List.of();
        }
        List<EntityState> states = new ArrayList<>(compressedStates.size());
        for (Map.Entry<String, CompressedEntityState> entry : compressedStates.entrySet()) {
            String entityId = entry.getKey();
            CompressedEntityState compState = entry.getValue();

            if (!EntityUtils.isValidEntityId(entityId)) {
                continue;
            }
            String newState = Objects.requireNonNullElse(compState.state, "");
            Map<String, JsonElement> newAttributes = Objects.requireNonNullElse(compState.attributes, Map.of());
            states.add(new EntityState(entityId, newState, newAttributes));
        }
        return states;
    }

    @Override
    public void onCompressedEvent(EntityStateCompressedEvent compressedEvent) {
        // Entities added after the initial snapshot. Their states are snapshots too, not live transitions; don't fire
        // stateless trigger channels.
        Map<String, CompressedEntityState> addedEntities = compressedEvent.a;
        if (addedEntities != null) {
            List<EntityState> added = toEntityStates(addedEntities);
            added.forEach(state -> lastKnownStates.put(state.entityId(), state));
            syncWeatherForecastSubscriptions();
            added.forEach(this::dispatchSnapshot);
        }

        // Diffs represent live state changes and should use the normal update path, including trigger dispatch.
        Map<String, CompressedEntityDiff> diffEntities = compressedEvent.c;
        if (diffEntities != null) {
            for (Map.Entry<String, CompressedEntityDiff> entry : diffEntities.entrySet()) {
                String entityId = entry.getKey();
                if (entityId.isBlank()) {
                    continue;
                }
                CompressedEntityDiff diff = entry.getValue();

                EntityState cachedState = lastKnownStates.get(entityId);
                String cachedStateValue = cachedState == null ? "" : cachedState.state();
                Map<String, JsonElement> cachedAttributes = cachedState == null ? new HashMap<>()
                        : new HashMap<>(cachedState.attributes());

                CompressedEntityState add = diff.add;
                if (add != null) {
                    String addState = add.state;
                    if (addState != null) {
                        cachedStateValue = addState;
                    }
                    Map<String, JsonElement> attributesToAdd = add.attributes;
                    if (attributesToAdd != null) {
                        cachedAttributes.putAll(attributesToAdd);
                    }
                }

                Map<String, JsonElement> attributesToRemove = diff.remove;
                if (attributesToRemove != null && !cachedAttributes.isEmpty()) {
                    JsonElement removedAttributeNames = attributesToRemove.get("a");
                    if (removedAttributeNames != null && removedAttributeNames.isJsonArray()) {
                        removedAttributeNames.getAsJsonArray().forEach(attributeName -> {
                            if (attributeName.isJsonPrimitive() && attributeName.getAsJsonPrimitive().isString()) {
                                cachedAttributes.remove(attributeName.getAsString());
                            }
                        });
                    }
                }

                dispatchState(new EntityState(entityId, cachedStateValue, cachedAttributes));
            }
        }

        List<String> removedEntities = compressedEvent.r;
        if (removedEntities != null) {
            Set<HassBridgeDeviceHandler> affectedHandlers = new HashSet<>();
            for (String removedEntityId : removedEntities) {
                if (!removedEntityId.isBlank()) {
                    lastKnownStates.remove(removedEntityId);
                    affectedHandlers.addAll(entityHandlers.getOrDefault(removedEntityId, Set.of()));
                }
            }
            syncWeatherForecastSubscriptions();
            affectedHandlers.forEach(HassBridgeDeviceHandler::onEntityStatesRemoved);
        }
    }

    @Override
    public void onWeatherForecast(String entityId, String forecastType, List<Map<String, Object>> forecast) {
        Set<HassBridgeDeviceHandler> handlers = entityHandlers.get(entityId);
        if (handlers != null) {
            handlers.forEach(handler -> handler.onWeatherForecast(entityId, forecastType, forecast));
        }
    }

    private synchronized void startRegistryPolling() {
        stopRegistryPolling();
        logger.debug("Scheduling background registry polling every {} minutes", REGISTRY_POLLING_INTERVAL_MINUTES);
        registryPollingFuture = scheduler.scheduleWithFixedDelay(this::sendRegistryListRequest,
                REGISTRY_POLLING_INTERVAL_MINUTES, REGISTRY_POLLING_INTERVAL_MINUTES, TimeUnit.MINUTES);
    }

    private synchronized void stopRegistryPolling() {
        ScheduledFuture<?> future = registryPollingFuture;
        if (future != null) {
            future.cancel(false);
            registryPollingFuture = null;
        }
    }

    private void dispatchState(EntityState state) {
        String entityId = state.entityId();
        if (!EntityUtils.isValidEntityId(entityId)) {
            return;
        }
        lastKnownStates.put(entityId, state);
        syncWeatherForecastSubscriptions();
        Set<HassBridgeDeviceHandler> handlers = entityHandlers.get(entityId);
        if (handlers != null) {
            handlers.forEach(handler -> handler.onEntityStateUpdate(state));
        }
    }

    private void dispatchSnapshot(EntityState state) {
        Set<HassBridgeDeviceHandler> handlers = entityHandlers.get(state.entityId());
        if (handlers != null) {
            handlers.forEach(handler -> handler.onEntityStateSnapshot(state));
        }
    }

    private void registerDiscoveryService() {
        if (discoveryServiceRegistration == null) {
            BundleContext bundleContext = FrameworkUtil.getBundle(HassBridgeBridgeHandler.class).getBundleContext();
            if (bundleContext != null) {
                HassBridgeDiscoveryService newDiscoveryService = new HassBridgeDiscoveryService();
                newDiscoveryService.setBridgeHandler(this);
                this.discoveryService = newDiscoveryService;

                discoveryServiceRegistration = bundleContext.registerService(
                        new String[] { DiscoveryService.class.getName(), HassBridgeDiscoveryService.class.getName() },
                        newDiscoveryService, null);
            }
        }
    }

    private void unregisterDiscoveryService() {
        HassBridgeDiscoveryService localDiscoveryService = discoveryService;
        if (localDiscoveryService != null) {
            localDiscoveryService.removeDiscoveredEntities(); // Notify Inbox FIRST while listener is active
            discoveryService = null;
        }
        ServiceRegistration<?> localRegistration = discoveryServiceRegistration;
        if (localRegistration != null) {
            localRegistration.unregister();
            discoveryServiceRegistration = null;
        }
    }
}

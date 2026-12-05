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

import java.time.ZoneId;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.paho.client.mqttv3.MqttException;
import org.openhab.binding.worxlandroid.internal.api.WebApiException;
import org.openhab.binding.worxlandroid.internal.api.WorxApiDeserializer;
import org.openhab.binding.worxlandroid.internal.api.dto.ProductItemStatus;
import org.openhab.binding.worxlandroid.internal.cloud.CloudType;
import org.openhab.binding.worxlandroid.internal.cloud.PositecApiClient;
import org.openhab.binding.worxlandroid.internal.cloud.PositecApiException;
import org.openhab.binding.worxlandroid.internal.cloud.PositecAuthService;
import org.openhab.binding.worxlandroid.internal.config.WebApiConfiguration;
import org.openhab.binding.worxlandroid.internal.discovery.MowerDiscoveryService;
import org.openhab.binding.worxlandroid.internal.mqtt.PositecMqttClient;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.binding.BaseBridgeHandler;
import org.openhab.core.thing.binding.ThingHandlerService;
import org.openhab.core.types.Command;
import org.openhab.core.types.State;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.JsonObject;

/**
 * The {@link WorxLandroidBridgeHandler} manages Positec cloud OAuth2 authentication,
 * REST API v2 access, and the shared Paho WSS MQTT connection for all child mowers.
 *
 * @author Nils Billing - Initial contribution
 * @author Gaël L'hopital - Refactored with oAuthFactory, removed AWSClient
 * @author Pauli Anttila - Multi-brand cloud support, proactive OAuth2, shared Paho MQTT
 */
@NonNullByDefault
public class WorxLandroidBridgeHandler extends BaseBridgeHandler implements ThingHandlerHelper {
    private static final int MIN_REFRESH_INTERVAL_SECONDS = 300;
    private static final int DEFAULT_REFRESH_INTERVAL_SECONDS = 600;
    private static final int INITIAL_RETRY_DELAY_SECONDS = 15;
    private static final int MAX_RETRY_DELAY_SECONDS = 300;
    private static final int RATE_LIMIT_RETRY_DELAY_SECONDS = 900;

    private record BridgeSession(long generation, PositecAuthService auth, PositecApiClient api, PositecMqttClient mqtt,
            String username, String password, int refreshSeconds) {
        @Override
        public String toString() {
            return "BridgeSession[generation=" + generation + ", username=" + username + ", refreshSeconds="
                    + refreshSeconds + "]";
        }
    }

    private final Logger logger = LoggerFactory.getLogger(WorxLandroidBridgeHandler.class);
    private final HttpClient httpClient;
    private final WorxApiDeserializer deserializer;
    private final Map<String, ProductItemStatus> cachedDevices = new ConcurrentHashMap<>();
    private final Object lifecycleLock = new Object();
    private final AtomicLong nextGeneration = new AtomicLong(0);

    private volatile long activeGeneration = 0;
    private volatile CloudType cloudType = CloudType.WORX;
    private volatile @Nullable Consumer<List<ProductItemStatus>> discoveryListener;
    private volatile @Nullable PositecAuthService authService;
    private volatile @Nullable PositecApiClient apiClient;
    private volatile @Nullable PositecMqttClient mqttClient;
    private volatile @Nullable Future<?> initJob;
    private volatile @Nullable ScheduledFuture<?> apiRefreshJob;
    private volatile @Nullable ScheduledFuture<?> reconnectJob;

    public WorxLandroidBridgeHandler(Bridge bridge, HttpClient httpClient, WorxApiDeserializer deserializer) {
        super(bridge);
        this.httpClient = httpClient;
        this.deserializer = deserializer;
    }

    @Override
    public Collection<Class<? extends ThingHandlerService>> getServices() {
        return Set.of(MowerDiscoveryService.class);
    }

    public void setDiscoveryListener(@Nullable Consumer<List<ProductItemStatus>> listener) {
        this.discoveryListener = listener;
    }

    public List<ProductItemStatus> getCachedDevices() {
        return List.copyOf(cachedDevices.values());
    }

    @Override
    public void initialize() {
        logger.debug("Initializing Positec Landroid API bridge handler.");
        PositecMqttClient oldMqtt;
        PositecAuthService oldAuth;
        synchronized (lifecycleLock) {
            activeGeneration = 0;
            stopInitJobLocked();
            stopReconnectJobLocked();
            stopApiRefreshJobLocked();
            oldMqtt = detachMqttClientLocked();
            oldAuth = detachAuthServiceLocked();
            this.apiClient = null;
        }
        disposeDetachedClients(oldMqtt, oldAuth);

        WebApiConfiguration config = getConfigAs(WebApiConfiguration.class);

        if (config.username.isBlank()) {
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "@text/conf-error-no-username");
            return;
        }
        if (config.password.isBlank()) {
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "@text/conf-error-no-password");
            return;
        }

        CloudType resolvedCloud;
        try {
            resolvedCloud = CloudType.fromId(config.cloud);
        } catch (IllegalArgumentException e) {
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, e.getMessage());
            return;
        }
        this.cloudType = resolvedCloud;

        PositecAuthService auth = createAuthService(resolvedCloud);
        PositecApiClient api = createApiClient(auth);
        PositecMqttClient mqtt = createMqttClient(resolvedCloud);
        int refreshSeconds = config.refreshInterval >= MIN_REFRESH_INTERVAL_SECONDS ? config.refreshInterval
                : DEFAULT_REFRESH_INTERVAL_SECONDS;

        long generation;
        BridgeSession session;
        synchronized (lifecycleLock) {
            generation = nextGeneration.incrementAndGet();
            activeGeneration = generation;
            auth.setTokenRefreshListener(mqtt::updateToken);
            auth.setAuthFailureListener(error -> onAuthFailure(generation, error));
            mqtt.setConnectionStateListener(connected -> onMqttConnectionStateChanged(generation, connected));
            this.authService = auth;
            this.apiClient = api;
            this.mqttClient = mqtt;
            session = new BridgeSession(generation, auth, api, mqtt, config.username, config.password, refreshSeconds);
            updateStatus(ThingStatus.UNKNOWN);
            initJob = scheduler.submit(() -> initiateConnection(session, INITIAL_RETRY_DELAY_SECONDS));
        }
    }

    protected PositecAuthService createAuthService(CloudType resolvedCloud) {
        return new PositecAuthService(httpClient, resolvedCloud, scheduler);
    }

    protected PositecApiClient createApiClient(PositecAuthService auth) {
        return new PositecApiClient(httpClient, auth, deserializer);
    }

    protected PositecMqttClient createMqttClient(CloudType resolvedCloud) {
        return new PositecMqttClient(resolvedCloud, scheduler);
    }

    private boolean isActive(long generation) {
        return generation != 0 && activeGeneration == generation;
    }

    private void initiateConnection(BridgeSession session, int retryDelaySeconds) {
        if (!isActive(session.generation())) {
            return;
        }

        try {
            String token = session.auth().authenticate(session.username(), session.password());
            if (!isActive(session.generation())) {
                return;
            }
            List<ProductItemStatus> devices = session.api().getProductItems();
            synchronized (lifecycleLock) {
                if (!isActive(session.generation())) {
                    return;
                }
                stopReconnectJobLocked();
                updateDeviceCache(devices);
                updateStatus(ThingStatus.ONLINE);
            }

            connectSharedMqtt(session.mqtt(), devices, token);
            if (!isActive(session.generation())) {
                return;
            }
            startApiRefreshJob(session);
        } catch (PositecApiException e) {
            synchronized (lifecycleLock) {
                if (!isActive(session.generation())) {
                    return;
                }
                if (e.isAuthError()) {
                    updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "@text/oauth-connection-error");
                } else {
                    updateStatus(ThingStatusDetail.COMMUNICATION_ERROR, e.getMessage());
                    int delay = e.isRateLimited() ? RATE_LIMIT_RETRY_DELAY_SECONDS : retryDelaySeconds;
                    scheduleReconnectLocked(session, delay);
                }
            }
        } catch (WebApiException e) {
            synchronized (lifecycleLock) {
                if (!isActive(session.generation())) {
                    return;
                }
                updateStatus(ThingStatusDetail.COMMUNICATION_ERROR, e.getMessage());
                scheduleReconnectLocked(session, retryDelaySeconds);
            }
        }
    }

    private void scheduleReconnectLocked(BridgeSession session, int delaySeconds) {
        if (!isActive(session.generation())) {
            return;
        }
        stopReconnectJobLocked();
        int nextDelay = Math.min(delaySeconds * 2, MAX_RETRY_DELAY_SECONDS);
        logger.debug("Scheduling Positec bridge reconnect in {} seconds", delaySeconds);
        reconnectJob = scheduler.schedule(() -> initiateConnection(session, nextDelay), delaySeconds, TimeUnit.SECONDS);
    }

    private void connectSharedMqtt(PositecMqttClient mqtt, List<ProductItemStatus> devices, String token) {
        for (ProductItemStatus device : devices) {
            String endpoint = device.mqttEndpoint;
            String userId = device.userId;
            if (endpoint != null && !endpoint.isBlank() && userId != null && !userId.isBlank()) {
                try {
                    mqtt.connect(endpoint, userId, token);
                } catch (MqttException e) {
                    logger.warn("Initial Positec MQTT connection to {} failed (will retry): {}", endpoint,
                            e.getMessage());
                }
                return;
            }
        }
        logger.debug("No mower with mqttEndpoint/userId found yet; deferring shared MQTT connection");
    }

    private void startApiRefreshJob(BridgeSession session) {
        synchronized (lifecycleLock) {
            if (!isActive(session.generation())) {
                return;
            }
            stopApiRefreshJobLocked();
            apiRefreshJob = scheduler.scheduleWithFixedDelay(() -> {
                if (!isActive(session.generation())) {
                    return;
                }
                try {
                    List<ProductItemStatus> devices = session.api().getProductItems();
                    if (!isActive(session.generation())) {
                        return;
                    }
                    updateDeviceCache(devices);
                    notifyChildMowers(devices);
                    if (!session.mqtt().isConnected() && !devices.isEmpty() && isActive(session.generation())) {
                        connectSharedMqtt(session.mqtt(), devices, session.auth().getValidAccessToken());
                    }
                } catch (WebApiException e) {
                    logger.debug("Scheduled Positec API refresh failed: {}", e.getMessage());
                }
            }, session.refreshSeconds(), session.refreshSeconds(), TimeUnit.SECONDS);
        }
    }

    private void updateDeviceCache(List<ProductItemStatus> devices) {
        Map<String, ProductItemStatus> fresh = new HashMap<>();
        for (ProductItemStatus device : devices) {
            if (!device.serialNumber.isBlank()) {
                fresh.put(device.serialNumber, device);
            }
        }
        cachedDevices.putAll(fresh);
        cachedDevices.keySet().retainAll(fresh.keySet());
        Consumer<List<ProductItemStatus>> listener = discoveryListener;
        if (listener != null && !devices.isEmpty()) {
            listener.accept(devices);
        }
    }

    private void notifyChildMowers(List<ProductItemStatus> devices) {
        Map<String, ProductItemStatus> bySerial = new HashMap<>();
        for (ProductItemStatus device : devices) {
            if (!device.serialNumber.isBlank()) {
                bySerial.put(device.serialNumber, device);
            }
        }
        for (Thing child : getThing().getThings()) {
            if (child.getHandler() instanceof WorxLandroidMowerHandler mowerHandler) {
                ProductItemStatus device = bySerial.get(mowerHandler.getSerialNumber());
                if (device != null) {
                    mowerHandler.onDeviceRefreshed(device);
                }
            }
        }
    }

    private void onAuthFailure(long generation, PositecApiException error) {
        synchronized (lifecycleLock) {
            if (!isActive(generation)) {
                return;
            }
            stopApiRefreshJobLocked();
            stopReconnectJobLocked();
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "@text/oauth-connection-error");
        }
    }

    private void onMqttConnectionStateChanged(long generation, boolean connected) {
        if (!isActive(generation)) {
            return;
        }
        for (Thing child : getThing().getThings()) {
            if (child.getHandler() instanceof WorxLandroidMowerHandler mowerHandler) {
                mowerHandler.onMqttConnectionChanged(connected);
            }
        }
    }

    @Override
    public void handleCommand(ChannelUID channelUID, Command command) {
        logger.debug("Landroid Bridge is read-only and does not handle commands");
    }

    @Override
    public void dispose() {
        PositecMqttClient mqtt;
        PositecAuthService auth;
        synchronized (lifecycleLock) {
            activeGeneration = 0;
            stopInitJobLocked();
            stopReconnectJobLocked();
            stopApiRefreshJobLocked();
            mqtt = detachMqttClientLocked();
            auth = detachAuthServiceLocked();
            this.apiClient = null;
            cachedDevices.clear();
        }
        disposeDetachedClients(mqtt, auth);
        super.dispose();
    }

    private @Nullable PositecMqttClient detachMqttClientLocked() {
        PositecMqttClient mqtt = this.mqttClient;
        this.mqttClient = null;
        return mqtt;
    }

    private @Nullable PositecAuthService detachAuthServiceLocked() {
        PositecAuthService auth = this.authService;
        this.authService = null;
        return auth;
    }

    private void disposeDetachedClients(@Nullable PositecMqttClient mqtt, @Nullable PositecAuthService auth) {
        if (mqtt != null) {
            mqtt.setConnectionStateListener(null);
            mqtt.dispose();
        }
        if (auth != null) {
            auth.setTokenRefreshListener(null);
            auth.setAuthFailureListener(null);
            auth.dispose();
        }
    }

    private void stopInitJobLocked() {
        Future<?> job = initJob;
        if (job != null) {
            job.cancel(true);
            initJob = null;
        }
    }

    private void stopApiRefreshJobLocked() {
        ScheduledFuture<?> job = apiRefreshJob;
        if (job != null) {
            job.cancel(true);
            apiRefreshJob = null;
        }
    }

    private void stopReconnectJobLocked() {
        ScheduledFuture<?> job = reconnectJob;
        if (job != null) {
            job.cancel(true);
            reconnectJob = null;
        }
    }

    public CloudType getCloudType() {
        return cloudType;
    }

    public boolean isMqttConnected() {
        PositecMqttClient mqtt = this.mqttClient;
        return mqtt != null && mqtt.isConnected();
    }

    public void subscribeMower(String commandOutTopic, Consumer<String> listener) {
        PositecMqttClient mqtt = this.mqttClient;
        if (mqtt != null && !commandOutTopic.isBlank()) {
            mqtt.subscribe(commandOutTopic, listener);
        }
    }

    public void unsubscribeMower(String commandOutTopic) {
        PositecMqttClient mqtt = this.mqttClient;
        if (mqtt != null && !commandOutTopic.isBlank()) {
            mqtt.unsubscribe(commandOutTopic);
        }
    }

    public void publishCommand(String commandInTopic, int protocol, String serialNumber, String deviceUuid,
            ZoneId mowerZone, String rawPayload, boolean acceptAnyResponseId) {
        PositecMqttClient mqtt = this.mqttClient;
        if (mqtt == null) {
            logger.warn("Cannot publish MQTT command to {}: bridge MQTT client not initialized", commandInTopic);
            return;
        }
        mqtt.publishAsync(commandInTopic, protocol, serialNumber, deviceUuid, mowerZone, rawPayload,
                acceptAnyResponseId);
    }

    public @Nullable ProductItemStatus retrieveDeviceStatus(String serialNumber) throws WebApiException {
        PositecApiClient api = this.apiClient;
        if (api == null) {
            throw new PositecApiException("Bridge API client not initialized");
        }
        ProductItemStatus item = api.getProductItem(serialNumber);
        if (!item.serialNumber.isBlank()) {
            cachedDevices.put(item.serialNumber, item);
        }
        return item;
    }

    public List<ProductItemStatus> retrieveAllDevices() throws WebApiException {
        PositecApiClient api = this.apiClient;
        if (api == null) {
            throw new PositecApiException("Bridge API client not initialized");
        }
        List<ProductItemStatus> devices = api.getProductItems();
        updateDeviceCache(devices);
        return devices;
    }

    public boolean resetBladeTime(String serialNumber) {
        PositecApiClient api = this.apiClient;
        return api != null && api.resetBladeTime(serialNumber);
    }

    public boolean resetBatteryCycles(String serialNumber) {
        PositecApiClient api = this.apiClient;
        return api != null && api.resetBatteryCycles(serialNumber);
    }

    public void updateProductItem(String serialNumber, String jsonBody) throws PositecApiException {
        PositecApiClient api = this.apiClient;
        if (api == null) {
            throw new PositecApiException("Bridge API client not initialized");
        }
        api.updateProductItem(serialNumber, jsonBody);
    }

    public @Nullable JsonObject getFirmwareUpgradeInfo(String serialNumber) throws PositecApiException {
        PositecApiClient api = this.apiClient;
        if (api == null) {
            throw new PositecApiException("Bridge API client not initialized");
        }
        return api.getFirmwareUpgradeInfo(serialNumber);
    }

    public void startFirmwareUpgrade(String serialNumber) throws PositecApiException {
        PositecApiClient api = this.apiClient;
        if (api == null) {
            throw new PositecApiException("Bridge API client not initialized");
        }
        api.startFirmwareUpgrade(serialNumber);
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

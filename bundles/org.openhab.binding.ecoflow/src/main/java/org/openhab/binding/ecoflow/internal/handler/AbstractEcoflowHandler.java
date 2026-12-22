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
package org.openhab.binding.ecoflow.internal.handler;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import javax.measure.Unit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.ecoflow.internal.api.EcoflowApi;
import org.openhab.binding.ecoflow.internal.api.EcoflowApiException;
import org.openhab.binding.ecoflow.internal.api.dto.response.DeviceListResponseEntry;
import org.openhab.binding.ecoflow.internal.config.EcoflowDeltaConfiguration;
import org.openhab.binding.ecoflow.internal.util.SchedulerTask;
import org.openhab.core.i18n.ConfigurationException;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.Channel;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.binding.BaseThingHandler;
import org.openhab.core.types.Command;
import org.openhab.core.types.RefreshType;
import org.openhab.core.types.State;
import org.openhab.core.types.UnDefType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * @author Danny Baumann - Initial contribution
 * @author Thomas Foks - Serialize lifecycle transitions
 */
@NonNullByDefault
abstract class AbstractEcoflowHandler extends BaseThingHandler {
    protected final Logger logger = LoggerFactory.getLogger(AbstractEcoflowHandler.class);
    private final SchedulerTask initTask;
    protected String serialNumber = "<unset>";
    private final Map<String, ChannelMapping> mappingsByListId = new HashMap<>();
    private final Map<String, Map<String, ChannelMapping>> mappingsByMqttId = new HashMap<>();
    private final Map<String, Instant> mqttMessageTimestampsByGroup = new HashMap<>();

    // Guards all status, channel state and watchdog transitions. The generation is incremented whenever work that was
    // started earlier (e.g. a pending API request) must no longer be applied. Must not be held during API requests.
    // Status and state updates are intentionally done while holding the lock, as otherwise an outdated update could
    // overtake a newer one. This is safe because the framework doesn't call back into the handler from these updates.
    private final Object lifecycleLock = new Object();
    private boolean disposed = false;
    private int lifecycleGeneration = 0;
    private @Nullable SchedulerTask mqttMessageWatchdogTask;
    private int mqttMessageWatchdogId = 0;
    // Used to detect which values of a requested snapshot were superseded by MQTT messages in the meantime
    private final Map<String, Integer> mqttUpdateCountsByListId = new HashMap<>();
    private int mqttUpdateCount = 0;
    // REST requests are numbered in the order they were started. Results of requests up to the superseded number must
    // not be applied anymore, because a result of a newer request or newer evidence of the device status was received.
    private int restRequestCount = 0;
    private int supersededRestRequestCount = 0;

    private static final int DEFAULT_MQTT_MESSAGE_TIMEOUT_SECONDS = 5 * 60;

    protected AbstractEcoflowHandler(Thing thing, List<ChannelMapping> mappings) {
        super(thing);
        initTask = new SchedulerTask(scheduler, logger, "Init", this::initDevice);

        for (ChannelMapping mapping : mappings) {
            mappingsByListId.put(getListId(mapping.groupKey, mapping.valueKey), mapping);
            Map<String, ChannelMapping> mqttMappings = mappingsByMqttId.get(mapping.groupKey);
            if (mqttMappings == null) {
                mqttMappings = new HashMap<>();
                mappingsByMqttId.put(mapping.groupKey, mqttMappings);
            }
            mqttMappings.put(mapping.valueKey, mapping);
        }
    }

    private static String getListId(String groupKey, String valueKey) {
        return groupKey.isEmpty() ? valueKey : groupKey + "." + valueKey;
    }

    @Override
    public void handleCommand(ChannelUID channelUID, Command command) {
        Bridge bridge = getBridge();
        if (bridge == null) {
            logger.debug("Bridge unavailable for Thing: {}", thing.getUID());
            return;
        }
        final EcoflowApiHandler apiHandler = getApiHandler(bridge);
        if (apiHandler == null) {
            return;
        }

        if (command == RefreshType.REFRESH) {
            initTask.submit();
            return;
        }

        convertCommand(channelUID.getId(), command).ifPresentOrElse(json -> {
            try {
                logger.trace("{}: Send request {}", serialNumber, json);
                apiHandler.getApi().sendSetRequest(serialNumber, json);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (EcoflowApiException e) {
                logger.warn("{}: Could not send command {} for channel {}", serialNumber, command, channelUID, e);
            }
        }, () -> {
            logger.warn("{}: Channel {} got unhandled command {}", serialNumber, channelUID, command);
        });
    }

    @Override
    public void initialize() {
        Bridge bridge = getBridge();
        if (bridge == null) {
            logger.debug("Bridge unavailable while initializing Thing: {}", thing.getUID());
            return;
        }
        synchronized (lifecycleLock) {
            disposed = false;
        }
        serialNumber = getConfigAs(EcoflowDeltaConfiguration.class).serialNumber;
        if (serialNumber.isBlank()) {
            updateStatus(ThingStatusDetail.COMMUNICATION_ERROR, "@text/offline.config-error-no-serial");
        } else {
            logger.debug("{}: Initializing handler", serialNumber);
            initTask.setNamePrefix(serialNumber);
            if (bridge.getStatus() == ThingStatus.OFFLINE) {
                updateStatus(ThingStatusDetail.BRIDGE_OFFLINE);
            } else {
                updateStatus(ThingStatus.UNKNOWN);
            }
            // Now wait for MQTT connection callback
        }
    }

    @Override
    public void dispose() {
        super.dispose();
        initTask.cancel();
        synchronized (lifecycleLock) {
            disposed = true;
            invalidateConnectionState();
        }
    }

    @Override
    public void bridgeStatusChanged(ThingStatusInfo bridgeStatusInfo) {
        synchronized (lifecycleLock) {
            if (disposed) {
                return;
            }
            if (bridgeStatusInfo.getStatus() == ThingStatus.OFFLINE) {
                invalidateConnectionState();
                updateStatus(ThingStatusDetail.BRIDGE_OFFLINE);
            } else if (bridgeStatusInfo.getStatus() == ThingStatus.ONLINE
                    && getThing().getStatusInfo().getStatusDetail() == ThingStatusDetail.BRIDGE_OFFLINE) {
                // The device status is determined once the MQTT connection is established again
                updateStatus(ThingStatus.UNKNOWN);
            }
        }
    }

    public String getSerialNumber() {
        return serialNumber;
    }

    private void initDevice() {
        // Needs to be determined before checking the bridge status, so that a later bridge status change is noticed
        final RestRequest request = startRestRequest(false);
        Bridge bridge = getBridge();
        if (bridge == null) {
            logger.debug("Bridge unavailable for Thing: {}", thing.getUID());
            return;
        }
        final EcoflowApiHandler apiHandler = getApiHandler(bridge);
        if (apiHandler == null) {
            return;
        }

        final EcoflowApi api = apiHandler.getApi();
        try {
            Optional<DeviceListResponseEntry> deviceStatusOpt = api.getDeviceList().stream()
                    .filter(d -> d.serialNumber.equals(serialNumber)).findFirst();
            if (!deviceStatusOpt.isPresent()) {
                updateErrorStatus(request, ThingStatusDetail.CONFIGURATION_ERROR,
                        "@text/offline.config-error-device-not-present");
                return;
            }

            DeviceListResponseEntry deviceStatus = deviceStatusOpt.get();
            initializeChannelStates(api, deviceStatus.isOnline(), request);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (ConfigurationException e) {
            updateErrorStatus(request, ThingStatusDetail.CONFIGURATION_ERROR, e.getRawMessage());
        } catch (EcoflowApiException e) {
            updateErrorStatus(request, ThingStatusDetail.COMMUNICATION_ERROR, e.getMessage());
        }
    }

    /**
     * Called right before subscribing to the MQTT topics of the device, i.e. before any data of the new connection
     * arrives.
     */
    public void handleMqttSubscribing() {
        synchronized (lifecycleLock) {
            resetCachedState();
        }
    }

    public void handleMqttConnected() {
        initTask.submit();
    }

    public void handleQuotaMessage(JsonObject payload) {
        synchronized (lifecycleLock) {
            if (!disposed) {
                processQuotaMessage(payload);
            }
        }
    }

    private void processQuotaMessage(JsonObject payload) {
        final JsonObject params = extractParamsFromQuotaMessage(payload);
        if (params == null) {
            logger.warn("{}: No parameters in quota message payload: {}", serialNumber, payload);
            return;
        }

        Optional<String> groupKeyOpt = extractGroupKeyFromMqttMessage(payload);
        logger.trace("{}: Got MQTT message for quota: group {}, payload {}", serialNumber,
                groupKeyOpt.orElse("<unknown>"), payload);
        groupKeyOpt.flatMap(groupKey -> Optional.ofNullable(mappingsByMqttId.get(groupKey)))
                .ifPresent(mappings -> updateStatesFromJson(params, mappings));
        groupKeyOpt.ifPresent(groupKey -> {
            mqttUpdateCount++;
            params.keySet().forEach(key -> mqttUpdateCountsByListId.put(getListId(groupKey, key), mqttUpdateCount));
            synchronized (mqttMessageTimestampsByGroup) {
                mqttMessageTimestampsByGroup.put(groupKey, Instant.now());
            }
        });
    }

    public void handleStatusMessage(JsonObject payload) {
        boolean online = payload.getAsJsonObject("params").get("status").getAsInt() != 0;
        // The status message is more recent than the result of any request that is still pending
        final RestRequest request = startRestRequest(true);
        @Nullable
        EcoflowApiHandler apiHandler = getApiHandler();
        if (apiHandler != null) {
            try {
                initializeChannelStates(apiHandler.getApi(), online, request);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (EcoflowApiException e) {
                logger.warn("{}: Could not update thing state after status message {}", serialNumber, payload, e);
                // A pending initialization was invalidated above, so make sure it's done again
                synchronized (lifecycleLock) {
                    if (isCurrent(request)) {
                        initTask.submit();
                    }
                }
            }
        }
    }

    /**
     * Maximum time without any quota message before the MQTT subscription is considered stalled.
     */
    protected int getMqttMessageTimeoutSeconds() {
        return DEFAULT_MQTT_MESSAGE_TIMEOUT_SECONDS;
    }

    protected @Nullable JsonObject extractParamsFromQuotaMessage(JsonObject payload) {
        return payload.getAsJsonObject("params");
    }

    /**
     * Discards state that was cached from previously received data. Called when the device goes offline and before
     * subscribing to its MQTT topics.
     */
    protected void resetCachedState() {
    }

    /**
     * Removes values from a requested snapshot that are older than the values received via MQTT in the meantime.
     *
     * @param snapshot the snapshot to update
     * @param newerIds the IDs of the values for which newer values were received since the snapshot was requested
     */
    protected void removeOutdatedValues(JsonObject snapshot, Set<String> newerIds) {
        newerIds.forEach(snapshot::remove);
    }

    /** Discards everything that depends on the current connection. Must be called while holding the lifecycle lock. */
    private void invalidateConnectionState() {
        lifecycleGeneration++;
        stopWatchdog(true);
        synchronized (mqttMessageTimestampsByGroup) {
            mqttMessageTimestampsByGroup.clear();
        }
        mqttUpdateCountsByListId.clear();
        resetCachedState();
    }

    private int getMqttUpdateCount() {
        synchronized (lifecycleLock) {
            return mqttUpdateCount;
        }
    }

    /**
     * Starts a REST request for the device status.
     *
     * @param newGeneration whether the request supersedes all work that was started earlier
     */
    private RestRequest startRestRequest(boolean newGeneration) {
        synchronized (lifecycleLock) {
            if (newGeneration) {
                lifecycleGeneration++;
            }
            return new RestRequest(lifecycleGeneration, ++restRequestCount);
        }
    }

    /** Must be called while holding the lifecycle lock. */
    private boolean isCurrent(RestRequest request) {
        return !disposed && request.generation() == lifecycleGeneration
                && request.number() > supersededRestRequestCount;
    }

    /** Must be called while holding the lifecycle lock. */
    private void supersedeRestRequests(int upToNumber) {
        supersededRestRequestCount = Math.max(supersededRestRequestCount, upToNumber);
    }

    private void updateErrorStatus(RestRequest request, ThingStatusDetail detail, @Nullable String message) {
        synchronized (lifecycleLock) {
            if (isCurrent(request)) {
                supersedeRestRequests(request.number());
                updateStatus(detail, message);
            }
        }
    }

    private void initializeChannelStates(EcoflowApi api, boolean online, RestRequest request)
            throws EcoflowApiException, InterruptedException {
        final int updateCountAtRequest = getMqttUpdateCount();
        final JsonObject data = online ? api.getDeviceData(serialNumber) : null;

        synchronized (lifecycleLock) {
            if (!isCurrent(request)) {
                logger.debug("{}: Ignoring outdated device status (online: {})", serialNumber, online);
                return;
            }
            // Results of older requests that are still pending must not overwrite this one
            supersedeRestRequests(request.number());
            if (online) {
                logger.trace("{}: Update channel states from JSON data {}", serialNumber, data);
                if (data != null) {
                    Set<String> newerIds = mqttUpdateCountsByListId.entrySet().stream()
                            .filter(e -> e.getValue() > updateCountAtRequest).map(Map.Entry::getKey)
                            .collect(Collectors.toSet());
                    removeOutdatedValues(data, newerIds);
                    updateStatesFromJson(data, mappingsByListId);
                }
                // Some devices (e.g. STREAM micro inverter) return no data here and only report via MQTT.
                // The cloud reports the device as online though, so reflect that and rely on the stale
                // message watchdog regardless of the 'get all quota' result.
                setOnlineAndStartWatchdog();
            } else {
                invalidateConnectionState();
                for (Channel channel : getThing().getChannels()) {
                    updateState(channel.getUID(), UnDefType.NULL);
                }
                updateStatus(ThingStatus.OFFLINE);
            }
        }
    }

    /**
     * Sets the thing online if it is not online yet, because a received quota message proves that the device is online.
     * The MQTT connection may outlive the bridge being online, so the bridge status needs to be checked as well.
     */
    protected void handleOnlineByQuotaMessage() {
        synchronized (lifecycleLock) {
            if (disposed || getApiHandler() == null) {
                return;
            }
            // Pending requests may still report the device as offline, but the quota message is more recent
            supersedeRestRequests(restRequestCount);
            if (getThing().getStatus() != ThingStatus.ONLINE) {
                lifecycleGeneration++;
                setOnlineAndStartWatchdog();
            }
        }
    }

    private void setOnlineAndStartWatchdog() {
        initMqttMessageTimestamps();
        if (mqttMessageWatchdogTask == null) {
            // The ID allows a check that is already running to detect that its watchdog was stopped or replaced
            final int watchdogId = ++mqttMessageWatchdogId;
            final SchedulerTask task = new SchedulerTask(scheduler, logger, "MQTT Message Watchdog",
                    () -> checkForStaleMqttMessages(watchdogId));
            task.setNamePrefix(serialNumber);
            task.scheduleRecurring(2, TimeUnit.MINUTES, false);
            mqttMessageWatchdogTask = task;
        }
        updateStatus(ThingStatus.ONLINE);
    }

    private void stopWatchdog(boolean mayInterruptIfRunning) {
        final SchedulerTask task = mqttMessageWatchdogTask;
        mqttMessageWatchdogTask = null;
        mqttMessageWatchdogId++;
        if (task != null) {
            task.cancel(mayInterruptIfRunning);
        }
    }

    protected void updateStatesFromJson(JsonObject json, Map<String, ChannelMapping> mappings) {
        for (Map.Entry<String, JsonElement> entry : json.entrySet()) {
            ChannelMapping mapping = mappings.get(entry.getKey());
            if (mapping != null && entry.getValue().isJsonPrimitive()) {
                State converted = mapping.converter.convertValue(entry.getValue().getAsJsonPrimitive());
                logger.trace("{}: Updating state of channel {} from JSON property {} with value {} -> {}", serialNumber,
                        mapping.channelId, entry.getKey(), entry.getValue(), converted);
                updateState(mapping.channelId, converted);
            }
        }
    }

    private void checkForStaleMqttMessages(int watchdogId) {
        final EcoflowApiHandler apiHandler;
        synchronized (lifecycleLock) {
            if (watchdogId != mqttMessageWatchdogId) {
                logger.trace("{}: Ignoring check of outdated MQTT message watchdog", serialNumber);
                return;
            }
            final Set<String> staleGroups = getStaleMqttMessageGroups();
            if (staleGroups.isEmpty()) {
                return;
            }
            logger.warn("{}: MQTT messages in group(s) {} appear stalled, updating subscription", serialNumber,
                    staleGroups);
            apiHandler = getApiHandler();
            if (apiHandler == null) {
                return;
            }
            // We're cancelling our own task, so we need to make sure we allow completion of the current run
            stopWatchdog(false);
            initMqttMessageTimestamps();
        }
        // This blocks until the MQTT broker responds, so it must not be done while holding the lock. If the state
        // changed in the meantime, the new subscription determines the current device status anyway.
        apiHandler.resubscribeToDevice(serialNumber);
    }

    private Set<String> getStaleMqttMessageGroups() {
        final Instant now = Instant.now();
        final Set<String> staleGroups = new HashSet<>();
        synchronized (mqttMessageTimestampsByGroup) {
            for (Map.Entry<String, Instant> entry : mqttMessageTimestampsByGroup.entrySet()) {
                logger.trace("{}: MQTT message group {} last timestamp: {} ago", serialNumber, entry.getKey(),
                        Duration.between(entry.getValue(), now));
                if (entry.getValue().plusSeconds(getMqttMessageTimeoutSeconds()).isBefore(now)) {
                    staleGroups.add(entry.getKey());
                }
            }
        }
        return staleGroups;
    }

    private void initMqttMessageTimestamps() {
        synchronized (mqttMessageTimestampsByGroup) {
            final Instant now = Instant.now();
            mqttMessageTimestampsByGroup.clear();
            for (String groupKey : mappingsByMqttId.keySet()) {
                mqttMessageTimestampsByGroup.put(groupKey, now);
            }
        }
    }

    private @Nullable EcoflowApiHandler getApiHandler() {
        final Bridge bridge = getBridge();
        return bridge == null ? null : getApiHandler(bridge);
    }

    private @Nullable EcoflowApiHandler getApiHandler(Bridge bridge) {
        if (bridge.getStatus() != ThingStatus.ONLINE) {
            return null;
        }
        if (bridge.getHandler() instanceof EcoflowApiHandler handler) {
            return handler;
        }
        throw new IllegalStateException("AbstractEcoflowHandler must be a child handler of EcoflowApiHandler");
    }

    private static record RestRequest(int generation, int number) {
    }

    protected static interface ValueConverter {
        State convertValue(JsonElement value);
    }

    protected static record ChannelMapping(String groupKey, String valueKey, String channelId,
            ValueConverter converter) {
        public ChannelMapping(String groupKey, String valueKey, String channelId, double factor, Unit<?> unit) {
            this(groupKey, valueKey, channelId, value -> new QuantityType<>(value.getAsDouble() * factor, unit));
        }
    }

    protected abstract Optional<JsonObject> convertCommand(String channelId, Command command);

    protected abstract Optional<String> extractGroupKeyFromMqttMessage(JsonObject payload);
}

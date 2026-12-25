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
package org.openhab.binding.hassbridge.internal.api;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntConsumer;
import java.util.function.IntFunction;
import java.util.regex.Pattern;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.websocket.api.Callback;
import org.eclipse.jetty.websocket.api.Session;
import org.eclipse.jetty.websocket.api.StatusCode;
import org.eclipse.jetty.websocket.client.WebSocketClient;
import org.openhab.binding.hassbridge.internal.api.dto.EntityStateCompressedEvent;
import org.openhab.binding.hassbridge.internal.api.dto.HomeAssistantConfig;
import org.openhab.binding.hassbridge.internal.api.dto.ResultMessage;
import org.openhab.binding.hassbridge.internal.api.dto.ResultMessage.ResultError;
import org.openhab.binding.hassbridge.internal.api.dto.commands.AuthCommand;
import org.openhab.binding.hassbridge.internal.api.dto.commands.BaseCommand;
import org.openhab.binding.hassbridge.internal.api.dto.commands.CallServiceCommand;
import org.openhab.binding.hassbridge.internal.api.dto.commands.GetConfigCommand;
import org.openhab.binding.hassbridge.internal.api.dto.commands.RegistryListCommand;
import org.openhab.binding.hassbridge.internal.api.dto.commands.SubscribeEntitiesCommand;
import org.openhab.binding.hassbridge.internal.api.dto.commands.SubscribeEventsCommand;
import org.openhab.binding.hassbridge.internal.api.dto.commands.SubscribeWeatherForecastCommand;
import org.openhab.binding.hassbridge.internal.api.dto.commands.UnsubscribeEventsCommand;
import org.openhab.binding.hassbridge.internal.api.exception.CommunicationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.FieldNamingPolicy;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.gson.reflect.TypeToken;

/**
 * The {@link HomeAssistantWebSocketClient} manages the persistent WebSocket connection to Home Assistant.
 * It performs authentication, registry fetching, filtered entity subscriptions, live compressed updates,
 * event subscriptions for registry changes, and automatic reconnection.
 *
 * @author Jimmy Tanagra - Initial contribution
 */
@NonNullByDefault
public class HomeAssistantWebSocketClient implements Session.Listener.AutoDemanding {

    private static final int MAX_TEXT_MESSAGE_SIZE = 8 * 1024 * 1024;
    private static final int INITIAL_RECONNECT_DELAY_SECONDS = 5;
    private static final int MAX_RECONNECT_DELAY_SECONDS = 300;
    private static final String SHUTDOWN_REASON = "Binding disposed";
    private static final String SUBSCRIPTION_FAILURE_REASON = "Entity subscription failed";

    private static final String TYPE_AUTH_REQUIRED = "auth_required";
    private static final String TYPE_AUTH_OK = "auth_ok";
    private static final String TYPE_AUTH_INVALID = "auth_invalid";
    private static final String TYPE_RESULT = "result";
    private static final String TYPE_EVENT = "event";

    private static final String EVENT_DEVICE_REGISTRY_UPDATED = "device_registry_updated";
    private static final String EVENT_ENTITY_REGISTRY_UPDATED = "entity_registry_updated";
    private static final String EVENT_AREA_REGISTRY_UPDATED = "area_registry_updated";

    private static final Pattern REDACT_PATTERN = Pattern.compile("(?i)((?:token|code|secret)\"\\s*:\\s*)\"[^\"]*\"");

    private final Logger logger = LoggerFactory.getLogger(HomeAssistantWebSocketClient.class);
    private final WebSocketClient wsClient;
    private final String accessToken;
    private final HomeAssistantConnectionListener listener;
    private final ScheduledExecutorService scheduler;
    private final Gson gson = new GsonBuilder().setFieldNamingPolicy(FieldNamingPolicy.LOWER_CASE_WITH_UNDERSCORES)
            .create();

    private final Object lifecycleLock = new Object();
    private final Object sendLock = new Object();
    private final AtomicInteger idCounter = new AtomicInteger(1);

    private volatile String uri = "";
    private volatile boolean shuttingDown = false;
    private volatile int reconnectDelaySeconds = INITIAL_RECONNECT_DELAY_SECONDS;
    private volatile int pendingGetConfigId = -1;
    private volatile int pendingDeviceRegistryId = -1;
    private volatile int pendingEntityRegistryId = -1;
    private volatile int pendingSubscribeId = -1;

    private @Nullable Session session;
    private @Nullable Future<?> sessionFuture;
    private @Nullable ScheduledFuture<?> reconnectFuture;

    private volatile int activeSubscriptionId = -1;
    // Guarded by lifecycleLock
    private long latestEntitySubscriptionRequestId = -1;
    private volatile @Nullable EntitySubscription entitySubscription;

    /**
     * The active {@code subscribe_entities} subscription: its message ID, the ID of the request it was made for, and
     * whether its initial snapshot is still outstanding.
     */
    private record EntitySubscription(int id, long requestId, AtomicBoolean initialStatesPending) {
    }

    private record ForecastSubscription(String entityId, String forecastType) {
    }

    private final Map<ForecastSubscription, Integer> activeForecastSubscriptions = new ConcurrentHashMap<>();
    private final Map<Integer, ForecastSubscription> forecastSubscriptionsById = new ConcurrentHashMap<>();
    private final Map<Integer, String> commandsById = new ConcurrentHashMap<>();
    private static final java.lang.reflect.Type FORECAST_LIST_TYPE = new TypeToken<List<Map<String, Object>>>() {
    }.getType();

    public HomeAssistantWebSocketClient(WebSocketClient wsClient, String accessToken,
            HomeAssistantConnectionListener listener, ScheduledExecutorService scheduler) {
        this.wsClient = wsClient;
        this.accessToken = accessToken;
        this.listener = listener;
        this.scheduler = scheduler;
    }

    /**
     * Initiates the WebSocket connection to the given Home Assistant WebSocket URI. If a connection
     * or connection attempt is already active, this method returns silently.
     *
     * @param uri the {@code /api/websocket} URI to connect to
     * @throws CommunicationException if the connection attempt could not be initiated
     */
    public void start(String uri) throws CommunicationException {
        synchronized (lifecycleLock) {
            this.uri = uri;
            shuttingDown = false;
            startLocked();
        }
    }

    /**
     * Checks whether the WebSocket session is currently active and open.
     */
    public boolean isConnected() {
        Session localSession = session;
        return localSession != null && localSession.isOpen();
    }

    private void startLocked() throws CommunicationException {
        if (shuttingDown || hasActiveConnectionOrAttemptLocked()) {
            return;
        }
        try {
            sessionFuture = wsClient.connect(this, new URI(uri));
        } catch (IOException | URISyntaxException e) {
            throw new CommunicationException("Failed to connect to Home Assistant WebSocket (" + uri + ")", e);
        }
    }

    private boolean hasActiveConnectionOrAttemptLocked() {
        if (session != null) {
            return true;
        }
        Future<?> future = sessionFuture;
        return future != null && !future.isDone();
    }

    /**
     * Stops the WebSocket connection and cancels any scheduled reconnect attempt.
     */
    public void stop() {
        synchronized (lifecycleLock) {
            shuttingDown = true;
            ScheduledFuture<?> reconnect = reconnectFuture;
            if (reconnect != null) {
                reconnect.cancel(false);
                reconnectFuture = null;
            }
            Session localSession = session;
            if (localSession != null) {
                localSession.close(StatusCode.NORMAL, SHUTDOWN_REASON, Callback.NOOP);
            }
            session = null;
            sessionFuture = null;
        }
    }

    /**
     * Sends a Home Assistant service call with payload data and returns a Future.
     *
     * @param domain Target domain (e.g. "light", "switch")
     * @param service Target service (e.g. "turn_on")
     * @param serviceData Payload attributes including optional entity_id
     */
    public CompletableFuture<@Nullable Void> callService(String domain, String service, @Nullable String entityId,
            @Nullable Map<String, Object> serviceData) {
        CompletableFuture<@Nullable Void> future = new CompletableFuture<>();
        Session localSession = session;
        if (localSession == null) {
            future.completeExceptionally(new CommunicationException("Not connected to Home Assistant"));
            return future;
        }

        try {
            sendCommandWithId(
                    id -> entityId != null ? new CallServiceCommand(id, domain, service, entityId, serviceData)
                            : new CallServiceCommand(id, domain, service, serviceData));
            future.complete(null);
        } catch (Exception e) {
            future.completeExceptionally(e);
        }
        return future;
    }

    /**
     * @return the next unique outgoing message id
     */
    public int nextMessageId() {
        synchronized (sendLock) {
            return idCounter.getAndIncrement();
        }
    }

    public void sendRegistryListRequest() {
        sendCommandWithId(id -> new RegistryListCommand(id, "device_registry"), id -> pendingDeviceRegistryId = id);
        sendCommandWithId(id -> new RegistryListCommand(id, "entity_registry"), id -> pendingEntityRegistryId = id);
    }

    private void sendCommand(BaseCommand command) {
        synchronized (sendLock) {
            sendCommandLocked(command);
        }
    }

    private int sendCommandWithId(IntFunction<BaseCommand> commandFactory) {
        return sendCommandWithId(commandFactory, ignored -> {
        });
    }

    private int sendCommandWithId(IntFunction<BaseCommand> commandFactory, IntConsumer beforeSend) {
        synchronized (sendLock) {
            int id = nextMessageId();
            BaseCommand command = commandFactory.apply(id);
            beforeSend.accept(id);
            sendCommandLocked(command);
            return id;
        }
    }

    private void sendCommandLocked(BaseCommand command) {
        Session localSession = session;
        if (localSession == null) {
            logger.warn("Cannot send '{}' command, not connected to Home Assistant", command.type);
            return;
        }
        String json = gson.toJson(command);
        Integer commandId = command.id;
        if (commandId != null) {
            commandsById.put(commandId, describeCommand(command));
        }
        if (logger.isTraceEnabled()) {
            logger.trace("SEND | {}", redactToken(json));
        }
        localSession.sendText(json, Callback.from(() -> {
        }, e -> {
            if (commandId != null) {
                commandsById.remove(commandId);
            }
            logger.warn("Failed to send '{}' command: {}", command.type, e.getMessage());
        }));
    }

    /**
     * Updates the active subscription on Home Assistant to match the supplied set of entity IDs.
     *
     * @param entityIds the entity IDs to subscribe to; empty to unsubscribe
     * @param requestId identifies the request: it is passed back with the initial snapshot of the subscription. A
     *            request with a lower ID than one already applied is ignored, and a new ID resubscribes even for the
     *            same entity IDs, so that its initial snapshot is sent.
     */
    public void updateEntitySubscriptions(Set<String> entityIds, long requestId) {
        synchronized (lifecycleLock) {
            if (!isConnected()) {
                return;
            }
            // Requests can come from several threads and arrive out of order: never go back to an older one.
            if (requestId < latestEntitySubscriptionRequestId || (requestId == latestEntitySubscriptionRequestId
                    && (entityIds.isEmpty() || activeSubscriptionId != -1))) {
                return;
            }
            latestEntitySubscriptionRequestId = requestId;

            if (activeSubscriptionId != -1) {
                int subscriptionId = activeSubscriptionId;
                sendCommandWithId(id -> new UnsubscribeEventsCommand(id, subscriptionId));
                activeSubscriptionId = -1;
                entitySubscription = null;
            }
            if (entityIds.isEmpty()) {
                return;
            }

            sendCommandWithId(id -> new SubscribeEntitiesCommand(id, entityIds), id -> {
                pendingSubscribeId = id;
                activeSubscriptionId = id;
                entitySubscription = new EntitySubscription(id, requestId, new AtomicBoolean(true));
            });
        }
    }

    /**
     * Reconciles Home Assistant weather forecast subscriptions.
     *
     * @param desiredSubscriptions map of weather entity IDs to supported forecast types
     */
    public void updateWeatherForecastSubscriptions(Map<String, Set<String>> desiredSubscriptions) {
        synchronized (lifecycleLock) {
            if (!isConnected()) {
                return;
            }
            Set<ForecastSubscription> desired = new java.util.HashSet<>();
            desiredSubscriptions.forEach((entityId, forecastTypes) -> forecastTypes
                    .forEach(forecastType -> desired.add(new ForecastSubscription(entityId, forecastType))));

            activeForecastSubscriptions.entrySet().removeIf(entry -> {
                if (desired.contains(entry.getKey())) {
                    return false;
                }
                int subscriptionId = entry.getValue();
                sendCommandWithId(id -> new UnsubscribeEventsCommand(id, subscriptionId));
                forecastSubscriptionsById.remove(subscriptionId);
                return true;
            });

            for (ForecastSubscription subscription : desired) {
                if (!activeForecastSubscriptions.containsKey(subscription)) {
                    sendCommandWithId(id -> new SubscribeWeatherForecastCommand(id, subscription.entityId(),
                            subscription.forecastType()), id -> {
                                activeForecastSubscriptions.put(subscription, id);
                                forecastSubscriptionsById.put(id, subscription);
                            });
                }
            }
        }
    }

    @Override
    public void onWebSocketOpen(@NonNullByDefault({}) Session session) {
        logger.debug("Connected to Home Assistant WebSocket");
        synchronized (lifecycleLock) {
            if (shuttingDown) {
                session.close(StatusCode.SHUTDOWN, SHUTDOWN_REASON, Callback.NOOP);
                return;
            }
            this.session = session;
            session.setMaxTextMessageSize(MAX_TEXT_MESSAGE_SIZE);
        }
    }

    @Override
    public void onWebSocketClose(int statusCode, @NonNullByDefault({}) String reason) {
        logger.debug("Home Assistant WebSocket closed: {} ({})", reason, statusCode);
        commandsById.clear();
        boolean expectedShutdown;
        synchronized (lifecycleLock) {
            expectedShutdown = shuttingDown;
            session = null;
            sessionFuture = null;
        }
        if (statusCode == StatusCode.NORMAL && expectedShutdown) {
            return;
        }
        listener.onConnectionClosed(reason);
        scheduleReconnect();
    }

    @Override
    public void onWebSocketError(@NonNullByDefault({}) Throwable cause) {
        String message = cause.getMessage();
        logger.debug("Home Assistant WebSocket error: {}", message, cause);
        commandsById.clear();
        synchronized (lifecycleLock) {
            Session localSession = session;
            if (localSession != null) {
                localSession.close(StatusCode.SERVER_ERROR, "Communication error", Callback.NOOP);
            }
            session = null;
            sessionFuture = null;
        }
        listener.onConnectionError(message != null ? message : cause.getClass().getSimpleName());
        scheduleReconnect();
    }

    @Override
    public void onWebSocketBinary(@NonNullByDefault({}) ByteBuffer payload, @NonNullByDefault({}) Callback callback) {
        logger.debug("Ignoring unsupported binary WebSocket frame (len={})", payload.remaining());
        callback.succeed();
    }

    @Override
    public void onWebSocketText(@NonNullByDefault({}) String message) {
        if (logger.isTraceEnabled()) {
            logger.trace("RECV | {}", redactToken(message));
        }
        JsonObject frame;
        try {
            frame = JsonParser.parseString(message).getAsJsonObject();
        } catch (JsonParseException | IllegalStateException e) {
            logger.warn("Failed to parse incoming WebSocket message: {}", e.getMessage());
            return;
        }
        JsonElement typeElement = frame.get("type");
        String type = typeElement != null && typeElement.isJsonPrimitive() ? typeElement.getAsString() : null;
        if (type == null) {
            logger.debug("Received WebSocket message with no type, ignoring");
            return;
        }
        switch (type) {
            case TYPE_AUTH_REQUIRED -> sendCommand(new AuthCommand(accessToken));
            case TYPE_AUTH_OK -> handleAuthOk(frame);
            case TYPE_AUTH_INVALID -> handleAuthInvalid(frame);
            case TYPE_RESULT -> {
                ResultMessage result = gson.fromJson(frame, ResultMessage.class);
                if (result != null) {
                    handleResult(result);
                }
            }
            case TYPE_EVENT -> handleEvent(frame);
            default -> logger.trace("Unhandled message type: {}", type);
        }
    }

    private void handleEvent(JsonObject frame) {
        JsonElement eventElement = frame.get("event");
        if (eventElement == null || !eventElement.isJsonObject()) {
            return;
        }
        JsonObject eventObj = eventElement.getAsJsonObject();

        JsonElement messageIdElement = frame.get("id");
        JsonElement forecastElement = eventObj.get("forecast");
        JsonElement forecastTypeElement = eventObj.get("type");
        if (messageIdElement != null && messageIdElement.isJsonPrimitive() && forecastElement != null
                && forecastElement.isJsonArray() && forecastTypeElement != null
                && forecastTypeElement.isJsonPrimitive()) {
            int messageId = messageIdElement.getAsInt();
            ForecastSubscription subscription = forecastSubscriptionsById.get(messageId);
            if (subscription != null) {
                String forecastType = forecastTypeElement.getAsString();
                if (subscription.forecastType().equals(forecastType)) {
                    List<Map<String, Object>> forecast = gson.fromJson(forecastElement, FORECAST_LIST_TYPE);
                    if (forecast != null) {
                        listener.onWeatherForecast(subscription.entityId(), forecastType, forecast);
                    }
                }
            }
            return;
        }

        // Check for subscribe_entities compressed diff payload ("c", "a", or "r" keys)
        if (eventObj.has("c") || eventObj.has("a") || eventObj.has("r")) {
            // Home Assistant keeps sending events of a replaced subscription until it has processed the unsubscribe,
            // and they do not cover the entities requested now: only the active subscription's events are used.
            EntitySubscription subscription = entitySubscription;
            if (subscription == null || messageIdElement == null || !messageIdElement.isJsonPrimitive()
                    || messageIdElement.getAsInt() != subscription.id()) {
                logger.trace("Ignoring entity event of an inactive subscription");
                return;
            }
            EntityStateCompressedEvent compressedEvent = gson.fromJson(eventObj, EntityStateCompressedEvent.class);
            if (compressedEvent != null) {
                if (compressedEvent.a != null && subscription.initialStatesPending().compareAndSet(true, false)) {
                    listener.onInitialEntityStates(subscription.requestId(), compressedEvent);
                } else {
                    listener.onCompressedEvent(compressedEvent);
                }
            }
            return;
        }

        if (eventObj.has("event_type")) {
            String eventType = eventObj.get("event_type").getAsString();

            switch (eventType) {
                case EVENT_DEVICE_REGISTRY_UPDATED, EVENT_ENTITY_REGISTRY_UPDATED, EVENT_AREA_REGISTRY_UPDATED -> {
                    logger.debug("Received registry update event ({}), refreshing registry lists", eventType);
                    sendRegistryListRequest();
                }
                default -> logger.trace("Unhandled event type: {}", eventType);
            }
        }
    }

    private void handleAuthOk(JsonObject frame) {
        JsonElement versionElement = frame.get("ha_version");
        String haVersion = versionElement != null && versionElement.isJsonPrimitive() ? versionElement.getAsString()
                : "";

        synchronized (lifecycleLock) {
            activeSubscriptionId = -1;
            entitySubscription = null;
            pendingSubscribeId = -1;
        }
        activeForecastSubscriptions.clear();
        forecastSubscriptionsById.clear();

        listener.onAuthenticated(haVersion);

        synchronized (lifecycleLock) {
            if (pendingSubscribeId == -1) {
                reconnectDelaySeconds = INITIAL_RECONNECT_DELAY_SECONDS;
            }
        }

        sendCommandWithId(id -> new GetConfigCommand(id), id -> pendingGetConfigId = id);

        sendRegistryListRequest();
        subscribeRegistryEvents();
    }

    private void subscribeRegistryEvents() {
        sendCommandWithId(id -> new SubscribeEventsCommand(id, EVENT_DEVICE_REGISTRY_UPDATED));
        sendCommandWithId(id -> new SubscribeEventsCommand(id, EVENT_ENTITY_REGISTRY_UPDATED));
        sendCommandWithId(id -> new SubscribeEventsCommand(id, EVENT_AREA_REGISTRY_UPDATED));
    }

    private void handleAuthInvalid(JsonObject frame) {
        JsonElement messageElement = frame.get("message");
        String message = messageElement != null && messageElement.isJsonPrimitive() ? messageElement.getAsString()
                : "Authentication rejected by Home Assistant";
        listener.onAuthenticationFailed(message);
    }

    private void handleResult(ResultMessage result) {
        Integer id = result.id;
        if (id == null) {
            return;
        }
        String commandDescription = commandsById.remove(id);
        if (id == pendingGetConfigId) {
            handleGetConfigResult(result);
            return;
        }
        if (id == pendingDeviceRegistryId) {
            toJsonObjectList(result).ifPresent(listener::onDeviceRegistrySnapshot);
            return;
        }
        if (id == pendingEntityRegistryId) {
            toJsonObjectList(result).ifPresent(listener::onEntityRegistrySnapshot);
            return;
        }
        ResultError error = result.error;
        if (id == pendingSubscribeId) {
            boolean currentSubscription = false;
            boolean unsupportedVersion = error != null && "unknown_command".equals(error.code);
            synchronized (lifecycleLock) {
                if (id == pendingSubscribeId) {
                    pendingSubscribeId = -1;
                    if (activeSubscriptionId == id) {
                        currentSubscription = true;
                    }
                    if (!result.success && currentSubscription) {
                        activeSubscriptionId = -1;
                        entitySubscription = null;
                    } else if (result.success && currentSubscription) {
                        reconnectDelaySeconds = INITIAL_RECONNECT_DELAY_SECONDS;
                    }
                }
            }
            if (!result.success && currentSubscription) {
                String serverMessage = error != null && error.message != null ? error.message : "unknown error";
                if (unsupportedVersion) {
                    String failureMessage = "Home Assistant 2022.4 or newer is required to use subscribe_entities. "
                            + "Server response: " + serverMessage;
                    logger.warn("{}", failureMessage);
                    listener.onUnsupportedVersion(failureMessage);
                } else {
                    logger.warn("Failed to subscribe to Home Assistant entity updates: {}", serverMessage);
                    reconnectAfterSubscriptionFailure();
                }
            }
            return;
        }
        ForecastSubscription forecastSubscription = forecastSubscriptionsById.get(id);
        if (forecastSubscription != null) {
            if (!result.success) {
                logger.warn("Failed to subscribe to {} forecast for {}: {}", forecastSubscription.forecastType(),
                        forecastSubscription.entityId(), error != null ? error.message : "unknown error");
                forecastSubscriptionsById.remove(id);
                activeForecastSubscriptions.remove(forecastSubscription, id);
            }
            return;
        }
        if (!result.success) {
            logger.warn("Received error result for {} (message id {}): {}",
                    commandDescription != null ? commandDescription : "unknown command", id,
                    error != null ? error.message : "unknown error");
        }
    }

    private String describeCommand(BaseCommand command) {
        if (command instanceof CallServiceCommand callServiceCommand) {
            return "call_service " + callServiceCommand.domain + "." + callServiceCommand.service;
        }
        return command.type;
    }

    private void reconnectAfterSubscriptionFailure() {
        Session localSession;
        synchronized (lifecycleLock) {
            localSession = session;
        }
        if (localSession != null) {
            localSession.close(StatusCode.SERVER_ERROR, SUBSCRIPTION_FAILURE_REASON, Callback.NOOP);
        } else {
            scheduleReconnect();
        }
    }

    private void handleGetConfigResult(ResultMessage result) {
        JsonElement resultData = result.result;
        if (!result.success || resultData == null || !resultData.isJsonObject()) {
            return;
        }

        JsonObject rawConfig = resultData.getAsJsonObject();
        HomeAssistantConfig config = gson.fromJson(rawConfig, HomeAssistantConfig.class);
        if (config != null) {
            listener.onConfigSnapshot(config, rawConfig);
        }
    }

    private Optional<List<JsonObject>> toJsonObjectList(ResultMessage result) {
        JsonElement resultData = result.result;
        if (!result.success || resultData == null || !resultData.isJsonArray()) {
            ResultError error = result.error;
            logger.warn("Failed to retrieve Home Assistant registry: {}",
                    error != null ? error.message : "unknown error");
            return Optional.empty();
        }
        List<JsonObject> entries = new ArrayList<>();
        for (JsonElement element : resultData.getAsJsonArray()) {
            if (element.isJsonObject()) {
                entries.add(element.getAsJsonObject());
            }
        }
        return Optional.of(entries);
    }

    private void scheduleReconnect() {
        synchronized (lifecycleLock) {
            if (shuttingDown || reconnectFuture != null) {
                return;
            }
            int delay = reconnectDelaySeconds;
            reconnectDelaySeconds = Math.min(reconnectDelaySeconds * 2, MAX_RECONNECT_DELAY_SECONDS);
            logger.debug("Scheduling reconnect to Home Assistant WebSocket in {} seconds", delay);
            reconnectFuture = scheduler.schedule(this::reconnect, delay, TimeUnit.SECONDS);
        }
    }

    private void reconnect() {
        synchronized (lifecycleLock) {
            reconnectFuture = null;
            try {
                startLocked();
            } catch (CommunicationException e) {
                logger.debug("Reconnect attempt to Home Assistant WebSocket failed: {}", e.getMessage());
                scheduleReconnect();
            }
        }
    }

    private String redactToken(String source) {
        return REDACT_PATTERN.matcher(source).replaceAll("$1\"<hidden>\"");
    }
}

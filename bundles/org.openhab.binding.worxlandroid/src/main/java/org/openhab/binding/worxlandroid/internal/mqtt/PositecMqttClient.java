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
package org.openhab.binding.worxlandroid.internal.mqtt;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

import javax.net.ssl.SSLSocketFactory;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.paho.client.mqttv3.IMqttAsyncClient;
import org.eclipse.paho.client.mqttv3.IMqttDeliveryToken;
import org.eclipse.paho.client.mqttv3.MqttAsyncClient;
import org.eclipse.paho.client.mqttv3.MqttCallbackExtended;
import org.eclipse.paho.client.mqttv3.MqttConnectOptions;
import org.eclipse.paho.client.mqttv3.MqttException;
import org.eclipse.paho.client.mqttv3.MqttMessage;
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence;
import org.openhab.binding.worxlandroid.internal.cloud.CloudType;
import org.openhab.binding.worxlandroid.internal.mqtt.MqttEnvelopeCodec.EncodedCommand;
import org.openhab.binding.worxlandroid.internal.mqtt.MqttEnvelopeCodec.ResponseMetadata;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Bridge-level pure-Java MQTT client for Positec AWS IoT brokers using Paho MQTT v3 over secure WebSockets.
 * Supports shared multi-mower subscriptions, generation-guarded lifecycle callbacks, token rotation,
 * exponential-backoff reconnect, and serialized command/response tracking.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
public class PositecMqttClient {
    static final int QOS = 1;
    static final int KEEP_ALIVE_SECONDS = 30;
    static final int CONNECT_TIMEOUT_SECONDS = 10;
    static final long COMMAND_RESPONSE_TIMEOUT_SECONDS = 30L;
    private static final long INITIAL_RECONNECT_DELAY_SECONDS = 60L;
    private static final long MAX_RECONNECT_DELAY_SECONDS = 1800L;
    private static final Duration DEDUP_WINDOW = Duration.ofSeconds(2);

    @FunctionalInterface
    public interface MqttClientFactory {
        IMqttAsyncClient create(String serverUri, String clientId) throws MqttException;
    }

    private static final class PendingResponse {
        final Set<String> targetIdentifiers;
        final int expectedMessageId;
        final boolean acceptAnyId;
        final CountDownLatch latch = new CountDownLatch(1);

        PendingResponse(Set<String> targetIdentifiers, int expectedMessageId, boolean acceptAnyId) {
            this.targetIdentifiers = targetIdentifiers;
            this.expectedMessageId = expectedMessageId;
            this.acceptAnyId = acceptAnyId;
        }

        boolean matches(ResponseMetadata metadata) {
            boolean idMatch = false;
            for (String id : metadata.identifiers()) {
                if (targetIdentifiers.contains(id)) {
                    idMatch = true;
                    break;
                }
            }
            if (!idMatch) {
                return false;
            }
            if (acceptAnyId || metadata.messageIds().isEmpty()) {
                return true;
            }
            return metadata.messageIds().contains(expectedMessageId);
        }
    }

    private final Logger logger = LoggerFactory.getLogger(PositecMqttClient.class);
    private final CloudType cloudType;
    private final ScheduledExecutorService scheduler;
    private final MqttEnvelopeCodec envelopeCodec;
    private final MqttClientFactory clientFactory;

    private final Object lifecycleLock = new Object();
    private final Object commandLock = new Object();
    private final AtomicLong activeGeneration = new AtomicLong(0);
    private final AtomicBoolean connected = new AtomicBoolean(false);
    private final Map<String, Consumer<String>> topicListeners = new ConcurrentHashMap<>();

    private volatile @Nullable Consumer<Boolean> connectionStateListener;
    private volatile @Nullable PendingResponse pendingResponse;

    private volatile @Nullable IMqttAsyncClient mqttClient;
    private volatile @Nullable ScheduledFuture<?> reconnectFuture;
    private String endpoint = "";
    private String userId = "";
    private String accessToken = "";
    private long reconnectDelaySeconds = INITIAL_RECONNECT_DELAY_SECONDS;
    private volatile boolean disposed;

    private String lastDedupKey = "";
    private Instant lastPublishTime = Instant.MIN;

    public PositecMqttClient(CloudType cloudType, ScheduledExecutorService scheduler) {
        this(cloudType, scheduler, new MqttEnvelopeCodec(),
                (uri, clientId) -> new MqttAsyncClient(uri, clientId, new MemoryPersistence()));
    }

    public PositecMqttClient(CloudType cloudType, ScheduledExecutorService scheduler, MqttEnvelopeCodec envelopeCodec,
            MqttClientFactory clientFactory) {
        this.cloudType = cloudType;
        this.scheduler = scheduler;
        this.envelopeCodec = envelopeCodec;
        this.clientFactory = clientFactory;
    }

    public void setConnectionStateListener(@Nullable Consumer<Boolean> listener) {
        this.connectionStateListener = listener;
    }

    public boolean isConnected() {
        return connected.get();
    }

    /**
     * Connects (or reconnects) the shared bridge MQTT client to the Positec AWS IoT endpoint.
     */
    public void connect(String endpoint, String userId, String accessToken) throws MqttException {
        synchronized (lifecycleLock) {
            if (disposed) {
                return;
            }
            cancelReconnectLocked();
            this.endpoint = endpoint;
            this.userId = userId;
            this.accessToken = accessToken;
            connectLocked();
        }
    }

    /**
     * Rotates the JWT access token and reconnects while preserving all active topic subscriptions.
     */
    public void updateToken(String newAccessToken) {
        synchronized (lifecycleLock) {
            if (disposed) {
                return;
            }
            this.accessToken = newAccessToken;
            if (endpoint.isBlank() || userId.isBlank()) {
                return;
            }
            cancelReconnectLocked();
            try {
                logger.debug("Rotating Positec MQTT connection with refreshed OAuth2 token");
                connectLocked();
            } catch (MqttException e) {
                logger.warn("Failed to reconnect Positec MQTT after token refresh: {}", e.getMessage());
                scheduleReconnectLocked();
            }
        }
    }

    /**
     * Registers a listener for a mower's {@code command_out} topic and subscribes if currently connected.
     */
    public void subscribe(String topic, Consumer<String> listener) {
        topicListeners.put(topic, listener);
        synchronized (lifecycleLock) {
            IMqttAsyncClient client = mqttClient;
            if (client != null && connected.get()) {
                subscribeTopicLocked(client, topic);
            }
        }
    }

    /**
     * Unregisters a listener and unsubscribes from the topic if currently connected.
     */
    public void unsubscribe(String topic) {
        topicListeners.remove(topic);
        synchronized (lifecycleLock) {
            IMqttAsyncClient client = mqttClient;
            if (client != null && connected.get()) {
                try {
                    client.unsubscribe(topic);
                } catch (MqttException e) {
                    logger.debug("Error unsubscribing from {}: {}", topic, e.getMessage());
                }
            }
        }
    }

    /**
     * Queues a command to be published asynchronously on the serialized MQTT command worker.
     */
    public void publishAsync(String topic, int protocol, String serialNumber, String deviceUuid, ZoneId mowerZone,
            String rawPayload, boolean acceptAnyResponseId) {
        if (disposed) {
            return;
        }
        scheduler.execute(() -> {
            try {
                publishAndAwait(topic, protocol, serialNumber, deviceUuid, mowerZone, rawPayload, acceptAnyResponseId,
                        COMMAND_RESPONSE_TIMEOUT_SECONDS);
            } catch (MqttException e) {
                logger.warn("Failed to publish MQTT command to {}: {}", topic, e.getMessage());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
    }

    /**
     * Serializes and publishes an envelope-wrapped command and waits for a matching response (or timeout).
     *
     * @return {@code true} if a matching response arrived before timeout, {@code false} if deduplicated or timed out
     */
    public boolean publishAndAwait(String topic, int protocol, String serialNumber, String deviceUuid, ZoneId mowerZone,
            String rawPayload, boolean acceptAnyResponseId, long timeoutSeconds)
            throws MqttException, InterruptedException {
        synchronized (commandLock) {
            Instant now = Instant.now();
            String dedupKey = topic + "|" + rawPayload;
            if (dedupKey.equals(lastDedupKey) && now.isBefore(lastPublishTime.plus(DEDUP_WINDOW))) {
                logger.debug("Skipping duplicate MQTT command to {} within {}s", topic, DEDUP_WINDOW.toSeconds());
                return false;
            }

            IMqttAsyncClient client;
            synchronized (lifecycleLock) {
                client = mqttClient;
                if (client == null || !connected.get()) {
                    throw new MqttException(MqttException.REASON_CODE_CLIENT_NOT_CONNECTED);
                }
            }

            EncodedCommand encoded = envelopeCodec.encode(protocol, serialNumber, deviceUuid, mowerZone, rawPayload);
            Set<String> ids = new java.util.HashSet<>();
            if (!serialNumber.isBlank()) {
                ids.add(serialNumber);
            }
            if (!deviceUuid.isBlank()) {
                ids.add(deviceUuid);
            }
            PendingResponse pending = new PendingResponse(ids, encoded.messageId(), acceptAnyResponseId);
            this.pendingResponse = pending;

            try {
                logger.debug("Publishing MQTT command (id={}) on {}: {}", encoded.messageId(), topic,
                        encoded.payload());
                MqttMessage message = new MqttMessage(encoded.payload().getBytes(StandardCharsets.UTF_8));
                message.setQos(QOS);
                client.publish(topic, message).waitForCompletion(TimeUnit.SECONDS.toMillis(CONNECT_TIMEOUT_SECONDS));
                lastDedupKey = dedupKey;
                lastPublishTime = now;

                if (timeoutSeconds <= 0) {
                    return true;
                }
                boolean matched = pending.latch.await(timeoutSeconds, TimeUnit.SECONDS);
                if (!matched) {
                    logger.debug("Timed out after {}s waiting for MQTT response to id={} on {}", timeoutSeconds,
                            encoded.messageId(), topic);
                }
                return matched;
            } finally {
                this.pendingResponse = null;
            }
        }
    }

    public void dispose() {
        disposed = true;
        activeGeneration.incrementAndGet();
        connectionStateListener = null;
        topicListeners.clear();
        ScheduledFuture<?> future = reconnectFuture;
        reconnectFuture = null;
        if (future != null) {
            future.cancel(true);
        }
        IMqttAsyncClient client = mqttClient;
        mqttClient = null;
        connected.set(false);
        if (client != null) {
            try {
                if (client.isConnected()) {
                    client.disconnectForcibly(500, 500);
                }
            } catch (MqttException e) {
                logger.debug("Error disconnecting MQTT client on dispose: {}", e.getMessage());
            }
            closeQuietly(client);
        }
    }

    private void connectLocked() throws MqttException {
        disconnectClientLocked();
        long generation = activeGeneration.incrementAndGet();

        String defaultUri = (endpoint.startsWith("ws://") || endpoint.startsWith("wss://")) ? endpoint
                : "wss://" + endpoint + ":443/mqtt";
        String serverUri = CloudType.resolveLoopbackOverride("worxlandroid.mqttUri", defaultUri);
        String clientId = MqttEnvelopeCodec.buildClientId(cloudType, userId);
        String username = MqttEnvelopeCodec.buildAuthorizerUsername(accessToken);

        IMqttAsyncClient client = clientFactory.create(serverUri, clientId);
        client.setCallback(new MqttCallbackExtended() {
            @Override
            public void connectComplete(boolean reconnect, @Nullable String uri) {
                handleConnectComplete(generation, client);
            }

            @Override
            public void connectionLost(@Nullable Throwable cause) {
                handleConnectionLost(generation, cause);
            }

            @Override
            public void messageArrived(@Nullable String topic, @Nullable MqttMessage message) {
                if (topic != null && message != null) {
                    handleMessageArrived(generation, topic, message);
                }
            }

            @Override
            public void deliveryComplete(@Nullable IMqttDeliveryToken token) {
                // No-op
            }
        });

        MqttConnectOptions options = new MqttConnectOptions();
        options.setUserName(username);
        options.setCleanSession(false);
        options.setKeepAliveInterval(KEEP_ALIVE_SECONDS);
        options.setConnectionTimeout(CONNECT_TIMEOUT_SECONDS);
        options.setAutomaticReconnect(false);
        if (serverUri.startsWith("wss://")) {
            options.setSocketFactory(SSLSocketFactory.getDefault());
        }

        logger.debug("Connecting Positec MQTT client {} to {}", clientId, serverUri);
        try {
            client.connect(options).waitForCompletion(TimeUnit.SECONDS.toMillis(CONNECT_TIMEOUT_SECONDS));
            this.mqttClient = client;
            this.reconnectDelaySeconds = INITIAL_RECONNECT_DELAY_SECONDS;
            handleConnectComplete(generation, client);
        } catch (MqttException e) {
            closeQuietly(client);
            connected.set(false);
            notifyConnectionState(false);
            throw e;
        }
    }

    private void handleConnectComplete(long generation, IMqttAsyncClient client) {
        if (generation != activeGeneration.get() || disposed) {
            return;
        }
        boolean wasConnected = connected.getAndSet(true);
        synchronized (lifecycleLock) {
            for (String topic : topicListeners.keySet()) {
                subscribeTopicLocked(client, topic);
            }
        }
        if (!wasConnected) {
            logger.debug("Positec MQTT connected (generation={})", generation);
            notifyConnectionState(true);
        }
    }

    private void handleConnectionLost(long generation, @Nullable Throwable cause) {
        if (generation != activeGeneration.get() || disposed) {
            return;
        }
        logger.debug("Positec MQTT connection lost (generation={}): {}", generation,
                cause != null ? cause.getMessage() : "unknown");
        connected.set(false);
        notifyConnectionState(false);
        synchronized (lifecycleLock) {
            if (!disposed && generation == activeGeneration.get()) {
                scheduleReconnectLocked();
            }
        }
    }

    private void handleMessageArrived(long generation, String topic, MqttMessage message) {
        if (generation != activeGeneration.get() || disposed) {
            return;
        }
        String payload = new String(message.getPayload(), StandardCharsets.UTF_8);
        logger.trace("MQTT message on {}: {}", topic, payload);

        PendingResponse pending = this.pendingResponse;
        if (pending != null) {
            ResponseMetadata metadata = MqttEnvelopeCodec.extractResponseMetadata(payload);
            if (pending.matches(metadata)) {
                pending.latch.countDown();
            }
        }

        Consumer<String> listener = topicListeners.get(topic);
        if (listener != null) {
            try {
                listener.accept(payload);
            } catch (RuntimeException e) {
                logger.warn("Error dispatching MQTT message for topic {}: {}", topic, e.getMessage());
            }
        }
    }

    private void subscribeTopicLocked(IMqttAsyncClient client, String topic) {
        try {
            client.subscribe(topic, QOS);
            logger.debug("Subscribed to MQTT topic {}", topic);
        } catch (MqttException e) {
            logger.warn("Failed to subscribe to MQTT topic {}: {}", topic, e.getMessage());
        }
    }

    private void scheduleReconnectLocked() {
        if (disposed || reconnectFuture != null) {
            return;
        }
        long delay = reconnectDelaySeconds;
        reconnectDelaySeconds = Math.min(MAX_RECONNECT_DELAY_SECONDS, reconnectDelaySeconds * 2);
        logger.debug("Scheduling Positec MQTT reconnect in {}s", delay);
        reconnectFuture = scheduler.schedule(() -> {
            synchronized (lifecycleLock) {
                reconnectFuture = null;
                if (disposed || endpoint.isBlank() || userId.isBlank() || accessToken.isBlank()) {
                    return;
                }
                try {
                    connectLocked();
                } catch (MqttException e) {
                    logger.warn("Positec MQTT reconnect failed: {}", e.getMessage());
                    scheduleReconnectLocked();
                }
            }
        }, delay, TimeUnit.SECONDS);
    }

    private void cancelReconnectLocked() {
        ScheduledFuture<?> future = reconnectFuture;
        if (future != null) {
            future.cancel(false);
            reconnectFuture = null;
        }
    }

    private void disconnectClientLocked() {
        IMqttAsyncClient client = mqttClient;
        mqttClient = null;
        boolean wasConnected = connected.getAndSet(false);
        if (client != null) {
            try {
                if (client.isConnected()) {
                    client.disconnect(2000).waitForCompletion(2000);
                }
            } catch (MqttException e) {
                logger.debug("Error disconnecting MQTT client: {}", e.getMessage());
            }
            closeQuietly(client);
        }
        if (wasConnected) {
            notifyConnectionState(false);
        }
    }

    private void closeQuietly(IMqttAsyncClient client) {
        try {
            client.close();
        } catch (MqttException e) {
            logger.debug("Error closing MQTT client: {}", e.getMessage());
        }
    }

    private void notifyConnectionState(boolean isConnected) {
        Consumer<Boolean> listener = connectionStateListener;
        if (listener != null) {
            try {
                listener.accept(isConnected);
            } catch (RuntimeException e) {
                logger.warn("Error notifying MQTT connection state listener: {}", e.getMessage());
            }
        }
    }
}

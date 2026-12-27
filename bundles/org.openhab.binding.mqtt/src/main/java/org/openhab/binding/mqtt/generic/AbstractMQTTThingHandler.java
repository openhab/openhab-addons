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
package org.openhab.binding.mqtt.generic;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.mqtt.generic.ChannelState.PayloadCodec;
import org.openhab.binding.mqtt.generic.utils.FutureCollector;
import org.openhab.binding.mqtt.generic.values.OnOffValue;
import org.openhab.binding.mqtt.generic.values.Value;
import org.openhab.binding.mqtt.handler.AbstractBrokerHandler;
import org.openhab.core.io.transport.mqtt.MqttBrokerConnection;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ChannelGroupUID;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.binding.BaseThingHandler;
import org.openhab.core.thing.binding.generic.ChannelTransformation;
import org.openhab.core.types.Command;
import org.openhab.core.types.RefreshType;
import org.openhab.core.types.State;
import org.openhab.core.types.UnDefType;
import org.openhab.core.util.UIDUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Base class for MQTT thing handlers. If you are going to implement an MQTT convention, you probably
 * want to inherit from here.
 *
 * <p>
 * This base class will make sure you get a working {@link MqttBrokerConnection}, you will be informed
 * when to start your subscriptions ({@link #start(MqttBrokerConnection)}) and when to free your resources
 * because of a lost connection ({@link AbstractMQTTThingHandler#stop()}).
 *
 * <p>
 * If you inherit from this base class, you must use {@link ChannelState} to (a) keep a cached channel value,
 * (b) to link a MQTT topic value to a channel value ("MQTT state topic") and (c) to have a secondary MQTT topic
 * where any changes to the {@link ChannelState} are send to ("MQTT command topic").
 *
 * <p>
 * You are expected to keep your channel data structure organized in a way, to resolve a {@link ChannelUID} to
 * the corresponding {@link ChannelState} in {@link #getChannelState(ChannelUID)}.
 *
 * <p>
 * To inform the framework of changed values, received via MQTT, a {@link ChannelState} calls a listener callback.
 * While setting up your {@link ChannelState} you would set the callback to your thing handler,
 * because this base class implements {@link ChannelStateUpdateListener}.
 *
 * @author David Graeff - Initial contribution
 * @author Arne Seime - Detect pending availability, update status atomically and not in stop()
 */
@NonNullByDefault
public abstract class AbstractMQTTThingHandler extends BaseThingHandler
        implements ChannelStateUpdateListener, AvailabilityTracker {
    private final Logger logger = LoggerFactory.getLogger(AbstractMQTTThingHandler.class);
    // Timeout for the entire tree parsing and subscription
    private final int subscribeTimeout;

    protected @Nullable MqttBrokerConnection connection;

    private AtomicBoolean messageReceived = new AtomicBoolean(false);
    private Map<String, @Nullable ChannelState> availabilityStates = new ConcurrentHashMap<>();
    // Incremented by stop(). Subscriptions of an earlier start may complete after stop(), and must not update the
    // status then. Guarded by this.
    private int startGeneration;
    // Held while a start subscribes and while stop() cleans up, so that a start cannot subscribe after a concurrent
    // stop() removed the subscriptions. Not taken by message callbacks: subscribing may deliver retained messages on
    // the calling thread while the broker connection holds its own lock, and those callbacks synchronize on this.
    private final Object startLock = new Object();
    // The startGeneration whose start subscribed, so that a start abandoned because of a stop knows whether another
    // start has taken over. Guarded by this.
    private int subscribedGeneration = -1;
    // Set by dispose(), so that an abandoned start does not start the thing again. Guarded by startLock.
    private boolean disposed;
    // Whether the availability was pending when the status was last calculated. Guarded by this.
    private boolean availabilityPending;
    private AvailabilityMode availabilityMode = AvailabilityMode.ALL;

    public AbstractMQTTThingHandler(Thing thing, int subscribeTimeout) {
        super(thing);
        this.subscribeTimeout = subscribeTimeout;
    }

    /**
     * Return the channel state for the given channelUID.
     *
     * @param channelUID The channelUID
     * @return A channel state. May be null.
     */
    public abstract @Nullable ChannelState getChannelState(ChannelUID channelUID);

    /**
     * Start the topic discovery and subscribe to all channel state topics on all {@link ChannelState}s.
     * Put the thing ONLINE on success otherwise complete the returned future exceptionally.
     *
     * @param connection A started broker connection
     * @return A future that completes normal on success and exceptionally on any errors.
     */
    protected CompletableFuture<@Nullable Void> start(MqttBrokerConnection connection) {
        return availabilityStates.values().stream().map(cChannel -> {
            final CompletableFuture<@Nullable Void> fut = cChannel == null ? CompletableFuture.completedFuture(null)
                    : cChannel.start(connection, scheduler, 0);
            return fut;
        }).collect(FutureCollector.allOf());
    }

    /**
     * Starts the thing after the bridge went online; by default {@link #start(MqttBrokerConnection)}.
     *
     * @param connection A started broker connection
     * @param generation identifies this start: a derived class that updates the status when the subscriptions
     *            complete passes it to {@link #calculateAndUpdateThingStatusIfStarted(int)}, so a start that
     *            {@link #stop()} invalidated in the meantime does not update the status
     * @return A future that completes normal on success and exceptionally on any errors.
     */
    protected CompletableFuture<@Nullable Void> start(MqttBrokerConnection connection, int generation) {
        return start(connection);
    }

    /**
     * Called when the MQTT connection disappeared.
     * You should clean up all resources that depend on a working connection.
     */
    protected void stop() {
        synchronized (this) {
            startGeneration++;
        }
        clearAllAvailabilityTopics();
        // Callers set the thing status themselves, e.g. BRIDGE_OFFLINE, or the handler is being disposed. Recalculating
        // the status here would report the thing ONLINE again, as no availability topics are left.
        messageReceived.set(false);
    }

    @Override
    public void handleCommand(ChannelUID channelUID, Command command) {
        if (connection == null) {
            return;
        }

        final @Nullable ChannelState data = getChannelState(channelUID);

        if (data == null) {
            logger.warn("Channel {} not supported!", channelUID);
            return;
        }

        if (command instanceof RefreshType) {
            State state = data.getCache().getChannelState();
            if (state instanceof UnDefType) {
                logger.debug("Channel {} received REFRESH but no value cached, ignoring", channelUID);
            } else {
                updateState(channelUID, state);
            }
            return;
        }

        if (data.isReadOnly()) {
            logger.trace("Channel {} is a read-only channel, ignoring command {}", channelUID, command);
            return;
        }

        final CompletableFuture<Boolean> future = data.publishValue(command);
        future.handle((v, ex) -> {
            if (ex != null) {
                updateStatus(ThingStatusDetail.COMMUNICATION_ERROR, ex.getLocalizedMessage());
                logger.debug("Failed publishing value {} to topic {}: {}", command, data.getCommandTopic(),
                        ex.getMessage());
            } else {
                logger.debug("Successfully published value {} to topic {}", command, data.getCommandTopic());
            }
            return null;
        });
    }

    /**
     * Starts or stops the thing according to the bridge's current status.
     * <p>
     * The framework delivers bridge status changes on a thread pool, so calls may overlap and arrive out of order. A
     * call whose status is no longer the bridge's current one is therefore ignored: the call for the current status
     * follows or already ran. Starting and stopping hold {@link #startLock}, so that the thing ends up matching the
     * bridge.
     */
    @Override
    public void bridgeStatusChanged(ThingStatusInfo bridgeStatusInfo) {
        synchronized (startLock) {
            ThingStatus bridgeStatus = getBridgeStatus().getStatus();
            if (bridgeStatusInfo.getStatus() != bridgeStatus) {
                logger.debug("Ignoring the outdated bridge status {} of {}, it is {} now", bridgeStatusInfo.getStatus(),
                        thing.getUID(), bridgeStatus);
                return;
            }
            if (bridgeStatus != ThingStatus.ONLINE) {
                // stop() first, so that a start that completes in the meantime cannot overwrite the status set here
                stop();
                if (bridgeStatus == ThingStatus.OFFLINE) {
                    updateStatus(ThingStatusDetail.BRIDGE_OFFLINE);
                    connection = null;
                } else {
                    updateStatus(ThingStatusDetail.COMMUNICATION_ERROR);
                }
                return;
            }
        }

        // the bridge may go offline while this call waits for the connection, which stops the thing again
        int generation = getStartGeneration();

        AbstractBrokerHandler h = getBridgeHandler();
        if (h == null) {
            resetMessageReceived();
            logger.warn("Bridge handler not found!");
            return;
        }

        final MqttBrokerConnection connection;
        try {
            connection = h.getConnectionAsync().get(500, TimeUnit.MILLISECONDS);
        } catch (InterruptedException | ExecutionException | TimeoutException ignored) {
            synchronized (this) {
                if (generation == startGeneration) {
                    resetMessageReceived();
                    updateStatus(ThingStatus.UNKNOWN, "Bridge handler has no valid broker connection!");
                }
            }
            return;
        }
        // Start up (subscribe to MQTT topics). Limit with a timeout and catch exceptions.
        // We do not set the thing to ONLINE here in the AbstractBase, that is the responsibility of a derived
        // class.
        final @Nullable CompletableFuture<@Nullable Void> started;
        synchronized (startLock) {
            if (disposed || getBridgeStatus().getStatus() != ThingStatus.ONLINE) {
                // the call for the bridge's current status stops the thing
                return;
            }
            final boolean restart;
            synchronized (this) {
                restart = generation != startGeneration;
                if (restart) {
                    // The thing was stopped while this call waited for the connection, which may be outdated now.
                    // The bridge is online again: start once more, unless the call for that did already.
                    if (subscribedGeneration == startGeneration) {
                        return;
                    }
                } else {
                    this.connection = connection;
                    subscribedGeneration = generation;
                }
            }
            if (restart) {
                logger.debug("Restarting {}, as it was stopped while waiting for the broker connection",
                        thing.getUID());
                started = null;
            } else {
                started = start(connection, generation);
            }
        }
        if (started == null) {
            bridgeStatusChanged(getBridgeStatus());
            return;
        }
        try {
            started.get(subscribeTimeout, TimeUnit.MILLISECONDS);
        } catch (InterruptedException | ExecutionException | TimeoutException ignored) {
            synchronized (this) {
                // the subscriptions may fail after the bridge went offline, which set its own status
                if (generation == startGeneration) {
                    updateStatus(ThingStatusDetail.COMMUNICATION_ERROR, "Did not receive all required topics");
                }
            }
        }
    }

    /**
     * Return the bride handler. The bridge is from the "MQTT" bundle.
     */
    public @Nullable AbstractBrokerHandler getBridgeHandler() {
        Bridge bridge = getBridge();
        if (bridge == null) {
            return null;
        }
        return (AbstractBrokerHandler) bridge.getHandler();
    }

    /**
     * Return the bridge status.
     */
    public ThingStatusInfo getBridgeStatus() {
        Bridge b = getBridge();
        if (b != null) {
            return b.getStatusInfo();
        } else {
            return new ThingStatusInfo(ThingStatus.OFFLINE, ThingStatusDetail.BRIDGE_OFFLINE, null);
        }
    }

    @Override
    public void initialize() {
        synchronized (startLock) {
            disposed = false;
        }
        bridgeStatusChanged(getBridgeStatus());
    }

    @Override
    public void handleRemoval() {
        synchronized (startLock) {
            stop();
        }
        super.handleRemoval();
    }

    @Override
    public void dispose() {
        synchronized (startLock) {
            disposed = true;
            stop();
        }
        try {
            unsubscribeAll().get(500, TimeUnit.MILLISECONDS);
        } catch (InterruptedException | ExecutionException | TimeoutException e) {
            logger.warn("unsubscription on disposal failed for {}: ", thing.getUID(), e);
        }
        connection = null;
        super.dispose();
    }

    /**
     * this method must unsubscribe all topics used by this thing handler
     *
     * @return
     */
    public abstract CompletableFuture<Void> unsubscribeAll();

    @Override
    public void updateChannelState(ChannelUID channelUID, State value) {
        if (messageReceived.compareAndSet(false, true)) {
            calculateAndUpdateThingStatus(true);
        }
        super.updateState(channelUID, value);
    }

    @Override
    public void triggerChannel(ChannelUID channelUID, String event) {
        if (messageReceived.compareAndSet(false, true)) {
            calculateAndUpdateThingStatus(true);
        }
        super.triggerChannel(channelUID, event);
    }

    @Override
    public void postChannelCommand(ChannelUID channelUID, Command command) {
        postCommand(channelUID, command);
    }

    public @Nullable MqttBrokerConnection getConnection() {
        return connection;
    }

    /**
     * This is for tests only to inject a broker connection.
     *
     * @param connection MQTT Broker connection
     */
    public void setConnection(MqttBrokerConnection connection) {
        this.connection = connection;
    }

    @Override
    public void setAvailabilityMode(AvailabilityMode mode) {
        this.availabilityMode = mode;
    }

    @Override
    public void addAvailabilityTopic(String availability_topic, String payload_available,
            String payload_not_available) {
        addAvailabilityTopic(availability_topic, payload_available, payload_not_available, null);
    }

    @Override
    public void addAvailabilityTopic(String availability_topic, String payload_available, String payload_not_available,
            @Nullable ChannelTransformation transformation) {
        addAvailabilityTopic(availability_topic, payload_available, payload_not_available, transformation, null);
    }

    @Override
    public void addAvailabilityTopic(String availabilityTopic, String payloadAvailable, String payloadNotAvailable,
            @Nullable ChannelTransformation transformation, @Nullable PayloadCodec payloadCodec) {
        // Subscribe only after the topic was added: if another thing already subscribed to it, the broker connection
        // delivers the retained availability on this thread, and the status must take it into account then.
        @Nullable
        ChannelState[] added = new @Nullable ChannelState[1];
        availabilityStates.computeIfAbsent(availabilityTopic, topic -> {
            Value value = new OnOffValue(payloadAvailable, payloadNotAvailable);
            ChannelGroupUID groupUID = new ChannelGroupUID(getThing().getUID(), "availability");
            ChannelUID channelUID = new ChannelUID(groupUID, UIDUtils.encode(topic));
            ChannelState state = new ChannelState(ChannelConfigBuilder.create().withStateTopic(topic).build(),
                    channelUID, value, new ChannelStateUpdateListener() {
                        @Override
                        public void updateChannelState(ChannelUID channelUID, State value) {
                            boolean online = value.equals(OnOffType.ON);
                            calculateAndUpdateThingStatus(online);
                        }

                        @Override
                        public void triggerChannel(ChannelUID channelUID, String eventPayload) {
                        }

                        @Override
                        public void postChannelCommand(ChannelUID channelUID, Command value) {
                        }
                    }, transformation, null, payloadCodec);
            added[0] = state;
            return state;
        });
        ChannelState state = added[0];
        MqttBrokerConnection connection = getConnection();
        if (state != null && connection != null) {
            state.start(connection, scheduler, 0);
            // the topic may have been removed meanwhile, which stopped a subscription that had not been started yet
            if (!state.equals(availabilityStates.get(availabilityTopic))) {
                state.stop();
            }
        }
    }

    @Override
    public void removeAvailabilityTopic(String availabilityTopic) {
        availabilityStates.computeIfPresent(availabilityTopic, (topic, state) -> {
            if (connection != null && state != null) {
                state.stop();
            }
            return null;
        });
    }

    @Override
    public void clearAllAvailabilityTopics() {
        Set<String> topics = new HashSet<>(availabilityStates.keySet());
        topics.forEach(this::removeAvailabilityTopic);
    }

    @Override
    public void resetMessageReceived() {
        if (messageReceived.compareAndSet(true, false)) {
            calculateAndUpdateThingStatus(false);
        }
    }

    protected void calculateAndUpdateThingStatus(boolean lastValue) {
        // Availability messages, channel messages and subscription completions arrive on different threads. Calculating
        // and updating the status atomically keeps a calculation based on older values from overwriting a newer one.
        synchronized (this) {
            // the availability values change on the MQTT threads, so derive everything from one reading of them
            List<@Nullable OnOffType> values = availabilityStates.values().stream()
                    .map(AbstractMQTTThingHandler::availability).toList();
            final Optional<Boolean> availabilityTopicsSeen;

            if (values.isEmpty()) {
                availabilityTopicsSeen = Optional.empty();
            } else {
                availabilityTopicsSeen = switch (availabilityMode) {
                    case ALL -> Optional.of(values.stream().allMatch(v -> v == OnOffType.ON));
                    case ANY -> Optional.of(values.stream().anyMatch(v -> v == OnOffType.ON));
                    case LATEST -> Optional.of(lastValue);
                };
            }
            boolean anyPending = values.contains(null);
            availabilityPending = switch (availabilityMode) {
                case ALL -> anyPending && !values.contains(OnOffType.OFF);
                case ANY -> anyPending && !values.contains(OnOffType.ON);
                case LATEST -> !values.isEmpty() && values.stream().allMatch(Objects::isNull);
            };
            updateThingStatus(messageReceived.get(), availabilityTopicsSeen);
        }
    }

    /**
     * Calculates and updates the thing status when subscriptions complete, unless {@link #stop()} was called after
     * {@link #getStartGeneration()} returned the given generation.
     *
     * @param generation the result of {@link #getStartGeneration()} when the subscriptions were started
     */
    protected void calculateAndUpdateThingStatusIfStarted(int generation) {
        synchronized (this) {
            if (generation != startGeneration) {
                logger.debug("Ignoring completed subscriptions of {}, as it was stopped since", thing.getUID());
                return;
            }
            calculateAndUpdateThingStatus(false);
        }
    }

    /**
     * @return identifies the current start, see {@link #calculateAndUpdateThingStatusIfStarted(int)}
     */
    protected synchronized int getStartGeneration() {
        return startGeneration;
    }

    /**
     * Whether the availability could not be determined yet when the status was calculated, because an availability
     * topic that decides it had not received a value since it was subscribed. Retained availability messages are
     * delivered some time after the subscription, so a thing should not be reported offline in the meantime.
     * <p>
     * It is meant to be called from {@link #updateThingStatus(boolean, Optional)}, so that it matches the
     * availability passed to it.
     *
     * In {@link AvailabilityMode#LATEST} mode, the availability is pending until any availability topic received a
     * value.
     *
     * @return {@code true} if the availability is not known yet
     */
    protected synchronized boolean isAvailabilityPending() {
        return availabilityPending;
    }

    /**
     * @return the availability received on the topic, or {@code null} if no value has been received yet
     */
    private static @Nullable OnOffType availability(@Nullable ChannelState state) {
        return state != null ? state.getCache().getChannelState().as(OnOffType.class) : null;
    }

    protected abstract void updateThingStatus(boolean messageReceived, Optional<Boolean> availabilityTopicsSeen);
}

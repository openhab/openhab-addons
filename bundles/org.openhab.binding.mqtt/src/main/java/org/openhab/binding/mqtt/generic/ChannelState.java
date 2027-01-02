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
package org.openhab.binding.mqtt.generic;

import java.nio.charset.StandardCharsets;
import java.util.IllegalFormatException;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.mqtt.generic.values.RollershutterValue;
import org.openhab.binding.mqtt.generic.values.TextValue;
import org.openhab.binding.mqtt.generic.values.Value;
import org.openhab.core.io.transport.mqtt.MqttBrokerConnection;
import org.openhab.core.io.transport.mqtt.MqttMessageSubscriber;
import org.openhab.core.library.CoreItemFactory;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.types.StopMoveType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.library.types.UpDownType;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.binding.generic.ChannelTransformation;
import org.openhab.core.types.Command;
import org.openhab.core.types.State;
import org.openhab.core.types.Type;
import org.openhab.core.types.TypeParser;
import org.openhab.core.types.UnDefType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * This object consists of a {@link Value}, which is updated on the respective MQTT topic change.
 * Updates to the value are propagated via the {@link ChannelStateUpdateListener}.
 *
 * @author David Graeff - Initial contribution
 * @author Cody Cutrer - MQTT payload codecs
 * @author Cody Cutrer - Isolate MQTT subscription callbacks across restarts
 */
@NonNullByDefault
public class ChannelState implements MqttMessageSubscriber {
    private final Logger logger = LoggerFactory.getLogger(ChannelState.class);

    /**
     * Converts between MQTT bytes and channel text. A null result discards an invalid payload.
     */
    public interface PayloadCodec {
        @Nullable
        String decode(byte[] payload);

        byte @Nullable [] encode(String payload);
    }

    // Immutable channel configuration
    protected final boolean readOnly;
    protected final ChannelConfig config;
    private final @Nullable PayloadCodec payloadCodec;

    /** Channel value **/
    protected final Value cachedValue;

    // Runtime variables
    protected ChannelUID channelUID;
    private volatile @Nullable MqttBrokerConnection connection;
    private @Nullable MqttBrokerConnection subscriptionConnection;
    protected final ChannelTransformation incomingTransformation;
    protected final ChannelTransformation outgoingTransformation;
    private @Nullable ChannelStateUpdateListener channelStateUpdateListener;
    protected volatile boolean hasSubscribed = false;
    private volatile CompletableFuture<@Nullable Void> future = CompletableFuture.completedFuture(null);
    private final Object futureLock = new Object();

    /**
     * Creates a new channel state.
     *
     * @param config The channel configuration
     * @param channelUID The channelUID is used for the {@link ChannelStateUpdateListener} to notify about value changes
     * @param cachedValue MQTT only notifies us once about a value, during the subscribe. The channel state therefore
     *            needs a cache for the current value.
     * @param channelStateUpdateListener A channel state update listener
     */
    public ChannelState(ChannelConfig config, ChannelUID channelUID, Value cachedValue,
            @Nullable ChannelStateUpdateListener channelStateUpdateListener) {
        this(config, channelUID, cachedValue, channelStateUpdateListener,
                new ChannelTransformation(config.transformationPattern),
                new ChannelTransformation(config.transformationPatternOut));
    }

    /**
     * Creates a new channel state.
     *
     * @param config The channel configuration
     * @param channelUID The channelUID is used for the {@link ChannelStateUpdateListener} to notify about value changes
     * @param cachedValue MQTT only notifies us once about a value, during the subscribe. The channel state therefore
     *            needs a cache for the current value.
     * @param channelStateUpdateListener A channel state update listener
     * @param incomingTransformation A transformation to apply to incoming values
     * @param outgoingTransformation A transformation to apply to outgoing values
     */
    public ChannelState(ChannelConfig config, ChannelUID channelUID, Value cachedValue,
            @Nullable ChannelStateUpdateListener channelStateUpdateListener,
            @Nullable ChannelTransformation incomingTransformation,
            @Nullable ChannelTransformation outgoingTransformation) {
        this(config, channelUID, cachedValue, channelStateUpdateListener, incomingTransformation,
                outgoingTransformation, null);
    }

    public ChannelState(ChannelConfig config, ChannelUID channelUID, Value cachedValue,
            @Nullable ChannelStateUpdateListener channelStateUpdateListener,
            @Nullable ChannelTransformation incomingTransformation,
            @Nullable ChannelTransformation outgoingTransformation, @Nullable PayloadCodec payloadCodec) {
        this.config = config;
        this.payloadCodec = payloadCodec;
        this.channelStateUpdateListener = channelStateUpdateListener;
        this.channelUID = channelUID;
        this.cachedValue = cachedValue;
        this.readOnly = config.commandTopic.isBlank() || CoreItemFactory.CONTACT.equals(cachedValue.getItemType());
        this.incomingTransformation = incomingTransformation == null ? new ChannelTransformation((String) null)
                : incomingTransformation;
        this.outgoingTransformation = outgoingTransformation == null ? new ChannelTransformation((String) null)
                : outgoingTransformation;
    }

    public boolean isReadOnly() {
        return this.readOnly;
    }

    /**
     * Returns the cached value state object of this message subscriber.
     * <p>
     * MQTT only notifies us once about a value, during the subscribe.
     * The channel state therefore needs a cache for the current value.
     * If MQTT has not yet published a value, the cache might still be in UNDEF state.
     * </p>
     */
    public Value getCache() {
        return cachedValue;
    }

    /**
     * Return the channelUID
     */
    public ChannelUID channelUID() {
        return channelUID;
    }

    // If the UID of the channel changed after it was initially created
    public void setChannelUID(ChannelUID channelUID) {
        this.channelUID = channelUID;
    }

    /**
     * Incoming message from the MqttBrokerConnection
     *
     * @param topic The topic. Is the same as the field stateTopic.
     * @param payload The byte payload. Text uses the channel codec or UTF-8 by default. Binary data passes through.
     */
    @Override
    public void processMessage(String topic, byte[] payload) {
        var started = future;
        final ChannelStateUpdateListener channelStateUpdateListener = this.channelStateUpdateListener;
        if (channelStateUpdateListener == null) {
            logger.warn("MQTT message received for topic {}, but MessageSubscriber object hasn't been started!", topic);
            return;
        }

        if (cachedValue.isBinary()) {
            cachedValue.update(payload);
            channelStateUpdateListener.updateChannelState(channelUID, cachedValue.getChannelState());
            started.complete(null);
            return;
        }

        // String value: Apply transformations
        PayloadCodec codec = payloadCodec;
        String strValue = codec == null ? new String(payload, StandardCharsets.UTF_8) : codec.decode(payload);
        if (strValue == null) {
            logger.debug("Cannot decode MQTT payload on topic {}", topic);
            started.complete(null);
            return;
        }
        if (incomingTransformation.isPresent()) {
            Optional<String> transformedValue = incomingTransformation.apply(strValue);
            if (transformedValue.isEmpty()) {
                logger.debug("Transformation '{}' returned null on '{}', discarding message", strValue,
                        incomingTransformation);
                started.complete(null);
                return;
            }
            strValue = transformedValue.get();
        }

        // Is trigger?: Special handling
        if (config.trigger) {
            Type parsedType;
            try {
                parsedType = cachedValue.parseMessage(new StringType(strValue));
            } catch (IllegalArgumentException e) {
                // invalid value for this trigger; ignore
                started.complete(null);
                return;
            }
            if (Objects.nonNull(parsedType) && !(parsedType instanceof UnDefType)
                    && !(parsedType instanceof IgnoreType)) {
                channelStateUpdateListener.triggerChannel(channelUID, strValue);
            }
            started.complete(null);
            return;
        }

        Command command = TypeParser.parseCommand(cachedValue.getSupportedCommandTypes(), strValue);
        if (command == null) {
            logger.warn("Incoming payload '{}' on '{}' not supported by type '{}'", strValue, topic,
                    cachedValue.getClass().getSimpleName());
            started.complete(null);
            return;
        }

        Type parsedType;
        // Map the string to a command, update the cached value and post the command to the framework
        try {
            parsedType = cachedValue.parseMessage(command);
        } catch (IllegalArgumentException | IllegalStateException e) {
            logger.warn("Command '{}' from channel '{}' not supported by type '{}': {}", strValue, channelUID,
                    cachedValue.getClass().getSimpleName(), e.getMessage());
            started.complete(null);
            return;
        }

        if (parsedType instanceof IgnoreType) {
            // sentinel to ignore this message
            started.complete(null);
            return;
        } else if (parsedType instanceof State parsedState) {
            cachedValue.update(parsedState);
        } else {
            // things that are only Commands _must_ be posted as a command (like STOP)
            channelStateUpdateListener.postChannelCommand(channelUID, (Command) parsedType);
            started.complete(null);
            return;
        }

        State newState = cachedValue.getChannelState();
        // If the user explicitly wants a command sent, not an update, do that. But
        // we have to check that the state is even possible to send as a command
        // (i.e. not UNDEF)
        if (config.postCommand && !CoreItemFactory.CONTACT.equals(cachedValue.getItemType())
                && newState instanceof Command newCommand) {
            channelStateUpdateListener.postChannelCommand(channelUID, newCommand);
        } else {
            channelStateUpdateListener.updateChannelState(channelUID, newState);
        }
        started.complete(null);
    }

    /**
     * Returns the state topic. Might be an empty string if this is a stateless channel (TRIGGER kind channel).
     */
    public String getStateTopic() {
        return config.stateTopic;
    }

    /**
     * Return the command topic. Might be an empty string, if this is a read-only channel.
     */
    public String getCommandTopic() {
        return config.commandTopic;
    }

    /**
     * Returns the channelType ID which also happens to be an item-type
     */
    public String getItemType() {
        return cachedValue.getItemType();
    }

    /**
     * Returns true if this is a stateful channel.
     */
    public boolean isStateful() {
        return config.retained;
    }

    /**
     * Removes the subscription to the state topic and resets the channelStateUpdateListener.
     *
     * @return A future that completes after cleanup, or exceptionally if unsubscribing fails.
     */
    public CompletableFuture<@Nullable Void> stop() {
        MqttBrokerConnection subscribed;
        CompletableFuture<@Nullable Void> pending;
        synchronized (futureLock) {
            subscribed = subscriptionConnection != null ? subscriptionConnection : connection;
            pending = future;
        }
        if (subscribed != null && !config.stateTopic.isBlank()) {
            return subscribed.unsubscribe(config.stateTopic, this).thenRun(() -> internalStop(pending));
        }
        internalStop(pending);
        return CompletableFuture.completedFuture(null);
    }

    private void internalStop(CompletableFuture<@Nullable Void> pending) {
        synchronized (futureLock) {
            if (!pending.equals(future)) {
                return;
            }
            connection = null;
            subscriptionConnection = null;
            channelStateUpdateListener = null;
            hasSubscribed = false;
            cachedValue.resetState();
        }
        pending.complete(null);
    }

    /**
     * Subscribes to the state topic on the given connection and informs about updates on the given listener.
     *
     * @param connection A broker connection
     * @param scheduler A scheduler to realize the timeout
     * @param timeout A timeout in milliseconds. Can be 0 to disable the timeout and let the future return earlier.
     * @return A future that completes on the first message, subscription acknowledgement with no wait requested,
     *         timeout or successful stop. A channel without a state topic completes immediately.
     */
    public CompletableFuture<@Nullable Void> start(MqttBrokerConnection connection, ScheduledExecutorService scheduler,
            int timeout) {
        CompletableFuture<@Nullable Void> started;
        synchronized (futureLock) {
            if ((hasSubscribed || !future.isDone()) && connection.equals(subscriptionConnection)) {
                return future;
            }
            hasSubscribed = false;

            this.connection = connection;

            if (config.stateTopic.isBlank()) {
                return CompletableFuture.completedFuture(null);
            }

            subscriptionConnection = connection;
            started = new CompletableFuture<>();
            this.future = started;
        }
        connection.subscribe(config.stateTopic, this).thenRun(() -> {
            synchronized (futureLock) {
                // A retained message can finish startup before the acknowledgement arrives.
                if (subscriptionConnection == null || !started.equals(future)) {
                    return;
                }
                hasSubscribed = true;
            }
            logger.debug("Subscribed channel {} to topic: {}", this.channelUID, config.stateTopic);
            if (timeout > 0 && !started.isDone()) {
                ScheduledFuture<?> timer = scheduler.schedule(() -> started.complete(null), timeout,
                        TimeUnit.MILLISECONDS);
                started.whenComplete((v, error) -> timer.cancel(false));
            } else {
                started.complete(null);
            }
        }).exceptionally(error -> {
            started.completeExceptionally(error);
            return null;
        });
        return started;
    }

    /**
     * Return true if this channel has subscribed to its MQTT topics.
     * You need to call {@link #start(MqttBrokerConnection, ScheduledExecutorService, int)} and
     * have a stateTopic set, to subscribe this channel.
     */
    public boolean hasSubscribed() {
        return this.hasSubscribed;
    }

    /**
     * Publishes a value on MQTT. A command topic needs to be set in the configuration.
     *
     * @param command The command to send
     * @return A future that completes with true if publishing worked, false if the channel is read-only or the value
     *         ignored the command, and exceptionally on failure.
     */
    public CompletableFuture<Boolean> publishValue(Command command) {
        final MqttBrokerConnection connection = this.connection;

        if (connection == null) {
            CompletableFuture<Boolean> f = new CompletableFuture<>();
            f.completeExceptionally(new IllegalStateException(
                    "The connection object has not been set. start() should have been called!"));
            return f;
        }

        if (readOnly) {
            logger.debug("Ignoring command {} for read-only channel {}", command, channelUID);
            return CompletableFuture.completedFuture(false);
        }

        Command mqttCommandValue = cachedValue.parseCommand(command);
        if (mqttCommandValue == null) {
            return CompletableFuture.completedFuture(false);
        }
        // UP/DOWN stay UpDownType only if an up/down command string is configured, otherwise they were
        // converted to a percentage (0/100) and belong on the regular command topic. Endpoint percentages
        // (0/100) are published as up/down strings if transformExtentsToString is set, so they count as well.
        final boolean upDownCommand = cachedValue instanceof RollershutterValue rollershutterValue
                ? rollershutterValue.isUpDownPublish(mqttCommandValue)
                : mqttCommandValue instanceof UpDownType;
        Value mqttFormatter = cachedValue;

        // Outgoing transformations
        if (outgoingTransformation.isPresent()) {
            Command cValue = mqttCommandValue;
            // Only pass numeric value for QuantityType.
            if (mqttCommandValue instanceof QuantityType<?> qtCommandValue) {
                cValue = new DecimalType(qtCommandValue.toBigDecimal());
            }
            String commandString = mqttFormatter.getMQTTpublishValue(cValue, "%s");
            Optional<String> transformedValue = outgoingTransformation.apply(commandString);
            if (transformedValue.isEmpty()) {
                logger.debug("Transformation '{}' returned null on '{}', discarding message", outgoingTransformation,
                        commandString);
                return CompletableFuture.completedFuture(false);
            }

            mqttFormatter = new TextValue();
            mqttCommandValue = new StringType(transformedValue.get());
        }

        String commandString;

        // Formatter: Applied before the channel state value is published to the MQTT broker.
        if (config.formatBeforePublish.length() > 0) {
            try {
                Command cValue = mqttCommandValue;
                // Only pass numeric value for QuantityType of format pattern is %s.
                if ((mqttCommandValue instanceof QuantityType<?> qtCommandValue)
                        && ("%s".equals(config.formatBeforePublish) || "%S".equals(config.formatBeforePublish))) {
                    cValue = new DecimalType(qtCommandValue.toBigDecimal());
                }
                commandString = mqttFormatter.getMQTTpublishValue(cValue, config.formatBeforePublish);
            } catch (IllegalFormatException e) {
                logger.debug("Format pattern incorrect for {}", channelUID, e);
                commandString = mqttFormatter.getMQTTpublishValue(mqttCommandValue, null);
            }
        } else {
            commandString = mqttFormatter.getMQTTpublishValue(mqttCommandValue, null);
        }

        int qos = (config.qos != null) ? config.qos : connection.getQos();

        String commandTopic;
        if (command.equals(StopMoveType.STOP) && !config.stopCommandTopic.isEmpty()) {
            commandTopic = config.stopCommandTopic;
        } else if (upDownCommand && !config.upDownCommandTopic.isEmpty()) {
            commandTopic = config.upDownCommandTopic;
        } else {
            commandTopic = config.commandTopic;
        }
        PayloadCodec codec = payloadCodec;
        byte[] payload = codec == null ? commandString.getBytes(StandardCharsets.UTF_8) : codec.encode(commandString);
        if (payload == null) {
            logger.debug("Cannot encode MQTT payload for topic {}", commandTopic);
            return CompletableFuture.completedFuture(false);
        }
        return connection.publish(commandTopic, payload, qos, config.retained);
    }

    /**
     * @return The channelStateUpdateListener
     */
    public @Nullable ChannelStateUpdateListener getChannelStateUpdateListener() {
        return channelStateUpdateListener;
    }

    /**
     * @param channelStateUpdateListener The channelStateUpdateListener to set
     */
    public void setChannelStateUpdateListener(ChannelStateUpdateListener channelStateUpdateListener) {
        this.channelStateUpdateListener = channelStateUpdateListener;
    }

    public @Nullable MqttBrokerConnection getConnection() {
        return connection;
    }

    /**
     * Sets the connection for commands before publishing an initial state. Only
     * {@link #start(MqttBrokerConnection, ScheduledExecutorService, int)} establishes a subscription.
     *
     * @param connection MQTT Broker connection
     */
    public void setConnection(MqttBrokerConnection connection) {
        this.connection = connection;
    }
}

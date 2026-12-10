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

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.IllegalFormatException;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * This object consists of a {@link Value}, which is updated on the respective MQTT topic change.
 * Updates to the value are propagated via the {@link ChannelStateUpdateListener}.
 *
 * @author David Graeff - Initial contribution
 */
@NonNullByDefault
public class ChannelState implements MqttMessageSubscriber {
    private final Logger logger = LoggerFactory.getLogger(ChannelState.class);

    // Immutable channel configuration
    protected final boolean readOnly;
    protected final ChannelConfig config;

    /** Channel value **/
    protected final Value cachedValue;

    // Runtime variables
    protected ChannelUID channelUID;
    private @Nullable MqttBrokerConnection connection;
    protected final ChannelTransformation incomingTransformation;
    protected final ChannelTransformation outgoingTransformation;
    private @Nullable ChannelStateUpdateListener channelStateUpdateListener;
    protected boolean hasSubscribed = false;
    private @Nullable ScheduledFuture<?> scheduledFuture;
    private CompletableFuture<@Nullable Void> future = CompletableFuture.completedFuture(null);
    private final Object futureLock = new Object();

    /**
     * How long the last message we published is remembered for recognizing its echo.
     */
    private static final long ECHO_WINDOW_NANOS = TimeUnit.SECONDS.toNanos(5);

    /**
     * A message we published ourselves, remembered to recognize its echo on a topic we are also subscribed to.
     */
    private record PublishedMessage(String topic, byte[] payload, long timeNanos) {
    }

    private volatile @Nullable PublishedMessage lastPublished;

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
        this.config = config;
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
     * @param payload The byte payload. Must be UTF8 encoded text or binary data.
     */
    @Override
    public void processMessage(String topic, byte[] payload) {
        final ChannelStateUpdateListener channelStateUpdateListener = this.channelStateUpdateListener;
        if (channelStateUpdateListener == null) {
            logger.warn("MQTT message received for topic {}, but MessageSubscriber object hasn't been started!", topic);
            return;
        }

        // A message that we published ourselves and that the broker delivers back to us (same topic used for
        // commands and state). It still updates the state, but must never be posted as a command again.
        final boolean ownMessage = consumeOwnMessage(topic, payload);

        if (cachedValue.isBinary()) {
            cachedValue.update(payload);
            channelStateUpdateListener.updateChannelState(channelUID, cachedValue.getChannelState());
            receivedOrTimeout();
            return;
        }

        // String value: Apply transformations
        String strValue = new String(payload, StandardCharsets.UTF_8);
        if (incomingTransformation.isPresent()) {
            Optional<String> transformedValue = incomingTransformation.apply(strValue);
            if (transformedValue.isEmpty()) {
                logger.debug("Transformation '{}' returned null on '{}', discarding message", strValue,
                        incomingTransformation);
                receivedOrTimeout();
                return;
            }
            strValue = transformedValue.get();
        }

        // Is trigger?: Special handling
        if (config.trigger) {
            try {
                cachedValue.parseMessage(new StringType(strValue));
            } catch (IllegalArgumentException e) {
                // invalid value for this trigger; ignore
                receivedOrTimeout();
                return;
            }
            channelStateUpdateListener.triggerChannel(channelUID, strValue);
            receivedOrTimeout();
            return;
        }

        Command command = TypeParser.parseCommand(cachedValue.getSupportedCommandTypes(), strValue);
        if (command == null) {
            logger.warn("Incoming payload '{}' on '{}' not supported by type '{}'", strValue, topic,
                    cachedValue.getClass().getSimpleName());
            receivedOrTimeout();
            return;
        }

        Type parsedType;
        // Map the string to a command, update the cached value and post the command to the framework
        try {
            parsedType = cachedValue.parseMessage(command);
        } catch (IllegalArgumentException | IllegalStateException e) {
            logger.warn("Command '{}' from channel '{}' not supported by type '{}': {}", strValue, channelUID,
                    cachedValue.getClass().getSimpleName(), e.getMessage());
            receivedOrTimeout();
            return;
        }

        if (parsedType instanceof IgnoreType) {
            // sentinel to ignore this message
            receivedOrTimeout();
            return;
        } else if (parsedType instanceof State parsedState) {
            cachedValue.update(parsedState);
        } else {
            // things that are only Commands _must_ be posted as a command (like STOP)
            if (ownMessage) {
                logger.debug("Not posting command '{}' received on '{}' of channel {}: it was sent by us", parsedType,
                        topic, channelUID);
                receivedOrTimeout();
                return;
            }
            channelStateUpdateListener.postChannelCommand(channelUID, (Command) parsedType);
            receivedOrTimeout();
            return;
        }

        State newState = cachedValue.getChannelState();
        // If the user explicitly wants a command sent, not an update, do that. But
        // we have to check that the state is even possible to send as a command
        // (i.e. not UNDEF)
        if (config.postCommand && !ownMessage && !CoreItemFactory.CONTACT.equals(cachedValue.getItemType())
                && newState instanceof Command newCommand) {
            channelStateUpdateListener.postChannelCommand(channelUID, newCommand);
        } else {
            channelStateUpdateListener.updateChannelState(channelUID, newState);
        }
        receivedOrTimeout();
    }

    /**
     * Checks whether an incoming message is the echo of the message we published last, and forgets it if so.
     * A message is only remembered for a short time, so that a later identical message from another client is not
     * mistaken for an echo if the broker did not deliver our own message back (e.g. MQTT 5 "no local").
     */
    private boolean consumeOwnMessage(String topic, byte[] payload) {
        final PublishedMessage published = lastPublished;
        if (published == null) {
            return false;
        }
        if (System.nanoTime() - published.timeNanos() > ECHO_WINDOW_NANOS) {
            lastPublished = null;
            return false;
        }
        if (published.topic().equals(topic) && Arrays.equals(published.payload(), payload)) {
            lastPublished = null;
            return true;
        }
        return false;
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
     * @return A future that completes with true if unsubscribing from the state topic succeeded.
     *         It completes with false if no connection is established and completes exceptionally otherwise.
     */
    public CompletableFuture<@Nullable Void> stop() {
        final MqttBrokerConnection connection = this.connection;
        if (connection != null && !config.stateTopic.isBlank()) {
            return connection.unsubscribe(config.stateTopic, this).thenRun(this::internalStop);
        } else {
            internalStop();
            return CompletableFuture.completedFuture(null);
        }
    }

    private void internalStop() {
        logger.debug("Unsubscribed channel {} from topic: {}", this.channelUID, config.stateTopic);
        this.connection = null;
        this.channelStateUpdateListener = null;
        hasSubscribed = false;
        cachedValue.resetState();
    }

    private void receivedOrTimeout() {
        final ScheduledFuture<?> scheduledFuture = this.scheduledFuture;
        if (scheduledFuture != null) { // Cancel timeout
            scheduledFuture.cancel(false);
            this.scheduledFuture = null;
        }
        future.complete(null);
    }

    private @Nullable Void subscribeFail(Throwable e) {
        final ScheduledFuture<?> scheduledFuture = this.scheduledFuture;
        if (scheduledFuture != null) { // Cancel timeout
            scheduledFuture.cancel(false);
            this.scheduledFuture = null;
        }
        future.completeExceptionally(e);
        return null;
    }

    /**
     * Subscribes to the state topic on the given connection and informs about updates on the given listener.
     *
     * @param connection A broker connection
     * @param scheduler A scheduler to realize the timeout
     * @param timeout A timeout in milliseconds. Can be 0 to disable the timeout and let the future return earlier.
     * @return A future that completes with true if the subscribing worked, with false if the stateTopic is not set
     *         and exceptionally otherwise.
     */
    public CompletableFuture<@Nullable Void> start(MqttBrokerConnection connection, ScheduledExecutorService scheduler,
            int timeout) {
        synchronized (futureLock) {
            // if the connection is still the same, the subscription is still present, otherwise we need to renew
            if ((hasSubscribed || !future.isDone()) && connection.equals(this.connection)) {
                return future;
            }
            hasSubscribed = false;

            this.connection = connection;

            if (config.stateTopic.isBlank()) {
                return CompletableFuture.completedFuture(null);
            }

            this.future = new CompletableFuture<>();
        }
        connection.subscribe(config.stateTopic, this).thenRun(() -> {
            hasSubscribed = true;
            logger.debug("Subscribed channel {} to topic: {}", this.channelUID, config.stateTopic);
            if (timeout > 0 && !future.isDone()) {
                this.scheduledFuture = scheduler.schedule(this::receivedOrTimeout, timeout, TimeUnit.MILLISECONDS);
            } else {
                receivedOrTimeout();
            }
        }).exceptionally(this::subscribeFail);
        return future;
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
     * @return A future that completes with true if the publishing worked and false if it is a readonly topic
     *         and exceptionally otherwise.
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
        // UP/DOWN stay UpDownType only if an up/down command string is configured, otherwise they were
        // converted to a percentage (0/100) and belong on the regular command topic.
        final boolean upDownCommand = mqttCommandValue instanceof UpDownType;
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
        final byte[] payload = commandString.getBytes(StandardCharsets.UTF_8);
        lastPublished = new PublishedMessage(commandTopic, payload, System.nanoTime());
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
     * This is for tests only to inject a broker connection. Use
     * {@link #start(MqttBrokerConnection, ScheduledExecutorService, int)} instead.
     *
     * @param connection MQTT Broker connection
     */
    public void setConnection(MqttBrokerConnection connection) {
        this.connection = connection;
    }
}

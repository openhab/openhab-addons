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
package org.openhab.binding.homeassistant.internal;

import java.util.HexFormat;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import java.util.function.Predicate;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.mqtt.generic.ChannelConfig;
import org.openhab.binding.mqtt.generic.ChannelState;
import org.openhab.binding.mqtt.generic.ChannelStateUpdateListener;
import org.openhab.binding.mqtt.generic.values.Value;
import org.openhab.core.io.transport.mqtt.MqttBrokerConnection;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.types.StopMoveType;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.binding.generic.ChannelTransformation;
import org.openhab.core.types.Command;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Supports Home Assistant command filtering, routing, and binary command templates.
 *
 * @author Anton Kharuzhy - Initial contribution
 * @author Cody Cutrer - Publish raw MQTT command bytes
 * @author Cody Cutrer - Publish byte payloads rendered during command conversion
 * @author Cody Cutrer - Route commands to component-specific publishers
 */
@NonNullByDefault
public class HomeAssistantChannelState extends ChannelState {
    private final Logger logger = LoggerFactory.getLogger(HomeAssistantChannelState.class);
    private final @Nullable Predicate<Command> commandFilter;
    private final boolean raw;
    private final @Nullable Function<Command, CompletableFuture<Boolean>> commandRouter;

    /**
     * Creates a new channel state.
     *
     * @param config The channel configuration
     * @param channelUID The channelUID is used for the {@link ChannelStateUpdateListener} to notify about value changes
     * @param cachedValue MQTT only notifies us once about a value, during the subscribe. The channel state therefore
     *            needs a cache for the current value.
     * @param channelStateUpdateListener A channel state update listener
     * @param commandFilter A filter for commands, on <code>true</code> command will be published, on
     *            <code>false</code> ignored. Can be <code>null</code> to publish all commands.
     * @param commandRouter routes commands to component-specific publishers
     * @param incomingTransformation template applied after decoding channel text
     * @param outgoingTransformation template applied before encoding channel text
     * @param payloadCodec encoding configured by the Home Assistant component
     */
    public HomeAssistantChannelState(ChannelConfig config, ChannelUID channelUID, Value cachedValue,
            @Nullable ChannelStateUpdateListener channelStateUpdateListener, @Nullable Predicate<Command> commandFilter,
            @Nullable Function<Command, CompletableFuture<Boolean>> commandRouter,
            @Nullable ChannelTransformation incomingTransformation,
            @Nullable ChannelTransformation outgoingTransformation, HomeAssistantPayloadCodec payloadCodec) {
        super(config, channelUID, cachedValue, channelStateUpdateListener, incomingTransformation,
                outgoingTransformation, payloadCodec);
        this.commandFilter = commandFilter;
        this.raw = payloadCodec.isRaw();
        this.commandRouter = commandRouter;
    }

    @Override
    public boolean isReadOnly() {
        return commandRouter == null && super.isReadOnly();
    }

    @Override
    public CompletableFuture<Boolean> publishValue(Command command) {
        Predicate<Command> commandFilter = this.commandFilter;
        if (commandFilter != null) {
            try {
                if (!commandFilter.test(command)) {
                    logger.trace("Channel {} updates are disabled by command filter, ignoring command {}", channelUID,
                            command);
                    return CompletableFuture.completedFuture(false);
                }
            } catch (IllegalArgumentException e) {
                CompletableFuture<Boolean> f = new CompletableFuture<>();
                f.completeExceptionally(e);
                return f;
            }
        }
        var router = commandRouter;
        if (router != null) {
            return router.apply(command);
        }
        if (!raw) {
            return super.publishValue(command);
        }
        if (!readOnly) {
            Command value;
            try {
                value = cachedValue.parseCommand(command);
            } catch (IllegalArgumentException e) {
                if (outgoingTransformation instanceof HomeAssistantChannelTransformation) {
                    throw e;
                }
                logger.debug("Ignoring unsupported command {} for raw MQTT channel {}", command, channelUID);
                return CompletableFuture.completedFuture(false);
            }
            if (value == null) {
                return CompletableFuture.completedFuture(false);
            }
            String topic = command == StopMoveType.STOP && !config.stopCommandTopic.isEmpty() ? config.stopCommandTopic
                    : getCommandTopic();
            if (value instanceof RenderedBytes bytes) {
                return publishRenderedBytes(topic, bytes.payload());
            }
            if (outgoingTransformation instanceof HomeAssistantChannelTransformation transformation) {
                if (value instanceof QuantityType<?> quantity) {
                    value = new DecimalType(quantity.toBigDecimal());
                }
                if (transformation
                        .transformChannelValue(cachedValue.getMQTTpublishValue(value, "%s")) instanceof byte[] bytes) {
                    return publishRenderedBytes(topic, bytes);
                }
            }
        }
        logger.debug("Ignoring command without a byte payload for raw MQTT channel {}", channelUID);
        return CompletableFuture.completedFuture(false);
    }

    public CompletableFuture<Boolean> publishRenderedBytes(byte[] payload) {
        return publishRenderedBytes(getCommandTopic(), payload);
    }

    private CompletableFuture<Boolean> publishRenderedBytes(String topic, byte[] payload) {
        MqttBrokerConnection connection = getConnection();
        if (connection == null || readOnly) {
            return CompletableFuture.completedFuture(false);
        }
        Integer configuredQos = config.qos;
        int qos = configuredQos != null ? configuredQos : connection.getQos();
        return connection.publish(topic, payload, qos, config.retained);
    }

    /** A byte payload rendered during command conversion, before the channel publishes it. */
    public record RenderedBytes(byte[] payload) implements Command {
        @Override
        public String format(String pattern) {
            return pattern.formatted(toFullString());
        }

        @Override
        public String toFullString() {
            return HexFormat.of().formatHex(payload);
        }
    }
}

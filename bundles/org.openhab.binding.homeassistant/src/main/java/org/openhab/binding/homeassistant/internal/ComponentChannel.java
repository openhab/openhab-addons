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

import java.net.URI;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ScheduledExecutorService;
import java.util.function.Function;
import java.util.function.Predicate;

import javax.measure.Unit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.homeassistant.internal.component.AbstractComponent;
import org.openhab.binding.mqtt.generic.ChannelConfig;
import org.openhab.binding.mqtt.generic.ChannelConfigBuilder;
import org.openhab.binding.mqtt.generic.ChannelStateUpdateListener;
import org.openhab.binding.mqtt.generic.values.Value;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.io.transport.mqtt.MqttBrokerConnection;
import org.openhab.core.thing.Channel;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.binding.builder.ChannelBuilder;
import org.openhab.core.thing.binding.generic.ChannelTransformation;
import org.openhab.core.thing.type.AutoUpdatePolicy;
import org.openhab.core.thing.type.ChannelDefinition;
import org.openhab.core.thing.type.ChannelDefinitionBuilder;
import org.openhab.core.thing.type.ChannelKind;
import org.openhab.core.thing.type.ChannelType;
import org.openhab.core.thing.type.ChannelTypeBuilder;
import org.openhab.core.thing.type.ChannelTypeUID;
import org.openhab.core.types.Command;
import org.openhab.core.types.CommandDescription;
import org.openhab.core.types.State;
import org.openhab.core.types.StateDescription;
import org.openhab.core.util.UIDUtils;

/**
 * An {@link AbstractComponent}s derived class consists of one or multiple channels.
 * Each component channel consists of the determined channel type, channel type UID and the
 * channel description itself as well as the the channels state.
 *
 * After the discovery process has completed and the tree of components and component channels
 * have been built up, the channel types are registered to a custom channel type provider
 * before adding the channel descriptions to the Thing themselves.
 * <br>
 * <br>
 * An object of this class creates the required {@link ChannelType} and {@link ChannelTypeUID} as well
 * as keeps the {@link HomeAssistantChannelState} and {@link Channel} in one place.
 *
 * @author David Graeff - Initial contribution
 * @author Cody Cutrer - Dynamic numeric channel types with unit hints
 * @author Cody Cutrer - Support variables in state templates
 * @author Cody Cutrer - Initialize channel state on startup
 * @author Cody Cutrer - Support channels that route commands
 */
@NonNullByDefault
public class ComponentChannel {
    private final HomeAssistantChannelState channelState;
    private Channel channel;
    private final @Nullable ChannelType channelType;
    private final @Nullable StateDescription stateDescription;
    private final @Nullable CommandDescription commandDescription;
    private final ChannelStateUpdateListener channelStateUpdateListener;
    private final @Nullable State initialState;
    private volatile @Nullable CompletableFuture<@Nullable Void> startup;
    private CompletableFuture<@Nullable Void> stopped = CompletableFuture.completedFuture(null);
    private boolean initialStateApplied;

    private ComponentChannel(HomeAssistantChannelState channelState, Channel channel, @Nullable ChannelType channelType,
            @Nullable StateDescription stateDescription, @Nullable CommandDescription commandDescription,
            ChannelStateUpdateListener channelStateUpdateListener, @Nullable State initialState) {
        this.channelState = channelState;
        this.channel = channel;
        this.channelType = channelType;
        this.stateDescription = stateDescription;
        this.commandDescription = commandDescription;
        this.channelStateUpdateListener = channelStateUpdateListener;
        this.initialState = initialState;
    }

    public @Nullable ChannelType getChannelType() {
        return channelType;
    }

    public Channel getChannel() {
        return channel;
    }

    public void resetUID(ChannelUID channelUID, String name) {
        channel = ChannelBuilder.create(channelUID, channel.getAcceptedItemType()).withType(channel.getChannelTypeUID())
                .withKind(channel.getKind()).withLabel(name).withConfiguration(channel.getConfiguration())
                .withAutoUpdatePolicy(channel.getAutoUpdatePolicy()).build();
        channelState.setChannelUID(channelUID);
    }

    public void resetUID(ChannelUID channelUID) {
        resetUID(channelUID, Objects.requireNonNull(channel.getLabel()));
    }

    public void resetConfiguration(Configuration configuration) {
        channel = ChannelBuilder.create(channel).withConfiguration(configuration).build();
    }

    public void clearConfiguration() {
        resetConfiguration(new Configuration());
    }

    public HomeAssistantChannelState getState() {
        return channelState;
    }

    public @Nullable StateDescription getStateDescription() {
        return stateDescription;
    }

    public @Nullable CommandDescription getCommandDescription() {
        return commandDescription;
    }

    public CompletableFuture<@Nullable Void> stop() {
        if (initialState == null) {
            return channelState.stop();
        }

        CompletableFuture<@Nullable Void> pending;
        var result = new CompletableFuture<@Nullable Void>();
        synchronized (this) {
            var current = startup;
            if (current == null && !stopped.isCompletedExceptionally()) {
                return stopped;
            }
            startup = null;
            pending = current == null ? stopped : current;
            stopped = result;
        }

        // Invalidate the start immediately, but let any in-flight update or subscription finish before cleanup.
        pending.handle((v, error) -> null).thenCompose(v -> stopChannelState())
                .whenComplete((v, error) -> complete(result, error));
        return result;
    }

    private CompletableFuture<@Nullable Void> stopChannelState() {
        return channelState.stop().thenRun(() -> initialStateApplied = false);
    }

    public CompletableFuture<@Nullable Void> start(MqttBrokerConnection connection, ScheduledExecutorService scheduler,
            int timeout) {
        State initial = initialState;
        if (initial == null) {
            channelState.setChannelStateUpdateListener(channelStateUpdateListener);
            return channelState.start(connection, scheduler, timeout);
        }

        CompletableFuture<@Nullable Void> previousStop;
        var result = new CompletableFuture<@Nullable Void>();
        synchronized (this) {
            var current = startup;
            if (current != null && !current.isDone()) {
                return current;
            }
            startup = result;
            previousStop = stopped;
        }

        // Listener and broker callbacks can re-enter start or stop. Publish the shared future before invoking either.
        // ChannelState clears its connection and cache only after unsubscribe succeeds.
        previousStop.exceptionallyCompose(error -> stopChannelState()).thenCompose(v -> {
            synchronized (this) {
                if (!result.equals(startup)) {
                    return CompletableFuture.<@Nullable Void> completedFuture(null);
                }
                stopped = CompletableFuture.completedFuture(null);
            }
            channelState.setChannelStateUpdateListener(channelStateUpdateListener);
            if (!initialStateApplied) {
                channelState.getCache().update(initial);
                if (result.equals(startup)) {
                    // Listeners can send commands before we subscribe and receive retained state.
                    channelState.setConnection(connection);
                    channelStateUpdateListener.updateChannelState(channel.getUID(), initial);
                    initialStateApplied = true;
                }
            }
            return result.equals(startup) ? channelState.start(connection, scheduler, timeout)
                    : CompletableFuture.<@Nullable Void> completedFuture(null);
        }).whenComplete((v, error) -> complete(result, error));
        return result;
    }

    private static void complete(CompletableFuture<@Nullable Void> result, @Nullable Throwable error) {
        if (error == null) {
            result.complete(null);
        } else {
            result.completeExceptionally(error);
        }
    }

    public ChannelDefinition channelDefinition() {
        return new ChannelDefinitionBuilder(channel.getUID().getIdWithoutGroup(),
                Objects.requireNonNull(channel.getChannelTypeUID())).withLabel(channel.getLabel()).build();
    }

    public void resetState() {
        channelState.getCache().resetState();
    }

    public static class Builder {
        private final AbstractComponent<?> component;
        private final String channelID;
        private ChannelTypeUID channelTypeUID;
        private final Value valueState;
        private final String label;
        private final ChannelStateUpdateListener channelStateUpdateListener;

        private @Nullable State initialState;
        private @Nullable String stateTopic;
        private @Nullable String commandTopic;
        private boolean parseCommandValueAsInteger;
        private @Nullable String temporalCommandTemplateValue;
        private boolean retain;
        private boolean trigger;
        private boolean isAdvanced;
        private @Nullable ImageDownload imageDownload;
        private @Nullable AutoUpdatePolicy autoUpdatePolicy;
        private @Nullable Integer qos;
        private @Nullable Predicate<Command> commandFilter;
        private @Nullable Function<Command, CompletableFuture<Boolean>> commandRouter;

        private org.graalvm.polyglot.@Nullable Value templateIn;
        private Map<String, @Nullable Object> stateTemplateVariables = Map.of();
        private String templateDefault = HomeAssistantChannelTransformation.PAYLOAD_SENTINEL_NONE;
        private org.graalvm.polyglot.@Nullable Value templateOut;

        private @Nullable Configuration configuration;

        private String format = "%s";
        private @Nullable Unit<?> unitHint;

        public Builder(AbstractComponent<?> component, String channelID, ChannelTypeUID channelTypeUID,
                Value valueState, String label, ChannelStateUpdateListener channelStateUpdateListener) {
            this.component = component;
            this.channelID = channelID;
            this.channelTypeUID = channelTypeUID;
            this.valueState = valueState;
            this.label = label;
            this.isAdvanced = false;
            this.channelStateUpdateListener = channelStateUpdateListener;
        }

        public Builder stateTopic(@Nullable String stateTopic) {
            this.stateTopic = stateTopic;
            return this;
        }

        public Builder stateTopic(@Nullable String stateTopic, org.graalvm.polyglot.@Nullable Value... templates) {
            this.stateTopic = stateTopic;
            if (stateTopic != null && !stateTopic.isBlank()) {
                for (org.graalvm.polyglot.Value template : templates) {
                    if (template != null) {
                        this.templateIn = template;
                        break;
                    }
                }
            }
            return this;
        }

        public Builder stateTopic(@Nullable String stateTopic, Map<String, @Nullable Object> variables,
                org.graalvm.polyglot.@Nullable Value... templates) {
            this.stateTemplateVariables = variables;
            return stateTopic(stateTopic, templates);
        }

        /**
         * @deprecated use commandTopic(String, boolean, int)
         * @param commandTopic topic
         * @param retain retain
         * @return this
         */
        @Deprecated
        public Builder commandTopic(@Nullable String commandTopic, boolean retain) {
            this.commandTopic = commandTopic;
            this.retain = retain;
            return this;
        }

        public Builder commandTopic(@Nullable String commandTopic, boolean retain, int qos) {
            return commandTopic(commandTopic, retain, qos, null);
        }

        public Builder commandTopic(@Nullable String commandTopic, boolean retain, int qos,
                org.graalvm.polyglot.@Nullable Value template) {
            this.commandTopic = commandTopic;
            this.retain = retain;
            this.qos = qos;
            if (commandTopic != null) {
                this.templateOut = template;
            }
            return this;
        }

        public Builder parseCommandValueAsInteger(boolean parseCommandValueAsInteger) {
            this.parseCommandValueAsInteger = parseCommandValueAsInteger;
            return this;
        }

        public Builder withTemporalCommandTemplateValue(String platform) {
            this.temporalCommandTemplateValue = platform;
            return this;
        }

        public Builder trigger(boolean trigger) {
            this.trigger = trigger;
            return this;
        }

        public Builder isAdvanced(boolean advanced) {
            this.isAdvanced = advanced;
            return this;
        }

        public Builder withAutoUpdatePolicy(@Nullable AutoUpdatePolicy autoUpdatePolicy) {
            this.autoUpdatePolicy = autoUpdatePolicy;
            return this;
        }

        public Builder commandFilter(@Nullable Predicate<Command> commandFilter) {
            this.commandFilter = commandFilter;
            return this;
        }

        public Builder commandRouter(Function<Command, CompletableFuture<Boolean>> commandRouter) {
            this.commandRouter = commandRouter;
            return this;
        }

        public Builder withUnitHint(@Nullable Unit<?> unit) {
            this.unitHint = unit;
            return this;
        }

        public Builder withFormat(String format) {
            this.format = format;
            return this;
        }

        public Builder withConfiguration(Configuration configuration) {
            this.configuration = configuration;
            return this;
        }

        public Builder withImageDownload(ImageDownload imageDownload) {
            this.imageDownload = imageDownload;
            return this;
        }

        public Builder withTemplateDefault(String templateDefault) {
            this.templateDefault = templateDefault;
            return this;
        }

        // If the component explicitly specifies optimistic, or it's missing a state topic
        // put it in optimistic mode (which, in openHAB parlance, means to auto-update the
        // item).
        public Builder inferOptimistic(@Nullable Boolean optimistic) {
            String localStateTopic = stateTopic;
            if (optimistic == null && (localStateTopic == null || localStateTopic.isBlank())
                    || optimistic != null && optimistic) {
                this.autoUpdatePolicy = AutoUpdatePolicy.RECOMMEND;
            }
            return this;
        }

        public Builder withInitialState(@Nullable State initialState) {
            this.initialState = initialState;
            return this;
        }

        public ComponentChannel build() {
            return build(true);
        }

        public ComponentChannel build(boolean addToComponent) {
            ChannelUID channelUID;
            HomeAssistantChannelState channelState;
            Channel channel;
            ChannelTransformation incomingTransformation = null, outgoingTransformation = null;

            channelUID = component.buildChannelUID(channelID);
            ChannelConfigBuilder channelConfigBuilder = ChannelConfigBuilder.create().withRetain(retain).withQos(qos)
                    .withStateTopic(stateTopic).withCommandTopic(commandTopic).makeTrigger(trigger)
                    .withFormatter(format);

            org.graalvm.polyglot.Value localTemplateIn = templateIn;
            if (localTemplateIn != null) {
                incomingTransformation = new HomeAssistantChannelTransformation(component.getPython(), component,
                        localTemplateIn, templateDefault, stateTemplateVariables);
            }
            org.graalvm.polyglot.Value localTemplateOut = templateOut;
            if (localTemplateOut != null) {
                outgoingTransformation = new HomeAssistantChannelTransformation(component.getPython(), component,
                        localTemplateOut, parseCommandValueAsInteger, temporalCommandTemplateValue);
            }

            ChannelConfig channelConfig = channelConfigBuilder.build();
            ImageDownload downloader = imageDownload;
            channelState = downloader != null
                    ? new ImageUrlChannelState(channelConfig, channelUID, valueState, channelStateUpdateListener,
                            incomingTransformation, downloader, component.getPayloadCodec())
                    : new HomeAssistantChannelState(channelConfig, channelUID, valueState, channelStateUpdateListener,
                            commandFilter, commandRouter, incomingTransformation, outgoingTransformation,
                            component.getPayloadCodec());

            if (!component.isEnabledByDefault() || !component.isVisibleByDefault()) {
                isAdvanced = true;
            }
            if (isAdvanced) {
                channelTypeUID = new ChannelTypeUID(channelTypeUID.getBindingId(),
                        channelTypeUID.getId() + "-advanced");
            }

            ChannelType channelType = null;
            Unit<?> unit = unitHint;
            if (unit != null && valueState.getItemType().startsWith("Number:")) {
                channelTypeUID = new ChannelTypeUID(channelTypeUID.getBindingId(),
                        channelTypeUID.getId() + "-" + UIDUtils.encode(unit.toString()));
                channelType = ChannelTypeBuilder
                        .state(channelTypeUID, "Number (" + unit + ")", valueState.getItemType())
                        .withUnitHint(unit.toString()).isAdvanced(isAdvanced)
                        .withConfigDescriptionURI(URI.create("channel-type:homeassistant:channel")).build();
            }

            ChannelKind kind;
            StateDescription stateDescription = null;
            CommandDescription commandDescription = null;
            if (this.trigger) {
                kind = ChannelKind.TRIGGER;
            } else {
                kind = ChannelKind.STATE;
                stateDescription = valueState.createStateDescription(commandTopic == null && commandRouter == null)
                        .build().toStateDescription();
                commandDescription = valueState.createCommandDescription().build();
            }

            Configuration configuration = this.configuration;
            if (configuration == null) {
                configuration = new Configuration();
                configuration.put("config", component.getChannelConfigurationJson());
                component.getHaID().toConfig(configuration);
            }

            channel = ChannelBuilder.create(channelUID, channelState.getItemType()).withType(channelTypeUID)
                    .withKind(kind).withLabel(label).withConfiguration(configuration)
                    .withAutoUpdatePolicy(autoUpdatePolicy).build();

            ComponentChannel result = new ComponentChannel(channelState, channel, channelType, stateDescription,
                    commandDescription, channelStateUpdateListener, initialState);

            if (addToComponent) {
                component.getChannelMap().put(channelID, result);
            }
            return result;
        }
    }
}

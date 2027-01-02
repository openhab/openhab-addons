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
package org.openhab.binding.homeassistant.internal.component;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.graalvm.polyglot.Value;
import org.openhab.binding.homeassistant.internal.ComponentChannel;
import org.openhab.binding.homeassistant.internal.ComponentChannelType;
import org.openhab.binding.homeassistant.internal.config.dto.EntityConfiguration;
import org.openhab.binding.mqtt.generic.values.TextValue;
import org.openhab.core.library.types.StringType;
import org.openhab.core.thing.type.AutoUpdatePolicy;
import org.openhab.core.types.Command;
import org.openhab.core.types.Type;
import org.openhab.core.types.UnDefType;

/**
 * A Home Assistant MQTT lawn mower with a combined activity and command channel.
 *
 * @author Cody Cutrer - Initial contribution
 */
@NonNullByDefault
public class LawnMower extends AbstractComponent<LawnMower.Configuration> {
    private static final String STATE_CHANNEL_ID = "state";
    private static final String[] ACTIVITIES = { "mowing", "paused", "docked", "returning", "idle", "error" };

    private enum Operation {
        START_MOWING("start_mowing", "mowing"),
        PAUSE("pause", "paused"),
        DOCK("dock", "docked"),
        STOP("stop", "idle");

        final String payload;
        final String activity;

        Operation(String payload, String activity) {
            this.payload = payload;
            this.activity = activity;
        }
    }

    public static class Configuration extends EntityConfiguration {
        public Configuration(Map<String, @Nullable Object> config) {
            super(config, "MQTT Lawn Mower");
        }

        @Nullable
        String getActivityTopic() {
            return getOptionalString("activity_state_topic");
        }

        @Nullable
        Value getActivityTemplate() {
            return getOptionalValue("activity_value_template");
        }

        @Nullable
        String getCommandTopic(Operation operation) {
            return getOptionalString(operation.payload + "_command_topic");
        }

        @Nullable
        Value getCommandTemplate(Operation operation) {
            return getOptionalValue(operation.payload + "_command_template");
        }

        boolean isOptimistic() {
            return getBoolean("optimistic");
        }

        boolean isRetain() {
            return getBoolean("retain");
        }
    }

    private record Publisher(Operation operation, ComponentChannel channel) {
    }

    public LawnMower(ComponentFactory.ComponentContext componentContext) {
        super(componentContext, Configuration.class);

        var listener = componentContext.getUpdateListener();
        Map<String, String> activities = new LinkedHashMap<>();
        Map<String, String> stateLabels = new LinkedHashMap<>();
        for (String activity : ACTIVITIES) {
            activities.put(activity, activity);
            stateLabels.put(activity, "@text/state.lawn-mower." + activity);
        }

        Map<String, Publisher> publishers = new LinkedHashMap<>();
        Map<String, String> commands = new LinkedHashMap<>();
        Map<String, String> commandLabels = new LinkedHashMap<>();
        for (Operation operation : Operation.values()) {
            String topic = config.getCommandTopic(operation);
            if (topic != null) {
                String channelId = operation.payload.replace('_', '-');
                ComponentChannel publisher = buildChannel(channelId, ComponentChannelType.STRING, new TextValue(),
                        "Command", listener)
                        .commandTopic(topic, config.isRetain(), config.getQos(), config.getCommandTemplate(operation))
                        .build(false);
                hiddenChannels.add(publisher);
                publishers.put(operation.payload, new Publisher(operation, publisher));
                commands.put(operation.payload, operation.payload);
                commandLabels.put(operation.payload, "@text/command.lawn-mower." + channelId);
            }
        }

        TextValue stateValue = new TextValue(activities, commands, stateLabels, commandLabels) {
            @Override
            public Type parseMessage(Command command) {
                if (command instanceof StringType && "none".equalsIgnoreCase(command.toString())) {
                    return UnDefType.NULL;
                }
                return super.parseMessage(command);
            }
        };
        stateValue.setIgnoreValue("");

        String stateTopic = config.getActivityTopic();
        boolean optimistic = config.isOptimistic() || stateTopic == null;
        var stateChannel = buildChannel(STATE_CHANNEL_ID, ComponentChannelType.STRING, stateValue, "State", listener)
                .stateTopic(stateTopic, config.getActivityTemplate()).withAutoUpdatePolicy(AutoUpdatePolicy.VETO);
        if (!publishers.isEmpty()) {
            stateChannel.commandRouter(command -> {
                Publisher publisher = publishers.get(command.toString());
                if (!(command instanceof StringType) || publisher == null) {
                    return CompletableFuture.completedFuture(false);
                }

                if (optimistic) {
                    StringType activity = new StringType(publisher.operation().activity);
                    stateValue.update(activity);
                    listener.updateChannelState(
                            Objects.requireNonNull(getChannel(STATE_CHANNEL_ID)).getChannel().getUID(), activity);
                }
                return publisher.channel().getState().publishValue(command);
            });
        }

        stateChannel.build();
        finalizeChannels();
    }
}

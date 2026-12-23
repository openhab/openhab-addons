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
package org.openhab.binding.homeassistant.internal.component;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.homeassistant.internal.ComponentChannel;
import org.openhab.binding.homeassistant.internal.ComponentChannelType;
import org.openhab.binding.homeassistant.internal.HomeAssistantChannelTransformation;
import org.openhab.binding.homeassistant.internal.config.dto.EntityConfiguration;
import org.openhab.binding.mqtt.generic.values.TextValue;
import org.openhab.core.library.types.StringType;
import org.openhab.core.types.Command;
import org.openhab.core.types.Type;
import org.openhab.core.types.UnDefType;

/**
 * An MQTT infrared emitter or receiver.
 *
 * @author Cody Cutrer - Initial contribution
 */
@NonNullByDefault
public class Infrared extends AbstractComponent<Infrared.Configuration> {
    static final String RECEIVER_CHANNEL_ID = "receiver";

    private final @Nullable ComponentChannel emitter;
    private final @Nullable HomeAssistantChannelTransformation commandTemplate;

    public static class Configuration extends EntityConfiguration {
        public Configuration(Map<String, @Nullable Object> config) {
            super(config, "MQTT Infrared " + config.get("schema"));
        }
    }

    public Infrared(ComponentFactory.ComponentContext componentContext) {
        super(componentContext, Configuration.class);

        if ("emitter".equals(config.getString("schema"))) {
            ComponentChannel commandChannel = buildChannel("emitter", ComponentChannelType.STRING, new TextValue(),
                    "Emitter", componentContext.getUpdateListener())
                    .commandTopic(config.getString("command_topic"), config.getBoolean("retain"), config.getQos())
                    .build(false);
            emitter = commandChannel;
            hiddenChannels.add(commandChannel);
            var template = config.getOptionalValue("command_template");
            commandTemplate = template == null ? null
                    : new HomeAssistantChannelTransformation(getPython(), this, template, true);
        } else {
            emitter = null;
            commandTemplate = null;
            buildChannel(RECEIVER_CHANNEL_ID, ComponentChannelType.TRIGGER, new ReceiverValue(), "Receiver",
                    componentContext.getUpdateListener())
                    .stateTopic(config.getString("state_topic"), config.getOptionalValue("value_template"))
                    .trigger(true).build();
        }
        finalizeChannels();
        if (channels.isEmpty()) {
            groupId = null;
        }
    }

    @NonNullByDefault
    private static class ReceiverValue extends TextValue {
        @Override
        public Type parseMessage(Command command) {
            return switch (command.toString()) {
                case "", "\"\"", "None", "null" -> UnDefType.NULL;
                default -> super.parseMessage(command);
            };
        }
    }

    public boolean isEmitter() {
        return emitter != null;
    }

    public CompletableFuture<Boolean> send(List<Integer> timings, @Nullable Integer modulation, int repeatCount) {
        ComponentChannel emitter = this.emitter;
        if (emitter == null) {
            return CompletableFuture.failedFuture(new IllegalStateException("This infrared component is a receiver"));
        }

        Map<String, @Nullable Object> variables = new LinkedHashMap<>();
        variables.put("timings", timings);
        variables.put("modulation", modulation);
        variables.put("repeat_count", repeatCount);
        String payload = componentContext.getGson().toJson(variables);
        HomeAssistantChannelTransformation template = commandTemplate;
        if (template != null) {
            return switch (template.transform(payload, variables)) {
                case String text -> emitter.getState().publishValue(new StringType(text));
                case byte[] bytes -> emitter.getState().publishRenderedBytes(bytes);
                case null, default -> CompletableFuture.completedFuture(false);
            };
        }
        return config.getEncoding().isEmpty()
                ? emitter.getState().publishRenderedBytes(payload.getBytes(StandardCharsets.UTF_8))
                : emitter.getState().publishValue(new StringType(payload));
    }
}

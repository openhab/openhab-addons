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

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.graalvm.polyglot.Value;
import org.openhab.binding.homeassistant.internal.ComponentChannel;
import org.openhab.binding.homeassistant.internal.ComponentChannelType;
import org.openhab.binding.homeassistant.internal.HomeAssistantChannelTransformation;
import org.openhab.binding.homeassistant.internal.config.dto.EntityConfiguration;
import org.openhab.binding.homeassistant.internal.config.dto.RWConfiguration;
import org.openhab.binding.mqtt.generic.ChannelStateUpdateListener;
import org.openhab.binding.mqtt.generic.values.NumberValue;
import org.openhab.binding.mqtt.generic.values.OnOffValue;
import org.openhab.binding.mqtt.generic.values.PercentageValue;
import org.openhab.binding.mqtt.generic.values.TextValue;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.PercentType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.library.unit.Units;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.type.AutoUpdatePolicy;
import org.openhab.core.types.Command;
import org.openhab.core.types.State;
import org.openhab.core.types.UnDefType;

/**
 * A Home Assistant MQTT siren with optional turn-on parameters.
 *
 * @author Cody Cutrer - Initial contribution
 */
@NonNullByDefault
public class Siren extends AbstractComponent<Siren.Configuration> {
    private static final String STATE = "state";
    private static final String TONE = "tone";
    private static final String VOLUME = "volume";
    private static final String VOLUME_LEVEL = "volume_level";
    private static final String DURATION = "duration";
    private static final String PAYLOAD_NONE = "None";

    private final Map<String, Object> tones = new LinkedHashMap<>();
    private final ComponentChannel state;
    private final @Nullable ComponentChannel tone;
    private final @Nullable ComponentChannel volume;
    private final @Nullable ComponentChannel duration;
    private final ComponentChannel mqtt;
    private final ChannelStateUpdateListener listener;
    private final @Nullable HomeAssistantChannelTransformation commandTemplate;
    private final @Nullable HomeAssistantChannelTransformation commandOffTemplate;
    private final String payloadOn;
    private final String payloadOff;
    private final String stateOn;
    private final String stateOff;
    private final boolean optimistic;

    public static class Configuration extends EntityConfiguration implements RWConfiguration {
        public Configuration(Map<String, @Nullable Object> config) {
            super(config, "MQTT Siren");
        }
    }

    public Siren(ComponentFactory.ComponentContext componentContext) {
        super(componentContext, Configuration.class);
        listener = componentContext.getUpdateListener();
        payloadOn = config.getString("payload_on");
        payloadOff = config.getString("payload_off");
        stateOn = statePayload(config.getOptionalString("state_on"), payloadOn);
        stateOff = statePayload(config.getOptionalString("state_off"), payloadOff);
        var stateTopic = config.getStateTopic();
        optimistic = config.isOptimistic() || stateTopic == null;
        commandTemplate = commandTemplate(config.getOptionalValue("command_template"));
        var offTemplate = config.getOptionalValue("command_off_template");
        commandOffTemplate = offTemplate == null ? commandTemplate : commandTemplate(offTemplate);

        state = buildChannel(STATE, ComponentChannelType.SWITCH, new OnOffValue(), "State", listener)
                .withAutoUpdatePolicy(AutoUpdatePolicy.VETO).commandRouter(this::handleStateCommand).build();

        Map<String, String> toneOptions = new LinkedHashMap<>();
        if (config.getConfig().get("available_tones") instanceof List<?> availableTones) {
            for (Object option : availableTones) {
                if (option instanceof String || option instanceof java.lang.Number) {
                    String key = option.toString();
                    tones.putIfAbsent(key, option);
                    toneOptions.put(key, key);
                }
            }
        }
        tone = toneOptions.isEmpty() ? null
                : buildChannel(TONE, ComponentChannelType.STRING, new TextValue(toneOptions, Map.of()), "Tone",
                        listener).build();
        volume = config.getBoolean("support_volume_set")
                ? buildChannel(VOLUME, ComponentChannelType.DIMMER,
                        new PercentageValue(null, null, null, null, null, null), "Volume", listener).build()
                : null;
        duration = config.getBoolean("support_duration")
                ? buildChannel(DURATION, ComponentChannelType.NUMBER,
                        new NumberValue(BigDecimal.ZERO, null, BigDecimal.ONE, Units.SECOND), "Duration", listener)
                        .withUnitHint(Units.SECOND).build()
                : null;

        // Subscribe once so a single report can update the switch and every advertised option.
        mqtt = buildChannel("mqtt", ComponentChannelType.STRING, new TextValue(), "Siren MQTT",
                new ChannelStateUpdateListener() {
                    @Override
                    public void updateChannelState(ChannelUID channelUID, State value) {
                        if (value instanceof StringType payload) {
                            receiveState(payload.toString());
                        }
                    }

                    @Override
                    public void postChannelCommand(ChannelUID channelUID, Command value) {
                    }

                    @Override
                    public void triggerChannel(ChannelUID channelUID, String eventPayload) {
                    }
                }).stateTopic(stateTopic, config.getOptionalValue("state_value_template"))
                .withInitialState(
                        optimistic ? new StringType(componentContext.getGson().toJson(Map.of(STATE, stateOff))) : null)
                .commandTopic(config.getCommandTopic(), config.isRetain(), config.getQos()).build(false);
        hiddenChannels.add(mqtt);
        finalizeChannels();
    }

    private static String statePayload(@Nullable String configured, String fallback) {
        return configured == null || configured.isEmpty() ? fallback : configured;
    }

    private @Nullable HomeAssistantChannelTransformation commandTemplate(@Nullable Value template) {
        return template == null ? null : new HomeAssistantChannelTransformation(getPython(), this, template, true);
    }

    private CompletableFuture<Boolean> handleStateCommand(Command command) {
        return command instanceof OnOffType onOff ? publish(onOff, Map.of()) : CompletableFuture.completedFuture(false);
    }

    public boolean hasTurnOnOptions() {
        return tone != null || volume != null || duration != null;
    }

    public CompletableFuture<Boolean> turnOn(@Nullable String tone, @Nullable Integer volume,
            @Nullable Integer duration) {
        Map<String, Object> parameters = new LinkedHashMap<>();
        if (tone != null) {
            Object option = tones.get(tone);
            if (option == null) {
                throw new IllegalArgumentException("Siren tone is unavailable: " + tone);
            }
            parameters.put(TONE, option);
        }
        if (volume != null) {
            if (this.volume == null || volume < 0 || volume > 100) {
                throw new IllegalArgumentException("Siren volume requires volume support and a value from 0 to 100");
            }
            parameters.put(VOLUME_LEVEL, volume / 100.0);
        }
        if (duration != null) {
            if (this.duration == null || duration < 0) {
                throw new IllegalArgumentException("Siren duration requires duration support and non-negative seconds");
            }
            parameters.put(DURATION, duration);
        }
        return publish(OnOffType.ON, parameters);
    }

    private CompletableFuture<Boolean> publish(OnOffType command, Map<String, Object> parameters) {
        boolean on = command == OnOffType.ON;
        String payload = on ? payloadOn : payloadOff;
        Map<String, @Nullable Object> variables = new LinkedHashMap<>();
        variables.put(STATE, payload);
        variables.putAll(parameters);
        var template = on ? commandTemplate : commandOffTemplate;
        Object rendered = template == null ? componentContext.getGson().toJson(variables)
                : template.transform(payload, variables);
        CompletableFuture<Boolean> sent;
        if (rendered instanceof String text && !text.isEmpty() && !PAYLOAD_NONE.equals(text)) {
            sent = mqtt.getState().publishValue(new StringType(text));
        } else if (rendered instanceof byte[] bytes && bytes.length > 0) {
            sent = mqtt.getState().publishRenderedBytes(bytes);
        } else {
            return CompletableFuture.completedFuture(false);
        }
        if (optimistic && !sent.isCompletedExceptionally()) {
            update(state, command);
            updateParameters(parameters);
        }
        return sent;
    }

    private void receiveState(String payload) {
        Map<String, @Nullable Object> parts = getPython().parseSirenState(payload, stateOn, stateOff);
        Object mqttState = parts.get(STATE);
        if (stateOn.equals(mqttState)) {
            update(state, OnOffType.ON);
        } else if (stateOff.equals(mqttState)) {
            update(state, OnOffType.OFF);
        } else if (PAYLOAD_NONE.equals(mqttState)) {
            update(state, UnDefType.NULL);
        }
        updateParameters(parts);
    }

    private void updateParameters(Map<String, ? extends @Nullable Object> parameters) {
        Object reportedTone = parameters.get(TONE);
        if (tone != null && reportedTone != null && tones.containsKey(reportedTone.toString())) {
            update(tone, new StringType(reportedTone.toString()));
        }
        if (volume != null && parameters.get(VOLUME_LEVEL) instanceof java.lang.Number level
                && Double.isFinite(level.doubleValue())) {
            update(volume, new PercentType(new BigDecimal(level.toString()).movePointRight(2)));
        }
        if (duration != null && parameters.get(DURATION) instanceof java.lang.Number seconds) {
            update(duration, new QuantityType<>(new BigDecimal(seconds.toString()), Units.SECOND));
        }
    }

    private void update(@Nullable ComponentChannel channel, State value) {
        if (channel != null) {
            channel.getState().getCache().update(value);
            listener.updateChannelState(channel.getChannel().getUID(), value);
        }
    }
}

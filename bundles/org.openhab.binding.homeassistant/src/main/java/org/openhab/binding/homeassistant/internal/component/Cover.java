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

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.graalvm.polyglot.Value;
import org.openhab.binding.homeassistant.internal.ComponentChannel;
import org.openhab.binding.homeassistant.internal.ComponentChannelType;
import org.openhab.binding.homeassistant.internal.HomeAssistantChannelTransformation;
import org.openhab.binding.homeassistant.internal.config.dto.EntityConfiguration;
import org.openhab.binding.mqtt.generic.IgnoreType;
import org.openhab.binding.mqtt.generic.values.NumberValue;
import org.openhab.binding.mqtt.generic.values.RollershutterValue;
import org.openhab.binding.mqtt.generic.values.TextValue;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.PercentType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.types.StopMoveType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.library.types.UpDownType;
import org.openhab.core.library.unit.Units;
import org.openhab.core.thing.type.AutoUpdatePolicy;
import org.openhab.core.types.Command;
import org.openhab.core.types.Type;

/**
 * A MQTT Cover component, following the https://www.home-assistant.io/integrations/cover.mqtt specification.
 *
 * Supports reporting and controlling cover position and tilt.
 *
 * @author David Graeff - Initial contribution
 * @author Cody Cutrer - Add support for position and discrete state strings
 * @author Cody Cutrer - Add cover tilt support
 * @author Cody Cutrer - Publish optimistic cover tilt state
 */
@NonNullByDefault
public class Cover extends AbstractComponent<Cover.Configuration> {
    public static final String COVER_CHANNEL_ID = "cover";
    public static final String STATE_CHANNEL_ID = "state";
    static final String TILT_CHANNEL_ID = "tilt";
    static final String TILT_ANGLE_CHANNEL_ID = "tilt-angle";

    public static final String PAYLOAD_OPEN = "OPEN";
    public static final String PAYLOAD_CLOSE = "CLOSE";
    public static final String PAYLOAD_STOP = "STOP";

    public static final String STATE_CLOSED = "closed";
    public static final String STATE_CLOSING = "closing";
    public static final String STATE_OPEN = "open";
    public static final String STATE_OPENING = "opening";
    public static final String STATE_STOPPED = "stopped";

    private static final Map<String, String> STATE_LABELS = Map.of(STATE_CLOSED, "@text/state.cover.closed",
            STATE_CLOSING, "@text/state.cover.closing", STATE_OPEN, "@text/state.cover.open", STATE_OPENING,
            "@text/state.cover.opening", STATE_STOPPED, "@text/state.cover.stopped");

    public static class Configuration extends EntityConfiguration {
        private final boolean retain, optimistic;

        public Configuration(Map<String, @Nullable Object> config) {
            super(config, "MQTT Cover");
            retain = getBoolean("retain");
            optimistic = getBoolean("optimistic");
        }

        @Nullable
        String getCommandTopic() {
            return getOptionalString("command_topic");
        }

        @Nullable
        String getPositionTopic() {
            return getOptionalString("position_topic");
        }

        boolean isOptimistic() {
            return optimistic;
        }

        String getPayloadClose() {
            return getString("payload_close");
        }

        String getPayloadOpen() {
            return getString("payload_open");
        }

        String getPayloadStop() {
            return getString("payload_stop");
        }

        int getPositionClosed() {
            return getInt("position_closed");
        }

        int getPositionOpen() {
            return getInt("position_open");
        }

        boolean isRetain() {
            return retain;
        }

        @Nullable
        Value getSetPositionTemplate() {
            return getOptionalValue("set_position_template");
        }

        @Nullable
        String getSetPositionTopic() {
            return getOptionalString("set_position_topic");
        }

        String getStateClosed() {
            return getString("state_closed");
        }

        String getStateClosing() {
            return getString("state_closing");
        }

        String getStateOpen() {
            return getString("state_open");
        }

        String getStateOpening() {
            return getString("state_opening");
        }

        String getStateStopped() {
            return getString("state_stopped");
        }

        @Nullable
        String getStateTopic() {
            return getOptionalString("state_topic");
        }

        @Nullable
        Value getValueTemplate() {
            return getOptionalValue("value_template");
        }

        @Nullable
        Value getPositionTemplate() {
            return getOptionalValue("position_template");
        }
    }

    public Cover(ComponentFactory.ComponentContext componentContext) {
        super(componentContext, Configuration.class);

        boolean optimistic = false;
        String stateTopic = config.getStateTopic();
        String positionTopic = config.getPositionTopic();
        if (stateTopic == null && positionTopic == null) {
            optimistic = true;
        }

        // State can indicate additional information than just
        // the current position, so expose it as a separate channel
        if (stateTopic != null) {
            Map<String, String> states = new LinkedHashMap<>();
            states.put(config.getStateClosed(), STATE_CLOSED);
            states.put(config.getStateClosing(), STATE_CLOSING);
            states.put(config.getStateOpen(), STATE_OPEN);
            states.put(config.getStateOpening(), STATE_OPENING);
            states.put(config.getStateStopped(), STATE_STOPPED);
            TextValue value = new TextValue(states, Map.of(), STATE_LABELS, Map.of());
            buildChannel(STATE_CHANNEL_ID, ComponentChannelType.STRING, value, "State",
                    componentContext.getUpdateListener()).stateTopic(stateTopic).isAdvanced(true).build();
        }

        String commandTopic = config.getCommandTopic();
        String payloadOpen = config.getPayloadOpen();
        String payloadClose = config.getPayloadClose();
        ComponentChannel stateChannel;
        if (commandTopic != null) {
            hiddenChannels.add(stateChannel = buildChannel(STATE_CHANNEL_ID, ComponentChannelType.STRING,
                    new TextValue(), "State", componentContext.getUpdateListener())
                    .commandTopic(commandTopic, config.isRetain(), config.getQos()).build(false));
        } else {
            stateChannel = null;
            // no command topic. we need to make sure we send
            // integers for open and close
            payloadOpen = String.valueOf(config.getPositionOpen());
            payloadClose = String.valueOf(config.getPositionClosed());
        }

        // We will either have positionTopic or stateTopic.
        // positionTopic is more useful, but if we only have stateTopic,
        // still build a Rollershutter channel so that UP/DOWN/STOP
        // commands can be sent
        String rollershutterStateTopic = config.getPositionTopic();
        Value stateTemplate = config.getPositionTemplate();
        if (rollershutterStateTopic == null) {
            rollershutterStateTopic = stateTopic;
            stateTemplate = config.getValueTemplate();
        }
        String rollershutterCommandTopic = config.getSetPositionTopic();
        if (rollershutterCommandTopic == null) {
            rollershutterCommandTopic = config.getCommandTopic();
        }

        boolean inverted = config.getPositionOpen() > config.getPositionClosed();
        final RollershutterValue value = new RollershutterValue(payloadOpen, payloadClose, config.getPayloadStop(),
                config.getStateOpen(), config.getStateClosed(), inverted, config.getSetPositionTopic() == null);

        buildChannel(COVER_CHANNEL_ID, ComponentChannelType.ROLLERSHUTTER, value, "Cover",
                componentContext.getUpdateListener()).stateTopic(rollershutterStateTopic, stateTemplate)
                .commandTopic(rollershutterCommandTopic, config.isRetain(), config.getQos()).commandFilter(command -> {
                    if (stateChannel == null) {
                        return true;
                    }
                    // If we have a state channel, and this is UP/DOWN/STOP, then
                    // we need to send the command to _that_ channel's topic, not
                    // the position topic.
                    if (command instanceof UpDownType || command instanceof StopMoveType) {
                        command = new StringType(value.getMQTTpublishValue(command, false));
                        stateChannel.getState().publishValue(command);
                        return false;
                    }
                    return true;
                }).withAutoUpdatePolicy(optimistic ? AutoUpdatePolicy.RECOMMEND : null).build();

        addTiltChannel(componentContext);
        finalizeChannels();
    }

    private void addTiltChannel(ComponentFactory.ComponentContext context) {
        String statusTopic = config.getOptionalString("tilt_status_topic");
        String commandTopic = config.getOptionalString("tilt_command_topic");
        if (statusTopic == null && commandTopic == null) {
            return;
        }

        TiltValue tilt = new TiltValue(config.getInt("tilt_min"), config.getInt("tilt_max"));
        Integer startAngle = config.getOptionalInt("tilt_start_angle");
        Integer endAngle = config.getOptionalInt("tilt_end_angle");
        TiltAngleValue angle = startAngle != null && endAngle != null ? new TiltAngleValue(tilt, startAngle, endAngle)
                : null;
        boolean optimistic = commandTopic != null && (statusTopic == null || config.getBoolean("tilt_optimistic"));
        AutoUpdatePolicy autoUpdatePolicy = optimistic ? AutoUpdatePolicy.VETO : null;

        Value statusTemplate = config.getOptionalValue("tilt_status_template");
        buildChannel(TILT_CHANNEL_ID, ComponentChannelType.ROLLERSHUTTER, tilt, "Tilt", context.getUpdateListener())
                .stateTopic(statusTopic, tilt.variables, statusTemplate)
                .commandTopic(commandTopic, config.isRetain(), config.getQos()).withAutoUpdatePolicy(autoUpdatePolicy)
                .commandFilter(command -> {
                    if (optimistic && (command instanceof PercentType || command instanceof UpDownType)) {
                        autoUpdateTilt(tilt, angle, tilt.optimisticTarget(command));
                    }
                    return true;
                }).build();
        if (angle != null) {
            buildChannel(TILT_ANGLE_CHANNEL_ID, ComponentChannelType.NUMBER, angle, "Tilt Angle",
                    context.getUpdateListener()).stateTopic(statusTopic, tilt.variables, statusTemplate)
                    .commandTopic(commandTopic, config.isRetain(), config.getQos()).withUnitHint(Units.DEGREE_ANGLE)
                    .withAutoUpdatePolicy(autoUpdatePolicy).commandFilter(command -> {
                        if (optimistic && (command instanceof DecimalType || command instanceof QuantityType<?>)) {
                            Double target = angle.target(command);
                            if (target != null) {
                                autoUpdateTilt(tilt, angle, target);
                            }
                        }
                        return true;
                    }).build();
        }
    }

    private void autoUpdateTilt(TiltValue tilt, @Nullable TiltAngleValue angle, double target) {
        var listener = componentContext.getUpdateListener();
        var position = new PercentType(BigDecimal.valueOf(Math.clamp(100 - target, 0, 100)));
        tilt.update(position);
        listener.updateChannelState(buildChannelUID(TILT_CHANNEL_ID), position);
        if (angle != null) {
            var angleState = angle.toAngle(position);
            angle.update(angleState);
            listener.updateChannelState(buildChannelUID(TILT_ANGLE_CHANNEL_ID), angleState);
        }
    }

    private @Nullable String stopPayload() {
        String payload = config.getOptionalString("payload_stop_tilt");
        return payload == null || payload.isEmpty() ? null : payload;
    }

    private static final class TiltAngleValue extends NumberValue {
        private final TiltValue tilt;
        private final int startAngle;
        private final int angleSpan;

        TiltAngleValue(TiltValue tilt, int startAngle, int endAngle) {
            super(BigDecimal.valueOf(Math.min(startAngle, endAngle)),
                    BigDecimal.valueOf(Math.max(startAngle, endAngle)), BigDecimal.ONE, Units.DEGREE_ANGLE);
            this.tilt = tilt;
            this.startAngle = startAngle;
            this.angleSpan = endAngle - startAngle;
        }

        @Override
        public Type parseMessage(Command command) {
            if (tilt.parseMessage(command) instanceof PercentType position) {
                return toAngle(position);
            }
            return IgnoreType.SENTINEL;
        }

        QuantityType<?> toAngle(PercentType position) {
            return new QuantityType<>(startAngle + angleSpan * (100 - position.doubleValue()) / 100,
                    Units.DEGREE_ANGLE);
        }

        @Override
        public @Nullable Command parseCommand(Command command) {
            Double target = target(command);
            return target == null ? null : tilt.positionCommand(command, target);
        }

        @Nullable
        Double target(Command command) {
            // NumberValue converts compatible quantities to degrees and checks the configured range.
            if (command instanceof QuantityType<?> quantity && !quantity.getUnit().isCompatible(Units.DEGREE_ANGLE)) {
                return null;
            }
            Command parsed;
            try {
                parsed = super.parseCommand(command);
            } catch (IllegalArgumentException e) {
                return null;
            }
            if (parsed instanceof QuantityType<?> degrees) {
                return (degrees.doubleValue() - startAngle) * 100 / angleSpan;
            }
            return null;
        }
    }

    private final class TiltValue extends RollershutterValue {
        private final int min;
        private final double span;
        private final @Nullable Integer legacyOpen;
        private final @Nullable Integer legacyClosed;
        private final int open;
        private final List<Integer> closed;
        private final @Nullable Integer preferredClosed;
        private final Map<String, @Nullable Object> variables;
        private final @Nullable HomeAssistantChannelTransformation commandTemplate = tiltTemplate(
                "tilt_command_template", true);

        @SuppressWarnings("unchecked")
        TiltValue(int min, int max) {
            super(Cover.this.stopPayload(), min, max, true);
            this.min = min;
            span = (double) max - min;
            variables = Map.of("position_open", config.getPositionOpen(), "position_closed", config.getPositionClosed(),
                    "tilt_min", min, "tilt_max", max);
            Integer start = config.getOptionalInt("tilt_start_angle");
            Integer end = config.getOptionalInt("tilt_end_angle");
            Integer configuredOpen = config.getOptionalInt("open_tilt_position");
            List<Integer> configuredClosed = (List<Integer>) config.getConfig().get("closed_tilt_positions");
            if (start == null && configuredOpen == null && configuredClosed == null) {
                Integer configuredLegacyOpen = config.getOptionalInt("tilt_opened_value");
                Integer configuredLegacyClosed = config.getOptionalInt("tilt_closed_value");
                int rawOpen = configuredLegacyOpen == null ? 100 : configuredLegacyOpen;
                int rawClosed = configuredLegacyClosed == null ? 0 : configuredLegacyClosed;
                legacyOpen = rawOpen;
                legacyClosed = rawClosed;
                open = toPercentage(rawOpen);
                closed = List.of(toPercentage(rawClosed));
                preferredClosed = null;
                return;
            }

            legacyOpen = null;
            legacyClosed = null;
            if (start != null && end != null) {
                int startMagnitude = Math.abs(start);
                int endMagnitude = Math.abs(end);
                open = configuredOpen != null ? configuredOpen
                        : Math.clamp((int) Math.rint(-start * 100.0 / (end - start)), 0, 100);
                Integer flatterEndpoint = startMagnitude == endMagnitude ? null
                        : startMagnitude > endMagnitude ? 0 : 100;
                preferredClosed = flatterEndpoint;
                closed = configuredClosed != null ? configuredClosed
                        : flatterEndpoint == null ? List.of(0, 100) : List.of(flatterEndpoint);
            } else {
                open = configuredOpen == null ? 100 : configuredOpen;
                closed = configuredClosed == null ? List.of(open == 0 ? 100 : 0) : configuredClosed;
                preferredClosed = null;
            }
        }

        private @Nullable HomeAssistantChannelTransformation tiltTemplate(String key, boolean command) {
            Value template = config.getOptionalValue(key);
            return template == null ? null
                    : new HomeAssistantChannelTransformation(getPython(), Cover.this, template, command);
        }

        @Override
        public @Nullable Command parseCommand(Command command) {
            if (command instanceof PercentType || command instanceof UpDownType) {
                return positionCommand(command, target(command));
            }
            return super.parseCommand(command);
        }

        double optimisticTarget(Command command) {
            Integer rawTarget = legacyTarget(command);
            return rawTarget == null ? target(command) : span == 0 ? 0 : 100 * (rawTarget - (double) min) / span;
        }

        private @Nullable Integer legacyTarget(Command command) {
            return command == UpDownType.UP ? legacyOpen : command == UpDownType.DOWN ? legacyClosed : null;
        }

        @Override
        public String getMQTTpublishValue(Command command, @Nullable String pattern) {
            return command instanceof StringType ? command.toString() : super.getMQTTpublishValue(command, pattern);
        }

        private int toPercentage(double value) {
            return span == 0 ? 0 : Math.clamp((int) (100 * (value - min) / span), 0, 100);
        }

        double target(Command command) {
            if (command instanceof PercentType percent) {
                return 100 - percent.doubleValue();
            }
            if (command == UpDownType.UP) {
                return open;
            }
            if (closed.size() == 1) {
                return closed.getFirst();
            }
            Integer preferred = preferredClosed;
            if (preferred != null) {
                return preferred;
            }
            // Both ends are equally closed. With no reported tilt, use the start of the range.
            return getChannelState() instanceof PercentType current && current.doubleValue() < 50 ? 100 : 0;
        }

        @Nullable
        Command positionCommand(Command command, double target) {
            int value = (int) Math.rint(min + span * target / 100);
            Object templatePosition = target == (int) target ? (Object) Integer.valueOf((int) target)
                    : Double.valueOf(target);
            Integer rawTarget = legacyTarget(command);
            if (rawTarget != null) {
                value = rawTarget;
                templatePosition = rawTarget;
            }
            HomeAssistantChannelTransformation template = commandTemplate;
            if (template == null) {
                return new StringType(String.valueOf(value));
            }
            Map<String, @Nullable Object> commandVariables = new LinkedHashMap<>(variables);
            commandVariables.put("tilt_position", templatePosition);
            String payload = template.transform(value, commandVariables);
            return payload == null ? null : new StringType(payload);
        }
    }
}

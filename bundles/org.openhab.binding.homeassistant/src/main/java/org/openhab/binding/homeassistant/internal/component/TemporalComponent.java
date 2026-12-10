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

import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.util.List;
import java.util.Map;

import org.eclipse.jdt.annotation.NonNull;
import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.homeassistant.internal.ComponentChannelType;
import org.openhab.binding.homeassistant.internal.HomeAssistantPythonBridge;
import org.openhab.binding.homeassistant.internal.config.dto.EntityConfiguration;
import org.openhab.binding.homeassistant.internal.config.dto.RWConfiguration;
import org.openhab.binding.mqtt.generic.values.Value;
import org.openhab.core.library.CoreItemFactory;
import org.openhab.core.library.types.DateTimeType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.types.Command;
import org.openhab.core.types.StateDescriptionFragmentBuilder;
import org.openhab.core.types.Type;
import org.slf4j.LoggerFactory;

/**
 * MQTT date, datetime and time entities.
 *
 * @author Cody Cutrer - Initial contribution
 */
@NonNullByDefault
abstract class TemporalComponent extends AbstractComponent<TemporalComponent.Configuration> {
    enum Kind {
        DATE("Date"),
        DATETIME("Date/Time"),
        TIME("Time");

        private final String label;

        Kind(String label) {
            this.label = label;
        }
    }

    static final class Configuration extends EntityConfiguration implements RWConfiguration {
        Configuration(Map<String, @Nullable Object> config, Kind kind) {
            super(config, "MQTT " + kind.label);
        }
    }

    TemporalComponent(ComponentFactory.ComponentContext context, Kind kind) {
        super(context, new Configuration(context.getDiscoveryPayload(), kind));

        String platform = context.getHaID().component;
        var value = new TemporalValue(kind, getTimeZone(config.getOptionalString("timezone")), context.getPython());
        String stateTopic = config.getStateTopic();
        buildChannel(platform, ComponentChannelType.DATETIME, value, kind.label, context.getUpdateListener())
                .stateTopic(stateTopic, config.getOptionalValue("value_template"))
                .commandTopic(config.getCommandTopic(), config.isRetain(), config.getQos(),
                        config.getOptionalValue("command_template"))
                .withTemporalCommandTemplateValue(platform).inferOptimistic(config.isOptimistic() || stateTopic == null)
                .build();
        finalizeChannels();
    }

    private @Nullable ZoneId getTimeZone(@Nullable String zone) {
        if (zone != null && !zone.isEmpty()) {
            try {
                return ZoneId.of(zone);
            } catch (DateTimeException e) {
                LoggerFactory.getLogger(TemporalComponent.class).debug("Ignoring invalid timezone {} for {}", zone,
                        getHaID().toShortTopic());
            }
        }
        return null;
    }

    static final class TemporalValue extends Value {
        private static final DateTimeFormatter UTC_FORMAT = new DateTimeFormatterBuilder()
                .append(DateTimeFormatter.ISO_LOCAL_DATE_TIME).appendOffset("+HH:MM", "+00:00").toFormatter()
                .withZone(ZoneOffset.UTC);

        private final Kind kind;
        private final @Nullable ZoneId timeZone;
        private final HomeAssistantPythonBridge python;

        TemporalValue(Kind kind, @Nullable ZoneId timeZone, HomeAssistantPythonBridge python) {
            // Preserve the raw MQTT payload so we can distinguish an explicit offset from a local date/time.
            super(CoreItemFactory.DATETIME, List.of(StringType.class));
            this.kind = kind;
            this.timeZone = timeZone;
            this.python = python;
            setNullValue("None");
            setIgnoreValue("");
        }

        @Override
        public @NonNull DateTimeType parseCommand(Command command) {
            if (command instanceof DateTimeType dateTime) {
                return dateTime;
            }
            String payload = command.toString().strip();
            try {
                return switch (kind) {
                    case DATE -> new DateTimeType(LocalDate.parse(payload).atStartOfDay(ZoneId.systemDefault()));
                    case TIME -> new DateTimeType(
                            LocalTime.parse(payload).atDate(LocalDate.EPOCH).atZone(ZoneId.systemDefault()));
                    case DATETIME -> DateTimeType.valueOf(payload);
                };
            } catch (DateTimeException e) {
                throw new IllegalArgumentException("Invalid ISO " + kind.label + " value", e);
            }
        }

        @Override
        public Type parseMessage(Command command) {
            if (!(command instanceof StringType text) || text.toString().isEmpty() || text.toString().equals(nullValue)
                    || text.toString().equals(ignoreValue)) {
                return super.parseMessage(command);
            }
            String payload = text.toString().strip();
            try {
                return parseIsoState(payload);
            } catch (DateTimeException e) {
                // Home Assistant also accepts dateutil expressions. Keep Java's precision for ISO values.
                String iso = python.parseTemporalState(payload, kind.name());
                if (iso == null) {
                    throw new IllegalArgumentException("Invalid " + kind.label + " state expression", e);
                }
                try {
                    return parseIsoState(iso);
                } catch (DateTimeException invalidIso) {
                    throw new IllegalArgumentException("Invalid date/time for the configured timezone", invalidIso);
                }
            }
        }

        private DateTimeType parseIsoState(String payload) {
            ZoneId zone = timeZone;
            return switch (kind) {
                case DATE -> new DateTimeType(LocalDate.parse(payload).atStartOfDay(ZoneId.systemDefault()));
                case TIME ->
                    new DateTimeType(LocalTime.parse(payload).atDate(LocalDate.EPOCH).atZone(ZoneId.systemDefault()));
                case DATETIME -> {
                    String iso = payload.replace(' ', 'T');
                    yield zone == null ? new DateTimeType(OffsetDateTime.parse(iso).toInstant())
                            : new DateTimeType(LocalDateTime.parse(iso).atZone(zone));
                }
            };
        }

        @Override
        public String getMQTTpublishValue(Command command, @Nullable String pattern) {
            DateTimeType dateTime = (DateTimeType) command;
            ZonedDateTime local = dateTime.getZonedDateTime(ZoneId.systemDefault());
            String payload = switch (kind) {
                case DATE -> local.toLocalDate().toString();
                case TIME -> DateTimeFormatter.ISO_LOCAL_TIME.format(local);
                case DATETIME -> UTC_FORMAT.format(dateTime.getInstant());
            };
            return pattern == null ? payload : String.format(pattern, payload);
        }

        @Override
        public StateDescriptionFragmentBuilder createStateDescription(boolean readOnly) {
            String pattern = switch (kind) {
                case DATE -> "%1$tY-%1$tm-%1$td";
                case TIME -> "%1$tH:%1$tM:%1$tS";
                case DATETIME -> "%1$tY-%1$tm-%1$td %1$tH:%1$tM:%1$tS";
            };
            return StateDescriptionFragmentBuilder.create().withReadOnly(readOnly).withPattern(pattern);
        }
    }
}

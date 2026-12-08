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

import static org.hamcrest.CoreMatchers.is;
import static org.hamcrest.MatcherAssert.assertThat;

import java.util.Objects;
import java.util.Set;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.core.library.types.DateTimeType;
import org.openhab.core.thing.type.AutoUpdatePolicy;
import org.openhab.core.types.UnDefType;

/**
 * Tests MQTT date, datetime and time discovery and message handling.
 *
 * @author Cody Cutrer - Initial contribution
 */
@NonNullByDefault
class TemporalComponentTests extends AbstractComponentTests {
    @Override
    protected Set<String> getConfigTopics() {
        return Set.of("date/calendar", "datetime/clock", "time/alarm");
    }

    @Test
    void dateStateAndCommand() {
        var component = discoverComponent(configTopicToMqtt("date/calendar"), """
                {
                    "state_topic": "calendar/state",
                    "command_topic": "calendar/set",
                    "value_template": "{{ value_json.date }}",
                    "command_template": "{{ value.isoformat() }}"
                }
                """);
        linkAllChannels(component);
        assertThat(Objects.requireNonNull(component.getChannel("date")).getChannel().getAcceptedItemType(),
                is("DateTime"));

        publishMessage("calendar/state", "{\"date\":\"2024-02-29\"}");
        assertState(component, "date", new DateTimeType("2024-02-29"));
        publishMessage("calendar/state", "{\"date\":\"2025-02-29\"}");
        assertState(component, "date", new DateTimeType("2024-02-29"));
        publishMessage("calendar/state", "{\"date\":\"\"}");
        assertState(component, "date", new DateTimeType("2024-02-29"));
        publishMessage("calendar/state", "{\"date\":null}");
        assertState(component, "date", UnDefType.NULL);

        sendCommand(component, "date", new DateTimeType("2026-03-01"));
        assertPublished("calendar/set", "2026-03-01");
    }

    @Test
    void dateTimeWithOffsetPublishesInUtc() {
        var component = discoverComponent(configTopicToMqtt("datetime/clock"), """
                {"state_topic":"clock/state","command_topic":"clock/set"}
                """);
        linkAllChannels(component);

        publishMessage("clock/state", "2026-07-08T04:15:00.125-06:00");
        var expected = new DateTimeType("2026-07-08T10:15:00.125Z");
        assertState(component, "datetime", expected);
        publishMessage("clock/state", "2026-07-08T04:15:00");
        assertState(component, "datetime", expected);

        sendCommand(component, "datetime", expected);
        assertPublished("clock/set", "2026-07-08T10:15:00.125+00:00");
    }

    @Test
    void dateTimeWithConfiguredTimezoneUsesSeasonalOffset() {
        var component = discoverComponent(configTopicToMqtt("datetime/clock"), """
                {
                    "state_topic": "clock/state",
                    "command_topic": "clock/set",
                    "timezone": "America/Denver"
                }
                """);
        linkAllChannels(component);

        publishMessage("clock/state", "2026-01-08 04:15:00");
        assertState(component, "datetime", new DateTimeType("2026-01-08T11:15:00Z"));
        publishMessage("clock/state", "2026-07-08T04:15:00");
        var expected = new DateTimeType("2026-07-08T10:15:00Z");
        assertState(component, "datetime", expected);
        publishMessage("clock/state", "2026-07-08T04:15:00Z");
        assertState(component, "datetime", expected);
    }

    @Test
    void timeStateAndCommand() {
        var component = discoverComponent(configTopicToMqtt("time/alarm"), """
                {"state_topic":"alarm/state","command_topic":"alarm/set"}
                """);
        linkAllChannels(component);

        publishMessage("alarm/state", "07:00:32.125");
        assertState(component, "time", new DateTimeType("07:00:32.125"));
        sendCommand(component, "time", new DateTimeType("2026-07-08T06:30:00"));
        assertPublished("alarm/set", "06:30:00");
    }

    @Test
    void timeWithoutStateTopicRecommendsAutoUpdate() {
        var component = discoverComponent(configTopicToMqtt("time/alarm"), """
                {"command_topic":"alarm/set","optimistic":false}
                """);
        var channel = Objects.requireNonNull(component.getChannel("time")).getChannel();
        assertThat(channel.getAutoUpdatePolicy(), is(AutoUpdatePolicy.RECOMMEND));
    }
}

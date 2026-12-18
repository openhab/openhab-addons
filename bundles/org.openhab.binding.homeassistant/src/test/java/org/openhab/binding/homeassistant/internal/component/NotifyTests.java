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

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Objects;
import java.util.Set;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.mqtt.generic.values.TextValue;
import org.openhab.core.library.types.StringType;
import org.openhab.core.thing.type.AutoUpdatePolicy;

/**
 * Tests for {@link Notify}.
 *
 * @author Cody Cutrer - Initial contribution
 */
@NonNullByDefault
class NotifyTests extends AbstractComponentTests {
    private static final String CONFIG_TOPIC = "notify/status_screen";
    private static final String COMMAND_TOPIC = "screen/notify";

    @Test
    void publishesMessageOnWriteOnlyChannel() {
        var component = discoverComponent(configTopicToMqtt(CONFIG_TOPIC), """
                {"cmd_t":"screen/notify"}
                """);

        assertEquals("MQTT notify", component.getName());
        assertEquals(1, component.channels.size());
        assertChannel(component, Notify.MESSAGE_CHANNEL_ID, "", COMMAND_TOPIC, "MQTT notify", TextValue.class);
        var channel = Objects.requireNonNull(component.getChannel(Notify.MESSAGE_CHANNEL_ID));
        assertEquals(AutoUpdatePolicy.VETO, channel.getChannel().getAutoUpdatePolicy());

        linkAllChannels(component);
        channel.getState().publishValue(new StringType("Door opened"));
        assertPublished(COMMAND_TOPIC, "Door opened");
    }

    @Test
    void rendersCommandTemplateWithMessage() {
        var component = discoverComponent(configTopicToMqtt(CONFIG_TOPIC), """
                {"cmd_t":"screen/notify","cmd_tpl":"Alert: {{ value }}"}
                """);

        linkAllChannels(component);
        var channel = Objects.requireNonNull(component.getChannel(Notify.MESSAGE_CHANNEL_ID));
        channel.getState().publishValue(new StringType("Door opened"));
        assertPublished(COMMAND_TOPIC, "Alert: Door opened");
    }

    @Override
    protected Set<String> getConfigTopics() {
        return Set.of(CONFIG_TOPIC);
    }
}

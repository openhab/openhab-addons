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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.verify;

import java.nio.charset.Charset;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.openhab.binding.homeassistant.internal.actions.HomeAssistantInfraredThingActions;
import org.openhab.binding.homeassistant.internal.handler.HomeAssistantThingHandler;
import org.openhab.binding.mqtt.generic.values.TextValue;
import org.openhab.core.thing.type.ChannelKind;

import com.google.gson.Gson;

/**
 * Tests for {@link Infrared}.
 *
 * @author Cody Cutrer - Initial contribution
 */
@NonNullByDefault
public class InfraredTests extends AbstractComponentTests {
    private static final String EMITTER_CONFIG = "infrared/emitter";
    private static final String SECOND_EMITTER_CONFIG = "infrared/second_emitter";
    private static final String RECEIVER_CONFIG = "infrared/receiver";

    @Test
    public void testEmitter() {
        var component = discoverComponent(configTopicToMqtt(EMITTER_CONFIG), """
                {
                  "schema": "emitter",
                  "name": "Emitter",
                  "command_topic": "infrared/send"
                }
                """);

        assertThat(component.getChannels().isEmpty(), is(true));
        assertThat(component.hasGroup(), is(false));
        var actions = getInfraredActions();
        assertThrows(IllegalArgumentException.class, () -> actions.sendInfrared("[9000,1.5]", null, null, null));
        assertNothingPublished("infrared/send");

        assertThrows(IllegalArgumentException.class, () -> actions.sendInfrared(List.of()));
        assertThrows(IllegalArgumentException.class, () -> actions.sendInfrared(List.of(9000, 0)));
        actions.sendInfrared(List.of(9000, -4500, 560));
        assertPublished("infrared/send", "{\"timings\":[9000,-4500,560],\"repeat_count\":0}");
    }

    @Test
    public void testSelectEmitterAndRenderCommandTemplate() {
        discoverComponent(configTopicToMqtt(EMITTER_CONFIG), """
                {"schema":"emitter","command_topic":"infrared/send"}
                """);
        var secondEmitter = discoverComponent(configTopicToMqtt(SECOND_EMITTER_CONFIG), """
                {
                  "schema":"emitter",
                  "command_topic":"infrared/send2",
                  "command_template":"{{ timings | join(',') }}:{{ modulation }}:{{ repeat_count }}"
                }
                """);

        var actions = getInfraredActions();
        assertThrows(IllegalArgumentException.class, () -> actions.sendInfrared("[9000,-4500]", null, null, null));
        assertThrows(IllegalArgumentException.class, () -> actions.sendInfrared("[9000,-4500]", null, null, "unknown"));
        assertNothingPublished("infrared/send");
        assertNothingPublished("infrared/send2");

        actions.sendInfrared("[9000,-4500]", 38000, 2, "second_emitter");
        assertNothingPublished("infrared/send");
        assertPublished("infrared/send2", "9000,-4500:38000:2");
        HomeAssistantInfraredThingActions.sendInfrared(actions, List.of(9000, -4500), 38000, "second_emitter");
        assertPublished("infrared/send2", "9000,-4500:38000:0");

        var handler = (HomeAssistantThingHandler) Objects.requireNonNull(actions.getThingHandler());
        handler.accept(List.of(secondEmitter.getDiscoveryIdentity()));
        assertThrows(IllegalArgumentException.class,
                () -> actions.sendInfrared("[9000,-4500]", null, null, "second_emitter"));
        actions.sendInfrared("[9000,-4500]", 38000, 2);
        assertPublished("infrared/send", "{\"timings\":[9000,-4500],\"modulation\":38000,\"repeat_count\":2}");
        actions.sendInfrared("[9000,-4500]", 38000);
        assertPublished("infrared/send", "{\"timings\":[9000,-4500],\"modulation\":38000,\"repeat_count\":0}");
    }

    @Test
    public void testEncodedEmitterTemplate() {
        discoverComponent(configTopicToMqtt(EMITTER_CONFIG), """
                {
                  "schema":"emitter",
                  "command_topic":"infrared/send",
                  "encoding":"cp1252",
                  "command_template":"{{ timings | join(',') }} €"
                }
                """);
        getInfraredActions().sendInfrared(List.of(9000, -4500));
        verify(bridgeConnection).publish(eq("infrared/send"),
                eq("9000,-4500 €".getBytes(Charset.forName("windows-1252"))), anyInt(), anyBoolean());
    }

    @Test
    public void testRawEmitterTemplate() {
        String topic = configTopicToMqtt(EMITTER_CONFIG);
        discoverComponent(topic, """
                {"schema":"emitter","command_topic":"infrared/send","encoding":""}
                """);
        var actions = getInfraredActions();
        actions.sendInfrared(List.of(9000, -4500));
        assertNothingPublished("infrared/send");

        discoverComponent(topic, """
                {
                  "schema":"emitter",
                  "command_topic":"infrared/send",
                  "encoding":"",
                  "command_template":"{{ timings | join(',') }}"
                }
                """);
        actions.sendInfrared(List.of(9000, -4500));
        assertNothingPublished("infrared/send");

        discoverComponent(topic, """
                {
                  "schema":"emitter",
                  "command_topic":"infrared/send",
                  "encoding":"",
                  "command_template":"{{ ('%s:°' | format(repeat_count)).encode('utf-8') }}"
                }
                """);
        actions.sendInfrared(List.of(9000, -4500), 38000, 2);
        verify(bridgeConnection).publish(eq("infrared/send"), eq(new byte[] { 50, 58, (byte) 0xc2, (byte) 0xb0 }),
                anyInt(), anyBoolean());
    }

    @Test
    public void testReceiver() {
        var component = discoverComponent(configTopicToMqtt(RECEIVER_CONFIG), """
                {
                  "schema": "receiver",
                  "name": "Receiver",
                  "state_topic": "infrared/receive",
                  "value_template": "{{ value_json.signal }}"
                }
                """);

        assertThat(component.channels.size(), is(1));
        assertChannel(component, Infrared.RECEIVER_CHANNEL_ID, "infrared/receive", "", "Receiver", TextValue.class);
        var channel = Objects.requireNonNull(component.getChannel(Infrared.RECEIVER_CHANNEL_ID)).getChannel();
        assertThat(channel.getKind(), is(ChannelKind.TRIGGER));

        Gson gson = new Gson();
        for (String noSignal : List.of("null", "None", "", "\"\"")) {
            assertThat(publishMessage("infrared/receive", """
                    {"signal":%s}""".formatted(gson.toJson(noSignal))), is(true));
            assertNotTriggered(component, Infrared.RECEIVER_CHANNEL_ID, noSignal);
        }
        assertThat(publishMessage("infrared/receive", """
                {"signal":"captured-code"}"""), is(true));
        assertTriggered(component, Infrared.RECEIVER_CHANNEL_ID, "captured-code");
    }

    private HomeAssistantInfraredThingActions getInfraredActions() {
        var handler = ArgumentCaptor.forClass(HomeAssistantThingHandler.class);
        verify(thingHandlerFactory).registerService(handler.capture(), eq(HomeAssistantInfraredThingActions.class));
        var actions = new HomeAssistantInfraredThingActions();
        actions.setThingHandler(handler.getValue());
        return actions;
    }

    @Override
    protected Set<String> getConfigTopics() {
        return Set.of(EMITTER_CONFIG, SECOND_EMITTER_CONFIG, RECEIVER_CONFIG);
    }
}

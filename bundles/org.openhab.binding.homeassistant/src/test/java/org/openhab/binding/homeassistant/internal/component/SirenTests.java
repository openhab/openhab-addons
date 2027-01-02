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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.util.Objects;
import java.util.Set;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.openhab.binding.homeassistant.internal.actions.HomeAssistantSirenThingActions;
import org.openhab.binding.homeassistant.internal.handler.HomeAssistantThingHandler;
import org.openhab.core.library.CoreItemFactory;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.PercentType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.library.unit.Units;
import org.openhab.core.types.UnDefType;

/**
 * Tests for {@link Siren}.
 *
 * @author Cody Cutrer - Initial contribution
 */
@NonNullByDefault
class SirenTests extends AbstractComponentTests {
    @Test
    void receivesPlainAndStructuredState() {
        var siren = discoverComponent(configTopicToMqtt("siren/first"), """
                {
                  "command_topic":"siren/set",
                  "state_topic":"siren/state",
                  "state_value_template":"{{ (value_json.report | to_json) if value_json is defined else value }}",
                  "state_on":"playing",
                  "state_off":"silent",
                  "available_tones":[1,"chime"]
                }
                """);

        var volume = Objects.requireNonNull(siren.getChannel("volume"));
        assertEquals(CoreItemFactory.DIMMER, volume.getChannel().getAcceptedItemType());
        assertTrue(Objects.requireNonNull(volume.getStateDescription()).isReadOnly());
        var duration = Objects.requireNonNull(siren.getChannel("duration"));
        assertEquals("Number:Time", duration.getChannel().getAcceptedItemType());

        assertTrue(publishMessage("siren/state", "playing"));
        assertState(siren, "state", OnOffType.ON);
        assertTrue(publishMessage("siren/state", """
                {"report":{"state":"silent","tone":"1","volume_level":"0.75","duration":"12"}}
                """));
        assertState(siren, "state", OnOffType.OFF);
        assertState(siren, "tone", new StringType("1"));
        assertState(siren, "volume", new PercentType(75));
        assertState(siren, "duration", new QuantityType<>(12, Units.SECOND));

        publishMessage("siren/state", """
                {"report":{"state":"playing","volume_level":1.5,"duration":4}}
                """);
        assertState(siren, "state", OnOffType.ON);
        assertState(siren, "volume", new PercentType(75));
        assertState(siren, "duration", new QuantityType<>(12, Units.SECOND));
        publishMessage("siren/state", "None");
        assertState(siren, "state", UnDefType.NULL);
        publishMessage("siren/state", "invalid");
        assertState(siren, "state", UnDefType.NULL);
    }

    @Test
    void optionalChannelsAreReadOnly() {
        var siren = discoverComponent(configTopicToMqtt("siren/first"), """
                {"command_topic":"siren/set","available_tones":["chime",2],"payload_on":"start","payload_off":"stop"}
                """);
        assertState(siren, "state", OnOffType.OFF);
        for (String id : Set.of("tone", "volume", "duration")) {
            assertTrue(Objects.requireNonNull(siren.getChannel(id)).getState().isReadOnly());
        }
        sendCommand(siren, "tone", new StringType("2"));
        sendCommand(siren, "volume", new PercentType(50));
        sendCommand(siren, "duration", new QuantityType<>(6, Units.SECOND));
        assertNothingPublished("siren/set");
        assertState(siren, "tone", UnDefType.NULL);
        assertState(siren, "volume", UnDefType.NULL);
        assertState(siren, "duration", UnDefType.NULL);

        sendCommand(siren, "state", OnOffType.ON);
        assertPublished("siren/set", "{\"state\":\"start\"}");
        assertState(siren, "state", OnOffType.ON);
        sendCommand(siren, "state", OnOffType.OFF);
        assertPublished("siren/set", "{\"state\":\"stop\"}");
        assertState(siren, "state", OnOffType.OFF);
    }

    @Test
    void actionSelectsSirenAndRendersTemplates() {
        discoverComponent(configTopicToMqtt("siren/first"), """
                {"command_topic":"siren/set"}
                """);
        var second = discoverComponent(configTopicToMqtt("siren/second"),
                """
                        {
                          "command_topic":"siren/set2",
                          "available_tones":[2],
                          "command_template":"{{ value }}:{{ state }}:{% if tone is defined %}{{ tone + 1 }}:{{ volume_level * 100 }}:{{ duration + 1 }}{% else %}default{% endif %}",
                          "command_off_template":"off={{ state }}"
                        }
                        """);

        var handler = ArgumentCaptor.forClass(HomeAssistantThingHandler.class);
        verify(thingHandlerFactory).registerService(handler.capture(), eq(HomeAssistantSirenThingActions.class));
        var actions = new HomeAssistantSirenThingActions();
        actions.setThingHandler(handler.getValue());

        assertThrows(IllegalArgumentException.class, () -> actions.turnOnSiren("2", 45, 8));
        assertThrows(IllegalArgumentException.class, () -> actions.turnOnSiren("wrong", 45, 8, "second"));
        assertThrows(IllegalArgumentException.class, () -> actions.turnOnSiren("2", 101, 8, "second"));
        assertNothingPublished("siren/set2");
        HomeAssistantSirenThingActions.turnOnSiren(actions, "2", 45, 8, "second");
        assertNothingPublished("siren/set");
        assertPublished("siren/set2", "ON:ON:3:45.0:9");
        assertState(second, "volume", new PercentType(45));
        assertState(second, "duration", new QuantityType<>(8, Units.SECOND));
        actions.turnOnSiren("2", 0, 8, "second");
        assertPublished("siren/set2", "ON:ON:3:0.0:9");
        assertState(second, "volume", PercentType.ZERO);
        sendCommand(second, "state", OnOffType.ON);
        assertPublished("siren/set2", "ON:ON:default");
        sendCommand(second, "state", OnOffType.OFF);
        assertPublished("siren/set2", "off=OFF");
    }

    @Test
    void exposesOnlyTheSwitchWhenOptionsAreDisabled() {
        var siren = discoverComponent(configTopicToMqtt("siren/first"), """
                {
                  "command_topic":"siren/set",
                  "available_tones":[],
                  "support_volume_set":false,
                  "support_duration":false,
                  "command_template":"state={{ state }}"
                }
                """);
        assertEquals(1, siren.getChannels().size());
        verify(thingHandlerFactory, never()).registerService(any(), eq(HomeAssistantSirenThingActions.class));
        sendCommand(siren, "state", OnOffType.ON);
        assertPublished("siren/set", "state=ON");
        sendCommand(siren, "state", OnOffType.OFF);
        assertPublished("siren/set", "state=OFF");
    }

    @Test
    void publishesRawCommandBytes() {
        var siren = discoverComponent(configTopicToMqtt("siren/first"), """
                {
                  "command_topic":"siren/set",
                  "encoding":"",
                  "command_template":"{{ state.encode('utf-8') }}",
                  "command_off_template":"{{ state }}"
                }
                """);
        sendCommand(siren, "state", OnOffType.OFF);
        assertNothingPublished("siren/set");
        sendCommand(siren, "state", OnOffType.ON);
        assertPublished("siren/set", "ON");
    }

    @Override
    protected Set<String> getConfigTopics() {
        return Set.of("siren/first", "siren/second");
    }
}

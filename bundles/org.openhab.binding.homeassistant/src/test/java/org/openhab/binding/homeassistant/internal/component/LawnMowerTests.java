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

import static java.util.Objects.requireNonNull;
import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Set;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.mqtt.generic.values.TextValue;
import org.openhab.core.library.types.StringType;
import org.openhab.core.types.CommandOption;
import org.openhab.core.types.StateOption;
import org.openhab.core.types.UnDefType;

/**
 * Tests for {@link LawnMower}.
 *
 * @author Cody Cutrer - Initial contribution
 */
@NonNullByDefault
public class LawnMowerTests extends AbstractComponentTests {
    private static final String CONFIG_TOPIC = "lawn_mower/mower";

    @Test
    public void testActivityAndCommandRouting() throws Exception {
        var component = discoverComponent(configTopicToMqtt(CONFIG_TOPIC), """
                {
                  "act_stat_t": "mower/activity",
                  "act_val_tpl": "{{ value_json.activity }}",
                  "strt_mw_cmd_t": "mower/start",
                  "strt_mw_cmd_tpl": "do_{{ value }}",
                  "pause_command_topic": "mower/pause",
                  "dock_cmd_t": "mower/dock",
                  "stop_cmd_t": "mower/stop",
                  "json_attributes_topic": "mower/attributes"
                }
                """);
        linkAllChannels(component);

        assertEquals(2, component.getChannels().size());
        assertChannel(component, "json-attributes", "mower/attributes", "", "JSON Attributes", TextValue.class);
        String attributes = "{\"battery\": 85}";
        assertTrue(publishMessage("mower/attributes", attributes));
        assertState(component, "json-attributes", new StringType(attributes));
        var channel = requireNonNull(component.getChannel("state"));
        var stateDescription = requireNonNull(channel.getStateDescription());
        assertFalse(stateDescription.isReadOnly());
        assertEquals(List.of("mowing", "paused", "docked", "returning", "idle", "error"),
                stateDescription.getOptions().stream().map(StateOption::getValue).toList());
        assertEquals(List.of("start_mowing", "pause", "dock", "stop"), requireNonNull(channel.getCommandDescription())
                .getCommandOptions().stream().map(CommandOption::getCommand).toList());

        publishMessage("mower/activity", "{\"activity\": \"returning\"}");
        assertState(component, "state", new StringType("returning"));
        publishMessage("mower/activity", "{\"activity\": \"invalid\"}");
        assertState(component, "state", new StringType("returning"));

        sendCommand(component, "state", new StringType("start_mowing"));
        sendCommand(component, "state", new StringType("pause"));
        sendCommand(component, "state", new StringType("dock"));
        sendCommand(component, "state", new StringType("stop"));
        assertPublished("mower/start", "do_start_mowing");
        assertPublished("mower/pause", "pause");
        assertPublished("mower/dock", "dock");
        assertPublished("mower/stop", "stop");
        assertState(component, "state", new StringType("returning"));
        for (String sentinel : List.of("None", "none", "NONE", "nOnE")) {
            publishMessage("mower/activity", "{\"activity\": \"mowing\"}");
            assertState(component, "state", new StringType("mowing"));
            publishMessage("mower/activity", "{\"activity\": \"" + sentinel + "\"}");
            assertState(component, "state", UnDefType.NULL);
        }
    }

    @Test
    public void testCommandOnlyMowerReportsOptimisticActivity() throws Exception {
        var component = discoverComponent(configTopicToMqtt(CONFIG_TOPIC), """
                {"dock_command_topic": "mower/dock"}
                """);
        linkAllChannels(component);

        var channel = requireNonNull(component.getChannel("state"));
        assertEquals(List.of("dock"), requireNonNull(channel.getCommandDescription()).getCommandOptions().stream()
                .map(CommandOption::getCommand).toList());
        assertFalse(channel.getState().publishValue(new StringType("pause")).getNow(true));
        sendCommand(component, "state", new StringType("dock"));
        assertPublished("mower/dock", "dock");
        assertState(component, "state", new StringType("docked"));
    }

    @Test
    public void testActivityOnlyMowerIsReadOnly() throws Exception {
        var component = discoverComponent(configTopicToMqtt(CONFIG_TOPIC), """
                {"activity_state_topic": "mower/activity"}
                """);
        linkAllChannels(component);

        var channel = requireNonNull(component.getChannel("state"));
        assertTrue(requireNonNull(channel.getStateDescription()).isReadOnly());
        assertTrue(requireNonNull(channel.getCommandDescription()).getCommandOptions().isEmpty());
        publishMessage("mower/activity", "mowing");
        assertState(component, "state", new StringType("mowing"));
        publishMessage("mower/activity", "");
        assertState(component, "state", new StringType("mowing"));
    }

    @Override
    protected Set<String> getConfigTopics() {
        return Set.of(CONFIG_TOPIC);
    }
}

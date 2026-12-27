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
import static org.hamcrest.CoreMatchers.nullValue;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.mqtt.generic.values.RollershutterValue;
import org.openhab.binding.mqtt.generic.values.TextValue;
import org.openhab.core.library.types.PercentType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.types.StopMoveType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.library.types.UpDownType;
import org.openhab.core.library.unit.Units;
import org.openhab.core.thing.type.AutoUpdatePolicy;

/**
 * Tests for {@link Cover}
 *
 * @author Anton Kharuzhy - Initial contribution
 * @author Cody Cutrer - Cover tilt tests
 */
@SuppressWarnings("null")
@NonNullByDefault
public class CoverTests extends AbstractComponentTests {
    public static final String CONFIG_TOPIC = "cover/0x0000000000000000_cover_zigbee2mqtt";

    @Test
    public void testStateOnly() throws InterruptedException {
        // @formatter:off
        var component = discoverComponent(configTopicToMqtt(CONFIG_TOPIC),
                """
                { \
                  "availability": [ \
                    { \
                      "topic": "zigbee2mqtt/bridge/state" \
                    } \
                  ], \
                  "device": { \
                    "identifiers": [ \
                      "zigbee2mqtt_0x0000000000000000" \
                    ], \
                    "manufacturer": "Covers inc", \
                    "model": "cover v1", \
                    "name": "Cover", \
                    "sw_version": "Zigbee2MQTT 1.18.2" \
                  }, \
                  "name": "cover", \
                  "payload_open": "OPEN_", \
                  "payload_close": "CLOSE_", \
                  "payload_stop": "STOP_", \
                  "state_topic": "zigbee2mqtt/cover/state", \
                  "command_topic": "zigbee2mqtt/cover/set/state" \
                }\
                """);
        // @formatter:on

        assertThat(component.channels.size(), is(2));
        assertThat(component.getName(), is("cover"));

        assertChannel(component, Cover.STATE_CHANNEL_ID, "zigbee2mqtt/cover/state", "", "State", TextValue.class);
        assertChannel(component, Cover.COVER_CHANNEL_ID, "zigbee2mqtt/cover/state", "zigbee2mqtt/cover/set/state",
                "Cover", RollershutterValue.class);

        linkAllChannels(component);

        publishMessage("zigbee2mqtt/cover/state", "closed");
        assertState(component, Cover.COVER_CHANNEL_ID, UpDownType.DOWN);
        assertState(component, Cover.STATE_CHANNEL_ID, new StringType("closed"));
        publishMessage("zigbee2mqtt/cover/state", "open");
        assertState(component, Cover.STATE_CHANNEL_ID, new StringType("open"));
        assertState(component, Cover.COVER_CHANNEL_ID, UpDownType.UP);

        component.getChannel(Cover.COVER_CHANNEL_ID).getState().publishValue(UpDownType.UP);
        assertPublished("zigbee2mqtt/cover/set/state", "OPEN_");
        component.getChannel(Cover.COVER_CHANNEL_ID).getState().publishValue(UpDownType.DOWN);
        assertPublished("zigbee2mqtt/cover/set/state", "CLOSE_");
        component.getChannel(Cover.COVER_CHANNEL_ID).getState().publishValue(StopMoveType.STOP);
        assertPublished("zigbee2mqtt/cover/set/state", "STOP_");
    }

    @Test
    public void testPositionAndState() throws InterruptedException {
        // @formatter:off
        var component = discoverComponent(configTopicToMqtt(CONFIG_TOPIC),
                """
                {
                  "dev_cla":"garage",
                  "pos_t":"esphome/single-car-gdo/cover/door/position/state",
                  "set_pos_t":"esphome/single-car-gdo/cover/door/position/command",
                  "name":"Door",
                  "stat_t":"esphome/single-car-gdo/cover/door/state",
                  "cmd_t":"esphome/single-car-gdo/cover/door/command",
                  "avty_t":"esphome/single-car-gdo/status",
                  "uniq_id":"78e36d645710-cover-d27845ad",
                  "dev":{
                    "ids":"78e36d645710",
                    "name":"Single Car Garage Door Opener",
                    "sw":"esphome v2023.10.4 Nov  7 2023, 16:19:39",
                    "mdl":"esp32dev",
                    "mf":"espressif"}
                }
                """);
        // @formatter:on

        assertThat(component.channels.size(), is(2));
        assertThat(component.getName(), is("Door"));

        assertChannel(component, Cover.STATE_CHANNEL_ID, "esphome/single-car-gdo/cover/door/state", "", "State",
                TextValue.class);
        assertChannel(component, Cover.COVER_CHANNEL_ID, "esphome/single-car-gdo/cover/door/position/state",
                "esphome/single-car-gdo/cover/door/position/command", "Cover", RollershutterValue.class);

        linkAllChannels(component);

        publishMessage("esphome/single-car-gdo/cover/door/state", "closed");
        assertState(component, Cover.STATE_CHANNEL_ID, new StringType("closed"));
        publishMessage("esphome/single-car-gdo/cover/door/state", "open");
        assertState(component, Cover.STATE_CHANNEL_ID, new StringType("open"));
        publishMessage("esphome/single-car-gdo/cover/door/state", "opening");
        assertState(component, Cover.STATE_CHANNEL_ID, new StringType("opening"));

        publishMessage("esphome/single-car-gdo/cover/door/position/state", "100");
        assertState(component, Cover.COVER_CHANNEL_ID, PercentType.ZERO);
        publishMessage("esphome/single-car-gdo/cover/door/position/state", "40");
        assertState(component, Cover.COVER_CHANNEL_ID, new PercentType(60));
        publishMessage("esphome/single-car-gdo/cover/door/position/state", "0");
        assertState(component, Cover.COVER_CHANNEL_ID, PercentType.HUNDRED);

        component.getChannel(Cover.COVER_CHANNEL_ID).getState().publishValue(PercentType.ZERO);
        assertPublished("esphome/single-car-gdo/cover/door/position/command", "100");
        component.getChannel(Cover.COVER_CHANNEL_ID).getState().publishValue(PercentType.HUNDRED);
        assertPublished("esphome/single-car-gdo/cover/door/position/command", "0");
        component.getChannel(Cover.COVER_CHANNEL_ID).getState().publishValue(StopMoveType.STOP);
        assertPublished("esphome/single-car-gdo/cover/door/command", "STOP");
        component.getChannel(Cover.COVER_CHANNEL_ID).getState().publishValue(UpDownType.UP);
        assertPublished("esphome/single-car-gdo/cover/door/command", "OPEN");
        component.getChannel(Cover.COVER_CHANNEL_ID).getState().publishValue(UpDownType.DOWN);
        assertPublished("esphome/single-car-gdo/cover/door/command", "CLOSE");
        component.getChannel(Cover.COVER_CHANNEL_ID).getState().publishValue(new PercentType(40));
        assertPublished("esphome/single-car-gdo/cover/door/position/command", "60");
    }

    @Test
    public void testPositionOnly() throws InterruptedException {
        // @formatter:off
        var component = discoverComponent(configTopicToMqtt(CONFIG_TOPIC),
                """
                {
                  "dev_cla":"garage",
                  "pos_t":"esphome/single-car-gdo/cover/door/position/state",
                  "set_pos_t":"esphome/single-car-gdo/cover/door/position/command",
                  "name":"Door",
                  "avty_t":"esphome/single-car-gdo/status",
                  "uniq_id":"78e36d645710-cover-d27845ad",
                  "dev":{
                    "ids":"78e36d645710",
                    "name":"Single Car Garage Door Opener",
                    "sw":"esphome v2023.10.4 Nov  7 2023, 16:19:39",
                    "mdl":"esp32dev",
                    "mf":"espressif"}
                }
                """);
        // @formatter:on

        assertThat(component.channels.size(), is(1));
        assertThat(component.getName(), is("Door"));

        assertChannel(component, Cover.COVER_CHANNEL_ID, "esphome/single-car-gdo/cover/door/position/state",
                "esphome/single-car-gdo/cover/door/position/command", "Door", RollershutterValue.class);

        linkAllChannels(component);

        publishMessage("esphome/single-car-gdo/cover/door/position/state", "100");
        assertState(component, Cover.COVER_CHANNEL_ID, PercentType.ZERO);
        publishMessage("esphome/single-car-gdo/cover/door/position/state", "40");
        assertState(component, Cover.COVER_CHANNEL_ID, new PercentType(60));
        publishMessage("esphome/single-car-gdo/cover/door/position/state", "0");
        assertState(component, Cover.COVER_CHANNEL_ID, PercentType.HUNDRED);

        component.getChannel(Cover.COVER_CHANNEL_ID).getState().publishValue(PercentType.ZERO);
        assertPublished("esphome/single-car-gdo/cover/door/position/command", "100");
        component.getChannel(Cover.COVER_CHANNEL_ID).getState().publishValue(PercentType.HUNDRED);
        assertPublished("esphome/single-car-gdo/cover/door/position/command", "0");
        component.getChannel(Cover.COVER_CHANNEL_ID).getState().publishValue(UpDownType.UP);
        assertPublished("esphome/single-car-gdo/cover/door/position/command", "100", 2);
        component.getChannel(Cover.COVER_CHANNEL_ID).getState().publishValue(UpDownType.DOWN);
        assertPublished("esphome/single-car-gdo/cover/door/position/command", "0", 2);
        component.getChannel(Cover.COVER_CHANNEL_ID).getState().publishValue(new PercentType(40));
        assertPublished("esphome/single-car-gdo/cover/door/position/command", "60");
    }

    @Test
    public void testTiltAnglesAndTemplates() throws InterruptedException {
        var component = discoverComponent(configTopicToMqtt(CONFIG_TOPIC), """
                {
                  "command_topic": "cover/set",
                  "tilt_status_topic": "cover/tilt",
                  "tilt_status_template": "{{ value_json.offset + tilt_min }}",
                  "tilt_command_topic": "cover/tilt/set",
                  "tilt_command_template": "{{ value }}:{{ tilt_position }}:{{ tilt_max }}",
                  "tilt_min": 10,
                  "tilt_max": 190,
                  "tilt_start_angle": -90,
                  "tilt_end_angle": 90,
                  "payload_stop_tilt": "HALT"
                }
                """);
        assertThat(component.getChannel(Cover.TILT_CHANNEL_ID).getChannel().getAutoUpdatePolicy(), is(nullValue()));
        assertThat(component.getChannel(Cover.TILT_ANGLE_CHANNEL_ID).getChannel().getAutoUpdatePolicy(),
                is(nullValue()));
        linkAllChannels(component);
        var tilt = component.getChannel(Cover.TILT_CHANNEL_ID).getState();

        tilt.publishValue(UpDownType.DOWN);
        assertPublished("cover/tilt/set", "10:0:190");
        publishMessage("cover/tilt", "{\"offset\": 135}");
        assertState(component, Cover.TILT_CHANNEL_ID, new PercentType(25));
        assertState(component, Cover.TILT_ANGLE_CHANNEL_ID, new QuantityType<>(45, Units.DEGREE_ANGLE));
        publishMessage("cover/tilt", "{\"offset\": 200}");
        publishMessage("cover/tilt", "{\"offset\": \"invalid\"}");
        assertState(component, Cover.TILT_CHANNEL_ID, new PercentType(25));

        tilt.publishValue(UpDownType.DOWN);
        assertPublished("cover/tilt/set", "190:100:190");
        tilt.publishValue(UpDownType.UP);
        assertPublished("cover/tilt/set", "100:50:190");
        tilt.publishValue(new PercentType(75));
        assertPublished("cover/tilt/set", "55:25:190");
        tilt.publishValue(StopMoveType.STOP);
        assertPublished("cover/tilt/set", "HALT");
        assertState(component, Cover.TILT_CHANNEL_ID, new PercentType(25));
    }

    @Test
    public void testOptimisticTiltWithExplicitPositionsAndReversedRange() throws InterruptedException {
        var component = discoverComponent(configTopicToMqtt(CONFIG_TOPIC), """
                {
                  "command_topic": "cover/set",
                  "tilt_command_topic": "cover/tilt/set",
                  "tilt_status_topic": "cover/tilt",
                  "tilt_optimistic": true,
                  "tilt_min": 200,
                  "tilt_max": 0,
                  "tilt_start_angle": -90,
                  "tilt_end_angle": 30,
                  "open_tilt_position": 70,
                  "closed_tilt_positions": [0, 100],
                  "payload_stop_tilt": null
                }
                """);
        assertThat(component.getChannel(Cover.TILT_CHANNEL_ID).getChannel().getAutoUpdatePolicy(),
                is(AutoUpdatePolicy.VETO));
        linkAllChannels(component);
        var tilt = component.getChannel(Cover.TILT_CHANNEL_ID).getState();

        tilt.publishValue(UpDownType.UP);
        assertPublished("cover/tilt/set", "60");
        assertState(component, Cover.TILT_CHANNEL_ID, new PercentType(30));
        tilt.publishValue(UpDownType.DOWN);
        assertPublished("cover/tilt/set", "0");
        assertState(component, Cover.TILT_CHANNEL_ID, PercentType.ZERO);
        publishMessage("cover/tilt", "180");
        tilt.publishValue(UpDownType.DOWN);
        assertPublished("cover/tilt/set", "200");
        assertState(component, Cover.TILT_CHANNEL_ID, PercentType.HUNDRED);
        assertThrows(IllegalArgumentException.class, () -> tilt.publishValue(StopMoveType.STOP));
        assertNotPublished("cover/tilt/set", "STOP");
    }

    @Test
    public void testLegacyTiltWithoutStatusTopic() throws InterruptedException {
        var component = discoverComponent(configTopicToMqtt(CONFIG_TOPIC), """
                {
                  "command_topic": "cover/set",
                  "tilt_cmd_t": "cover/tilt/set",
                  "tilt_min": 10,
                  "tilt_max": 210,
                  "tilt_opnd_val": 160,
                  "tilt_clsd_val": 30
                }
                """);
        assertThat(component.getChannel(Cover.TILT_CHANNEL_ID).getChannel().getAutoUpdatePolicy(),
                is(AutoUpdatePolicy.VETO));
        linkAllChannels(component);
        var tilt = component.getChannel(Cover.TILT_CHANNEL_ID).getState();

        tilt.publishValue(UpDownType.UP);
        assertPublished("cover/tilt/set", "160");
        assertState(component, Cover.TILT_CHANNEL_ID, new PercentType(25));
        tilt.publishValue(UpDownType.DOWN);
        assertPublished("cover/tilt/set", "30");
        assertState(component, Cover.TILT_CHANNEL_ID, new PercentType(90));
        tilt.publishValue(StopMoveType.STOP);
        assertPublished("cover/tilt/set", "STOP");
        assertThrows(IllegalArgumentException.class, () -> tilt.publishValue(StopMoveType.MOVE));
        assertNotPublished("cover/tilt/set", "MOVE");
    }

    @Test
    public void testTiltAngleWithDescendingRange() throws InterruptedException {
        var component = discoverComponent(configTopicToMqtt(CONFIG_TOPIC), """
                {
                  "command_topic": "cover/set",
                  "tilt_status_topic": "cover/tilt",
                  "tilt_command_topic": "cover/tilt/set",
                  "tilt_optimistic": true,
                  "tilt_min": 200,
                  "tilt_max": 0,
                  "tilt_start_angle": 80,
                  "tilt_end_angle": -20,
                  "tilt_command_template": "{{ (200 - 2 * tilt_position) | int }}"
                }
                """);
        linkAllChannels(component);
        var angle = component.getChannel(Cover.TILT_ANGLE_CHANNEL_ID);
        assertThat(angle.getChannel().getAcceptedItemType(), is("Number:Angle"));
        assertThat(angle.getChannel().getAutoUpdatePolicy(), is(AutoUpdatePolicy.VETO));
        assertThat(angle.getStateDescription().getMinimum(), is(BigDecimal.valueOf(-20)));
        assertThat(angle.getStateDescription().getMaximum(), is(BigDecimal.valueOf(80)));

        publishMessage("cover/tilt", "50");
        assertState(component, Cover.TILT_ANGLE_CHANNEL_ID, new QuantityType<>(5, Units.DEGREE_ANGLE));

        angle.getState().publishValue(new QuantityType<>(42.5, Units.DEGREE_ANGLE));
        assertPublished("cover/tilt/set", "125");
        assertState(component, Cover.TILT_ANGLE_CHANNEL_ID, new QuantityType<>(42.5, Units.DEGREE_ANGLE));
        var tiltPosition = new PercentType(new BigDecimal("62.5"));
        assertState(component, Cover.TILT_CHANNEL_ID, tiltPosition);
        component.getChannel(Cover.TILT_CHANNEL_ID).getState().publishValue(tiltPosition);
        assertPublished("cover/tilt/set", "125", 2);

        assertThat(angle.getState().publishValue(new QuantityType<>(90, Units.DEGREE_ANGLE)).getNow(true), is(false));
        assertNotPublished("cover/tilt/set", "220");
        assertState(component, Cover.TILT_ANGLE_CHANNEL_ID, new QuantityType<>(42.5, Units.DEGREE_ANGLE));

        component.getChannel(Cover.TILT_CHANNEL_ID).getState().publishValue(PercentType.HUNDRED);
        assertPublished("cover/tilt/set", "200");
        assertState(component, Cover.TILT_ANGLE_CHANNEL_ID, new QuantityType<>(80, Units.DEGREE_ANGLE));
        publishMessage("cover/tilt", "50");
        assertState(component, Cover.TILT_ANGLE_CHANNEL_ID, new QuantityType<>(5, Units.DEGREE_ANGLE));

        var failedPublish = new CompletableFuture<Boolean>();
        when(bridgeConnection.publish(eq("cover/tilt/set"), eq("200".getBytes(StandardCharsets.UTF_8)), anyInt(),
                anyBoolean())).thenReturn(failedPublish);
        var result = angle.getState().publishValue(new QuantityType<>(80, Units.DEGREE_ANGLE));
        assertThat(result.isDone(), is(false));
        assertState(component, Cover.TILT_ANGLE_CHANNEL_ID, new QuantityType<>(80, Units.DEGREE_ANGLE));
        failedPublish.complete(false);
        assertThat(result.getNow(true), is(false));
        assertState(component, Cover.TILT_ANGLE_CHANNEL_ID, new QuantityType<>(80, Units.DEGREE_ANGLE));
    }

    @Test
    public void testRawTiltPayloads() {
        var component = discoverComponent(configTopicToMqtt(CONFIG_TOPIC), """
                {
                  "encoding": "",
                  "tilt_status_topic": "cover/tilt",
                  "tilt_status_template": "{{ (value.decode('utf-8') | replace('°', '') | int) + tilt_min }}",
                  "tilt_command_topic": "cover/tilt/set",
                  "tilt_command_template": "{{ ('%s:%s:°' | format(value, tilt_position)).encode('utf-8') }}",
                  "tilt_min": 10,
                  "tilt_max": 110,
                  "tilt_start_angle": -50,
                  "tilt_end_angle": 50,
                  "payload_stop_tilt": null
                }
                """);
        linkAllChannels(component);

        publishMessage("cover/tilt", "30°".getBytes(StandardCharsets.UTF_8));
        assertState(component, Cover.TILT_CHANNEL_ID, new PercentType(70));
        assertState(component, Cover.TILT_ANGLE_CHANNEL_ID, new QuantityType<>(-20, Units.DEGREE_ANGLE));

        assertThat(component.getChannel(Cover.TILT_CHANNEL_ID).getState().publishValue(StopMoveType.STOP).getNow(true),
                is(false));

        sendCommand(component, Cover.TILT_CHANNEL_ID, new PercentType(75));
        verify(bridgeConnection).publish(eq("cover/tilt/set"), eq("35:25:°".getBytes(StandardCharsets.UTF_8)), anyInt(),
                anyBoolean());

        sendCommand(component, Cover.TILT_ANGLE_CHANNEL_ID, new QuantityType<>(10, Units.DEGREE_ANGLE));
        verify(bridgeConnection).publish(eq("cover/tilt/set"), eq("70:60:°".getBytes(StandardCharsets.UTF_8)), anyInt(),
                anyBoolean());
    }

    @Override
    protected Set<String> getConfigTopics() {
        return Set.of(CONFIG_TOPIC);
    }
}

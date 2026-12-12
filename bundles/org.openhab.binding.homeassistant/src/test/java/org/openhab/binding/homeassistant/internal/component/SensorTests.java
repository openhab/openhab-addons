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

import java.time.Instant;
import java.util.Set;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.openhab.binding.homeassistant.internal.ComponentChannelType;
import org.openhab.binding.mqtt.generic.values.NumberValue;
import org.openhab.binding.mqtt.generic.values.TextValue;
import org.openhab.core.library.types.DateTimeType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.unit.Units;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.types.UnDefType;
import org.openhab.core.types.util.UnitUtils;

/**
 * Tests for {@link Sensor}
 *
 * @author Anton Kharuzhy - Initial contribution
 * @author Cody Cutrer - Unit hint regression tests
 */
@SuppressWarnings("null")
@NonNullByDefault
public class SensorTests extends AbstractComponentTests {
    public static final String CONFIG_TOPIC = "sensor/0x0000000000000000_sensor_zigbee2mqtt";

    @Test
    public void test() throws InterruptedException {
        // @formatter:off
        var component = discoverComponent(configTopicToMqtt(CONFIG_TOPIC),
                """
                { \
                  "availability_topic": "zigbee2mqtt/bridge/state", \
                  "availability_template": "{{value_json.state}}", \
                  "device": { \
                    "identifiers": [ \
                      "zigbee2mqtt_0x0000000000000000" \
                    ], \
                    "manufacturer": "Sensors inc", \
                    "model": "Sensor", \
                    "name": "Sensor", \
                    "sw_version": "Zigbee2MQTT 1.18.2" \
                  }, \
                  "name": "sensor1", \
                  "expire_after": "1", \
                  "force_update": "true", \
                  "unit_of_measurement": "W", \
                  "state_topic": "zigbee2mqtt/sensor/state", \
                  "unique_id": "sn1" \
                }\
                """);
        // @formatter:on

        assertThat(component.channels.size(), is(1));
        assertThat(component.getName(), is("sensor1"));
        assertThat(component.getComponentId(), is("0x0000000000000000_sensor_zigbee2mqtt"));

        assertChannel(component, Sensor.SENSOR_CHANNEL_ID, "zigbee2mqtt/sensor/state", "", "sensor1",
                NumberValue.class);

        linkAllChannels(component);

        publishMessage("zigbee2mqtt/bridge/state", "{ \"state\": \"online\" }");
        assertThat(haThing.getStatus(), is(ThingStatus.ONLINE));
        publishMessage("zigbee2mqtt/sensor/state", "10");
        assertState(component, Sensor.SENSOR_CHANNEL_ID, QuantityType.valueOf(10, Units.WATT));
        publishMessage("zigbee2mqtt/sensor/state", "20");
        assertState(component, Sensor.SENSOR_CHANNEL_ID, QuantityType.valueOf(20, Units.WATT));
        // doesn't change the state
        publishMessage("zigbee2mqtt/sensor/state", "default");
        assertState(component, Sensor.SENSOR_CHANNEL_ID, QuantityType.valueOf(20, Units.WATT));
        // Sets it to NULL
        publishMessage("zigbee2mqtt/sensor/state", Sensor.PAYLOAD_NONE);
        assertState(component, Sensor.SENSOR_CHANNEL_ID, UnDefType.NULL);

        assertThat(component.getChannel(Sensor.SENSOR_CHANNEL_ID).getState().getCache().createStateDescription(true)
                .build().getPattern(), is("%.0f %unit%"));

        publishMessage("zigbee2mqtt/sensor/state", "20");
        assertState(component, Sensor.SENSOR_CHANNEL_ID, QuantityType.valueOf(20, Units.WATT));
        waitForAssert(() -> assertState(component, Sensor.SENSOR_CHANNEL_ID, UnDefType.NULL), 5000, 200);

        publishMessage("zigbee2mqtt/bridge/state", "{ \"state\": \"offline\" }");
        assertThat(haThing.getStatus(), is(ThingStatus.OFFLINE));
    }

    @Test
    public void thingIsUnknownUntilAvailabilityIsReceived() {
        // @formatter:off
        var component = discoverComponent(configTopicToMqtt(CONFIG_TOPIC),
                """
                { \
                  "availability_topic": "zigbee2mqtt/bridge/state", \
                  "availability_template": "{{value_json.state}}", \
                  "name": "sensor1", \
                  "unit_of_measurement": "W", \
                  "state_topic": "zigbee2mqtt/sensor/state", \
                  "unique_id": "sn1" \
                }\
                """);
        // @formatter:on
        linkAllChannels(component);

        // a state message does not tell whether the device is available
        publishMessage("zigbee2mqtt/sensor/state", "10");
        assertThat(haThing.getStatus(), is(ThingStatus.UNKNOWN));

        publishMessage("zigbee2mqtt/bridge/state", "{ \"state\": \"online\" }");
        assertThat(haThing.getStatus(), is(ThingStatus.ONLINE));
        publishMessage("zigbee2mqtt/bridge/state", "{ \"state\": \"offline\" }");
        assertThat(haThing.getStatus(), is(ThingStatus.OFFLINE));
    }

    @Test
    public void thingIsUnknownUntilAllAvailabilityTopicsAreReceived() {
        // @formatter:off
        var component = discoverComponent(configTopicToMqtt(CONFIG_TOPIC),
                """
                { \
                  "availability": [ \
                    { "topic": "zigbee2mqtt/bridge/state", "value_template": "{{ value_json.state }}" }, \
                    { "topic": "zigbee2mqtt/sensor/availability", "value_template": "{{ value_json.state }}" } \
                  ], \
                  "availability_mode": "all", \
                  "name": "sensor1", \
                  "unit_of_measurement": "W", \
                  "state_topic": "zigbee2mqtt/sensor/state", \
                  "unique_id": "sn1" \
                }\
                """);
        // @formatter:on
        linkAllChannels(component);

        publishMessage("zigbee2mqtt/bridge/state", "{ \"state\": \"online\" }");
        assertThat(haThing.getStatus(), is(ThingStatus.UNKNOWN));
        publishMessage("zigbee2mqtt/sensor/availability", "{ \"state\": \"online\" }");
        assertThat(haThing.getStatus(), is(ThingStatus.ONLINE));
        publishMessage("zigbee2mqtt/bridge/state", "{ \"state\": \"offline\" }");
        assertThat(haThing.getStatus(), is(ThingStatus.OFFLINE));
    }

    @Test
    public void testMeasurementStateClass() throws InterruptedException {
        // @formatter:off
        var component = discoverComponent(configTopicToMqtt(CONFIG_TOPIC),
                """
                { \
                  "device": { \
                    "identifiers": [ \
                      "zigbee2mqtt_0x0000000000000000" \
                    ], \
                    "manufacturer": "Sensors inc", \
                    "model": "Sensor", \
                    "name": "Sensor", \
                    "sw_version": "Zigbee2MQTT 1.18.2" \
                  }, \
                  "name": "sensor1", \
                  "expire_after": "1", \
                  "force_update": "true", \
                  "state_class": "measurement", \
                  "state_topic": "zigbee2mqtt/sensor/state", \
                  "unique_id": "sn1" \
                }\
                """);
        // @formatter:on

        assertChannel(component, Sensor.SENSOR_CHANNEL_ID, "zigbee2mqtt/sensor/state", "", "sensor1",
                NumberValue.class);
    }

    @Test
    public void testNonNumericSensor() throws InterruptedException {
        // @formatter:off
        var component = discoverComponent(configTopicToMqtt(CONFIG_TOPIC),
                """
                { \
                  "device": { \
                    "identifiers": [ \
                      "zigbee2mqtt_0x0000000000000000" \
                    ], \
                    "manufacturer": "Sensors inc", \
                    "model": "Sensor", \
                    "name": "Sensor", \
                    "sw_version": "Zigbee2MQTT 1.18.2" \
                  }, \
                  "name": "sensor1", \
                  "expire_after": "1", \
                  "force_update": "true", \
                  "state_topic": "zigbee2mqtt/sensor/state", \
                  "unique_id": "sn1" \
                }\
                """);
        // @formatter:on

        assertChannel(component, Sensor.SENSOR_CHANNEL_ID, "zigbee2mqtt/sensor/state", "", "sensor1", TextValue.class);
    }

    @Test
    public void testUptimeSensor() {
        var component = discoverComponent(configTopicToMqtt(CONFIG_TOPIC), """
                {"name":"Last Restart", "device_class":"uptime", "state_topic":"test/uptime",
                 "value_template":"{{ value_json.boot_time }}"}
                """);
        var channel = component.getChannel(Sensor.SENSOR_CHANNEL_ID).getChannel();
        assertThat(channel.getAcceptedItemType(), is("DateTime"));
        assertThat(channel.getChannelTypeUID(), is(ComponentChannelType.DATETIME.getChannelTypeUID()));
        linkAllChannels(component);

        var firstBoot = new DateTimeType(Instant.parse("2026-12-08T10:15:00Z"));
        publishMessage("test/uptime", """
                {"boot_time":"2026-12-08T12:15:00+02:00"}
                """);
        assertState(component, Sensor.SENSOR_CHANNEL_ID, firstBoot);

        publishMessage("test/uptime", """
                {"boot_time":"1707294116"}
                """);
        assertState(component, Sensor.SENSOR_CHANNEL_ID, firstBoot);

        publishMessage("test/uptime", """
                {"boot_time":"2026-12-08 11:30:00+00:00"}
                """);
        assertState(component, Sensor.SENSOR_CHANNEL_ID, new DateTimeType(Instant.parse("2026-12-08T11:30:00Z")));

        publishMessage("test/uptime", """
                {"boot_time":"default"}
                """);
        assertState(component, Sensor.SENSOR_CHANNEL_ID, new DateTimeType(Instant.parse("2026-12-08T11:30:00Z")));

        publishMessage("test/uptime", """
                {"boot_time":"None"}
                """);
        assertState(component, Sensor.SENSOR_CHANNEL_ID, UnDefType.NULL);
    }

    @ParameterizedTest
    @CsvSource({ "W,Power,true,true", "m/s,Speed,true,true", "mm/h,Speed,true,true", "mm,Length,true,true",
            "°C,Temperature,true,true", "°F,Temperature,true,true", "mired,Temperature,true,true",
            "%,Dimensionless,true,true", "m/s,Speed,false,true", "m/s,Speed,true,false", "m/s,Speed,false,false" })
    public void testUnitHint(String unit, String dimension, boolean enabledByDefault, boolean visibleByDefault) {
        var component = discoverComponent(configTopicToMqtt(CONFIG_TOPIC), """
                {"name":"Measurement", "state_topic":"test/state", "command_topic":"test/set",
                 "unit_of_measurement":"%s", "enabled_by_default":%s, "visible_by_default":%s}
                """.formatted(unit, enabledByDefault, visibleByDefault));
        var channel = component.getChannel(Sensor.SENSOR_CHANNEL_ID);
        var type = channel.getChannelType();
        assertThat(type.isAdvanced(), is(!enabledByDefault || !visibleByDefault));
        assertThat(type.getConfigDescriptionURI().toString(), is("channel-type:homeassistant:channel"));
        assertThat(type.getItemType(), is("Number:" + dimension));
        assertThat(type.getUnitHint(), is(UnitUtils.parseUnit(unit).toString()));
        assertThat(channel.getChannel().getAcceptedItemType(), is(type.getItemType()));
        assertThat(channel.getChannel().getChannelTypeUID(), is(type.getUID()));
        assertThat(channelTypeProvider.getChannelType(type.getUID(), null).getUnitHint(), is(type.getUnitHint()));
    }

    @Test
    public void testScaledVolumeUnit() {
        var component = discoverComponent(configTopicToMqtt(CONFIG_TOPIC), """
                {"name":"Gas meter", "state_topic":"test/state", "device_class":"gas", "unit_of_measurement":"CCF"}
                """);
        var type = component.getChannel(Sensor.SENSOR_CHANNEL_ID).getChannelType();
        assertThat(type.getItemType(), is("Number:Volume"));
        assertThat(type.getUnitHint(), is("ft³*100"));

        linkAllChannels(component);
        publishMessage("test/state", "2");
        assertState(component, Sensor.SENSOR_CHANNEL_ID, QuantityType.valueOf("2 ft³*100"));
    }

    @ParameterizedTest
    @CsvSource({ "widgets", "''" })
    public void testUnknownUnit(String unit) {
        var component = discoverComponent(configTopicToMqtt(CONFIG_TOPIC), """
                {"name":"Measurement", "state_topic":"test/state", "command_topic":"test/set",
                 "unit_of_measurement":"%s"}
                """.formatted(unit));
        var channel = component.getChannel(Sensor.SENSOR_CHANNEL_ID);
        assertThat(channel.getChannelType(), is(nullValue()));
        assertThat(channel.getChannel().getChannelTypeUID(),
                is((unit.isEmpty() ? ComponentChannelType.STRING : ComponentChannelType.NUMBER).getChannelTypeUID()));
    }

    @Override
    protected Set<String> getConfigTopics() {
        return Set.of(CONFIG_TOPIC);
    }
}

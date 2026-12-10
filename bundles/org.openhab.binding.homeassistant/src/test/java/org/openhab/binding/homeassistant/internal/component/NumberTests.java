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

import java.util.Set;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.openhab.binding.homeassistant.internal.ComponentChannelType;
import org.openhab.binding.mqtt.generic.values.NumberValue;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.thing.type.AutoUpdatePolicy;
import org.openhab.core.types.util.UnitUtils;

/**
 * Tests for {@link Number}
 *
 * @author Cody Cutrer - Initial contribution
 */
@SuppressWarnings("null")
@NonNullByDefault
public class NumberTests extends AbstractComponentTests {
    public static final String CONFIG_TOPIC = "number/0x0000000000000000_number_zigbee2mqtt";

    @Test
    public void test() throws InterruptedException {
        var component = discoverComponent(configTopicToMqtt(CONFIG_TOPIC), """
                    {
                        "name": "BWA Link Hot Tub Pump 1",
                        "availability_topic": "homie/bwa/$state",
                        "payload_available": "ready",
                        "payload_not_available": "lost",
                        "qos": 1,
                        "icon": "mdi:chart-bubble",
                        "device": {
                            "manufacturer": "Balboa Water Group",
                            "sw_version": "2.1.3",
                            "model": "BFBP20",
                            "name": "BWA Link",
                            "identifiers": "bwa"
                        },
                        "state_topic": "homie/bwa/spa/pump1",
                        "command_topic": "homie/bwa/spa/pump1/set",
                        "command_template": "{{ value | round(0) }}",
                        "min": 0,
                        "max": 2,
                        "unique_id": "bwa_spa_pump1"
                    }
                """);

        assertThat(component.channels.size(), is(1));
        assertThat(component.getName(), is("BWA Link Hot Tub Pump 1"));

        assertChannel(component, Number.NUMBER_CHANNEL_ID, "homie/bwa/spa/pump1", "homie/bwa/spa/pump1/set",
                "BWA Link Hot Tub Pump 1", NumberValue.class, null);

        linkAllChannels(component);

        publishMessage("homie/bwa/spa/pump1", "1");
        assertState(component, Number.NUMBER_CHANNEL_ID, new DecimalType(1));
        publishMessage("homie/bwa/spa/pump1", "2");
        assertState(component, Number.NUMBER_CHANNEL_ID, new DecimalType(2));

        component.getChannel(Number.NUMBER_CHANNEL_ID).getState().publishValue(new DecimalType(1.1));
        assertPublished("homie/bwa/spa/pump1/set", "1");
    }

    @Test
    public void testInferredOptimistic() throws InterruptedException {
        var component = discoverComponent(configTopicToMqtt(CONFIG_TOPIC), """
                    {
                        "name": "BWA Link Hot Tub Pump 1",
                        "availability_topic": "homie/bwa/$state",
                        "payload_available": "ready",
                        "payload_not_available": "lost",
                        "qos": 1,
                        "icon": "mdi:chart-bubble",
                        "device": {
                            "manufacturer": "Balboa Water Group",
                            "sw_version": "2.1.3",
                            "model": "BFBP20",
                            "name": "BWA Link",
                            "identifiers": "bwa"
                        },
                        "command_topic": "homie/bwa/spa/pump1/set",
                        "command_template": "{{ value | round(0) }}",
                        "min": 0,
                        "max": 2,
                        "unique_id": "bwa_spa_pump1"
                    }
                """);

        assertThat(component.channels.size(), is(1));
        assertThat(component.getName(), is("BWA Link Hot Tub Pump 1"));

        assertChannel(component, Number.NUMBER_CHANNEL_ID, "", "homie/bwa/spa/pump1/set", "BWA Link Hot Tub Pump 1",
                NumberValue.class, AutoUpdatePolicy.RECOMMEND);
    }

    @Test
    public void testForcedOptimistic() throws InterruptedException {
        var component = discoverComponent(configTopicToMqtt(CONFIG_TOPIC), """
                    {
                        "name": "BWA Link Hot Tub Pump 1",
                        "availability_topic": "homie/bwa/$state",
                        "payload_available": "ready",
                        "payload_not_available": "lost",
                        "qos": 1,
                        "icon": "mdi:chart-bubble",
                        "device": {
                            "manufacturer": "Balboa Water Group",
                            "sw_version": "2.1.3",
                            "model": "BFBP20",
                            "name": "BWA Link",
                            "identifiers": "bwa"
                        },
                        "state_topic": "homie/bwa/spa/pump1",
                        "command_topic": "homie/bwa/spa/pump1/set",
                        "command_template": "{{ value | round(0) }}",
                        "min": 0,
                        "max": 2,
                        "unique_id": "bwa_spa_pump1",
                        "optimistic": true
                    }
                """);

        assertThat(component.channels.size(), is(1));
        assertThat(component.getName(), is("BWA Link Hot Tub Pump 1"));

        assertChannel(component, Number.NUMBER_CHANNEL_ID, "homie/bwa/spa/pump1", "homie/bwa/spa/pump1/set",
                "BWA Link Hot Tub Pump 1", NumberValue.class, AutoUpdatePolicy.RECOMMEND);
    }

    @ParameterizedTest
    @CsvSource({ "W,Power,true", "m/s,Speed,true", "mm/h,Speed,true", "mm,Length,true", "°C,Temperature,true",
            "°F,Temperature,true", "mired,Temperature,true", "%,Dimensionless,true", "m/s,Speed,false" })
    public void testUnitHint(String unit, String dimension, boolean enabledByDefault) {
        var component = discoverComponent(configTopicToMqtt(CONFIG_TOPIC), """
                {"name":"Measurement", "state_topic":"test/state", "command_topic":"test/set",
                 "unit_of_measurement":"%s", "enabled_by_default":%s}
                """.formatted(unit, enabledByDefault));
        var channel = component.getChannel(Number.NUMBER_CHANNEL_ID);
        var type = channel.getChannelType();
        assertThat(type.isAdvanced(), is(!enabledByDefault));
        assertThat(type.getConfigDescriptionURI().toString(), is("channel-type:homeassistant:channel"));
        assertThat(type.getItemType(), is("Number:" + dimension));
        assertThat(type.getUnitHint(), is(UnitUtils.parseUnit(unit).toString()));
        assertThat(channel.getChannel().getAcceptedItemType(), is(type.getItemType()));
        assertThat(channel.getChannel().getChannelTypeUID(), is(type.getUID()));
        assertThat(channelTypeProvider.getChannelType(type.getUID(), null).getUnitHint(), is(type.getUnitHint()));
    }

    @Test
    public void testMillilitreUnit() {
        var component = discoverComponent(configTopicToMqtt(CONFIG_TOPIC), """
                {"name":"Volume", "state_topic":"test/state", "command_topic":"test/set", "max":2000,
                 "unit_of_measurement":"mL"}
                """);
        var channel = component.getChannel(Number.NUMBER_CHANNEL_ID);
        assertThat(channel.getChannelType().getUnitHint(), is("ml"));

        linkAllChannels(component);
        publishMessage("test/state", "500");
        assertState(component, Number.NUMBER_CHANNEL_ID, QuantityType.valueOf("500 ml"));

        channel.getState().publishValue(QuantityType.valueOf("1 l"));
        assertPublished("test/set", "1000");
    }

    @ParameterizedTest
    @CsvSource({ "widgets", "''" })
    public void testUnknownUnit(String unit) {
        var component = discoverComponent(configTopicToMqtt(CONFIG_TOPIC), """
                {"name":"Measurement", "state_topic":"test/state", "command_topic":"test/set",
                 "unit_of_measurement":"%s"}
                """.formatted(unit));
        var channel = component.getChannel(Number.NUMBER_CHANNEL_ID);
        assertThat(channel.getChannelType(), is(nullValue()));
        assertThat(channel.getChannel().getChannelTypeUID(), is(ComponentChannelType.NUMBER.getChannelTypeUID()));
    }

    @Override
    protected Set<String> getConfigTopics() {
        return Set.of(CONFIG_TOPIC);
    }
}

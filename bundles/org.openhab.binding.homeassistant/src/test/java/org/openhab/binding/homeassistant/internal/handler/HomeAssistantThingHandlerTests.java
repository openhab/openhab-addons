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
package org.openhab.binding.homeassistant.internal.handler;

import static org.hamcrest.CoreMatchers.is;
import static org.hamcrest.CoreMatchers.notNullValue;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.openhab.binding.homeassistant.internal.AbstractHomeAssistantTests;
import org.openhab.binding.homeassistant.internal.ComponentChannelType;
import org.openhab.binding.homeassistant.internal.HaID;
import org.openhab.binding.homeassistant.internal.HandlerConfiguration;
import org.openhab.binding.homeassistant.internal.actions.HomeAssistantInfraredThingActions;
import org.openhab.binding.homeassistant.internal.actions.HomeAssistantUpdateThingActions;
import org.openhab.binding.homeassistant.internal.component.Climate;
import org.openhab.binding.homeassistant.internal.component.Scene;
import org.openhab.binding.homeassistant.internal.component.Sensor;
import org.openhab.binding.homeassistant.internal.component.Switch;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.i18n.UnitProvider;
import org.openhab.core.io.net.http.HttpClientFactory;
import org.openhab.core.library.CoreItemFactory;
import org.openhab.core.thing.Channel;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.binding.BaseThingHandlerFactory;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.thing.binding.builder.ChannelBuilder;
import org.openhab.core.thing.binding.builder.ThingBuilder;
import org.openhab.core.types.StateDescription;

import com.google.gson.Gson;

/**
 * Tests for {@link HomeAssistantThingHandler}
 *
 * @author Anton Kharuzhy - Initial contribution
 * @author Cody Cutrer - Test normalized component ID collisions
 * @author Cody Cutrer - Test discovery identity lifecycle
 * @author Cody Cutrer - Test restoration of components without channels
 */
@ExtendWith(MockitoExtension.class)
@NonNullByDefault
public class HomeAssistantThingHandlerTests extends AbstractHomeAssistantTests {
    private static final int SUBSCRIBE_TIMEOUT = 10000;
    private static final int ATTRIBUTE_RECEIVE_TIMEOUT = 2000;

    private static final List<String> CONFIG_TOPICS = Arrays.asList("climate/0x847127fffe11dd6a_climate_zigbee2mqtt",
            "switch/0x847127fffe11dd6a_auto_lock_zigbee2mqtt", "sensor/0x1111111111111111_test_sensor_zigbee2mqtt",
            "camera/0x1111111111111111_test_camera_zigbee2mqtt", "cover/0x2222222222222222_test_cover_zigbee2mqtt",
            "fan/0x2222222222222222_test_fan_zigbee2mqtt", "light/0x2222222222222222_test_light_zigbee2mqtt",
            "lock/0x2222222222222222_test_lock_zigbee2mqtt", "binary_sensor/abc/activeEnergyReports",
            "number/abc/activeEnergyReports", "sensor/abc/activeEnergyReports");

    private static final List<String> DEVICE_ONLY_TOPICS = List.of("device/mydevice");

    private static final List<String> MQTT_TOPICS = CONFIG_TOPICS.stream()
            .map(AbstractHomeAssistantTests::configTopicToMqtt).collect(Collectors.toList());

    private @Mock @NonNullByDefault({}) BaseThingHandlerFactory thingHandlerFactory;
    private @Mock @NonNullByDefault({}) ThingHandlerCallback callbackMock;
    private @NonNullByDefault({}) HomeAssistantThingHandler thingHandler;
    private @NonNullByDefault({}) HomeAssistantThingHandler nonSpyThingHandler;
    private @Mock @NonNullByDefault({}) UnitProvider unitProvider;
    private Gson gson = new Gson();

    @BeforeEach
    public void setup() {
        final var config = haThing.getConfiguration();

        config.put(HandlerConfiguration.PROPERTY_BASETOPIC, HandlerConfiguration.DEFAULT_BASETOPIC);
        config.put(HandlerConfiguration.PROPERTY_TOPICS, CONFIG_TOPICS);

        when(callbackMock.getBridge(eq(BRIDGE_UID))).thenReturn(bridgeThing);

        setupThingHandler();
    }

    protected void setupThingHandler() {
        setupThingHandler(ATTRIBUTE_RECEIVE_TIMEOUT);
    }

    private void setupThingHandler(int attributeReceiveTimeout) {
        thingHandler = new HomeAssistantThingHandler(haThing, thingHandlerFactory, channelTypeProvider,
                stateDescriptionProvider, channelTypeRegistry, gson, PYTHON, unitProvider,
                mock(HttpClientFactory.class), SUBSCRIBE_TIMEOUT, attributeReceiveTimeout);
        thingHandler.setConnection(bridgeConnection);
        thingHandler.setCallback(callbackMock);
        nonSpyThingHandler = thingHandler;
        thingHandler = spy(thingHandler);
    }

    private void setupThingHandlerWithTopics(List<String> topics) {
        Configuration thingConfiguration = new Configuration();
        thingConfiguration.put(HandlerConfiguration.PROPERTY_BASETOPIC, HandlerConfiguration.DEFAULT_BASETOPIC);
        thingConfiguration.put(HandlerConfiguration.PROPERTY_TOPICS, topics);
        haThing = ThingBuilder.create(HA_TYPE_UID, HA_UID).withBridge(BRIDGE_UID).withConfiguration(thingConfiguration)
                .build();
        setupThingHandler();
    }

    @Test
    public void testInitialize() {
        // When initialize
        thingHandler.initialize();

        verify(callbackMock).statusUpdated(eq(haThing), any());
        // Expect a call to the bridge status changed, the start, the propertiesChanged method
        verify(thingHandler).bridgeStatusChanged(any());
        verify(thingHandler, timeout(SUBSCRIBE_TIMEOUT)).start(any());

        // Expect subscription on each topic from config
        MQTT_TOPICS.forEach(t -> {
            verify(bridgeConnection, timeout(SUBSCRIBE_TIMEOUT)).subscribe(eq(t), any());
        });

        verify(thingHandler, never()).componentDiscovered(any(), any());
        assertThat(haThing.getChannels().size(), is(0));
        // Components discovered after messages in corresponding topics
        var configTopic = "homeassistant/climate/0x847127fffe11dd6a_climate_zigbee2mqtt/config";
        thingHandler.discoverComponents.processMessage(configTopic,
                getResourceAsByteArray("component/configTS0601ClimateThermostat.json"));
        verify(thingHandler, times(1)).componentDiscovered(eq(new HaID(configTopic)), any(Climate.class));

        thingHandler.delayedProcessing.forceProcessNow();
        assertThat(nonSpyThingHandler.getThing().getChannels().size(), is(5));
        verify(stateDescriptionProvider, times(5)).setDescription(any(), any(StateDescription.class));
        verify(channelTypeProvider, times(1)).putChannelGroupType(any());

        configTopic = "homeassistant/switch/0x847127fffe11dd6a_auto_lock_zigbee2mqtt/config";
        thingHandler.discoverComponents.processMessage(configTopic,
                getResourceAsByteArray("component/configTS0601AutoLock.json"));
        verify(thingHandler, times(2)).componentDiscovered(any(), any());
        verify(thingHandler, times(1)).componentDiscovered(eq(new HaID(configTopic)), any(Switch.class));

        thingHandler.delayedProcessing.forceProcessNow();
        assertThat(nonSpyThingHandler.getThing().getChannels().size(), is(7));
        verify(stateDescriptionProvider, atLeast(7)).setDescription(any(), any(StateDescription.class));
        verify(channelTypeProvider, times(3)).putChannelGroupType(any());
    }

    /**
     * Test where the same component is published twice to MQTT. The binding should handle this.
     *
     * @throws InterruptedException
     */
    @Test
    public void testDuplicateComponentPublish() throws InterruptedException {
        thingHandler.initialize();

        verify(callbackMock).statusUpdated(eq(haThing), any());
        // Expect a call to the bridge status changed, the start, the propertiesChanged method
        verify(thingHandler).bridgeStatusChanged(any());
        verify(thingHandler, timeout(SUBSCRIBE_TIMEOUT)).start(any());

        // Expect subscription on each topic from config
        MQTT_TOPICS.forEach(t -> {
            verify(bridgeConnection, timeout(SUBSCRIBE_TIMEOUT)).subscribe(eq(t), any());
        });

        verify(thingHandler, never()).componentDiscovered(any(), any());
        assertThat(haThing.getChannels().size(), is(0));

        //
        //
        // Publish sensor components with identical payload except for
        // change in "name" field. The binding should respect the latest discovery result.
        //
        // This simulates how multiple OpenMQTTGateway devices would publish
        // the same discovery topics for a particular Bluetooth sensor, and thus "competing" with similar but slightly
        // different discovery topics.
        //
        // In fact, only difference is actually "via_device" additional metadata field telling which OpenMQTTGateway
        // published the discovery topic.
        //
        //

        //
        // 1. publish corridor temperature sensor
        //
        var configTopicTempCorridor = "homeassistant/sensor/tempCorridor/config";
        thingHandler.discoverComponents.processMessage(configTopicTempCorridor, new String("""
                    {
                      "state_topic": "+/+/BTtoMQTT/mysensor",
                      "state_template": "{{ value_json.temperature }}",
                      "name": "CorridorTemp",
                      "unit_of_measurement": "°C"
                    }
                """).getBytes(StandardCharsets.UTF_8));
        verify(thingHandler, times(1)).componentDiscovered(eq(new HaID(configTopicTempCorridor)), any(Sensor.class));
        thingHandler.delayedProcessing.forceProcessNow();
        waitForAssert(() -> {
            assertThat("1 channel created", nonSpyThingHandler.getThing().getChannels().size() == 1);
        });

        //
        // 2. publish outside temperature sensor
        //
        var configTopicTempOutside = "homeassistant/sensor/tempOutside/config";
        thingHandler.discoverComponents.processMessage(configTopicTempOutside, new String("""
                    {
                      "state_topic": "+/+/BTtoMQTT/mysensor",
                      "state_template": "{{ value_json.temperature }}",
                      "name": "OutsideTempTemp",
                      "source": "gateway2"
                    }
                """).getBytes(StandardCharsets.UTF_8));
        thingHandler.delayedProcessing.forceProcessNow();
        verify(thingHandler, times(1)).componentDiscovered(eq(new HaID(configTopicTempOutside)), any(Sensor.class));
        waitForAssert(() -> {
            assertThat("2 channel created", nonSpyThingHandler.getThing().getChannels().size() == 2);
        });

        //
        // 3. publish corridor temperature sensor, this time with different name (openHAB channel label)
        //
        thingHandler.discoverComponents.processMessage(configTopicTempCorridor, new String("""
                    {
                      "state_topic": "+/+/BTtoMQTT/mysensor",
                      "state_template": "{{ value_json.temperature }}",
                      "name": "CorridorTemp NEW",
                      "unit_of_measurement": "°C"
                    }
                """).getBytes(StandardCharsets.UTF_8));
        thingHandler.delayedProcessing.forceProcessNow();

        waitForAssert(() -> {
            assertThat("2 channel created", nonSpyThingHandler.getThing().getChannels().size() == 2);
        });

        //
        // verify that both channels are there and the label corresponds to newer discovery topic payload
        //
        Channel corridorTempChannel = nonSpyThingHandler.getThing().getChannel("tempCorridor");
        assertThat("Corridor temperature channel is created", corridorTempChannel, notNullValue());
        Objects.requireNonNull(corridorTempChannel); // for compiler
        assertThat("Corridor temperature channel is having the updated label from 2nd discovery topic publish",
                corridorTempChannel.getLabel(), is("CorridorTemp NEW"));

        Channel outsideTempChannel = nonSpyThingHandler.getThing().getChannel("tempOutside");
        assertThat("Outside temperature channel is created", outsideTempChannel, notNullValue());

        verify(thingHandler, times(2)).componentDiscovered(eq(new HaID(configTopicTempCorridor)), any(Sensor.class));

        waitForAssert(() -> {
            assertThat("2 channel created", nonSpyThingHandler.getThing().getChannels().size() == 2);
        });
    }

    @Test
    public void testDispose() {
        thingHandler.initialize();

        // Expect subscription on each topic from config
        CONFIG_TOPICS.forEach(t -> {
            var fullTopic = HandlerConfiguration.DEFAULT_BASETOPIC + "/" + t + "/config";
            verify(bridgeConnection, timeout(SUBSCRIBE_TIMEOUT)).subscribe(eq(fullTopic), any());
        });
        thingHandler.discoverComponents.processMessage(
                "homeassistant/climate/0x847127fffe11dd6a_climate_zigbee2mqtt/config",
                getResourceAsByteArray("component/configTS0601ClimateThermostat.json"));
        thingHandler.discoverComponents.processMessage(
                "homeassistant/switch/0x847127fffe11dd6a_auto_lock_zigbee2mqtt/config",
                getResourceAsByteArray("component/configTS0601AutoLock.json"));
        thingHandler.delayedProcessing.forceProcessNow();
        assertThat(nonSpyThingHandler.getThing().getChannels().size(), is(7));
        verify(stateDescriptionProvider, atLeast(7)).setDescription(any(), any(StateDescription.class));

        // When dispose
        thingHandler.dispose();

        // Expect unsubscription on each topic from config
        MQTT_TOPICS.forEach(t -> {
            verify(bridgeConnection, timeout(SUBSCRIBE_TIMEOUT)).unsubscribe(eq(t), any());
        });
    }

    @Test
    public void testRemoveThing() {
        thingHandler.initialize();

        // Expect subscription on each topic from config
        CONFIG_TOPICS.forEach(t -> {
            var fullTopic = HandlerConfiguration.DEFAULT_BASETOPIC + "/" + t + "/config";
            verify(bridgeConnection, timeout(SUBSCRIBE_TIMEOUT)).subscribe(eq(fullTopic), any());
        });
        thingHandler.discoverComponents.processMessage(
                "homeassistant/climate/0x847127fffe11dd6a_climate_zigbee2mqtt/config",
                getResourceAsByteArray("component/configTS0601ClimateThermostat.json"));
        thingHandler.discoverComponents.processMessage(
                "homeassistant/switch/0x847127fffe11dd6a_auto_lock_zigbee2mqtt/config",
                getResourceAsByteArray("component/configTS0601AutoLock.json"));
        thingHandler.delayedProcessing.forceProcessNow();
        assertThat(nonSpyThingHandler.getThing().getChannels().size(), is(7));

        // When dispose
        nonSpyThingHandler.handleRemoval();

        // Expect channel descriptions removed, 5 for climate and 2 for switch
        verify(stateDescriptionProvider, times(7)).remove(any());
        // Expect channel group types removed, 1 for each component
        verify(channelTypeProvider, times(2)).removeChannelGroupType(any());
    }

    @Test
    public void testProcessMessageFromUnsupportedComponent() {
        thingHandler.initialize();
        thingHandler.discoverComponents.processMessage("homeassistant/unsupportedType/id_zigbee2mqtt/config",
                "{}".getBytes(StandardCharsets.UTF_8));
        // Ignore unsupported component
        thingHandler.delayedProcessing.forceProcessNow();
        assertThat(haThing.getChannels().size(), is(0));
    }

    @Test
    public void testProcessMessageWithEmptyConfig() {
        thingHandler.initialize();
        thingHandler.discoverComponents.processMessage("homeassistant/sensor/id_zigbee2mqtt/config",
                "".getBytes(StandardCharsets.UTF_8));
        // Ignore component with empty config
        thingHandler.delayedProcessing.forceProcessNow();
        assertThat(haThing.getChannels().size(), is(0));
    }

    @Test
    public void testProcessMessageWithBadFormatConfig() {
        thingHandler.initialize();
        thingHandler.discoverComponents.processMessage("homeassistant/sensor/id_zigbee2mqtt/config",
                "{bad format}}".getBytes(StandardCharsets.UTF_8));
        // Ignore component with bad format config
        thingHandler.delayedProcessing.forceProcessNow();
        assertThat(haThing.getChannels().size(), is(0));
    }

    @Test
    public void testRestoreComponentFromChannelConfig() {
        Configuration thingConfiguration = new Configuration();
        thingConfiguration.put("topics", List.of("switch/0x847127fffe11dd6a_auto_lock_zigbee2mqtt/switch"));

        Configuration config = new Configuration();
        config.put("component", "switch");
        config.put("objectid", List.of("switch"));
        config.put("nodeid", "0x847127fffe11dd6a_auto_lock_zigbee2mqtt");
        config.put("config", List.of("""
                    {
                      "command_topic": "zigbee2mqtt/th1/set/auto_lock",
                      "name": "th1 auto lock",
                      "state_topic": "zigbee2mqtt/th1",
                      "unique_id": "0x847127fffe11dd6a_auto_lock_zigbee2mqtt"
                    }
                """));

        ChannelBuilder channelBuilder = ChannelBuilder
                .create(new ChannelUID(haThing.getUID(), "switch"), CoreItemFactory.SWITCH)
                .withType(ComponentChannelType.SWITCH.getChannelTypeUID()).withConfiguration(config);

        haThing = ThingBuilder.create(HA_TYPE_UID, HA_UID).withBridge(BRIDGE_UID).withChannel(channelBuilder.build())
                .withConfiguration(thingConfiguration).build();

        setupThingHandler();
        thingHandler.initialize();
        assertThat(thingHandler.getComponents().size(), is(1));
        assertThat(thingHandler.getComponents().keySet().iterator().next(), is("switch"));
        assertThat(thingHandler.getComponents().values().iterator().next().getClass(), is(Switch.class));
    }

    @Test
    public void testDuplicateChannelId() {
        thingHandler = new HomeAssistantThingHandler(haThing, thingHandlerFactory, channelTypeProvider,
                stateDescriptionProvider, channelTypeRegistry, gson, PYTHON, unitProvider,
                mock(HttpClientFactory.class), SUBSCRIBE_TIMEOUT, ATTRIBUTE_RECEIVE_TIMEOUT);
        thingHandler.setConnection(bridgeConnection);
        thingHandler.setCallback(callbackMock);
        nonSpyThingHandler = thingHandler;
        thingHandler = spy(thingHandler);

        thingHandler.initialize();

        verify(callbackMock).statusUpdated(eq(haThing), any());
        // Expect a call to the bridge status changed, the start, the propertiesChanged method
        verify(thingHandler).bridgeStatusChanged(any());
        verify(thingHandler, timeout(SUBSCRIBE_TIMEOUT)).start(any());

        MQTT_TOPICS.forEach(t -> {
            verify(bridgeConnection, timeout(SUBSCRIBE_TIMEOUT)).subscribe(eq(t), any());
        });

        verify(thingHandler, never()).componentDiscovered(any(), any());
        assertThat(haThing.getChannels().size(), is(0));

        thingHandler.discoverComponents.processMessage("homeassistant/number/abc/activeEnergyReports/config", """
                {
                  "name":"ActiveEnergyReports",
                  "object_id":"mud_room_cans_switch_(garage)_activeEnergyReports",
                  "state_topic":"zigbee2mqtt/Mud Room Cans Switch (Garage)",
                  "unique_id":"0x04cd15fffedb7f81_activeEnergyReports_zigbee2mqtt",
                  "value_template":"{{ value_json.activeEnergyReports }}",
                  "command_topic":"zigbee2mqtt/Mud Room Cans Switch (Garage)/set"
                }
                """.getBytes(StandardCharsets.UTF_8));
        thingHandler.discoverComponents.processMessage("homeassistant/sensor/abc/activeEnergyReports/config", """
                {
                  "command_topic":"zigbee2mqtt/Mud Room Cans Switch (Garage)/set/activeEnergyReports",
                  "max":32767,
                  "min":0,
                  "name":"ActiveEnergyReports",
                  "object_id":"mud_room_cans_switch_(garage)_activeEnergyReports",
                  "state_topic":"zigbee2mqtt/Mud Room Cans Switch (Garage)",
                  "unique_id":"0x04cd15fffedb7f81_activeEnergyReports_zigbee2mqtt",
                  "value_template":"{{ value_json.activeEnergyReports }}"
                }
                """.getBytes(StandardCharsets.UTF_8));
        thingHandler.delayedProcessing.forceProcessNow();
        waitForAssert(() -> {
            assertThat("2 channels created", nonSpyThingHandler.getThing().getChannels().size() == 2);
        });

        Channel numberChannel = nonSpyThingHandler.getThing().getChannel("activeEnergyReports_number");
        assertThat("Number channel is created", numberChannel, notNullValue());

        Channel sensorChannel = nonSpyThingHandler.getThing().getChannel("activeEnergyReports_sensor");
        assertThat("Sensor channel is created", sensorChannel, notNullValue());
    }

    @Test
    public void testDuplicateChannelIdComplex() {
        thingHandler = new HomeAssistantThingHandler(haThing, thingHandlerFactory, channelTypeProvider,
                stateDescriptionProvider, channelTypeRegistry, gson, PYTHON, unitProvider,
                mock(HttpClientFactory.class), SUBSCRIBE_TIMEOUT, ATTRIBUTE_RECEIVE_TIMEOUT);
        thingHandler.setConnection(bridgeConnection);
        thingHandler.setCallback(callbackMock);
        nonSpyThingHandler = thingHandler;
        thingHandler = spy(thingHandler);

        thingHandler.initialize();

        verify(callbackMock).statusUpdated(eq(haThing), any());
        // Expect a call to the bridge status changed, the start, the propertiesChanged method
        verify(thingHandler).bridgeStatusChanged(any());
        verify(thingHandler, timeout(SUBSCRIBE_TIMEOUT)).start(any());

        MQTT_TOPICS.forEach(t -> {
            verify(bridgeConnection, timeout(SUBSCRIBE_TIMEOUT)).subscribe(eq(t), any());
        });

        verify(thingHandler, never()).componentDiscovered(any(), any());
        assertThat(haThing.getChannels().size(), is(0));

        thingHandler.discoverComponents.processMessage("homeassistant/number/abc/activeEnergyReports/config", """
                {
                  "name":"ActiveEnergyReports",
                  "object_id":"mud_room_cans_switch_(garage)_activeEnergyReports",
                  "state_topic":"zigbee2mqtt/Mud Room Cans Switch (Garage)",
                  "unique_id":"0x04cd15fffedb7f81_activeEnergyReports_zigbee2mqtt",
                  "value_template":"{{ value_json.activeEnergyReports }}",
                  "command_topic":"zigbee2mqtt/Mud Room Cans Switch (Garage)/set",
                  "json_attributes_topic":"somewhere"
                }
                """.getBytes(StandardCharsets.UTF_8));
        thingHandler.discoverComponents.processMessage("homeassistant/sensor/abc/activeEnergyReports/config", """
                {
                  "command_topic":"zigbee2mqtt/Mud Room Cans Switch (Garage)/set/activeEnergyReports",
                  "max":32767,
                  "min":0,
                  "name":"ActiveEnergyReports",
                  "object_id":"mud_room_cans_switch_(garage)_activeEnergyReports",
                  "state_topic":"zigbee2mqtt/Mud Room Cans Switch (Garage)",
                  "unique_id":"0x04cd15fffedb7f81_activeEnergyReports_zigbee2mqtt",
                  "value_template":"{{ value_json.activeEnergyReports }}",
                  "json_attributes_topic":"somewhere"
                }
                """.getBytes(StandardCharsets.UTF_8));
        thingHandler.delayedProcessing.forceProcessNow();
        waitForAssert(() -> {
            assertThat("4 channels created", nonSpyThingHandler.getThing().getChannels().size() == 4);
        });

        Channel numberChannel = nonSpyThingHandler.getThing().getChannel("activeEnergyReports_number#number");
        assertThat("Number channel is created", numberChannel, notNullValue());

        Channel sensorChannel = nonSpyThingHandler.getThing().getChannel("activeEnergyReports_sensor#sensor");
        assertThat("Sensor channel is created", sensorChannel, notNullValue());
    }

    @Test
    public void testDevices() {
        setupThingHandlerWithTopics(DEVICE_ONLY_TOPICS);

        // When initialize
        thingHandler.initialize();

        verify(thingHandler, never()).componentDiscovered(any(), any());
        assertThat(haThing.getChannels().size(), is(0));

        // Components discovered after messages in corresponding topics
        var configTopic = "homeassistant/device/mydevice/config";
        thingHandler.discoverComponents.processMessage(configTopic,
                getResourceAsByteArray("component/configDevice1.json"));
        verify(thingHandler).componentDiscovered(
                eq(new HaID("homeassistant/sensor/mydevice/some_unique_component_id1/config")), any(Sensor.class));
        verify(thingHandler).componentDiscovered(eq(new HaID("homeassistant/sensor/mydevice/some_unique_id2/config")),
                any(Sensor.class));

        thingHandler.delayedProcessing.forceProcessNow();
        assertThat(nonSpyThingHandler.getThing().getChannels().size(), is(2));
        nonSpyThingHandler.getThing().getChannels()
                .forEach(channel -> assertThat(channel.getConfiguration().containsKey("config"), is(false)));
    }

    @ParameterizedTest
    @CsvSource({ "temp, testnode_temp", "temp-sensor, testnode_temp_sensor",
            "temp.sensor:reading#1, testnode_temp_sensor_reading_1", "témperature, testnode_t_mperature" })
    public void testDeviceWithNodeId(String componentId, String channelId) {
        setupThingHandlerWithTopics(List.of("device/testnode/dev1"));
        thingHandler.initialize();

        thingHandler.discoverComponents.processMessage("homeassistant/device/testnode/dev1/config", """
                {
                  "dev": {"identifiers": ["testnode_dev1"], "name": "dev1"},
                  "o": {"name": "repro"},
                  "cmps": {
                    "%s": {
                      "p": "sensor",
                      "name": "Temperature",
                      "unique_id": "testnode_dev1_temp",
                      "state_topic": "test/dev1/temp"
                    }
                  }
                }
                """.formatted(componentId).getBytes(StandardCharsets.UTF_8));
        thingHandler.delayedProcessing.forceProcessNow();

        assertThat(nonSpyThingHandler.getThing().getChannels().size(), is(1));
        assertThat(nonSpyThingHandler.getThing().getChannel(channelId), notNullValue());
    }

    @ParameterizedTest
    @CsvSource({ "false, false", "true, false", "false, true", "true, true" })
    public void testDeviceComponentIdCollisions(boolean reverseOrder, boolean grouped) {
        setupThingHandlerWithTopics(List.of("device/testnode/dev1"));
        thingHandler.initialize();

        String first = deviceSensorConfig("temp.sensor", grouped);
        String second = deviceSensorConfig("temp_sensor", grouped);
        String payload = """
                {
                  "dev": {"identifiers": ["testnode_dev1"], "name": "dev1"},
                  "o": {"name": "repro"},
                  "cmps": {%s, %s, %s, %s}
                }
                """.formatted(reverseOrder ? second : first, reverseOrder ? first : second,
                deviceSensorConfig("temp:sensor", grouped), deviceSensorConfig("humidity", grouped));
        String configTopic = "homeassistant/device/testnode/dev1/config";
        thingHandler.discoverComponents.processMessage(configTopic, payload.getBytes(StandardCharsets.UTF_8));
        thingHandler.delayedProcessing.forceProcessNow();

        var channels = nonSpyThingHandler.getThing().getChannels();
        assertThat(channels.size(), is(grouped ? 8 : 4));
        assertThat(channels.stream().map(Channel::getUID).distinct().count(), is((long) channels.size()));
        assertThat(nonSpyThingHandler.getThing().getChannel(grouped ? "testnode_humidity#sensor" : "testnode_humidity"),
                notNullValue());
        Map<String, String> componentIds = nonSpyThingHandler.getComponents().values().stream().collect(
                Collectors.toMap(component -> component.getHaID().objectID, component -> component.getComponentId()));
        assertThat(componentIds.size(), is(4));
        assertThat(componentIds.get("testnode temp.sensor"),
                is("testnode_temp_sensor_homeassistant_2Fsensor_2Fdev1_2Ftestnode_20temp_2Esensor_2Fconfig"));
        assertThat(componentIds.get("testnode temp_sensor"),
                is("testnode_temp_sensor_homeassistant_2Fsensor_2Fdev1_2Ftestnode_20temp_5Fsensor_2Fconfig"));

        // A changed payload replaces the components; their channel IDs must remain stable.
        thingHandler.discoverComponents.processMessage(configTopic,
                payload.replace("Temperature", "Updated temperature").getBytes(StandardCharsets.UTF_8));
        thingHandler.delayedProcessing.forceProcessNow();
        nonSpyThingHandler.getComponents().values()
                .forEach(component -> assertThat(component.getName(), is("Updated temperature")));
        assertThat(
                nonSpyThingHandler.getThing().getChannels().stream().map(Channel::getUID).collect(Collectors.toSet()),
                is(channels.stream().map(Channel::getUID).collect(Collectors.toSet())));
        assertThat(
                nonSpyThingHandler.getComponents().values().stream().collect(Collectors
                        .toMap(component -> component.getHaID().objectID, component -> component.getComponentId())),
                is(componentIds));

        String persistedCache = thingHandler.config.deviceConfig;
        nonSpyThingHandler.dispose();
        setupThingHandlerWithTopics(List.of("device/testnode/dev1"));
        haThing.getConfiguration().put(HandlerConfiguration.PROPERTY_DEVICE_CONFIG, persistedCache);
        thingHandler.initialize();
        thingHandler.delayedProcessing.forceProcessNow();
        assertThat(
                nonSpyThingHandler.getThing().getChannels().stream().map(Channel::getUID).collect(Collectors.toSet()),
                is(channels.stream().map(Channel::getUID).collect(Collectors.toSet())));
    }

    @ParameterizedTest
    @CsvSource({ "false, false", "true, false", "false, true", "true, true" })
    @Timeout(value = 30, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    public void testOverlappingDeviceAndIndividualDiscovery(boolean individualFirst, boolean removeDevice) {
        setupThingHandlerWithTopics(List.of("device/dev1", "sensor/dev1/temp"));
        thingHandler.initialize();
        String devicePayload = """
                {"dev": {"identifiers": ["dev1"]}, "o": {"name": "repro"}, "cmps": {%s}}
                """.formatted(deviceSensorConfig("temp", false));
        String individualPayload = """
                {"unique_id": "individual_temp", "state_topic": "test/individual/temp", "name": "Individual"}
                """;
        if (individualFirst) {
            discoverConfig("sensor/dev1/temp", individualPayload);
        }
        discoverConfig("device/dev1", devicePayload);
        if (!individualFirst) {
            discoverConfig("sensor/dev1/temp", individualPayload);
        }
        var channels = nonSpyThingHandler.getThing().getChannels();
        assertThat(channels.size(), is(2));
        assertThat(channels.stream().map(Channel::getUID).distinct().count(), is(2L));
        assertThat(nonSpyThingHandler.getComponents().values().stream().map(component -> component.getHaID()).distinct()
                .count(), is(1L));
        var channelIds = channels.stream().map(Channel::getUID).collect(Collectors.toSet());
        discoverConfig("sensor/dev1/temp", individualPayload.replace("Individual", "Updated individual"));
        discoverConfig("device/dev1", devicePayload.replace("Temperature", "Updated temperature"));
        assertThat(
                nonSpyThingHandler.getThing().getChannels().stream().map(Channel::getUID).collect(Collectors.toSet()),
                is(channelIds));

        var remaining = nonSpyThingHandler.getComponents().values().stream()
                .filter(component -> "individual_temp".equals(component.getConfig().getUniqueId()) == removeDevice)
                .findFirst().orElseThrow();
        var remainingIds = remaining.getChannels().stream().map(Channel::getUID).collect(Collectors.toSet());
        discoverConfig(removeDevice ? "device/dev1" : "sensor/dev1/temp", "");
        assertThat(
                nonSpyThingHandler.getThing().getChannels().stream().map(Channel::getUID).collect(Collectors.toSet()),
                is(remainingIds));
        assertThat(thingHandler.config.topics.contains(removeDevice ? "sensor/dev1/temp" : "device/dev1"), is(true));
        if (removeDevice) {
            assertThat(thingHandler.config.deviceConfig, is(""));
        }
    }

    @ParameterizedTest
    @CsvSource({ "scene, scene, false", "device_automation, button, false", "scene, scene, true",
            "device_automation, button, true" })
    public void testEffectiveComponentIdsPreserveMerging(String platform, String channelId, boolean collision) {
        String sensorId = collision ? channelId : "evening";
        String mergedId = collision ? channelId + "_" + platform : channelId;
        setupThingHandlerWithTopics(List.of(platform + "/evening", "sensor/" + sensorId, platform + "/morning"));
        thingHandler.initialize();
        String payload = "scene".equals(platform) ? """
                {"unique_id": "%s", "command_topic": "test/scene", "name": "%s"}
                """
                : """
                        {"automation_type": "trigger", "device": {"identifiers": ["button"]}, "topic": "test/button", "subtype": "button", "type": "%s", "payload": "%s"}
                        """;
        discoverConfig(platform + "/evening", payload.formatted("evening", "evening"));
        discoverConfig("sensor/" + sensorId, """
                {"unique_id": "evening_sensor", "state_topic": "test/evening"}
                """);
        assertThat(nonSpyThingHandler.getThing().getChannel(mergedId), notNullValue());
        assertThat(nonSpyThingHandler.getThing().getChannel(collision ? sensorId + "_sensor" : sensorId),
                notNullValue());
        discoverConfig(platform + "/morning", payload.formatted("morning", "morning"));
        assertThat(nonSpyThingHandler.getThing().getChannels().size(), is(2));
        assertThat(nonSpyThingHandler.getThing().getChannel(mergedId), notNullValue());
        assertThat(nonSpyThingHandler.getThing().getChannel(collision ? sensorId + "_sensor" : sensorId),
                notNullValue());
    }

    @ParameterizedTest
    @CsvSource({ "false, false", "true, false", "false, true", "true, true" })
    public void testMixedPlatformCollisionsPreserveResolvedIds(boolean reverseOrder, boolean numberFirst) {
        setupThingHandlerWithTopics(List.of("device/dev1"));
        thingHandler.initialize();
        String devicePayload = """
                {"dev": {"identifiers": ["dev1"]}, "o": {"name": "repro"}, "cmps": {%s}}
                """;
        String numberConfig = """
                "temp-sensor": {"p": "number", "unique_id": "number", "command_topic": "test/number/set"}
                """;
        if (numberFirst) {
            discoverConfig("device/dev1", devicePayload.formatted(numberConfig));
        }
        String first = deviceSensorConfig("temp.sensor", false);
        String second = deviceSensorConfig("temp_sensor", false);
        String sensors = (reverseOrder ? second : first) + "," + (reverseOrder ? first : second);
        discoverConfig("device/dev1", devicePayload.formatted(sensors + (numberFirst ? "," + numberConfig : "")));
        var sensorIds = nonSpyThingHandler.getThing().getChannels().stream()
                .filter(channel -> !channel.getUID().getId().endsWith("_number")).map(Channel::getUID)
                .collect(Collectors.toSet());
        assertThat(sensorIds.size(), is(2));
        discoverConfig("device/dev1", devicePayload.formatted(sensors + "," + numberConfig));
        assertThat(nonSpyThingHandler.getThing().getChannels().size(), is(3));
        for (ChannelUID id : sensorIds) {
            assertThat(nonSpyThingHandler.getThing().getChannel(id), notNullValue());
        }
        assertThat(nonSpyThingHandler.getThing().getChannel("temp_sensor_number"), notNullValue());
    }

    @ParameterizedTest
    @CsvSource({ "false", "true" })
    public void testResolvedIdSurvivesCollisionRemovalAndRestart(boolean grouped) {
        setupThingHandlerWithTopics(List.of("device/dev1"));
        thingHandler.initialize();
        String payload = """
                {"dev": {"identifiers": ["dev1"]}, "o": {"name": "repro"}, "cmps": {%s}}
                """;
        String survivor = deviceSensorConfig("temp.sensor", grouped);
        discoverConfig("device/dev1", payload.formatted(survivor + "," + deviceSensorConfig("temp_sensor", grouped)));
        var expectedIds = nonSpyThingHandler.getComponents().values().stream()
                .filter(component -> component.getHaID().objectID.equals("temp.sensor"))
                .flatMap(component -> component.getChannels().stream()).map(Channel::getUID)
                .collect(Collectors.toSet());
        discoverConfig("device/dev1", payload.formatted(survivor));
        assertThat(
                nonSpyThingHandler.getThing().getChannels().stream().map(Channel::getUID).collect(Collectors.toSet()),
                is(expectedIds));

        String cache = thingHandler.config.deviceConfig;
        Map<String, String> properties = Map.copyOf(nonSpyThingHandler.getThing().getProperties());
        nonSpyThingHandler.dispose();
        Configuration configuration = new Configuration();
        configuration.put(HandlerConfiguration.PROPERTY_BASETOPIC, HandlerConfiguration.DEFAULT_BASETOPIC);
        configuration.put(HandlerConfiguration.PROPERTY_TOPICS, List.of("device/dev1"));
        configuration.put(HandlerConfiguration.PROPERTY_DEVICE_CONFIG, cache);
        haThing = ThingBuilder.create(HA_TYPE_UID, HA_UID).withBridge(BRIDGE_UID).withConfiguration(configuration)
                .withProperties(properties).build();
        setupThingHandler();
        thingHandler.initialize();
        thingHandler.delayedProcessing.forceProcessNow();
        assertThat(
                nonSpyThingHandler.getThing().getChannels().stream().map(Channel::getUID).collect(Collectors.toSet()),
                is(expectedIds));
        discoverConfig("device/dev1", payload.formatted(survivor));
        assertThat(
                nonSpyThingHandler.getThing().getChannels().stream().map(Channel::getUID).collect(Collectors.toSet()),
                is(expectedIds));
        discoverConfig("device/dev1", "");
        assertThat(nonSpyThingHandler.getThing().getChannels().size(), is(0));
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    @Timeout(value = 60, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    public void testResolvedIdSurvivesBrokerReconnect(boolean grouped) {
        setupThingHandlerWithTopics(List.of("device/dev1"));
        thingHandler.initialize();
        nonSpyThingHandler.config = thingHandler.config;
        var online = new ThingStatusInfo(ThingStatus.ONLINE, ThingStatusDetail.NONE, "");
        var offline = new ThingStatusInfo(ThingStatus.OFFLINE, ThingStatusDetail.NONE, "");
        nonSpyThingHandler.bridgeStatusChanged(online);
        String payload = """
                {"dev": {"identifiers": ["dev1"]}, "o": {"name": "repro"}, "cmps": {%s}}
                """;
        String survivor = deviceSensorConfig("temp.sensor", grouped);
        discoverConfig("device/dev1", payload.formatted(survivor + "," + deviceSensorConfig("temp_sensor", grouped)));
        discoverConfig("device/dev1", payload.formatted(survivor));
        var expectedIds = nonSpyThingHandler.getThing().getChannels().stream().map(Channel::getUID)
                .collect(Collectors.toSet());

        for (int reconnect = 0; reconnect < 2; reconnect++) {
            // the framework reports the status after the bridge changed it
            bridgeThing.setStatusInfo(offline);
            nonSpyThingHandler.bridgeStatusChanged(offline);
            assertThat(nonSpyThingHandler.getComponents().size(), is(0));
            bridgeThing.setStatusInfo(online);
            nonSpyThingHandler.bridgeStatusChanged(online);
            discoverConfig("device/dev1", payload.formatted(survivor));
            assertThat(nonSpyThingHandler.getThing().getChannels().stream().map(Channel::getUID)
                    .collect(Collectors.toSet()), is(expectedIds));
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    public void testDeviceUniqueIdChangeReplacesDiscoveryMember(boolean grouped) {
        setupThingHandlerWithTopics(List.of("device/dev1"));
        thingHandler.initialize();
        String payload = """
                {"dev": {"identifiers": ["dev1"]}, "o": {"name": "repro"}, "cmps": {%s}}
                """;
        String original = deviceSensorConfig("temp.sensor", grouped);
        String neighbor = deviceSensorConfig("temp_sensor", grouped);
        discoverConfig("device/dev1", payload.formatted(original + "," + neighbor));
        var expectedIds = nonSpyThingHandler.getThing().getChannels().stream().map(Channel::getUID)
                .collect(Collectors.toSet());
        for (String uniqueId : List.of("replacement", "replacement_again")) {
            String replacement = original
                    .replace("\"unique_id\": \"temp.sensor\"", "\"unique_id\": \"" + uniqueId + "\"")
                    .replace("Temperature", "Replacement temperature");
            discoverConfig("device/dev1", payload.formatted(replacement + "," + neighbor));
            assertThat(nonSpyThingHandler.getComponents().size(), is(2));
            var member = nonSpyThingHandler.getComponents().values().stream()
                    .filter(component -> component.getHaID().objectID.equals("temp.sensor")).findFirst().orElseThrow();
            assertThat(member.getConfig().getUniqueId(), is(uniqueId));
            assertThat(member.getName(), is("Replacement temperature"));
            assertThat(nonSpyThingHandler.getThing().getChannels().stream().map(Channel::getUID)
                    .collect(Collectors.toSet()), is(expectedIds));
        }
        discoverConfig("device/dev1", "");
        assertThat(nonSpyThingHandler.getThing().getChannels().size(), is(0));
    }

    @ParameterizedTest
    @ValueSource(strings = { "not json", "[]", "null", "{\"sensor_temp\": 23}",
            "{\"sensor_temp\": \"invalid#channel\"}" })
    public void testInvalidPersistedComponentIdsAreIgnored(String storedIds) {
        setupThingHandlerWithTopics(List.of("device/dev1"));
        haThing = ThingBuilder.create(HA_TYPE_UID, HA_UID).withBridge(BRIDGE_UID)
                .withConfiguration(haThing.getConfiguration()).withProperty("componentIds", storedIds).build();
        setupThingHandler();
        thingHandler.initialize();
        discoverConfig("device/dev1", """
                {"dev": {"identifiers": ["dev1"]}, "o": {"name": "repro"}, "cmps": {%s}}
                """.formatted(deviceSensorConfig("temp", false)));
        assertThat(nonSpyThingHandler.getThing().getChannels().size(), is(1));
        assertThat(nonSpyThingHandler.getThing().getChannel("temp"), notNullValue());
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    public void testMergedSceneIdSurvivesReorderingAndRestart(boolean removeRepresentative) {
        setupThingHandlerWithTopics(List.of("device/dev1"));
        thingHandler.initialize();
        String evening = "\"evening\": {\"p\": \"scene\", \"unique_id\": \"evening\", \"name\": \"Evening\", \"command_topic\": \"test/evening\"}";
        String morning = "\"morning\": {\"p\": \"scene\", \"unique_id\": \"morning\", \"name\": \"Morning\", \"command_topic\": \"test/morning\"}";
        String payload = "{\"dev\": {\"identifiers\": [\"dev1\"]}, \"o\": {\"name\": \"repro\"}, \"cmps\": {%s}}";
        discoverConfig("device/dev1",
                payload.formatted(evening + "," + deviceSensorConfig("scene", false) + "," + morning));
        assertThat(nonSpyThingHandler.getThing().getChannel("scene_scene"), notNullValue());

        discoverConfig("device/dev1", payload.formatted(morning + "," + evening));
        assertThat(nonSpyThingHandler.getThing().getChannels().size(), is(1));
        assertThat(sceneLabels(), is(List.of("Evening", "Morning")));
        if (removeRepresentative) {
            discoverConfig("device/dev1", payload.formatted(evening));
            assertThat(sceneLabels(), is(List.of("Evening")));
        }
        assertThat(nonSpyThingHandler.getThing().getChannel("scene_scene"), notNullValue());

        String cache = thingHandler.config.deviceConfig;
        Map<String, String> properties = Map.copyOf(nonSpyThingHandler.getThing().getProperties());
        nonSpyThingHandler.dispose();
        Configuration configuration = new Configuration();
        configuration.put(HandlerConfiguration.PROPERTY_BASETOPIC, HandlerConfiguration.DEFAULT_BASETOPIC);
        configuration.put(HandlerConfiguration.PROPERTY_TOPICS, List.of("device/dev1"));
        configuration.put(HandlerConfiguration.PROPERTY_DEVICE_CONFIG, cache);
        haThing = ThingBuilder.create(HA_TYPE_UID, HA_UID).withBridge(BRIDGE_UID).withConfiguration(configuration)
                .withProperties(properties).build();
        setupThingHandler();
        thingHandler.initialize();
        thingHandler.delayedProcessing.forceProcessNow();
        assertThat(nonSpyThingHandler.getThing().getChannels().size(), is(1));
        assertThat(nonSpyThingHandler.getThing().getChannel("scene_scene"), notNullValue());
        assertThat(sceneLabels(), is(removeRepresentative ? List.of("Evening") : List.of("Evening", "Morning")));
    }

    @Test
    public void testMergedSceneMemberReplacementPreservesOtherMembers() {
        setupThingHandlerWithTopics(List.of("scene/evening", "scene/morning", "sensor/scene"));
        thingHandler.initialize();
        String payload = "{\"unique_id\": \"%s\", \"name\": \"%s\", \"command_topic\": \"test/%s\"}";
        discoverConfig("scene/evening", payload.formatted("evening", "Evening", "evening"));
        discoverConfig("scene/morning", payload.formatted("morning", "Morning", "morning"));
        discoverConfig("sensor/scene", "{\"unique_id\": \"sensor\", \"state_topic\": \"test/state\"}");
        assertThat(sceneLabels(), is(List.of("Evening", "Morning")));

        discoverConfig("scene/morning", payload.formatted("morning", "Daytime", "daytime"));
        assertThat(nonSpyThingHandler.getThing().getChannels().size(), is(2));
        assertThat(nonSpyThingHandler.getThing().getChannel("scene_scene"), notNullValue());
        assertThat(sceneLabels(), is(List.of("Evening", "Daytime")));

        discoverConfig("scene/morning", payload.formatted("morning_v2", "Daytime", "daytime"));
        assertThat(nonSpyThingHandler.getThing().getChannels().size(), is(2));
        assertThat(sceneLabels(), is(List.of("Evening", "Daytime")));

        discoverConfig("scene/evening", "");
        assertThat(nonSpyThingHandler.getThing().getChannel("scene_scene"), notNullValue());
        assertThat(sceneLabels(), is(List.of("Daytime")));

        discoverConfig("scene/morning", "");
        assertThat(nonSpyThingHandler.getThing().getChannels().size(), is(1));
        assertThat(nonSpyThingHandler.getThing().getChannel("scene_sensor"), notNullValue());
    }

    @Test
    public void testLatestDeviceActionWinsWithinBatch() {
        setupThingHandlerWithTopics(List.of("device/dev1"));
        thingHandler.initialize();
        nonSpyThingHandler.config.topics = thingHandler.config.topics;
        String payload = """
                {"dev": {"identifiers": ["dev1"]}, "o": {"name": "repro"}, "cmps": {%s}}
                """.formatted(deviceSensorConfig("temp", false));
        discoverConfig("device/dev1", payload);
        String topic = configTopicToMqtt("device/dev1");
        byte[] transientConfig = payload.replace("Temperature", "Transient").getBytes(StandardCharsets.UTF_8);
        thingHandler.discoverComponents.processMessage(topic, transientConfig);
        thingHandler.discoverComponents.processMessage(topic, payload.getBytes(StandardCharsets.UTF_8));
        thingHandler.delayedProcessing.forceProcessNow();
        assertThat(Objects.requireNonNull(nonSpyThingHandler.getComponents().get("temp")).getName(), is("Temperature"));

        thingHandler.discoverComponents.processMessage(topic, new byte[0]);
        thingHandler.discoverComponents.processMessage(topic,
                payload.replace("Temperature", "Latest").getBytes(StandardCharsets.UTF_8));
        thingHandler.delayedProcessing.forceProcessNow();
        assertThat(Objects.requireNonNull(nonSpyThingHandler.getComponents().get("temp")).getName(), is("Latest"));
        assertThat(nonSpyThingHandler.config.topics, is(List.of("device/dev1")));

        thingHandler.discoverComponents.processMessage(topic, transientConfig);
        thingHandler.discoverComponents.processMessage(topic, new byte[0]);
        thingHandler.delayedProcessing.forceProcessNow();
        assertThat(nonSpyThingHandler.getThing().getChannels().size(), is(0));
    }

    @Test
    public void testMigrationWithinBatchPreservesAssignedId() {
        setupThingHandlerWithTopics(List.of("sensor/dev1/temp", "number/dev1/temp", "device/dev1"));
        thingHandler.initialize();
        nonSpyThingHandler.config.topics = thingHandler.config.topics;
        discoverConfig("sensor/dev1/temp", "{\"unique_id\": \"temp\", \"state_topic\": \"test/temp\"}");
        discoverConfig("number/dev1/temp", "{\"unique_id\": \"number\", \"command_topic\": \"test/number/set\"}");
        assertThat(nonSpyThingHandler.getThing().getChannel("temp_sensor"), notNullValue());

        thingHandler.discoverComponents.processMessage(configTopicToMqtt("sensor/dev1/temp"),
                "{\"migrate_discovery\": true}".getBytes(StandardCharsets.UTF_8));
        thingHandler.discoverComponents.processMessage(configTopicToMqtt("device/dev1"), """
                {"dev": {"identifiers": ["dev1"]}, "o": {"name": "repro"}, "cmps": {%s}}
                """.formatted(deviceSensorConfig("temp", false)).getBytes(StandardCharsets.UTF_8));
        thingHandler.delayedProcessing.forceProcessNow();
        assertThat(nonSpyThingHandler.getThing().getChannels().size(), is(2));
        assertThat(nonSpyThingHandler.getThing().getChannel("temp_sensor"), notNullValue());
        assertThat(nonSpyThingHandler.config.topics.contains("sensor/dev1/temp"), is(false));
        assertThat(nonSpyThingHandler.config.topics.contains("device/dev1"), is(true));
        discoverConfig("device/dev1", "");
        assertThat(nonSpyThingHandler.getThing().getChannels().size(), is(1));
        assertThat(nonSpyThingHandler.getThing().getChannel("temp_number"), notNullValue());
    }

    private List<String> sceneLabels() {
        var scene = nonSpyThingHandler.getComponents().values().stream().filter(Scene.class::isInstance).findFirst()
                .orElseThrow();
        var channel = Objects.requireNonNull(scene.getChannel(scene.getComponentId()));
        return channel.getState().getCache().createCommandDescription().build().getCommandOptions().stream()
                .map(option -> Objects.requireNonNull(option.getLabel())).toList();
    }

    private void discoverConfig(String topic, String payload) {
        thingHandler.discoverComponents.processMessage(configTopicToMqtt(topic),
                payload.getBytes(StandardCharsets.UTF_8));
        thingHandler.delayedProcessing.forceProcessNow();
    }

    private static String deviceSensorConfig(String componentId, boolean grouped) {
        return """
                "%s": {
                  "p": "sensor",
                  "name": "Temperature",
                  "unique_id": "%s",
                  "state_topic": "test/dev1/%s"%s
                }
                """.formatted(componentId, componentId, componentId,
                grouped ? ", \"json_attributes_topic\": \"test/dev1/attributes\"" : "");
    }

    @Test
    public void testFileConfiguredTopicsCreateChannelsAfterMqttConfigMessages() {
        setupThingHandlerWithTopics(List.of("switch/0x847127fffe11dd6a_auto_lock_zigbee2mqtt"));
        thingHandler.initialize();

        assertThat("no channels before discovery payload arrives", nonSpyThingHandler.getThing().getChannels().size(),
                is(0));

        String configTopic = "homeassistant/switch/0x847127fffe11dd6a_auto_lock_zigbee2mqtt/config";
        thingHandler.discoverComponents.processMessage(configTopic,
                getResourceAsByteArray("component/configTS0601AutoLock.json"));
        thingHandler.delayedProcessing.forceProcessNow();

        waitForAssert(() -> {
            assertThat("channels created from MQTT discovery payload",
                    nonSpyThingHandler.getThing().getChannels().size(), is(2));
        });
    }

    @Test
    public void testDeviceJsonChangeRemovesMissingComponents() {
        setupThingHandlerWithTopics(DEVICE_ONLY_TOPICS);
        thingHandler.initialize();

        String configTopic = "homeassistant/device/mydevice/config";
        thingHandler.discoverComponents.processMessage(configTopic,
                getResourceAsByteArray("component/configDevice1.json"));
        thingHandler.delayedProcessing.forceProcessNow();

        waitForAssert(() -> {
            assertThat(nonSpyThingHandler.getThing().getChannels().size(), is(2));
        });

        thingHandler.discoverComponents.processMessage(configTopic, """
                {
                  "dev": {
                    "ids": "ea334450945afc",
                    "name": "Kitchen"
                  },
                  "o": {
                    "name":"bla2mqtt",
                    "sw": "2.1",
                    "url": "https://bla2mqtt.example.com/support"
                  },
                  "cmps": {
                    "some_unique_component_id1": {
                      "p": "sensor",
                      "device_class": "temperature",
                      "unit_of_measurement": "°C",
                      "value_template": "{{ value_json.temperature}}",
                      "unique_id": "temp01ae_t"
                    }
                  },
                  "state_topic": "sensorBedroom/state",
                  "qos": 2
                }
                """.getBytes(StandardCharsets.UTF_8));
        thingHandler.delayedProcessing.forceProcessNow();

        waitForAssert(() -> {
            assertThat(nonSpyThingHandler.getThing().getChannels().size(), is(1));
        });
    }

    @ParameterizedTest
    @ValueSource(strings = { "infrared", "update" })
    public void testStandaloneComponentWithoutChannelsRestoredFromThingConfiguration(String platform) {
        String topic = platform + "/my-device";
        setupThingHandlerWithTopics(List.of(topic));
        String configTopic = "homeassistant/" + topic + "/config";
        boolean infrared = "infrared".equals(platform);
        String payload = infrared ? """
                {"schema":"emitter","command_topic":"infrared/send"}
                """ : """
                {"state_topic":"update/state","command_topic":"update/install","payload_install":"INSTALL"}
                """;
        var actionClass = infrared ? HomeAssistantInfraredThingActions.class : HomeAssistantUpdateThingActions.class;

        nonSpyThingHandler.initialize();
        nonSpyThingHandler.discoverComponents.processMessage(configTopic, payload.getBytes(StandardCharsets.UTF_8));
        nonSpyThingHandler.delayedProcessing.forceProcessNow();

        waitForAssert(() -> assertThat(nonSpyThingHandler.getThing().getConfiguration()
                .containsKey(HandlerConfiguration.PROPERTY_COMPONENT_CONFIGS), is(true)));
        assertThat(nonSpyThingHandler.getThing().getChannels().isEmpty(), is(true));
        Configuration savedConfiguration = nonSpyThingHandler.getThing().getConfiguration();
        nonSpyThingHandler.dispose();

        haThing = ThingBuilder.create(HA_TYPE_UID, HA_UID).withBridge(BRIDGE_UID).withConfiguration(savedConfiguration)
                .build();
        setupThingHandler();
        nonSpyThingHandler.initialize();
        nonSpyThingHandler.delayedProcessing.forceProcessNow();

        waitForAssert(() -> verify(thingHandlerFactory).registerService(nonSpyThingHandler, actionClass));
        assertThat(nonSpyThingHandler.getThing().getChannels().isEmpty(), is(true));

        nonSpyThingHandler.discoverComponents.processMessage(configTopic, new byte[0]);
        nonSpyThingHandler.delayedProcessing.forceProcessNow();

        waitForAssert(() -> assertThat(
                nonSpyThingHandler.getThing().getConfiguration().get(HandlerConfiguration.PROPERTY_COMPONENT_CONFIGS),
                is("")));
        assertThat(nonSpyThingHandler.getComponents().isEmpty(), is(true));
    }

    @ParameterizedTest
    @ValueSource(strings = { "infrared", "update" })
    public void testReconnectRestoresComponentWithoutRegisteringActionAgain(String platform) {
        String topic = platform + "/my-device";
        setupThingHandlerWithTopics(List.of(topic, "sensor/temperature"));
        boolean infrared = "infrared".equals(platform);
        var actionClass = infrared ? HomeAssistantInfraredThingActions.class : HomeAssistantUpdateThingActions.class;

        nonSpyThingHandler.initialize();
        discoverConfig(topic, infrared ? """
                {"schema":"emitter","command_topic":"infrared/send"}
                """ : """
                {"state_topic":"update/state","command_topic":"update/install","payload_install":"INSTALL"}
                """);
        Object savedCache = nonSpyThingHandler.getThing().getConfiguration()
                .get(HandlerConfiguration.PROPERTY_COMPONENT_CONFIGS);
        assertThat(savedCache instanceof String cache && !cache.isBlank(), is(true));

        var offline = new ThingStatusInfo(ThingStatus.OFFLINE, ThingStatusDetail.NONE, "");
        bridgeThing.setStatusInfo(offline);
        nonSpyThingHandler.bridgeStatusChanged(offline);
        var online = new ThingStatusInfo(ThingStatus.ONLINE, ThingStatusDetail.NONE, "");
        bridgeThing.setStatusInfo(online);
        nonSpyThingHandler.bridgeStatusChanged(online);
        discoverConfig("sensor/temperature", """
                {"state_topic":"sensor/temperature/state"}
                """);

        assertThat(nonSpyThingHandler.getComponents().size(), is(2));
        verify(thingHandlerFactory).registerService(nonSpyThingHandler, actionClass);
        assertThat(
                nonSpyThingHandler.getThing().getConfiguration().get(HandlerConfiguration.PROPERTY_COMPONENT_CONFIGS),
                is(savedCache));
    }

    @Test
    public void testReconnectRestoresDeviceInfraredEmitter() {
        setupThingHandlerWithTopics(DEVICE_ONLY_TOPICS);
        nonSpyThingHandler.initialize();
        discoverConfig("device/mydevice", """
                {
                  "dev":{"ids":"device"},
                  "o":{"name":"test"},
                  "cmps":{"remote":{"p":"infrared","uniq_id":"remote","schema":"emitter","cmd_t":"remote/send"}}
                }
                """);
        assertThat(nonSpyThingHandler.getComponents().size(), is(1));
        assertThat(nonSpyThingHandler.getThing().getChannels().isEmpty(), is(true));

        var offline = new ThingStatusInfo(ThingStatus.OFFLINE, ThingStatusDetail.NONE, "");
        bridgeThing.setStatusInfo(offline);
        nonSpyThingHandler.bridgeStatusChanged(offline);
        assertThat(nonSpyThingHandler.getComponents().isEmpty(), is(true));
        var online = new ThingStatusInfo(ThingStatus.ONLINE, ThingStatusDetail.NONE, "");
        bridgeThing.setStatusInfo(online);
        nonSpyThingHandler.bridgeStatusChanged(online);
        nonSpyThingHandler.delayedProcessing.forceProcessNow();

        assertThat(nonSpyThingHandler.getComponents().size(), is(1));
        assertThat(nonSpyThingHandler.getThing().getChannels().isEmpty(), is(true));
        verify(thingHandlerFactory).registerService(nonSpyThingHandler, HomeAssistantInfraredThingActions.class);
        var actions = new HomeAssistantInfraredThingActions();
        actions.setThingHandler(nonSpyThingHandler);
        actions.sendInfrared(List.of(9000, -4500));
        verify(bridgeConnection).publish(eq("remote/send"),
                eq("{\"timings\":[9000,-4500],\"repeat_count\":0}".getBytes(StandardCharsets.UTF_8)), anyInt(),
                anyBoolean());

        discoverConfig("device/mydevice", "");
        assertThat(nonSpyThingHandler.getComponents().isEmpty(), is(true));
    }

    @Test
    public void testDisposeCancelsOfflineComponentRestoration() {
        setupThingHandlerWithTopics(List.of("infrared/emitter"));
        setupThingHandler(Integer.MAX_VALUE);
        nonSpyThingHandler.getThing().getConfiguration().put(HandlerConfiguration.PROPERTY_COMPONENT_CONFIGS,
                gson.toJson(Map.of(configTopicToMqtt("infrared/emitter"), """
                        {"schema":"emitter","command_topic":"infrared/send"}
                        """)));
        bridgeThing.setStatusInfo(new ThingStatusInfo(ThingStatus.OFFLINE, ThingStatusDetail.NONE, ""));
        nonSpyThingHandler.initialize();
        assertThat(nonSpyThingHandler.delayedProcessing.isArmed(), is(true));
        nonSpyThingHandler.dispose();
        nonSpyThingHandler.delayedProcessing.forceProcessNow();

        verify(thingHandlerFactory, never()).registerService(nonSpyThingHandler,
                HomeAssistantInfraredThingActions.class);
        assertThat(nonSpyThingHandler.getComponents().isEmpty(), is(true));
    }

    @Test
    public void testDeviceDiscoveryRestoredFromPersistedConfigCache() {
        setupThingHandlerWithTopics(DEVICE_ONLY_TOPICS);
        String configTopic = "homeassistant/device/mydevice/config";

        thingHandler.initialize();
        thingHandler.discoverComponents.processMessage(configTopic,
                getResourceAsByteArray("component/configDevice1.json"));
        thingHandler.delayedProcessing.forceProcessNow();

        waitForAssert(() -> {
            assertThat(nonSpyThingHandler.getThing().getChannels().size(), is(2));
        });

        String persistedCache = thingHandler.config.deviceConfig;
        assertThat(persistedCache, notNullValue());
        assertThat("persisted device cache is written after device discovery", persistedCache.isBlank(), is(false));
        assertThat("persisted cache contains device components payload", persistedCache.contains("\"cmps\""), is(true));

        Configuration thingConfiguration = new Configuration();
        thingConfiguration.put(HandlerConfiguration.PROPERTY_BASETOPIC, HandlerConfiguration.DEFAULT_BASETOPIC);
        thingConfiguration.put(HandlerConfiguration.PROPERTY_TOPICS, DEVICE_ONLY_TOPICS);
        thingConfiguration.put(HandlerConfiguration.PROPERTY_DEVICE_CONFIG, persistedCache);
        haThing = ThingBuilder.create(HA_TYPE_UID, HA_UID).withBridge(BRIDGE_UID).withConfiguration(thingConfiguration)
                .build();

        setupThingHandler();
        thingHandler.initialize();
        assertThat("persisted cache available after reinitialize", thingHandler.config.deviceConfig,
                is(persistedCache));
        verify(thingHandler, never()).componentDiscovered(any(), any());
        waitForAssert(() -> assertThat("components restored from persisted cache before new MQTT messages",
                nonSpyThingHandler.getComponents().size(), is(2)));
        waitForAssert(() -> assertThat("channels restored from deviceConfig before new MQTT messages",
                nonSpyThingHandler.getThing().getChannels().size(), is(2)));
        nonSpyThingHandler.getThing().getChannels()
                .forEach(channel -> assertThat(channel.getConfiguration().containsKey("config"), is(false)));

        var beforeChannelIds = nonSpyThingHandler.getThing().getChannels().stream().map(Channel::getUID)
                .collect(Collectors.toSet());
        var beforeComponentIds = nonSpyThingHandler.getComponents().keySet().stream().filter(Objects::nonNull)
                .collect(Collectors.toSet());

        thingHandler.discoverComponents.processMessage(configTopic,
                getResourceAsByteArray("component/configDevice1.json"));
        thingHandler.delayedProcessing.forceProcessNow();

        waitForAssert(() -> assertThat("channels unchanged after same MQTT device message arrives",
                nonSpyThingHandler.getThing().getChannels().size(), is(2)));
        assertThat("channel IDs unchanged after same MQTT device message arrives",
                nonSpyThingHandler.getThing().getChannels().stream().map(Channel::getUID).collect(Collectors.toSet()),
                is(beforeChannelIds));
        assertThat(
                "component IDs unchanged after same MQTT device message arrives", nonSpyThingHandler.getComponents()
                        .keySet().stream().filter(Objects::nonNull).collect(Collectors.toSet()),
                is(beforeComponentIds));
    }

    @Test
    public void testMultipleDevicesAreRejected() {
        Configuration thingConfiguration = new Configuration();
        thingConfiguration.put(HandlerConfiguration.PROPERTY_BASETOPIC, HandlerConfiguration.DEFAULT_BASETOPIC);
        thingConfiguration.put(HandlerConfiguration.PROPERTY_TOPICS, List.of("device/mydevice", "device/mydevice2"));
        haThing = ThingBuilder.create(HA_TYPE_UID, HA_UID).withBridge(BRIDGE_UID).withConfiguration(thingConfiguration)
                .build();
        setupThingHandler();

        thingHandler.initialize();

        verify(thingHandler, never()).start(any());
        verify(bridgeConnection, never()).subscribe(anyString(), any());
    }

    @Test
    public void testMigrationMessageRemovesChannelsAndPrunesTopic() {
        thingHandler.initialize();
        nonSpyThingHandler.config.topics = thingHandler.config.topics;

        String configTopic = "homeassistant/sensor/abc/activeEnergyReports/config";
        thingHandler.discoverComponents.processMessage(configTopic, """
                {
                  "command_topic":"zigbee2mqtt/Mud Room Cans Switch (Garage)/set/activeEnergyReports",
                  "max":32767,
                  "min":0,
                  "name":"ActiveEnergyReports",
                  "object_id":"mud_room_cans_switch_(garage)_activeEnergyReports",
                  "state_topic":"zigbee2mqtt/Mud Room Cans Switch (Garage)",
                  "unique_id":"0x04cd15fffedb7f81_activeEnergyReports_zigbee2mqtt",
                  "value_template":"{{ value_json.activeEnergyReports }}"
                }
                """.getBytes(StandardCharsets.UTF_8));
        thingHandler.delayedProcessing.forceProcessNow();
        assertThat(nonSpyThingHandler.config.topics.contains("sensor/abc/activeEnergyReports"), is(true));

        waitForAssert(() -> {
            assertThat(nonSpyThingHandler.getThing().getChannels().size(), is(1));
        });

        thingHandler.discoverComponents.processMessage(configTopic, """
                {"migrate_discovery": true}
                """.getBytes(StandardCharsets.UTF_8));
        thingHandler.delayedProcessing.forceProcessNow();

        waitForAssert(() -> {
            assertThat(nonSpyThingHandler.getThing().getChannels().size(), is(0));
        });
        assertThat(nonSpyThingHandler.config.topics.contains("sensor/abc/activeEnergyReports"), is(false));
    }

    @Test
    public void testDeviceMigrationMessageRemovesAllDeviceComponents() {
        setupThingHandlerWithTopics(DEVICE_ONLY_TOPICS);
        thingHandler.initialize();

        String configTopic = "homeassistant/device/mydevice/config";
        thingHandler.discoverComponents.processMessage(configTopic,
                getResourceAsByteArray("component/configDevice1.json"));
        thingHandler.delayedProcessing.forceProcessNow();

        waitForAssert(() -> {
            assertThat(nonSpyThingHandler.getThing().getChannels().size(), is(2));
        });

        thingHandler.discoverComponents.processMessage(configTopic, """
                {"migrate_discovery": true}
                """.getBytes(StandardCharsets.UTF_8));
        thingHandler.delayedProcessing.forceProcessNow();

        waitForAssert(() -> {
            assertThat(nonSpyThingHandler.getThing().getChannels().size(), is(0));
        });
    }
}

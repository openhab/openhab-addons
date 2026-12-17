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
package org.openhab.binding.zwavejs.internal.type;

import static org.junit.jupiter.api.Assertions.*;
import static org.openhab.binding.zwavejs.internal.BindingConstants.BINDING_ID;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openhab.binding.zwavejs.internal.BindingConstants;
import org.openhab.binding.zwavejs.internal.DataUtil;
import org.openhab.binding.zwavejs.internal.api.dto.MetadataType;
import org.openhab.binding.zwavejs.internal.api.dto.Node;
import org.openhab.binding.zwavejs.internal.api.dto.Value;
import org.openhab.binding.zwavejs.internal.api.dto.messages.ResultMessage;
import org.openhab.binding.zwavejs.internal.handler.mock.ZwaveJSChannelTypeInMemmoryProvider;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.library.CoreItemFactory;
import org.openhab.core.semantics.model.DefaultSemanticTags.Point;
import org.openhab.core.semantics.model.DefaultSemanticTags.Property;
import org.openhab.core.thing.Channel;
import org.openhab.core.thing.DefaultSystemChannelTypeProvider;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.type.ChannelType;
import org.openhab.core.types.StateDescription;
import org.openhab.core.types.StateOption;

/**
 * @author Leo Siepel - Initial contribution
 */
@NonNullByDefault
public class ZwaveJSTypeGeneratorTest {

    @Nullable
    ZwaveJSTypeGenerator provider;
    ZwaveJSChannelTypeProvider channelTypeProvider = new ZwaveJSChannelTypeInMemmoryProvider();
    ZwaveJSConfigDescriptionProvider configDescriptionProvider = new ZwaveJSConfigDescriptionProviderImpl();

    @BeforeEach
    public void setup() {
        provider = new ZwaveJSTypeGeneratorImpl(channelTypeProvider, configDescriptionProvider);
    }

    private Channel getChannel(String store, int nodeId, String channelId) throws IOException {
        return getChannel(store, nodeId, channelId, false);
    }

    private Channel getChannel(String store, int nodeId, String channelId, boolean configurationAsChannels)
            throws IOException {
        Node node = DataUtil.getNodeFromStore(store, nodeId);
        ZwaveJSTypeGeneratorResult results = Objects.requireNonNull(provider).generate(
                new ThingUID(BINDING_ID, "test-bridge", "test-thing"), Objects.requireNonNull(node),
                configurationAsChannels);
        return Objects.requireNonNull(results.channels.get(channelId));
    }

    @Test
    public void testConfigDescriptionUsesThingUID() throws IOException {
        Node node = DataUtil.getNodeFromStore("store_4.json", 7);
        ThingUID thingUID = new ThingUID(BINDING_ID, "node", "test-bridge", "kitchen");

        Objects.requireNonNull(provider).generate(thingUID, Objects.requireNonNull(node), false);

        assertNotNull(configDescriptionProvider.getConfigDescription(URI.create("thing:" + thingUID), null));
    }

    @Test
    public void testConfigDescriptionUsesDefaultNodeThingUID() throws IOException {
        Node node = DataUtil.getNodeFromStore("store_4.json", 7);
        ThingUID thingUID = new ThingUID(BINDING_ID, "node", "test-bridge", "node7");

        Objects.requireNonNull(provider).generate(thingUID, Objects.requireNonNull(node), false);

        assertNotNull(configDescriptionProvider.getConfigDescription(URI.create("thing:" + thingUID), null));
    }

    @Test
    public void testGenCTNode2TypeCount() throws IOException {
        Node node = DataUtil.getNodeFromStore("store_4.json", 2);

        ZwaveJSTypeGeneratorResult results = Objects.requireNonNull(provider)
                .generate(new ThingUID(BINDING_ID, "test-thing"), Objects.requireNonNull(node), false);

        assertEquals(8, results.channels.size());
    }

    @Test
    public void testGenCTNode2SensorSwitchType() throws IOException {
        Channel channel = getChannel("store_4.json", 2, "binary-sensor-any");
        ChannelType type = channelTypeProvider.getChannelType(Objects.requireNonNull(channel.getChannelTypeUID()),
                null);

        assertNotNull(type);
        assertEquals("zwavejs:test-bridge:test-thing:binary-sensor-any", channel.getUID().getAsString());
        assertEquals("Switch", Objects.requireNonNull(type).getItemType());
        assertEquals("Sensor State (Any)", channel.getLabel());

        assertNull(type.getState());
    }

    @Test
    public void testGenCTNode7MeterType() throws IOException {
        Channel channel = getChannel("store_4.json", 7, "meter-value-65537-1");
        ChannelType type = channelTypeProvider.getChannelType(Objects.requireNonNull(channel.getChannelTypeUID()),
                null);

        assertNotNull(type);
    }

    @Test
    public void testGenCTNode7NotificationType() throws IOException {
        Channel channel = getChannel("store_4.json", 7, "notification-power-management-over-load-status-1");
        ChannelType type = channelTypeProvider.getChannelType(Objects.requireNonNull(channel.getChannelTypeUID()),
                null);

        assertNotNull(type);
        assertEquals("Switch", type.getItemType());
    }

    @Test
    public void testGenCTNode7TypeCount() throws IOException {
        Node node = DataUtil.getNodeFromStore("store_4.json", 7);

        ZwaveJSTypeGeneratorResult results = Objects.requireNonNull(provider)
                .generate(new ThingUID(BINDING_ID, "test-thing"), Objects.requireNonNull(node), false);

        assertEquals(14, results.channels.values().stream().map(f -> f.getChannelTypeUID()).distinct().count());
    }

    @Test
    public void testGenCTNode7AsChannels() throws IOException {
        Node node = DataUtil.getNodeFromStore("store_4.json", 7);

        ZwaveJSTypeGeneratorResult results = Objects.requireNonNull(provider)
                .generate(new ThingUID(BINDING_ID, "test-thing"), Objects.requireNonNull(node), true);

        assertEquals(47, results.channels.values().stream().map(f -> f.getChannelTypeUID()).distinct().count());
    }

    @Test
    public void testGenCTNode7ConfigWriteProperty() throws IOException {
        Channel channel = getChannel("store_4.json", 7,
                "configuration-key-s-1-associations-send-on-with-single-click-1", true);

        assertNull(channel.getConfiguration().get(BindingConstants.CONFIG_CHANNEL_WRITE_PROPERTY_STR));
        assertEquals(BigDecimal.valueOf(24),
                channel.getConfiguration().get(BindingConstants.CONFIG_CHANNEL_WRITE_PROPERTY_INT));
    }

    @Test
    public void testGenCTNode7Label() throws IOException {
        Channel channel = getChannel("store_4.json", 7, "meter-reset-1");

        assertEquals("EP1 Reset Accumulated Values", channel.getLabel());
        assertNull(channel.getDescription());
    }

    @Test
    public void testGenCTNode7ReadProperty() throws IOException {
        Channel channel = getChannel("store_4.json", 7, "multilevel-switch-value-1");

        assertEquals("currentValue", channel.getConfiguration().get(BindingConstants.CONFIG_CHANNEL_READ_PROPERTY));
    }

    @Test
    public void testGenCTNode7WriteProperty() throws IOException {
        Channel channel = getChannel("store_4.json", 7, "multilevel-switch-value-1");

        assertEquals("targetValue", channel.getConfiguration().get(BindingConstants.CONFIG_CHANNEL_WRITE_PROPERTY_STR));
    }

    @Test
    public void testGenCTNode7MultilevelSwitchType() throws IOException {
        Channel channel = getChannel("store_4.json", 7, "multilevel-switch-value-1");
        ChannelType type = channelTypeProvider.getChannelType(Objects.requireNonNull(channel.getChannelTypeUID()),
                null);
        Configuration configuration = channel.getConfiguration();

        assertNotNull(type);
        assertEquals("zwavejs:test-bridge:test-thing:multilevel-switch-value-1", channel.getUID().getAsString());
        assertEquals("Dimmer", Objects.requireNonNull(type).getItemType());
        assertEquals("EP1 Current Value", channel.getLabel());
        assertNotNull(configuration.get(BindingConstants.CONFIG_CHANNEL_WRITE_PROPERTY_STR));

        StateDescription statePattern = type.getState();
        assertNotNull(statePattern);
        assertEquals(BigDecimal.valueOf(0), statePattern.getMinimum());
        assertEquals(BigDecimal.valueOf(100), statePattern.getMaximum());
        assertNull(statePattern.getStep());
        assertEquals("%1d %%", statePattern.getPattern());

        assertNotNull(type);
        assertEquals("Dimmer", type.getItemType());
    }

    @Test
    public void testGenCTNode12TimeOutType() throws IOException {
        Channel channel = getChannel("store_4.json", 12, "protection-timeout");
        ChannelType type = channelTypeProvider.getChannelType(Objects.requireNonNull(channel.getChannelTypeUID()),
                null);
        Configuration configuration = channel.getConfiguration();

        assertNotNull(type);
        assertEquals("zwavejs:test-bridge:test-thing:protection-timeout", channel.getUID().getAsString());
        assertEquals("Number:Time", Objects.requireNonNull(type).getItemType());
        assertEquals("RF Protection Timeout", channel.getLabel());
        assertNotNull(configuration.get(BindingConstants.CONFIG_CHANNEL_WRITE_PROPERTY_STR));

        StateDescription statePattern = type.getState();
        assertNotNull(statePattern);
        assertNull(statePattern.getStep());
        assertEquals("%d %unit%", statePattern.getPattern());
    }

    @Test
    public void testGenCTNode13MultilevelSwitchType() throws IOException {
        Channel channel = getChannel("store_4.json", 13, "multilevel-switch-value");
        ChannelType type = channelTypeProvider.getChannelType(Objects.requireNonNull(channel.getChannelTypeUID()),
                null);
        Configuration configuration = channel.getConfiguration();

        assertNotNull(type);
        assertEquals("zwavejs:test-bridge:test-thing:multilevel-switch-value", channel.getUID().getAsString());
        assertEquals("Dimmer", Objects.requireNonNull(type).getItemType());
        assertEquals("Current Value", channel.getLabel());
        assertNotNull(configuration.get(BindingConstants.CONFIG_CHANNEL_WRITE_PROPERTY_STR));

        StateDescription statePattern = type.getState();
        assertNotNull(statePattern);
        assertEquals(BigDecimal.valueOf(0), statePattern.getMinimum());
        assertEquals(BigDecimal.valueOf(100), statePattern.getMaximum());
        assertNull(statePattern.getStep());
        assertEquals("%1d %%", statePattern.getPattern());
    }

    @Test
    public void testGenCTNode16MultilevelSwitchType() throws IOException {
        Channel channel = getChannel("store_4.json", 16, "multilevel-switch-value");
        ChannelType type = channelTypeProvider.getChannelType(Objects.requireNonNull(channel.getChannelTypeUID()),
                null);
        Configuration configuration = channel.getConfiguration();

        assertNotNull(type);
        assertEquals("zwavejs:test-bridge:test-thing:multilevel-switch-value", channel.getUID().getAsString());
        assertEquals("Dimmer", Objects.requireNonNull(type).getItemType());
        assertEquals("Current Value", channel.getLabel());
        assertNotNull(configuration.get(BindingConstants.CONFIG_CHANNEL_WRITE_PROPERTY_STR));

        StateDescription statePattern = type.getState();
        assertNotNull(statePattern);
        assertEquals(BigDecimal.valueOf(0), statePattern.getMinimum());
        assertEquals(BigDecimal.valueOf(100), statePattern.getMaximum());
        assertNull(statePattern.getStep());
        assertEquals("%1d %%", statePattern.getPattern());
    }

    @Test
    public void testGenCTNode21RollerShutterTypeForOpenClose() throws IOException {
        // Test detection of Roller Shutter type based on Open/Close Switch channels.
        // Channel identifiers may vary depending on device configuration.
        Channel channel = getChannel("store_4.json", 21, "rollershutter-virtual");
        ChannelType type = channelTypeProvider.getChannelType(Objects.requireNonNull(channel.getChannelTypeUID()),
                null);
        Configuration configuration = channel.getConfiguration();

        assertNotNull(type);
        assertEquals("zwavejs:test-bridge:test-thing:rollershutter-virtual", channel.getUID().getAsString());
        assertEquals("Roller Shutter", channel.getLabel());
        assertNotNull(configuration.get(BindingConstants.CONFIG_CHANNEL_WRITE_PROPERTY_STR));

        StateDescription statePattern = type.getState();
        assertNotNull(statePattern);

        assertNotNull(type);
        assertEquals(CoreItemFactory.ROLLERSHUTTER, type.getItemType());
    }

    @Test
    public void testGenCTNode25WriteProperty() throws IOException {
        Channel channel = getChannel("store_4.json", 25, "binary-switch-value-1");

        assertEquals("targetValue", channel.getConfiguration().get(BindingConstants.CONFIG_CHANNEL_WRITE_PROPERTY_STR));
    }

    @Test
    public void testGenCTNode39RollerShutterTypeForOnOff() throws IOException {
        // Test detection of Roller Shutter type based on On/Off Switch channels.
        // Channel identifiers may vary depending on device configuration.
        Channel channel = getChannel("store_4.json", 39, "rollershutter-virtual");
        ChannelType type = channelTypeProvider.getChannelType(Objects.requireNonNull(channel.getChannelTypeUID()),
                null);
        Configuration configuration = channel.getConfiguration();

        assertNotNull(type);
        assertEquals("zwavejs:test-bridge:test-thing:rollershutter-virtual", channel.getUID().getAsString());
        assertEquals("Roller Shutter", channel.getLabel());
        assertNotNull(configuration.get(BindingConstants.CONFIG_CHANNEL_WRITE_PROPERTY_STR));

        StateDescription statePattern = type.getState();
        assertNotNull(statePattern);

        assertNotNull(type);
        assertEquals(CoreItemFactory.ROLLERSHUTTER, type.getItemType());
    }

    @Test
    public void testGenCTNode44ColorType() throws IOException {
        Channel channel = getChannel("store_4.json", 44, "color-switch-hex-color");
        ChannelType type = channelTypeProvider.getChannelType(Objects.requireNonNull(channel.getChannelTypeUID()),
                null);
        Configuration configuration = channel.getConfiguration();

        assertNotNull(type);
        assertEquals("zwavejs:test-bridge:test-thing:color-switch-hex-color", channel.getUID().getAsString());
        assertEquals("Color", Objects.requireNonNull(type).getItemType());
        assertEquals("RGB Color", channel.getLabel());
        assertNotNull(configuration.get(BindingConstants.CONFIG_CHANNEL_WRITE_PROPERTY_STR));

        StateDescription statePattern = type.getState();
        assertNotNull(statePattern);

        assertNotNull(type);
        assertEquals("Color", type.getItemType());
    }

    @Test
    public void testColorSourceChannelsAreAdvanced() throws IOException {
        Node node = DataUtil.getNodeFromStore("store_4.json", 44);
        ZwaveJSTypeGeneratorResult results = Objects.requireNonNull(provider)
                .generate(new ThingUID(BINDING_ID, "test-thing"), node, false);

        for (String channelId : Set.of("multilevel-switch-value", "color-switch-hex-color", "color-switch-color-0",
                "color-switch-color-2", "color-switch-color-3", "color-switch-color-4")) {
            Channel channel = Objects.requireNonNull(results.channels.get(channelId));
            ChannelType type = Objects.requireNonNull(
                    channelTypeProvider.getChannelType(Objects.requireNonNull(channel.getChannelTypeUID()), null));
            assertTrue(type.isAdvanced(), channelId);
        }
    }

    @Test
    public void testCompositeColorChannelsAndOtherEndpointsRemainVisible() throws IOException {
        Node node = DataUtil.getNodeFromStore("store_4.json", 44);
        ZwaveJSTypeGeneratorResult results = Objects.requireNonNull(provider)
                .generate(new ThingUID(BINDING_ID, "test-thing"), node, false);

        for (String channelId : Set.of("color-switch-color", "multilevel-switch-value-1", "multilevel-switch-value-2",
                "multilevel-switch-value-3", "multilevel-switch-value-4", "multilevel-switch-value-5")) {
            Channel channel = Objects.requireNonNull(results.channels.get(channelId));
            ChannelType type = Objects.requireNonNull(
                    channelTypeProvider.getChannelType(Objects.requireNonNull(channel.getChannelTypeUID()), null));
            assertFalse(type.isAdvanced(), channelId);
        }
        assertEquals(DefaultSystemChannelTypeProvider.SYSTEM_COLOR_TEMPERATURE.getUID(),
                Objects.requireNonNull(results.channels.get("color-switch-color-temperature")).getChannelTypeUID());
    }

    @Test
    public void testHexOnlyColorChannelRemainsVisible() throws IOException {
        Node node = DataUtil.getNodeFromStore("store_4.json", 44);
        node.values.removeIf(value -> value.commandClass == 51 && !"hexColor".equals(value.property));
        ZwaveJSTypeGeneratorResult results = Objects.requireNonNull(provider)
                .generate(new ThingUID(BINDING_ID, "test-thing"), node, false);
        Channel channel = Objects.requireNonNull(results.channels.get("color-switch-hex-color"));
        ChannelType type = Objects.requireNonNull(
                channelTypeProvider.getChannelType(Objects.requireNonNull(channel.getChannelTypeUID()), null));

        assertFalse(results.channels.containsKey("color-switch-color"));
        assertFalse(type.isAdvanced());
        Channel dimmer = Objects.requireNonNull(results.channels.get("multilevel-switch-value"));
        assertFalse(Objects
                .requireNonNull(
                        channelTypeProvider.getChannelType(Objects.requireNonNull(dimmer.getChannelTypeUID()), null))
                .isAdvanced());
    }

    @Test
    public void testHexRemainsVisibleWhenOtherColorChannelIsReadOnly() throws IOException {
        Node node = DataUtil.getNodeFromStore("store_4.json", 44);
        node.values.removeIf(
                value -> value.commandClass == 51 && "targetColor".equals(value.property) && value.propertyKey == null);
        ZwaveJSTypeGeneratorResult results = Objects.requireNonNull(provider)
                .generate(new ThingUID(BINDING_ID, "test-thing"), node, false);
        Channel channel = Objects.requireNonNull(results.channels.get("color-switch-hex-color"));
        ChannelType type = Objects.requireNonNull(
                channelTypeProvider.getChannelType(Objects.requireNonNull(channel.getChannelTypeUID()), null));

        assertNull(Objects.requireNonNull(results.channels.get("color-switch-color")).getConfiguration()
                .get(BindingConstants.CONFIG_CHANNEL_WRITE_PROPERTY_STR));
        assertFalse(type.isAdvanced());
        Channel dimmer = Objects.requireNonNull(results.channels.get("multilevel-switch-value"));
        assertFalse(Objects
                .requireNonNull(
                        channelTypeProvider.getChannelType(Objects.requireNonNull(dimmer.getChannelTypeUID()), null))
                .isAdvanced());
    }

    @Test
    public void testStandaloneDimmerRemainsVisibleAfterGeneratingColorChannels() throws IOException {
        getChannel("store_4.json", 44, "multilevel-switch-value");
        Channel channel = getChannel("store_4.json", 7, "multilevel-switch-value-1");
        ChannelType type = Objects.requireNonNull(
                channelTypeProvider.getChannelType(Objects.requireNonNull(channel.getChannelTypeUID()), null));

        assertFalse(type.isAdvanced());
    }

    @Test
    public void testColorTemperatureWithoutColorKeepsDimmerVisible() throws IOException {
        Node node = DataUtil.getNodeFromStore("store_4.json", 44);
        node.values.removeIf(value -> value.commandClass == 51
                && (value.propertyKey == null || value.propertyKey instanceof Number key && key.intValue() >= 2));
        ZwaveJSTypeGeneratorResult results = Objects.requireNonNull(provider)
                .generate(new ThingUID(BINDING_ID, "test-thing"), node, false);
        Channel channel = Objects.requireNonNull(results.channels.get("multilevel-switch-value"));
        ChannelType type = Objects.requireNonNull(
                channelTypeProvider.getChannelType(Objects.requireNonNull(channel.getChannelTypeUID()), null));

        assertTrue(Objects.requireNonNull(results.colorCapabilities.get(0)).colorChannels.isEmpty());
        assertTrue(results.channels.containsKey("color-switch-color-temperature"));
        assertFalse(type.isAdvanced());
    }

    @Test
    public void testReadOnlyColorSemanticTags() throws IOException {
        Node node = Objects.requireNonNull(DataUtil.getNodeFromStore("store_4.json", 44));
        Value colorValue = node.values.stream().filter(value -> value.metadata.type == MetadataType.COLOR).findFirst()
                .orElseThrow();
        colorValue.metadata.writeable = false;

        ZwaveJSTypeGeneratorResult results = Objects.requireNonNull(provider)
                .generate(new ThingUID(BINDING_ID, "test-bridge", "test-thing"), node, false);
        Channel channel = Objects.requireNonNull(results.channels.get("color-switch-hex-color"));
        ChannelType type = Objects.requireNonNull(
                channelTypeProvider.getChannelType(Objects.requireNonNull(channel.getChannelTypeUID()), null));

        assertEquals(Set.of(Point.STATUS.getName(), Property.COLOR.getName()), type.getTags());
    }

    @Test
    public void testNullColorValueGeneratesColorChannel() throws IOException {
        Node node = Objects.requireNonNull(DataUtil.getNodeFromStore("store_4.json", 44));
        Value targetColor = node.values.stream()
                .filter(value -> value.commandClass == 51 && value.metadata.type == MetadataType.ANY
                        && "targetColor".equals(value.property) && value.propertyKey == null)
                .findFirst().orElseThrow();
        targetColor.value = null;

        ZwaveJSTypeGeneratorResult results = Objects.requireNonNull(provider)
                .generate(new ThingUID(BINDING_ID, "test-bridge", "test-thing"), node, false);
        Channel channel = Objects.requireNonNull(results.channels.get("color-switch-color"));
        ChannelType type = Objects.requireNonNull(
                channelTypeProvider.getChannelType(Objects.requireNonNull(channel.getChannelTypeUID()), null));

        assertEquals("Color", type.getItemType());
        assertEquals("Number",
                Objects.requireNonNull(results.channels.get("color-switch-color-2")).getAcceptedItemType());
    }

    @Test
    public void testGenCTNode60RollerShutterTypeForUpDown() throws IOException {
        // Test detection of Roller Shutter type based on Up/Down Switch channels.
        // Channel identifiers may vary depending on device configuration.
        Channel channel = getChannel("store_4.json", 60, "rollershutter-virtual-1");
        ChannelType type = channelTypeProvider.getChannelType(Objects.requireNonNull(channel.getChannelTypeUID()),
                null);
        Configuration configuration = channel.getConfiguration();

        assertNotNull(type);
        assertEquals("zwavejs:test-bridge:test-thing:rollershutter-virtual-1", channel.getUID().getAsString());
        assertEquals("EP1 Roller Shutter", channel.getLabel());
        assertNotNull(configuration.get(BindingConstants.CONFIG_CHANNEL_WRITE_PROPERTY_STR));

        StateDescription statePattern = type.getState();
        assertNotNull(statePattern);

        assertNotNull(type);
        assertEquals(CoreItemFactory.ROLLERSHUTTER, type.getItemType());
    }

    @Test
    public void testNode60RollerShutterChannelDetection() throws IOException {
        Node node = DataUtil.getNodeFromStore("store_4.json", 60);

        ZwaveJSTypeGeneratorResult results = Objects.requireNonNull(provider)
                .generate(new ThingUID(BINDING_ID, "test-thing"), Objects.requireNonNull(node), true);

        assertEquals("multilevel-switch-value-1",
                Objects.requireNonNull(results.rollerShutterCapabilities.get(1)).dimmerChannel.getId());
        assertEquals("multilevel-switch-up-1",
                Objects.requireNonNull(results.rollerShutterCapabilities.get(1)).upChannel.getId());
        assertEquals("multilevel-switch-down-1",
                Objects.requireNonNull(results.rollerShutterCapabilities.get(1)).downChannel.getId());
    }

    @Test
    public void testGenCTNode74HumidityInvalidUnit() throws IOException {
        Channel channel = getChannel("store_4.json", 74, "multilevel-sensor-humidity");
        ChannelType type = channelTypeProvider.getChannelType(Objects.requireNonNull(channel.getChannelTypeUID()),
                null);

        assertNotNull(type);
        assertEquals("zwavejs:test-bridge:test-thing:multilevel-sensor-humidity", channel.getUID().getAsString());
        assertEquals("Number:Dimensionless", Objects.requireNonNull(type).getItemType());
        assertEquals("Humidity", channel.getLabel());
        StateDescription statePattern = type.getState();
        assertNotNull(statePattern);
        assertNotNull(type);
    }

    @Test
    public void testNode186NotificationChannelDetection() throws IOException {
        Channel channel = getChannel("store_4.json", 186, "notification-virtual");
        ChannelType type = channelTypeProvider.getChannelType(Objects.requireNonNull(channel.getChannelTypeUID()),
                null);
        Configuration configuration = channel.getConfiguration();

        assertNotNull(type);
        assertEquals("zwavejs:test-bridge:test-thing:notification-virtual", channel.getUID().getAsString());
        assertEquals("String", type.getItemType());
        assertEquals("Raw Notification", channel.getLabel());
        assertNull(configuration.get(BindingConstants.CONFIG_CHANNEL_WRITE_PROPERTY_STR));

        StateDescription statePattern = type.getState();
        assertNull(statePattern);
    }

    @Test
    public void testGenCTNode186WeirdType() throws IOException {
        Channel channel = getChannel("store_4.json", 186, "door-lock-inside-handles-can-open-door");
        ChannelType type = channelTypeProvider.getChannelType(Objects.requireNonNull(channel.getChannelTypeUID()),
                null);
        Configuration configuration = channel.getConfiguration();

        assertNotNull(type);
        assertEquals("zwavejs:test-bridge:test-thing:door-lock-inside-handles-can-open-door",
                channel.getUID().getAsString());
        assertEquals("String", type.getItemType());
        assertEquals("Which Inside Handles Can Open The Door (Actual Status)", channel.getLabel());
        assertNull(configuration.get(BindingConstants.CONFIG_CHANNEL_WRITE_PROPERTY_STR));

        StateDescription statePattern = type.getState();
        assertNull(statePattern);
    }

    @Test
    public void testThermostatModeOmitsManufacturerData() throws IOException {
        Node node = DataUtil.getNodeFromStore("store_4.json", 74);
        ZwaveJSTypeGeneratorResult result = Objects.requireNonNull(provider)
                .generate(new ThingUID(BINDING_ID, "test-thing"), node, false);

        assertFalse(
                result.channels.keySet().stream().anyMatch(id -> id.startsWith("thermostat-mode-manufacturer-data")));
        Channel mode = Objects.requireNonNull(result.channels.get("thermostat-mode-mode-1"));
        assertEquals(CoreItemFactory.NUMBER, mode.getAcceptedItemType());
        assertEquals("mode", mode.getConfiguration().get(BindingConstants.CONFIG_CHANNEL_WRITE_PROPERTY_STR));
        ChannelType type = Objects.requireNonNull(
                channelTypeProvider.getChannelType(Objects.requireNonNull(mode.getChannelTypeUID()), null));
        StateDescription state = Objects.requireNonNull(type.getState());
        assertTrue(state.getOptions().contains(new StateOption("31", "Manufacturer specific")));
    }

    @Test
    public void testGenCTAllNodes() throws IOException {
        ResultMessage resultMessage = DataUtil.fromJson("store_4.json", ResultMessage.class);
        Map<String, Channel> channels = new HashMap<>();

        for (Node node : resultMessage.result.state.nodes) {
            ZwaveJSTypeGeneratorResult results = Objects.requireNonNull(provider)
                    .generate(new ThingUID(BINDING_ID, "test-thing"), Objects.requireNonNull(node), false);
            channels.putAll(results.channels);
        }

        assertEquals(48, channels.values().stream().map(f -> f.getChannelTypeUID()).distinct().count());
        assertTrue(channels.containsKey("color-switch-color-temperature"));
    }
}

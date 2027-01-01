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
package org.openhab.binding.amazonechocontrol.internal.handler;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.openhab.binding.amazonechocontrol.internal.AmazonEchoControlBindingConstants.DEVICE_PROPERTY_ID;
import static org.openhab.binding.amazonechocontrol.internal.AmazonEchoControlBindingConstants.DEVICE_PROPERTY_UNIQUE_ID;
import static org.openhab.binding.amazonechocontrol.internal.AmazonEchoControlBindingConstants.THING_TYPE_ACCOUNT;
import static org.openhab.binding.amazonechocontrol.internal.AmazonEchoControlBindingConstants.THING_TYPE_SMART_HOME_DEVICE;
import static org.openhab.binding.amazonechocontrol.internal.smarthome.Constants.CHANNEL_TYPE_AIR_QUALITY_HUMIDITY;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Stream;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.openhab.binding.amazonechocontrol.internal.AmazonEchoControlCommandDescriptionProvider;
import org.openhab.binding.amazonechocontrol.internal.AmazonEchoControlStateDescriptionProvider;
import org.openhab.binding.amazonechocontrol.internal.dto.smarthome.JsonSmartHomeDevice;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.Channel;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.thing.binding.builder.ChannelBuilder;
import org.openhab.core.thing.binding.builder.ThingBuilder;

import com.google.gson.Gson;

/**
 * Tests for {@link SmartHomeDeviceHandler}.
 *
 * @author Martin Littkovsky - Initial contribution
 */
@NonNullByDefault
class SmartHomeDeviceHandlerTest {
    private static final ThingUID ACCOUNT = new ThingUID(THING_TYPE_ACCOUNT, "account");
    private static final ThingUID SENSOR = new ThingUID(THING_TYPE_SMART_HOME_DEVICE, ACCOUNT, "sensor");

    private static final String HUMIDITY_SENSOR = """
            {interfaceName: Alexa.HumiditySensor, properties: {supported: [{name: relativeHumidity}]}}
            """;
    private static final String AIR_QUALITY_MONITOR = """
            {interfaceName: Alexa.RangeController, instance: '4', properties: {supported: [{name: rangeValue}]},
             resources: {friendlyNames: [{'@type': asset, value: {assetId: Alexa.AirQuality.Humidity}}]}}
            """;

    @SuppressWarnings("null")
    private final AccountHandler accountHandler = mock(AccountHandler.class);
    @SuppressWarnings("null")
    private final ThingHandlerCallback callback = mock(ThingHandlerCallback.class);

    @BeforeEach
    @SuppressWarnings("null")
    void setUpAccount() {
        Bridge account = mock(Bridge.class);
        when(account.getUID()).thenReturn(ACCOUNT);
        when(account.getHandler()).thenReturn(accountHandler);
        when(accountHandler.getThing()).thenReturn(account);
        when(callback.getBridge(ACCOUNT)).thenReturn(account);
    }

    @Test
    void theThingIsRecognizedByItsAccountAndId() {
        Thing thing = sensorWith(humidityTagged("relativeHumidity", "Humidity"));

        handlerOf(thing).initialize();

        assertEquals("account:AAA_sensor", thing.getProperties().get(DEVICE_PROPERTY_UNIQUE_ID));
    }

    static Stream<Arguments> humidityChannels() {
        return Stream.of(Arguments.of("relativeHumidity", deviceWith(HUMIDITY_SENSOR)),
                Arguments.of("humidity", deviceWith(AIR_QUALITY_MONITOR)));
    }

    @ParameterizedTest
    @MethodSource("humidityChannels")
    @SuppressWarnings("null")
    void theWrongHumidityTagIsReplacedOnceAndTheRestIsKept(String channelId, JsonSmartHomeDevice device) {
        SmartHomeDeviceHandler handler = handlerOf(sensorWith(humidityTagged(channelId, "Temperature")));

        handler.setDeviceAndUpdateThingState(accountHandler, device);
        handler.setDeviceAndUpdateThingState(accountHandler, device);

        ArgumentCaptor<Thing> updated = ArgumentCaptor.forClass(Thing.class);
        verify(callback).thingUpdated(updated.capture());
        Channel channel = Objects.requireNonNull(updated.getValue().getChannel(channelId));
        assertEquals(Set.of("Measurement", "Humidity"), channel.getDefaultTags());
        assertEquals("Bathroom", channel.getLabel());
        assertEquals("Above the tub", channel.getDescription());
        assertEquals(Map.of("key", "value"), channel.getProperties());
        assertEquals("setting", channel.getConfiguration().get("option"));
        verify(callback, never()).createChannelBuilder(any(), any());
    }

    @Test
    @SuppressWarnings("null")
    void theCorrectedChannelKeepsItsPosition() {
        Thing thing = sensorWith(humidityTagged("relativeHumidity", "Temperature"),
                humidityTagged("humidity", "Humidity"));

        handlerOf(thing).setDeviceAndUpdateThingState(accountHandler,
                deviceWith(HUMIDITY_SENSOR + ", " + AIR_QUALITY_MONITOR));

        ArgumentCaptor<Thing> updated = ArgumentCaptor.forClass(Thing.class);
        verify(callback).thingUpdated(updated.capture());
        assertEquals(List.of("relativeHumidity", "humidity"),
                updated.getValue().getChannels().stream().map(channel -> channel.getUID().getId()).toList());
    }

    @Test
    @SuppressWarnings("null")
    void otherHumidityTagsAreKept() {
        Thing thing = sensorWith(humidityTagged("relativeHumidity", "Moisture"));
        SmartHomeDeviceHandler handler = handlerOf(thing);

        handler.setDeviceAndUpdateThingState(accountHandler, deviceWith(HUMIDITY_SENSOR));

        ArgumentCaptor<Thing> updated = ArgumentCaptor.forClass(Thing.class);
        verify(callback).thingUpdated(updated.capture());
        assertEquals(Set.of("Measurement", "Moisture"),
                Objects.requireNonNull(updated.getValue().getChannel("relativeHumidity")).getDefaultTags());
    }

    @SuppressWarnings("null")
    private SmartHomeDeviceHandler handlerOf(Thing thing) {
        SmartHomeDeviceHandler handler = new SmartHomeDeviceHandler(thing, new Gson(),
                mock(AmazonEchoControlCommandDescriptionProvider.class),
                mock(AmazonEchoControlStateDescriptionProvider.class));
        handler.setCallback(callback);
        return handler;
    }

    private static Thing sensorWith(Channel... channels) {
        return ThingBuilder.create(THING_TYPE_SMART_HOME_DEVICE, SENSOR).withBridge(ACCOUNT)
                .withConfiguration(new Configuration(Map.of(DEVICE_PROPERTY_ID, "AAA_sensor"))).withChannels(channels)
                .build();
    }

    private static Channel humidityTagged(String channelId, String property) {
        return ChannelBuilder.create(new ChannelUID(SENSOR, channelId), "Number:Dimensionless")
                .withType(CHANNEL_TYPE_AIR_QUALITY_HUMIDITY).withLabel("Bathroom").withDescription("Above the tub")
                .withProperties(Map.of("key", "value"))
                .withConfiguration(new Configuration(Map.of("option", "setting")))
                .withDefaultTags(Set.of("Measurement", property)).build();
    }

    private static JsonSmartHomeDevice deviceWith(String capability) {
        return Objects.requireNonNull(new Gson()
                .fromJson("{applianceId: AAA_sensor, capabilities: [" + capability + "]}", JsonSmartHomeDevice.class));
    }
}

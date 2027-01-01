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
import static org.mockito.Mockito.*;

import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import javax.measure.quantity.Temperature;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.openhab.binding.homeassistant.internal.ComponentChannel;
import org.openhab.binding.homeassistant.internal.ComponentChannelType;
import org.openhab.binding.mqtt.generic.ChannelStateUpdateListener;
import org.openhab.binding.mqtt.generic.values.NumberValue;
import org.openhab.binding.mqtt.generic.values.OnOffValue;
import org.openhab.binding.mqtt.generic.values.TextValue;
import org.openhab.core.io.transport.mqtt.MqttBrokerConnection;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.library.unit.ImperialUnits;
import org.openhab.core.library.unit.SIUnits;
import org.openhab.core.types.UnDefType;

/**
 * Tests for {@link WaterHeater}
 *
 * @author Cody Cutrer - Initial contribution
 */
@SuppressWarnings("null")
@NonNullByDefault
public class WaterHeaterTests extends AbstractComponentTests {
    public static final String CONFIG_TOPIC = "water_heater/boiler";

    @Test
    public void test() {
        when(unitProvider.getUnit(Temperature.class)).thenReturn(ImperialUnits.FAHRENHEIT);

        var component = discoverComponent(configTopicToMqtt(CONFIG_TOPIC), """
                {
                  "platform": "water_heater",
                  "name": "Boiler",
                  "modes": [
                    "off",
                    "eco",
                    "performance"
                  ],
                  "mode_state_topic": "basement/boiler/mode",
                  "mode_command_topic": "basement/boiler/mode/set",
                  "mode_command_template": "{{ value if value==\\"off\\" else \\"on\\" }}",
                  "temperature_state_topic": "basement/boiler/temperature",
                  "temperature_command_topic": "basement/boiler/temperature/set",
                  "current_temperature_topic": "basement/boiler/current_temperature",
                  "precision": 1.0,
                  "initial": 110
                }
                """);

        assertThat(component.channels.size(), is(3));
        assertThat(component.getName(), is("Boiler"));

        assertChannel(component, WaterHeater.MODE_CHANNEL_ID, "basement/boiler/mode", "basement/boiler/mode/set",
                "Mode", TextValue.class);
        assertChannel(component, WaterHeater.CURRENT_TEMPERATURE_CHANNEL_ID, "basement/boiler/current_temperature", "",
                "Current Temperature", NumberValue.class);
        assertChannel(component, WaterHeater.TARGET_TEMPERATURE_CHANNEL_ID, "basement/boiler/temperature",
                "basement/boiler/temperature/set", "Target Temperature", NumberValue.class);

        linkAllChannels(component);
        assertState(component, WaterHeater.TARGET_TEMPERATURE_CHANNEL_ID, UnDefType.NULL);

        publishMessage("basement/boiler/mode", "eco");
        assertState(component, WaterHeater.MODE_CHANNEL_ID, new StringType("eco"));
        publishMessage("basement/boiler/mode", "invalid");
        assertState(component, WaterHeater.MODE_CHANNEL_ID, new StringType("eco"));

        publishMessage("basement/boiler/current_temperature", "120");
        assertState(component, WaterHeater.CURRENT_TEMPERATURE_CHANNEL_ID,
                QuantityType.valueOf(120, ImperialUnits.FAHRENHEIT));
        publishMessage("basement/boiler/temperature", "125");
        assertState(component, WaterHeater.TARGET_TEMPERATURE_CHANNEL_ID,
                QuantityType.valueOf(125, ImperialUnits.FAHRENHEIT));

        component.getChannel(WaterHeater.MODE_CHANNEL_ID).getState().publishValue(new StringType("eco"));
        assertPublished("basement/boiler/mode/set", "on");
        component.getChannel(WaterHeater.MODE_CHANNEL_ID).getState().publishValue(new StringType("off"));
        assertPublished("basement/boiler/mode/set", "off");

        component.getChannel(WaterHeater.TARGET_TEMPERATURE_CHANNEL_ID).getState().publishValue(new DecimalType(130));
        assertPublished("basement/boiler/temperature/set", "130");
    }

    @ParameterizedTest
    @ValueSource(booleans = { true, false })
    public void testInitialTargetTemperature(boolean hasStateTopic) {
        var component = discoverComponent(configTopicToMqtt(CONFIG_TOPIC), """
                {
                  "platform": "water_heater",
                  "temperature_unit": "F",
                  "temperature_command_topic": "basement/boiler/temperature/set",
                  "optimistic": %s,
                  %s
                  "initial": 122.5
                }
                """.formatted(hasStateTopic,
                hasStateTopic ? "\"temperature_state_topic\": \"basement/boiler/temperature\"," : ""));

        linkChannel(component, WaterHeater.TARGET_TEMPERATURE_CHANNEL_ID);
        assertState(component, WaterHeater.TARGET_TEMPERATURE_CHANNEL_ID,
                QuantityType.valueOf(122.5, ImperialUnits.FAHRENHEIT));
        verify(bridgeConnection, never()).publish(eq("basement/boiler/temperature/set"), any(byte[].class), anyInt(),
                anyBoolean());

        if (hasStateTopic) {
            publishMessage("basement/boiler/temperature", "125");
            assertState(component, WaterHeater.TARGET_TEMPERATURE_CHANNEL_ID,
                    QuantityType.valueOf(125, ImperialUnits.FAHRENHEIT));
        }
    }

    @ParameterizedTest
    @CsvSource({ "C, false, false, 43.3 °C", "F, true, true, 110 °F", "C, true, false, NULL" })
    public void testOmittedInitialTemperature(String unit, boolean hasStateTopic, boolean optimistic, String expected) {
        var component = discoverComponent(configTopicToMqtt(CONFIG_TOPIC), """
                {
                  "platform": "water_heater",
                  "temperature_unit": "%s",
                  "temperature_command_topic": "basement/boiler/temperature/set",
                  %s
                  "optimistic": %s
                }
                """.formatted(unit,
                hasStateTopic ? "\"temperature_state_topic\": \"basement/boiler/temperature\"," : "", optimistic));
        linkChannel(component, WaterHeater.TARGET_TEMPERATURE_CHANNEL_ID);
        assertState(component, WaterHeater.TARGET_TEMPERATURE_CHANNEL_ID,
                "NULL".equals(expected) ? UnDefType.NULL : QuantityType.valueOf(expected));
        verify(bridgeConnection, never()).publish(eq("basement/boiler/temperature/set"), any(byte[].class), anyInt(),
                anyBoolean());
    }

    private ComponentChannel buildTargetChannel(NumberValue cache, ChannelStateUpdateListener listener) {
        var component = discoverComponent(configTopicToMqtt(CONFIG_TOPIC), """
                {"platform": "water_heater", "temperature_command_topic": "boiler/set"}
                """);
        return component.buildChannel("target", ComponentChannelType.TEMPERATURE, cache, "Target", listener)
                .stateTopic("boiler/state").commandTopic("boiler/set", false, 0)
                .withInitialState(QuantityType.valueOf(43.3, SIUnits.CELSIUS)).build(false);
    }

    @Test
    public void testCommandFromInitialUpdateBeforeSubscription() throws Exception {
        var listener = mock(ChannelStateUpdateListener.class);
        var channel = buildTargetChannel(new NumberValue(null, null, null, SIUnits.CELSIUS), listener);
        doAnswer(invocation -> {
            assertThat(channel.getState().publishValue(new DecimalType(55)).get(5, TimeUnit.SECONDS), is(true));
            verify(bridgeConnection, never()).subscribe(eq("boiler/state"), any());
            return null;
        }).when(listener).updateChannelState(channel.getChannel().getUID(),
                QuantityType.valueOf(43.3, SIUnits.CELSIUS));

        channel.start(bridgeConnection, mock(ScheduledExecutorService.class), 0).get(5, TimeUnit.SECONDS);
        assertPublished("boiler/set", "55");
        publishMessage("boiler/state", "50");
        assertThat(channel.getState().getCache().getChannelState(), is(QuantityType.valueOf(50, SIUnits.CELSIUS)));
        channel.stop().get(5, TimeUnit.SECONDS);
    }

    @Test
    public void testRestartAfterFailedUnsubscribe() throws Exception {
        var listener = mock(ChannelStateUpdateListener.class);
        var scheduler = mock(ScheduledExecutorService.class);
        var channel = buildTargetChannel(new NumberValue(null, null, null, SIUnits.CELSIUS), listener);
        var replacement = mock(MqttBrokerConnection.class);
        doReturn(CompletableFuture.completedFuture(true)).when(replacement).subscribe(eq("boiler/state"), any());
        doReturn(CompletableFuture.completedFuture(true)).when(replacement).unsubscribe(eq("boiler/state"), any());
        doReturn(CompletableFuture.failedFuture(new IllegalStateException()), CompletableFuture.completedFuture(true))
                .when(bridgeConnection).unsubscribe(eq("boiler/state"), any());

        channel.start(bridgeConnection, scheduler, 0).get(5, TimeUnit.SECONDS);
        publishMessage("boiler/state", "50");
        var failedStop = channel.stop();
        assertThrows(ExecutionException.class, () -> failedStop.get(5, TimeUnit.SECONDS));

        channel.start(replacement, scheduler, 0).get(5, TimeUnit.SECONDS);
        channel.start(replacement, scheduler, 0).get(5, TimeUnit.SECONDS);
        verify(bridgeConnection, times(2)).unsubscribe(eq("boiler/state"), any());
        verify(replacement).subscribe(eq("boiler/state"), any());
        verify(replacement, never()).unsubscribe(eq("boiler/state"), any());
        assertThat(channel.getState().getCache().getChannelState(), is(QuantityType.valueOf(43.3, SIUnits.CELSIUS)));
        channel.stop().get(5, TimeUnit.SECONDS);
    }

    @Test
    public void testStopDuringInitialCacheUpdate() throws Exception {
        var listener = mock(ChannelStateUpdateListener.class);
        var cache = spy(new NumberValue(null, null, null, SIUnits.CELSIUS));
        var channel = buildTargetChannel(cache, listener);
        var stopped = new AtomicReference<CompletableFuture<?>>();
        doAnswer(invocation -> {
            stopped.set(channel.stop());
            return invocation.callRealMethod();
        }).when(cache).update(QuantityType.valueOf(43.3, SIUnits.CELSIUS));

        channel.start(bridgeConnection, mock(ScheduledExecutorService.class), 0).get(5, TimeUnit.SECONDS);
        stopped.get().get(5, TimeUnit.SECONDS);
        assertThat(cache.getChannelState(), is(UnDefType.NULL));
        verifyNoInteractions(listener);
        verify(bridgeConnection, never()).subscribe(eq("boiler/state"), any());
    }

    @Test
    public void testStopFromOverlappingStartCompletion() throws Exception {
        var listener = mock(ChannelStateUpdateListener.class);
        var scheduler = mock(ScheduledExecutorService.class);
        var channel = buildTargetChannel(new NumberValue(null, null, null, SIUnits.CELSIUS), listener);
        var stopped = new AtomicReference<CompletableFuture<?>>();
        doAnswer(invocation -> {
            stopped.set(channel.start(bridgeConnection, scheduler, 0).thenCompose(v -> channel.stop()));
            return null;
        }).when(listener).updateChannelState(channel.getChannel().getUID(),
                QuantityType.valueOf(43.3, SIUnits.CELSIUS));

        channel.start(bridgeConnection, scheduler, 0).get(5, TimeUnit.SECONDS);
        stopped.get().get(5, TimeUnit.SECONDS);
        verify(bridgeConnection).subscribe(eq("boiler/state"), any());
        verify(bridgeConnection).unsubscribe(eq("boiler/state"), any());
        assertThat(channel.getState().hasSubscribed(), is(false));
        assertThat(channel.getState().getCache().getChannelState(), is(UnDefType.NULL));
    }

    @Test
    public void testOverlappingStartsWaitForInitialUpdate() throws Exception {
        var listener = mock(ChannelStateUpdateListener.class);
        var scheduler = mock(ScheduledExecutorService.class);
        var initial = QuantityType.valueOf(43.3, SIUnits.CELSIUS);
        var channel = buildTargetChannel(new NumberValue(null, null, null, SIUnits.CELSIUS), listener);
        var overlapping = new AtomicReference<CompletableFuture<?>>();
        doAnswer(invocation -> {
            overlapping.set(channel.start(bridgeConnection, scheduler, 0));
            verify(bridgeConnection, never()).subscribe(eq("boiler/state"), any());
            return null;
        }).doNothing().when(listener).updateChannelState(channel.getChannel().getUID(), initial);

        channel.start(bridgeConnection, scheduler, 0).get(5, TimeUnit.SECONDS);
        overlapping.get().get(5, TimeUnit.SECONDS);
        verify(bridgeConnection).subscribe(eq("boiler/state"), any());
        publishMessage("boiler/state", "50");
        channel.start(bridgeConnection, scheduler, 0).get(5, TimeUnit.SECONDS);
        assertThat(channel.getState().getCache().getChannelState(), is(QuantityType.valueOf(50, SIUnits.CELSIUS)));
        channel.stop().get(5, TimeUnit.SECONDS);
        channel.start(bridgeConnection, scheduler, 0).get(5, TimeUnit.SECONDS);
        assertThat(channel.getState().getCache().getChannelState(), is(initial));
        channel.stop().get(5, TimeUnit.SECONDS);
    }

    @Test
    public void testSynthesizedPowerState() {
        when(unitProvider.getUnit(Temperature.class)).thenReturn(ImperialUnits.FAHRENHEIT);

        var component = discoverComponent(configTopicToMqtt(CONFIG_TOPIC), """
                {
                  "platform": "water_heater",
                  "name": "Boiler",
                  "modes": [
                    "off",
                    "eco",
                    "performance"
                  ],
                  "mode_state_topic": "basement/boiler/mode",
                  "mode_command_topic": "basement/boiler/mode/set",
                  "temperature_state_topic": "basement/boiler/temperature",
                  "temperature_command_topic": "basement/boiler/temperature/set",
                  "current_temperature_topic": "basement/boiler/current_temperature",
                  "precision": 1.0,
                  "power_command_topic": "basement/boiler/power/set"
                }
                """);

        assertThat(component.channels.size(), is(4));
        assertThat(component.getName(), is("Boiler"));

        assertChannel(component, WaterHeater.STATE_CHANNEL_ID, "basement/boiler/mode", "basement/boiler/power/set",
                "State", OnOffValue.class);
        assertChannel(component, WaterHeater.MODE_CHANNEL_ID, "basement/boiler/mode", "basement/boiler/mode/set",
                "Mode", TextValue.class);
        assertChannel(component, WaterHeater.CURRENT_TEMPERATURE_CHANNEL_ID, "basement/boiler/current_temperature", "",
                "Current Temperature", NumberValue.class);
        assertChannel(component, WaterHeater.TARGET_TEMPERATURE_CHANNEL_ID, "basement/boiler/temperature",
                "basement/boiler/temperature/set", "Target Temperature", NumberValue.class);

        linkAllChannels(component);

        publishMessage("basement/boiler/mode", "eco");
        assertState(component, WaterHeater.MODE_CHANNEL_ID, new StringType("eco"));
        assertState(component, WaterHeater.STATE_CHANNEL_ID, OnOffType.ON);
        publishMessage("basement/boiler/mode", "invalid");
        assertState(component, WaterHeater.MODE_CHANNEL_ID, new StringType("eco"));
        assertState(component, WaterHeater.STATE_CHANNEL_ID, OnOffType.ON);
        publishMessage("basement/boiler/mode", "off");
        assertState(component, WaterHeater.MODE_CHANNEL_ID, new StringType("off"));
        assertState(component, WaterHeater.STATE_CHANNEL_ID, OnOffType.OFF);

        component.getChannel(WaterHeater.MODE_CHANNEL_ID).getState().publishValue(new StringType("eco"));
        assertPublished("basement/boiler/mode/set", "eco");
        component.getChannel(WaterHeater.MODE_CHANNEL_ID).getState().publishValue(new StringType("off"));
        assertPublished("basement/boiler/mode/set", "off");

        component.getChannel(WaterHeater.STATE_CHANNEL_ID).getState().publishValue(OnOffType.ON);
        assertPublished("basement/boiler/power/set", "ON");
        component.getChannel(WaterHeater.STATE_CHANNEL_ID).getState().publishValue(OnOffType.OFF);
        assertPublished("basement/boiler/power/set", "OFF");
    }

    @Override
    protected Set<String> getConfigTopics() {
        return Set.of(CONFIG_TOPIC);
    }
}

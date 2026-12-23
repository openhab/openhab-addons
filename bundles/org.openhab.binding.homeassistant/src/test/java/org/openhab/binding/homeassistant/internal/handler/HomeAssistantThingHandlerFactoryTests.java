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

import static org.hamcrest.CoreMatchers.*;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.empty;
import static org.mockito.Mockito.when;

import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.openhab.binding.homeassistant.internal.HomeAssistantBindingConstants;
import org.openhab.binding.homeassistant.internal.HomeAssistantPythonBridge;
import org.openhab.binding.homeassistant.internal.HomeAssistantStateDescriptionProvider;
import org.openhab.binding.mqtt.generic.MqttChannelTypeProvider;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.i18n.UnitProvider;
import org.openhab.core.io.net.http.HttpClientFactory;
import org.openhab.core.thing.ManagedThingProvider;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingTypeUID;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.builder.ThingBuilder;
import org.openhab.core.thing.type.ChannelTypeRegistry;
import org.slf4j.LoggerFactory;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

/**
 * Tests for {@link HomeAssistantThingHandlerFactory}.
 *
 * @author Christian Schreiner - Initial contribution
 */
@ExtendWith(MockitoExtension.class)
@NonNullByDefault
public class HomeAssistantThingHandlerFactoryTests {
    private static final ThingUID BRIDGE_UID = new ThingUID("mqtt", "broker", "mybroker");

    private @Mock @NonNullByDefault({}) MqttChannelTypeProvider typeProvider;
    private @Mock @NonNullByDefault({}) HomeAssistantStateDescriptionProvider stateDescriptionProvider;
    private @Mock @NonNullByDefault({}) ChannelTypeRegistry channelTypeRegistry;
    private @Mock @NonNullByDefault({}) UnitProvider unitProvider;
    private @Mock @NonNullByDefault({}) HomeAssistantPythonBridge python;
    private @Mock @NonNullByDefault({}) HttpClientFactory httpClientFactory;
    private @Mock @NonNullByDefault({}) ManagedThingProvider managedThingProvider;

    private final ch.qos.logback.classic.Logger factoryLogger = // NOPMD UseSLF4J: needs the logback appender API
            (ch.qos.logback.classic.Logger) LoggerFactory.getLogger(HomeAssistantThingHandlerFactory.class);
    private final @NonNullByDefault({}) ListAppender<ILoggingEvent> appender = new ListAppender<>();
    private @Nullable Level previousLevel;

    private @NonNullByDefault({}) HomeAssistantThingHandlerFactory factory;

    @BeforeEach
    public void setUp() {
        previousLevel = factoryLogger.getLevel();
        factoryLogger.setLevel(Level.WARN);
        appender.start();
        factoryLogger.addAppender(appender);

        factory = new HomeAssistantThingHandlerFactory(typeProvider, stateDescriptionProvider, channelTypeRegistry,
                unitProvider, python, httpClientFactory, managedThingProvider);
    }

    @AfterEach
    public void tearDown() {
        factoryLogger.detachAppender(appender);
        factoryLogger.setLevel(previousLevel);
        appender.stop();
    }

    @Test
    public void legacyThingFromFileLogsWarning() {
        Thing thing = thing(HomeAssistantBindingConstants.LEGACY_MQTT_HOMEASSISTANT_THING);

        assertThat(factory.createHandler(thing), is(instanceOf(HomeAssistantThingHandler.class)));

        List<String> warnings = warnings();
        assertThat(warnings.size(), is(1));
        assertThat(warnings.get(0), allOf(containsString("'mqtt:homeassistant:mybroker:kitchen'"),
                containsString("'homeassistant:device'"), containsString("item links")));
    }

    @Test
    public void managedLegacyThingLogsNoWarning() {
        Thing thing = thing(HomeAssistantBindingConstants.LEGACY_MQTT_HOMEASSISTANT_THING);
        when(managedThingProvider.get(thing.getUID())).thenReturn(thing);

        assertThat(factory.createHandler(thing), is(instanceOf(HomeAssistantThingHandler.class)));

        assertThat(warnings(), is(empty()));
    }

    @Test
    public void thingFromFileWithCurrentTypeLogsNoWarning() {
        Thing thing = thing(HomeAssistantBindingConstants.HOMEASSISTANT_DEVICE_THING);

        assertThat(factory.createHandler(thing), is(instanceOf(HomeAssistantThingHandler.class)));

        assertThat(warnings(), is(empty()));
    }

    private static Thing thing(ThingTypeUID thingTypeUID) {
        Configuration config = new Configuration();
        config.put("topics", List.of("device/kitchen"));
        return ThingBuilder.create(thingTypeUID, new ThingUID(thingTypeUID, BRIDGE_UID, "kitchen"))
                .withBridge(BRIDGE_UID).withConfiguration(config).build();
    }

    private List<String> warnings() {
        return appender.list.stream().filter(event -> event.getLevel() == Level.WARN)
                .map(ILoggingEvent::getFormattedMessage).toList();
    }
}

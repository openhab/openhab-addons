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
package org.openhab.binding.miio.internal.handler;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.when;

import java.util.HashMap;
import java.util.Map;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.openhab.binding.miio.internal.MiIoBindingConstants;
import org.openhab.binding.miio.internal.basic.BasicChannelTypeProvider;
import org.openhab.binding.miio.internal.basic.MiIoBasicChannel;
import org.openhab.binding.miio.internal.basic.MiIoDatabaseWatchService;
import org.openhab.binding.miio.internal.cloud.CloudConnector;
import org.openhab.core.i18n.LocaleProvider;
import org.openhab.core.i18n.TranslationProvider;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.type.ChannelTypeRegistry;
import org.openhab.core.types.State;

import com.google.gson.Gson;
import com.google.gson.JsonPrimitive;

/**
 * Tests the state of Number:Energy channels with and without a unit.
 *
 * @author Marcel Verpaalen - Initial contribution
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@NonNullByDefault
public class MiIoBasicHandlerEnergyStateTest {

    private @Mock @NonNullByDefault({}) Thing thing;
    private @Mock @NonNullByDefault({}) MiIoDatabaseWatchService miIoDatabaseWatchService;
    private @Mock @NonNullByDefault({}) CloudConnector cloudConnector;
    private @Mock @NonNullByDefault({}) ChannelTypeRegistry channelTypeRegistry;
    private @Mock @NonNullByDefault({}) BasicChannelTypeProvider basicChannelTypeProvider;
    private @Mock @NonNullByDefault({}) TranslationProvider translationProvider;
    private @Mock @NonNullByDefault({}) LocaleProvider localeProvider;

    private @NonNullByDefault({}) StateCapturingHandler handler;

    private static class StateCapturingHandler extends MiIoBasicHandler {
        private final Map<String, State> states = new HashMap<>();

        StateCapturingHandler(Thing thing, MiIoDatabaseWatchService miIoDatabaseWatchService,
                CloudConnector cloudConnector, ChannelTypeRegistry channelTypeRegistry,
                BasicChannelTypeProvider basicChannelTypeProvider, TranslationProvider translationProvider,
                LocaleProvider localeProvider) {
            super(thing, miIoDatabaseWatchService, cloudConnector, channelTypeRegistry, basicChannelTypeProvider,
                    translationProvider, localeProvider);
        }

        @Nullable
        State read(String unit, int value) {
            MiIoBasicChannel channel = new Gson().fromJson("{\"property\": \"p\", \"channel\": \"ch\", "
                    + "\"type\": \"Number:Energy\", \"unit\": \"" + unit + "\", \"actions\": []}",
                    MiIoBasicChannel.class);
            assertNotNull(channel);
            updateChannel(channel, "p", new JsonPrimitive(value));
            return states.get("ch");
        }

        @Override
        protected void updateState(String channelID, State state) {
            states.put(channelID, state);
        }
    }

    @BeforeEach
    public void setUp() {
        when(thing.getUID()).thenReturn(new ThingUID(MiIoBindingConstants.THING_TYPE_BASIC, "TestThing"));
        handler = new StateCapturingHandler(thing, miIoDatabaseWatchService, cloudConnector, channelTypeRegistry,
                basicChannelTypeProvider, translationProvider, localeProvider);
    }

    @ParameterizedTest
    @CsvSource({ "kwh,12 kWh", "Wh,12 Wh" })
    public void energyWithUnit(String unit, String expected) {
        assertEquals(new QuantityType<>(expected), handler.read(unit, 12));
    }

    @Test
    public void energyWithoutUnitHasNoGuessedUnit() {
        assertEquals(new DecimalType(12), handler.read("", 12));
    }
}

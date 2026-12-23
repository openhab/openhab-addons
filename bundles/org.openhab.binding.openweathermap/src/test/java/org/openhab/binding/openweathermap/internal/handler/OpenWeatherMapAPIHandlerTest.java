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
package org.openhab.binding.openweathermap.internal.handler;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.openhab.binding.openweathermap.internal.OpenWeatherMapBindingConstants.*;

import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jetty.client.HttpClient;
import org.junit.jupiter.api.Test;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.i18n.LocaleProvider;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;

/**
 * Unit tests for {@link OpenWeatherMapAPIHandler}.
 *
 * @author Abd Alrahman Qaroot - Initial contribution
 */
@NonNullByDefault
public class OpenWeatherMapAPIHandlerTest {

    private static Thing mockChild(String id, AbstractOpenWeatherMapHandler handler) {
        Thing thing = mock(Thing.class);
        when(thing.getUID()).thenReturn(new ThingUID(THING_TYPE_ONECALL_WEATHER_AND_FORECAST, id));
        when(thing.isEnabled()).thenReturn(true);
        when(thing.getStatus()).thenReturn(ThingStatus.ONLINE);
        when(thing.getHandler()).thenReturn(handler);
        when(handler.getThing()).thenReturn(thing);
        return thing;
    }

    @Test
    public void testFailingThingDoesNotStopTheOthers() {
        AbstractOpenWeatherMapHandler failing = mock(AbstractOpenWeatherMapHandler.class);
        AbstractOpenWeatherMapHandler healthy = mock(AbstractOpenWeatherMapHandler.class);
        doThrow(new NullPointerException("broken response")).when(failing).updateData(any());
        List<Thing> children = List.of(mockChild("failing", failing), mockChild("healthy", healthy));

        Configuration config = new Configuration();
        config.put("apikey", "test");
        config.put("refreshInterval", 60);
        config.put(CONFIG_LANGUAGE, "en");
        Bridge bridge = mock(Bridge.class);
        when(bridge.getUID()).thenReturn(new ThingUID(THING_TYPE_WEATHER_API, "api"));
        when(bridge.getConfiguration()).thenReturn(config);
        when(bridge.getThings()).thenReturn(children);

        ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        OpenWeatherMapAPIHandler handler = new OpenWeatherMapAPIHandler(bridge, mock(HttpClient.class),
                mock(LocaleProvider.class));
        handler.setCallback(callback);
        handler.initialize();
        handler.dispose();

        assertDoesNotThrow(handler::updateThings);

        verify(healthy).updateData(any());
        verify(callback).statusUpdated(eq(bridge), argThat(info -> ThingStatus.ONLINE.equals(info.getStatus())));
    }
}

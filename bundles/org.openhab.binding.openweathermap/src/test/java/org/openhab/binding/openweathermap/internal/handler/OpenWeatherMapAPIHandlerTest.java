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
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.openhab.binding.openweathermap.internal.OpenWeatherMapBindingConstants.*;

import java.lang.reflect.Field;
import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jetty.client.HttpClient;
import org.junit.jupiter.api.Test;
import org.openhab.binding.openweathermap.internal.connection.OpenWeatherMapConnection;
import org.openhab.binding.openweathermap.internal.dto.OpenWeatherMapOneCallAPIData;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.i18n.LocaleProvider;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.thing.binding.builder.ThingBuilder;

/**
 * Unit tests for {@link OpenWeatherMapAPIHandler}.
 *
 * @author Abd Alrahman Qaroot - Initial contribution
 */
@NonNullByDefault
public class OpenWeatherMapAPIHandlerTest {

    private final OpenWeatherMapConnection connection = mock(OpenWeatherMapConnection.class);
    private final ThingHandlerCallback bridgeCallback = mock(ThingHandlerCallback.class);
    private final Bridge bridge = mock(Bridge.class);

    private OpenWeatherMapAPIHandler createBridgeHandler(List<Thing> children) throws ReflectiveOperationException {
        Configuration config = new Configuration();
        config.put("apikey", "test");
        config.put("refreshInterval", 60);
        config.put(CONFIG_LANGUAGE, "en");
        when(bridge.getUID()).thenReturn(new ThingUID(THING_TYPE_WEATHER_API, "api"));
        when(bridge.getConfiguration()).thenReturn(config);
        when(bridge.getThings()).thenReturn(children);

        OpenWeatherMapAPIHandler handler = new OpenWeatherMapAPIHandler(bridge, mock(HttpClient.class),
                mock(LocaleProvider.class));
        handler.setCallback(bridgeCallback);
        handler.initialize();
        handler.dispose();
        Field field = OpenWeatherMapAPIHandler.class.getDeclaredField("connection");
        field.setAccessible(true);
        field.set(handler, connection);
        clearInvocations(bridgeCallback);
        return handler;
    }

    private Thing createChild(String id, String location) {
        Configuration config = new Configuration();
        config.put(CONFIG_LOCATION, location);
        Thing thing = ThingBuilder.create(THING_TYPE_ONECALL_WEATHER_AND_FORECAST,
                new ThingUID(THING_TYPE_ONECALL_WEATHER_AND_FORECAST, id)).withConfiguration(config).build();
        ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        doAnswer(invocation -> {
            invocation.getArgument(0, Thing.class).setStatusInfo(invocation.getArgument(1));
            return null;
        }).when(callback).statusUpdated(any(), any());
        OpenWeatherMapOneCallHandler handler = new OpenWeatherMapOneCallHandler(thing);
        handler.setCallback(callback);
        handler.initialize();
        Thing initializedThing = handler.getThing();
        initializedThing.setHandler(handler);
        initializedThing.setStatusInfo(new ThingStatusInfo(ThingStatus.ONLINE, ThingStatusDetail.NONE, null));
        return initializedThing;
    }

    private void verifyBridgeStatus(ThingStatus status) {
        verify(bridgeCallback).statusUpdated(eq(bridge), argThat(info -> status.equals(info.getStatus())));
        clearInvocations(bridgeCallback);
    }

    @Test
    public void testFailingThingDoesNotStopTheOthers() throws Exception {
        when(connection.getOneCallAPIData(any(), anyBoolean(), anyBoolean(), anyBoolean(), anyBoolean()))
                .thenThrow(new NullPointerException("broken response")).thenReturn(new OpenWeatherMapOneCallAPIData());
        Thing failing = createChild("failing", "48.1,11.5");
        Thing healthy = createChild("healthy", "31.9,35.9");
        healthy.setStatusInfo(new ThingStatusInfo(ThingStatus.UNKNOWN, ThingStatusDetail.NONE, null));
        OpenWeatherMapAPIHandler handler = createBridgeHandler(List.of(failing, healthy));

        assertDoesNotThrow(handler::updateThings);

        assertEquals(new ThingStatusInfo(ThingStatus.OFFLINE, ThingStatusDetail.COMMUNICATION_ERROR,
                "@text/offline.communication-error"), failing.getStatusInfo());
        assertEquals(ThingStatus.ONLINE, healthy.getStatus());
        verifyBridgeStatus(ThingStatus.ONLINE);
    }

    @Test
    public void testOnlyThingFailsAndRecovers() throws Exception {
        when(connection.getOneCallAPIData(any(), anyBoolean(), anyBoolean(), anyBoolean(), anyBoolean()))
                .thenThrow(new NullPointerException("broken response")).thenReturn(new OpenWeatherMapOneCallAPIData());
        Thing thing = createChild("only", "48.1,11.5");
        OpenWeatherMapAPIHandler handler = createBridgeHandler(List.of(thing));

        assertDoesNotThrow(handler::updateThings);
        assertEquals(ThingStatus.OFFLINE, thing.getStatus());
        verifyBridgeStatus(ThingStatus.OFFLINE);

        handler.updateThings();
        assertEquals(ThingStatus.ONLINE, thing.getStatus());
        verifyBridgeStatus(ThingStatus.ONLINE);
    }
}

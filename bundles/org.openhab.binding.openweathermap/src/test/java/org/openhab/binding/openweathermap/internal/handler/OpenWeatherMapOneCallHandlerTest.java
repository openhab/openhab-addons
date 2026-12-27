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
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.openhab.binding.openweathermap.internal.OpenWeatherMapBindingConstants.*;

import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.openhab.binding.openweathermap.internal.connection.OpenWeatherMapConnection;
import org.openhab.binding.openweathermap.internal.dto.OpenWeatherMapOneCallAPIData;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.unit.SIUnits;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.thing.binding.builder.ChannelBuilder;
import org.openhab.core.thing.binding.builder.ThingBuilder;

import com.google.gson.Gson;

/**
 * Unit tests for {@link OpenWeatherMapOneCallHandler}.
 *
 * @author Abd Alrahman Qaroot - Initial contribution
 */
@NonNullByDefault
public class OpenWeatherMapOneCallHandlerTest {

    private static final String CURRENT = "\"lat\":48.1,\"lon\":11.5,\"current\":{\"temp\":21.5}";

    @ParameterizedTest
    @CsvSource({ "forecastMinutely#precipitation", "forecastMinutes01#precipitation", "forecastHourly#temperature",
            "forecastHours01#temperature", "forecastDaily#min-temperature", "forecastToday#min-temperature" })
    public void testMissingForecastDataSkipsChannel(String forecastChannel) throws Exception {
        for (String json : List.of("{" + CURRENT + "}",
                "{" + CURRENT + ",\"minutely\":[],\"hourly\":[],\"daily\":[]}")) {
            ThingUID uid = new ThingUID(THING_TYPE_ONECALL_WEATHER_AND_FORECAST, "owm-test-thing");
            ChannelUID forecastUID = new ChannelUID(uid, forecastChannel);
            ChannelUID currentUID = new ChannelUID(uid, CHANNEL_GROUP_ONECALL_CURRENT + "#" + CHANNEL_TEMPERATURE);
            Configuration config = new Configuration();
            config.put(CONFIG_LOCATION, "48.1374,11.5755");
            config.put("forecastMinutes", 1);
            config.put("forecastHours", 1);
            config.put(CONFIG_FORECAST_DAYS, 1);
            Thing thing = ThingBuilder.create(THING_TYPE_ONECALL_WEATHER_AND_FORECAST, uid).withConfiguration(config)
                    .withChannels(ChannelBuilder.create(forecastUID).build(), ChannelBuilder.create(currentUID).build())
                    .build();

            ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
            when(callback.isChannelLinked(any())).thenReturn(true);
            OpenWeatherMapConnection connection = mock(OpenWeatherMapConnection.class);
            when(connection.getOneCallAPIData(any(), anyBoolean(), anyBoolean(), anyBoolean(), anyBoolean()))
                    .thenReturn(new Gson().fromJson(json, OpenWeatherMapOneCallAPIData.class));

            OpenWeatherMapOneCallHandler handler = new OpenWeatherMapOneCallHandler(thing);
            handler.setCallback(callback);
            handler.initialize();

            assertDoesNotThrow(() -> handler.updateData(connection), json);

            verify(callback, never()).stateUpdated(eq(forecastUID), any());
            verify(callback, never()).sendTimeSeries(eq(forecastUID), any());
            verify(callback).stateUpdated(currentUID, new QuantityType<>(21.5, SIUnits.CELSIUS));
            verify(callback).statusUpdated(any(), argThat(info -> ThingStatus.ONLINE.equals(info.getStatus())));
        }
    }
}

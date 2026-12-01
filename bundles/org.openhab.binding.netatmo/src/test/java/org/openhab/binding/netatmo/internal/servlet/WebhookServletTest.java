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
package org.openhab.binding.netatmo.internal.servlet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZoneId;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Stream;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.openhab.binding.netatmo.internal.api.WebhookApi;
import org.openhab.binding.netatmo.internal.api.data.EventType;
import org.openhab.binding.netatmo.internal.api.data.ModuleType;
import org.openhab.binding.netatmo.internal.api.dto.Dashboard;
import org.openhab.binding.netatmo.internal.api.dto.WebhookEvent;
import org.openhab.binding.netatmo.internal.deserialization.NADeserializer;
import org.openhab.binding.netatmo.internal.handler.ApiBridgeHandler;
import org.openhab.binding.netatmo.internal.handler.CommonInterface;
import org.openhab.binding.netatmo.internal.handler.channelhelper.AirQualityChannelHelper;
import org.openhab.binding.netatmo.internal.handler.channelhelper.NoiseChannelHelper;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.i18n.TimeZoneProvider;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.thing.Thing;
import org.ops4j.pax.web.service.http.HttpService;

@ExtendWith(MockitoExtension.class)
@NonNullByDefault
class WebhookServletTest {
    private static final String WEATHER_STATION_ID = "70:ee:70:ee:70:ee";
    private @Nullable WebhookServlet servlet;
    private @Mock @NonNullByDefault({}) ApiBridgeHandler accountHandler;
    private @Mock @NonNullByDefault({}) TimeZoneProvider timeZoneProvider;
    private @Mock @NonNullByDefault({}) HttpService httpService;
    private @Mock @NonNullByDefault({}) WebhookApi webhookApi;
    private @Mock @NonNullByDefault({}) CommonInterface listener;
    private @Mock @NonNullByDefault({}) Thing thing;

    @BeforeEach
    void setUp() {
        ApiBridgeHandler localAccountHandler = Objects.requireNonNull(accountHandler);
        TimeZoneProvider localTimeZoneProvider = Objects.requireNonNull(timeZoneProvider);
        HttpService localHttpService = Objects.requireNonNull(httpService);
        WebhookApi localWebhookApi = Objects.requireNonNull(webhookApi);
        when(localAccountHandler.getId()).thenReturn("account");
        lenient().when(timeZoneProvider.getTimeZone()).thenReturn(Objects.requireNonNull(ZoneId.systemDefault()));
        servlet = new WebhookServlet(localAccountHandler, localHttpService, new NADeserializer(localTimeZoneProvider),
                localWebhookApi) {
            @Override
            protected void registerEndpoint() {
            }

            @Override
            protected String publishedPath() {
                return "";
            }
        };
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("webhookExamples")
    @SuppressWarnings("null")
    void dispatchesDocumentedWebhookExamples(String exampleFile, String targetId, ModuleType moduleType,
            EventType expectedEventType) throws IOException {
        String payload = Files.readString(Path.of("doc/json", exampleFile));

        WebhookServlet localServlet = Objects.requireNonNull(servlet);
        CommonInterface localListener = Objects.requireNonNull(listener);
        Thing localThing = Objects.requireNonNull(thing);
        when(localListener.getId()).thenReturn(targetId);
        when(localListener.getThing()).thenReturn(localThing);
        when(localThing.getLabel()).thenReturn(targetId);
        if (expectedEventType != EventType.WEBHOOK_ACTIVATION && !"2-weather-update.json".equals(exampleFile)) {
            when(localListener.getModuleType()).thenReturn(moduleType);
        }
        localServlet.registerDataListener(localListener);
        localServlet.processEvent(Objects.requireNonNull(payload));

        if (expectedEventType == EventType.WEBHOOK_ACTIVATION) {
            verify(localListener, never()).setNewData(any());
            verify(accountHandler).hookState(true);
            return;
        }

        ArgumentCaptor<Object> data = ArgumentCaptor.forClass(Object.class);
        verify(localListener).setNewData(data.capture());
        Object received = Objects.requireNonNull(data.getValue());
        if ("2-weather-update.json".equals(exampleFile)) {
            Dashboard dashboard = (Dashboard) received;
            assertEquals(WEATHER_STATION_ID, dashboard.getId());
            assertEquals(21.3, dashboard.getTemperature(), 0);
            assertEquals(34, dashboard.getNoise(), 0);
            assertEquals(34, Objects.requireNonNull(dashboard.getNoiseAvg()), 0);
            assertEquals(251, dashboard.getHardwareVersion().orElseThrow());
            assertEquals(1794124302L, Objects.requireNonNull(dashboard.getTimeUtc()).toEpochSecond());
            assertEquals(false, dashboard.getCo2Calibrating());
            assertEquals(false, dashboard.getHomekitMigrated().orElseThrow());
            assertEquals(false, dashboard.getHomekitPaired().orElseThrow());
            assertEquals(107, dashboard.getRfAmbientStatus().orElseThrow());
            assertEquals(false, dashboard.getUsbStatus().orElseThrow());
            assertEquals(false, dashboard.getWindGaugeFactoryCalibrated().orElseThrow());

            AirQualityChannelHelper airQualityChannelHelper = new AirQualityChannelHelper(Set.of("airquality"));
            airQualityChannelHelper.setNewData(dashboard);
            assertEquals(OnOffType.OFF,
                    airQualityChannelHelper.getChannelState("calibrating", "airquality", new Configuration()));

            /*
             * DeviceStatusChannelHelper deviceStatusChannelHelper = new DeviceStatusChannelHelper(
             * Set.of("device-status"));
             * deviceStatusChannelHelper.setNewData(module);
             * assertEquals(new DecimalType(107), deviceStatusChannelHelper.getChannelState("rf-ambient-status",
             * "device-status", new Configuration()));
             * assertEquals(OnOffType.OFF,
             * deviceStatusChannelHelper.getChannelState("usb-status", "device-status", new Configuration()));
             */

            NoiseChannelHelper noiseChannelHelper = new NoiseChannelHelper(Set.of("noise"));
            noiseChannelHelper.setNewData(dashboard);
            assertEquals(34,
                    ((QuantityType<?>) Objects
                            .requireNonNull(noiseChannelHelper.getChannelState("value", "noise", new Configuration())))
                            .doubleValue(),
                    0);
            assertEquals(34,
                    ((QuantityType<?>) Objects.requireNonNull(
                            noiseChannelHelper.getChannelState("average", "noise", new Configuration()))).doubleValue(),
                    0);
        } else {
            assertEquals(expectedEventType, ((WebhookEvent) received).getEventType());
        }
    }

    @SuppressWarnings("null")
    private static Stream<Arguments> webhookExamples() {
        return Stream.of(
                Arguments.of("1-co-abnormal.json", "70:aa:bb:cc:dd:42", ModuleType.CO_DETECTOR, EventType.CO_DETECTED),
                Arguments.of("1-co-alarm.json", "70:aa:bb:cc:dd:42", ModuleType.CO_DETECTOR, EventType.CO_DETECTED),
                Arguments.of("1-doorbell-pressed.json", "70:aa:bb:ff:a1:5a", ModuleType.DOORBELL,
                        EventType.INCOMING_CALL),
                Arguments.of("1-hush-smoke-detector.json", "70:ee:50:54:28:f0", ModuleType.SMOKE_DETECTOR,
                        EventType.HUSH),
                Arguments.of("1-welcome-connected.json", "70:11:22:11:22:22", ModuleType.WELCOME, EventType.CONNECTION),
                Arguments.of("1-welcome-move.json", "70:11:22:11:22:22", ModuleType.WELCOME, EventType.MOVEMENT),
                Arguments.of("1-welcome-off.json", "70:11:22:11:22:22", ModuleType.WELCOME, EventType.OFF),
                Arguments.of("1-welcome-on.json", "70:11:22:11:22:22", ModuleType.WELCOME, EventType.ON),
                Arguments.of("1-welcome-recognized.json", "70:11:22:11:22:22", ModuleType.WELCOME, EventType.PERSON),
                Arguments.of("2-boiler-event.json", "70:ee:55:99:cc:99", ModuleType.PLUG, EventType.BOILER_EVENT),
                Arguments.of("2-temperature-variation.json", "1222222222240", ModuleType.ROOM,
                        EventType.TEMPERATURE_VARIATION_EVENT),
                Arguments.of("2-weather-update.json", WEATHER_STATION_ID, ModuleType.WEATHER_STATION,
                        EventType.DEVICE_EVENT),
                Arguments.of("2-webhook-activation.json", "account", ModuleType.ACCOUNT, EventType.WEBHOOK_ACTIVATION));
    }
}

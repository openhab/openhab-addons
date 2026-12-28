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
package org.openhab.binding.threedprinter.internal.handler;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.openhab.binding.threedprinter.internal.ThreedprinterBindingConstants.THING_TYPE_KLIPPER;

import java.math.BigDecimal;
import java.net.URI;
import java.time.Clock;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import org.eclipse.jetty.client.ContentResponse;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.Request;
import org.eclipse.jetty.websocket.client.WebSocketClient;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.i18n.TranslationProvider;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.thing.binding.builder.ChannelBuilder;
import org.openhab.core.thing.binding.builder.ThingBuilder;

/**
 * @author Martin Grześlowski - Initial contribution
 */
class KlipperHandlerTest {
    private static final ThingUID UID = new ThingUID(THING_TYPE_KLIPPER, "unit");

    static Stream<Arguments> invalidConfigurations() {
        return Stream.of(Arguments.of(Map.of("url", "snapmaker.lan:7125"), "@text/offline.configuration.url"),
                Arguments.of(Map.of("url", "http://moonraker", "username", "printer-user"),
                        "@text/offline.configuration.authentication"),
                Arguments.of(Map.of("url", "http://moonraker", "timeout", BigDecimal.ZERO),
                        "@text/offline.configuration.intervals"));
    }

    @ParameterizedTest
    @MethodSource("invalidConfigurations")
    void explainsInvalidConfigurationBeforeMakingNetworkRequests(Map<String, Object> parameters, String message) {
        var http = mock(HttpClient.class);
        var callback = mock(ThingHandlerCallback.class);
        var sut = handler(http, callback, parameters);
        try {
            sut.initialize();
            verify(callback).statusUpdated(any(),
                    argThat(info -> info.getStatus() == ThingStatus.OFFLINE
                            && info.getStatusDetail() == ThingStatusDetail.CONFIGURATION_ERROR
                            && message.equals(info.getDescription())));
            verifyNoInteractions(http);
        } finally {
            sut.dispose();
        }
    }

    @Test
    void reportsUnexpectedInitializationFailureAndClearsConnection() {
        var http = mock(HttpClient.class);
        var callback = mock(ThingHandlerCallback.class);
        doThrow(new IllegalStateException("Status callback failed")).when(callback).statusUpdated(any(),
                argThat(info -> info.getStatus() == ThingStatus.UNKNOWN));
        var sut = handler(http, callback, Map.of("url", "http://moonraker"));
        try {
            sut.initialize();
            verify(callback).statusUpdated(any(),
                    argThat(info -> info.getStatus() == ThingStatus.OFFLINE
                            && info.getStatusDetail() == ThingStatusDetail.NONE
                            && "@text/offline.initialization".equals(info.getDescription())));
            assertFalse(sut.refresh());
            verifyNoInteractions(http);
        } finally {
            sut.dispose();
        }
    }

    @Test
    void refreshDoesNotWaitForTheHandlerMonitor() throws Exception {
        var sut = handler(mock(HttpClient.class), mock(ThingHandlerCallback.class), Map.of());
        try (var executor = Executors.newSingleThreadExecutor()) {
            synchronized (sut) {
                assertFalse(executor.submit(sut::refresh).get(5, TimeUnit.SECONDS));
            }
        }
    }

    @Test
    void recoversFromUnavailableServerEvenWhenKlipperIsDisconnected() throws Exception {
        var http = mock(HttpClient.class);
        var callback = mock(ThingHandlerCallback.class);
        CountDownLatch offline = new CountDownLatch(1);
        CountDownLatch klippyUnavailable = new CountDownLatch(1);
        CountDownLatch published = new CountDownLatch(1);
        AtomicInteger polls = new AtomicInteger();
        doAnswer(call -> {
            ThingStatusInfo info = call.getArgument(1);
            if (info.getStatus() == ThingStatus.OFFLINE
                    && info.getStatusDetail() == ThingStatusDetail.COMMUNICATION_ERROR
                    && "@text/offline.communication".equals(info.getDescription())) {
                offline.countDown();
            } else if (info.getStatus() == ThingStatus.OFFLINE
                    && "@text/offline.comm-error-klippy-not-ready".equals(info.getDescription())) {
                klippyUnavailable.countDown();
            }
            return null;
        }).when(callback).statusUpdated(any(), any());
        doAnswer(call -> {
            if ("OFF".equals(call.getArgument(1).toString())) {
                published.countDown();
            }
            return null;
        }).when(callback).stateUpdated(eq(new ChannelUID(UID, "server#klippyConnected")), any());
        when(http.newRequest(any(URI.class))).thenAnswer(call -> {
            URI uri = call.getArgument(0);
            var request = mock(Request.class, RETURNS_SELF);
            var response = mock(ContentResponse.class);
            boolean unavailable = uri.getPath().equals("/server/info") && polls.getAndIncrement() == 0;
            when(response.getStatus()).thenReturn(unavailable ? 503 : 200);
            when(response.getContentAsString()).thenReturn("""
                    {"result":{"klippy_connected":false,"klippy_state":"disconnected"}}
                    """);
            when(request.send()).thenReturn(response);
            return request;
        });
        var sut = handler(http, callback, Map.of("url", "http://moonraker", "reconnectInterval", BigDecimal.ONE,
                "reconnectMaxInterval", BigDecimal.ONE));
        try {
            sut.initialize();
            verify(callback).statusUpdated(any(),
                    argThat(info -> info.getStatus() == ThingStatus.UNKNOWN
                            && info.getStatusDetail() == ThingStatusDetail.NONE
                            && "@text/status.connecting".equals(info.getDescription())));
            assertTrue(offline.await(5, TimeUnit.SECONDS));
            assertTrue(klippyUnavailable.await(8, TimeUnit.SECONDS));
            assertTrue(published.await(5, TimeUnit.SECONDS));
        } finally {
            sut.dispose();
        }
        assertThrows(IllegalStateException.class, () -> sut.startPrint("test.gcode"));
    }

    @Test
    void formatsActionMessagesUsingTheConfiguredLocale() {
        var translation = mock(TranslationProvider.class);
        when(translation.getText(isNull(), eq("action.setBedTemperature.result"), isNull(), eq(Locale.GERMAN)))
                .thenReturn("Heizbett-Solltemperatur {0} °C.");
        var thing = ThingBuilder.create(THING_TYPE_KLIPPER, UID).build();
        var sut = new KlipperHandler(thing, mock(HttpClient.class), mock(WebSocketClient.class), Clock.systemUTC(),
                translation, () -> Locale.GERMAN);

        assertEquals("Heizbett-Solltemperatur 50,5 °C.", sut.formatActionResult("setBedTemperature", 50.5));
    }

    private static KlipperHandler handler(HttpClient http, ThingHandlerCallback callback,
            Map<String, Object> parameters) {
        var channel = ChannelBuilder.create(new ChannelUID(UID, "server#klippyConnected"), "Switch").build();
        var camera = ChannelBuilder.create(new ChannelUID(UID, "camera-snapshot"), "Image").build();
        var cameraEnabled = ChannelBuilder.create(new ChannelUID(UID, "camera-enabled"), "Switch").build();
        var thing = ThingBuilder.create(THING_TYPE_KLIPPER, UID).withConfiguration(new Configuration(parameters))
                .withChannel(channel).withChannel(camera).withChannel(cameraEnabled).build();
        var handler = new KlipperHandler(thing, http, mock(WebSocketClient.class), Clock.systemUTC(),
                mock(TranslationProvider.class), () -> Locale.ROOT);
        handler.setCallback(callback);
        return handler;
    }
}

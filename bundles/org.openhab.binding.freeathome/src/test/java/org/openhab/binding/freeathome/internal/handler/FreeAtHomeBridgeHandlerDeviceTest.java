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
package org.openhab.binding.freeathome.internal.handler;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jetty.client.ContentResponse;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.Request;
import org.eclipse.jetty.http.HttpStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.openhab.binding.freeathome.internal.FreeAtHomeBindingConstants;
import org.openhab.binding.freeathome.internal.util.FreeAtHomeHttpCommunicationException;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.thing.binding.builder.ThingBuilder;

/**
 * Tests what the bridge handler makes of the answers and messages about a single device. Every answer without a
 * description has to end in the exception that makes the device handler ask again.
 *
 * @author Martin Littkovsky - Initial contribution
 */
@NonNullByDefault
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
public class FreeAtHomeBridgeHandlerDeviceTest {

    private static final String DEVICE_ID = "ABB700000001";

    private @Mock @NonNullByDefault({}) Bridge bridge;
    private @Mock @NonNullByDefault({}) HttpClient httpClient;
    private @Mock @NonNullByDefault({}) Request request;
    private @Mock @NonNullByDefault({}) ContentResponse response;
    private @Mock @NonNullByDefault({}) ThingHandlerCallback callback;
    private @Mock @NonNullByDefault({}) FreeAtHomeDeviceHandler deviceHandler;
    private @Mock @NonNullByDefault({}) FreeAtHomeDeviceHandler otherHandler;
    private @NonNullByDefault({}) FreeAtHomeBridgeHandler bridgeHandler;

    @BeforeEach
    public void setUp() {
        when(httpClient.newRequest(contains("/" + DEVICE_ID))).thenReturn(request);
        when(request.timeout(anyLong(), any())).thenReturn(request);

        bridgeHandler = new FreeAtHomeBridgeHandler(bridge, httpClient);
        bridgeHandler.setCallback(callback);
    }

    @Test
    public void describedDeviceIsReturned() throws Exception {
        answer(HttpStatus.OK_200, """
                { "00000000-0000-0000-0000-000000000000": { "devices": { "%s": { "displayName": "Lamp" } } } }
                """.formatted(DEVICE_ID));

        assertEquals("Lamp", bridgeHandler.getFreeatHomeDeviceDescription(DEVICE_ID).getDeviceLabel());
        verify(request).timeout(15, TimeUnit.SECONDS);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '`', value = { "404 | Not Found", "503 | <html></html>",
            "503 | { \"00000000-0000-0000-0000-000000000000\": { \"devices\": {} } }", "200 | ``", "200 | {}",
            "200 | { \"00000000-0000-0000-0000-000000000000\": {} }",
            "200 | { \"00000000-0000-0000-0000-000000000000\": { \"devices\": {} } }", "200 | { \"00000000-0000",
            "503 | { \"00000000-0000-0000-0000-000000000000\": { \"devices\": { \"ABB700000001\": {} } } }",
            "200 | { \"00000000-0000-0000-0000-000000000000\": { \"devices\": { \"ABB700000001\": { \"displayName\": {} } } } }",
            "200 | { \"00000000-0000-0000-0000-000000000000\": { \"devices\": { \"ABB700000001\": { \"channels\": null } } } }" })
    public void unusableAnswerIsACommunicationError(int status, String content) throws Exception {
        answer(status, content);

        assertThrows(FreeAtHomeHttpCommunicationException.class,
                () -> bridgeHandler.getFreeatHomeDeviceDescription(DEVICE_ID));
    }

    @Test
    public void missingAnswerIsACommunicationError() throws Exception {
        when(request.send()).thenThrow(new TimeoutException());

        assertThrows(FreeAtHomeHttpCommunicationException.class,
                () -> bridgeHandler.getFreeatHomeDeviceDescription(DEVICE_ID));
    }

    @Test
    public void interruptedValueRequestLeavesTheGatewayOnline() throws Exception {
        assertInterruptLeavesTheGatewayOnline(() -> bridgeHandler.getDatapoint(DEVICE_ID, "ch0000", "odp0000"));
    }

    @Test
    public void interruptedCommandLeavesTheGatewayOnline() throws Exception {
        assertInterruptLeavesTheGatewayOnline(() -> bridgeHandler.setDatapoint(DEVICE_ID, "ch0000", "idp0000", "1"));
    }

    @Test
    public void addedDeviceThatWasNeverReadIsAnnouncedToItsHandlerOnly() {
        List<Thing> things = List.of(createThing(DEVICE_ID, deviceHandler), createThing("ABB700000002", otherHandler));
        when(bridge.getThings()).thenReturn(things);

        bridgeHandler.onWebSocketText("""
                { "00000000-0000-0000-0000-000000000000": { "datapoints": {}, "devicesRemoved": [],
                "devicesAdded": ["%s", "ABB700000003"] } }
                """.formatted(DEVICE_ID));

        verify(deviceHandler).onDeviceAdded();
        verifyNoMoreInteractions(deviceHandler, otherHandler);
    }

    private static Thing createThing(String deviceId, FreeAtHomeDeviceHandler handler) {
        Thing thing = ThingBuilder.create(FreeAtHomeBindingConstants.DEVICE_TYPE_UID, deviceId)
                .withConfiguration(new Configuration(Map.of("deviceId", deviceId))).build();
        thing.setHandler(handler);
        return thing;
    }

    private void assertInterruptLeavesTheGatewayOnline(Executable deviceRequest) throws Exception {
        when(request.send()).thenThrow(new InterruptedException());

        assertThrows(FreeAtHomeHttpCommunicationException.class, deviceRequest);

        assertTrue(Thread.interrupted(), "The interrupt must stay visible to the caller");
        verify(callback, never()).statusUpdated(any(), any());
    }

    private void answer(int status, String content) throws Exception {
        when(response.getStatus()).thenReturn(status);
        when(response.getContentAsString()).thenReturn(content);
        when(request.send()).thenReturn(response);
    }
}

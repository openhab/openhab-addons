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
package org.openhab.binding.freeathome.internal.handler;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.openhab.binding.freeathome.internal.handler.FreeAtHomeDeviceHandler.BLIND_TOTAL_TIMEOUT;

import java.net.ConnectException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jetty.client.ContentResponse;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.HttpResponseException;
import org.eclipse.jetty.client.Request;
import org.eclipse.jetty.http.HttpStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.openhab.binding.freeathome.internal.FreeAtHomeBindingConstants;
import org.openhab.binding.freeathome.internal.util.FreeAtHomeHttpCommunicationException;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatusDetail;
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
    private @Mock @NonNullByDefault({}) FreeAtHomeDeviceHandler secondHandler;
    private @Mock @NonNullByDefault({}) FreeAtHomeDeviceHandler otherHandler;
    private @NonNullByDefault({}) FreeAtHomeBridgeHandler bridgeHandler;

    @BeforeEach
    public void setUp() {
        when(httpClient.newRequest(contains("/" + DEVICE_ID))).thenReturn(request);
        when(request.idleTimeout(anyLong(), any())).thenReturn(request);
        when(request.timeout(anyLong(), any())).thenReturn(request);

        bridgeHandler = new FreeAtHomeBridgeHandler(bridge, httpClient);
        bridgeHandler.setCallback(callback);
    }

    @Test
    public void describedDeviceIsReturned() throws Exception {
        answer(HttpStatus.OK_200, """
                { "00000000-0000-0000-0000-000000000000": { "devices": {
                    "%s": { "displayName": "Lamp", "channels": {} } } } }
                """.formatted(DEVICE_ID));

        assertEquals("Lamp", bridgeHandler.getFreeatHomeDeviceDescription(DEVICE_ID).getDeviceLabel());
        verify(request).idleTimeout(15, TimeUnit.SECONDS);
        verify(request).timeout(60, TimeUnit.SECONDS);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '`', value = { "404 | Not Found", "503 | <html></html>",
            "503 | { \"00000000-0000-0000-0000-000000000000\": { \"devices\": {} } }", "200 | ``", "200 | {}",
            "200 | { \"00000000-0000-0000-0000-000000000000\": {} }",
            "200 | { \"00000000-0000-0000-0000-000000000000\": { \"devices\": {} } }", "200 | { \"00000000-0000",
            "503 | { \"00000000-0000-0000-0000-000000000000\": { \"devices\": { \"ABB700000001\": { \"channels\": {} } } } }",
            "200 | { \"00000000-0000-0000-0000-000000000000\": { \"devices\": { \"ABB700000001\": {} } } }",
            "200 | { \"00000000-0000-0000-0000-000000000000\": { \"devices\": { \"ABB700000001\": { \"displayName\": {}, \"channels\": {} } } } }",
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

    @ParameterizedTest
    @MethodSource("requestsForASingleValue")
    public void unansweredRequestForAValueLeavesTheGatewayOnline(ValueRequest valueRequest) throws Exception {
        when(request.send()).thenThrow(new TimeoutException());

        FreeAtHomeHttpCommunicationException failure = assertThrows(FreeAtHomeHttpCommunicationException.class,
                () -> valueRequest.sendTo(bridgeHandler));

        assertTrue(failure.isTemporary());
        verify(request).idleTimeout(15, TimeUnit.SECONDS);
        verify(request).timeout(60, TimeUnit.SECONDS);
        verify(callback, never()).statusUpdated(any(), any());
    }

    @Test
    public void commandToABlindWaitsLessLongThanOtherRequests() throws Exception {
        when(request.send()).thenThrow(new TimeoutException());

        assertThrows(FreeAtHomeHttpCommunicationException.class,
                () -> bridgeHandler.getDatapoint(DEVICE_ID, "ch0000", "odp0001", BLIND_TOTAL_TIMEOUT));
        assertThrows(FreeAtHomeHttpCommunicationException.class,
                () -> bridgeHandler.setDatapoint(DEVICE_ID, "ch0000", "idp0001", "1", BLIND_TOTAL_TIMEOUT));

        verify(request, times(2)).timeout(15, TimeUnit.SECONDS);
        verify(request, never()).timeout(60, TimeUnit.SECONDS);
    }

    @ParameterizedTest
    @MethodSource("requestsForASingleValue")
    @SuppressWarnings("null")
    public void refusedConnectionLeavesTheGatewayOnline(ValueRequest valueRequest) throws Exception {
        when(request.send()).thenThrow(new ExecutionException(new ConnectException("Connection refused")));

        assertThrows(FreeAtHomeHttpCommunicationException.class, () -> valueRequest.sendTo(bridgeHandler));

        verify(callback, never()).statusUpdated(any(), any());
    }

    @ParameterizedTest
    @MethodSource("requestsForASingleValue")
    @SuppressWarnings("null")
    public void rejectedCredentialsTakeTheGatewayOffline(ValueRequest valueRequest) throws Exception {
        when(response.getStatus()).thenReturn(HttpStatus.UNAUTHORIZED_401);
        when(request.send()).thenThrow(new ExecutionException(new HttpResponseException("No challenge", response)));

        assertThrows(FreeAtHomeHttpCommunicationException.class, () -> valueRequest.sendTo(bridgeHandler));

        verify(callback).statusUpdated(any(),
                argThat(info -> info.getStatusDetail() == ThingStatusDetail.CONFIGURATION_ERROR));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = { "'' | false", "[] | false", "{ \"00000000-0000 | true" })
    @SuppressWarnings("null")
    public void onlyADamagedAnswerIsWorthAskingAgain(String content, boolean temporary) throws Exception {
        answer(HttpStatus.OK_200, content);

        FreeAtHomeHttpCommunicationException failure = assertThrows(FreeAtHomeHttpCommunicationException.class,
                () -> bridgeHandler.getDatapoint(DEVICE_ID, "ch0000", "odp0000"));

        assertEquals(temporary, failure.isTemporary());
        verify(callback, never()).statusUpdated(any(), any());
    }

    static List<ValueRequest> requestsForASingleValue() {
        return List.of(gateway -> gateway.getDatapoint(DEVICE_ID, "ch0000", "odp0000"),
                gateway -> gateway.setDatapoint(DEVICE_ID, "ch0000", "idp0000", "1"));
    }

    @FunctionalInterface
    interface ValueRequest {
        void sendTo(FreeAtHomeBridgeHandler gateway) throws FreeAtHomeHttpCommunicationException;
    }

    @Test
    public void unansweredRequestForTheDeviceListEnds() throws Exception {
        when(httpClient.newRequest(contains("devicelist"))).thenReturn(request);
        when(request.send()).thenThrow(new TimeoutException());

        assertThrows(FreeAtHomeHttpCommunicationException.class, () -> bridgeHandler.getDeviceDeviceList());

        verify(request).idleTimeout(15, TimeUnit.SECONDS);
        verify(request).timeout(60, TimeUnit.SECONDS);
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
        verify(otherHandler, never()).onDeviceAdded();
    }

    @ParameterizedTest
    @ValueSource(strings = { "null", "{}", "[]", "1" })
    public void unreadableDeviceIdDoesNotStopTheRestOfTheMessage(String unreadable) {
        List<Thing> things = List.of(createThing(DEVICE_ID, deviceHandler), createThing("ABB700000002", otherHandler));
        when(bridge.getThings()).thenReturn(things);
        bridgeHandler.registerDeviceStateListener("ABB700000002", otherHandler);

        bridgeHandler.onWebSocketText("""
                { "00000000-0000-0000-0000-000000000000": { "datapoints": {},
                "devicesRemoved": [%1$s, "ABB700000002"], "devicesAdded": [%1$s, "%2$s"],
                "scenesTriggered": { "ABB700000002": { "channels": {} } } } }
                """.formatted(unreadable, DEVICE_ID));

        verify(otherHandler).onDeviceRemoved();
        verify(deviceHandler).onDeviceAdded();
        verify(otherHandler).onSceneTriggered(any());
    }

    @Test
    public void removedDeviceThatWasNeverReadIsAnnouncedToItsHandlersOnly() {
        List<Thing> things = List.of(createThing(DEVICE_ID, deviceHandler), createThing(DEVICE_ID, secondHandler),
                createThing("ABB700000002", otherHandler));
        when(bridge.getThings()).thenReturn(things);

        bridgeHandler.onWebSocketText("""
                { "00000000-0000-0000-0000-000000000000": { "datapoints": {}, "devicesRemoved": ["%s"] } }
                """.formatted(DEVICE_ID));

        verify(deviceHandler).onDeviceRemoved();
        verify(secondHandler).onDeviceRemoved();
        verify(otherHandler, never()).onDeviceRemoved();
    }

    private static Thing createThing(String deviceId, FreeAtHomeDeviceHandler handler) {
        Thing thing = ThingBuilder.create(FreeAtHomeBindingConstants.DEVICE_TYPE_UID, deviceId)
                .withConfiguration(new Configuration(Map.of("deviceId", deviceId))).build();
        thing.setHandler(handler);
        when(handler.isConfiguredFor(deviceId)).thenReturn(true);
        return thing;
    }

    @SuppressWarnings("null")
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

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

import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jetty.client.HttpClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InOrder;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.Thing;

import com.google.gson.JsonParser;

/**
 * Tests that the scenes in a websocket message reach the device handlers.
 *
 * @author Martin Littkovsky - Initial contribution
 */
@NonNullByDefault
public class FreeAtHomeBridgeHandlerSceneTest {

    private static final String DEVICE_ID = "600000000001";
    private static final String CHANNELS = """
            { "ch0000": { "outputs": { "odp0000": { "value": "1", "pairingID": 256 } } } }""";

    private @NonNullByDefault({}) Bridge bridge;
    private @NonNullByDefault({}) HttpClient httpClient;
    private @NonNullByDefault({}) FreeAtHomeBridgeHandler bridgeHandler;
    private @NonNullByDefault({}) FreeAtHomeDeviceHandler deviceHandler;
    private @NonNullByDefault({}) Thing thing;

    @BeforeEach
    public void setUp() {
        bridge = mock(Bridge.class);
        httpClient = mock(HttpClient.class);
        deviceHandler = mock(FreeAtHomeDeviceHandler.class);
        thing = mock(Thing.class);
        bridgeHandler = new FreeAtHomeBridgeHandler(bridge, httpClient);
        bridgeHandler.registerDeviceStateListener(DEVICE_ID, deviceHandler);
    }

    private void receive(String datapoints, String scenes) {
        bridgeHandler.onWebSocketText("""
                { "00000000-0000-0000-0000-000000000000": { "datapoints": { %s }, "devicesRemoved": [] %s } }
                """.formatted(datapoints, scenes));
    }

    @Test
    public void sceneReachesTheDeviceAfterTheDatapoints() {
        String sceneInput = DEVICE_ID + "/ch0000/idp0003";

        receive("\"%s\": \"6\"".formatted(sceneInput),
                ", \"scenesTriggered\": { \"%s\": { \"channels\": %s } }".formatted(DEVICE_ID, CHANNELS));

        InOrder order = inOrder(deviceHandler);
        order.verify(deviceHandler).onDeviceStateChanged(sceneInput, "6");
        order.verify(deviceHandler).onSceneTriggered(JsonParser.parseString(CHANNELS).getAsJsonObject());
    }

    @ParameterizedTest
    @ValueSource(strings = { "", ", \"scenesTriggered\": {}", ", \"scenesTriggered\": null",
            ", \"scenesTriggered\": []", ", \"scenesTriggered\": { \"600000000001\": null }",
            ", \"scenesTriggered\": { \"600000000001\": {} }",
            ", \"scenesTriggered\": { \"600000000002\": { \"channels\": {} } }" })
    public void messageWithoutSceneForTheDeviceIsIgnored(String scenes) {
        receive("", scenes);

        verifyNoMoreInteractions(deviceHandler);
    }

    @ParameterizedTest
    @ValueSource(strings = { "", "keep-alive", "[]", "{" })
    public void messageThatIsNoObjectIsIgnored(String message) {
        bridgeHandler.onWebSocketText(message);

        verifyNoMoreInteractions(deviceHandler);
    }

    @ParameterizedTest
    @ValueSource(strings = { "", "\"datapoints\": null,", "\"datapoints\": [],", "\"datapoints\": \"invalid\"," })
    public void sceneIsProcessedWithoutReadableDatapoints(String datapoints) {
        bridgeHandler.onWebSocketText("""
                { "00000000-0000-0000-0000-000000000000": { %s "devicesRemoved": [],
                "scenesTriggered": { "%s": { "channels": %s } } } }
                """.formatted(datapoints, DEVICE_ID, CHANNELS));

        verify(deviceHandler).onSceneTriggered(JsonParser.parseString(CHANNELS).getAsJsonObject());
    }

    @Test
    public void removalIsProcessedDespiteAMalformedScene() {
        when(thing.getHandler()).thenReturn(deviceHandler);
        when(deviceHandler.isConfiguredFor(DEVICE_ID)).thenReturn(true);
        when(bridge.getThings()).thenReturn(List.of(thing));

        bridgeHandler.onWebSocketText("""
                { "00000000-0000-0000-0000-000000000000": { "datapoints": {}, "devicesRemoved": ["%s"],
                "scenesTriggered": [] } }
                """.formatted(DEVICE_ID));

        verify(deviceHandler).onDeviceRemoved();
    }
}

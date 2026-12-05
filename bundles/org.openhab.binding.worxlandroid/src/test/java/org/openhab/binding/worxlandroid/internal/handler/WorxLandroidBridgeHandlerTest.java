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
package org.openhab.binding.worxlandroid.internal.handler;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jetty.client.HttpClient;
import org.junit.jupiter.api.Test;
import org.openhab.binding.worxlandroid.internal.api.WorxApiDeserializer;
import org.openhab.binding.worxlandroid.internal.api.dto.ProductItemStatus;
import org.openhab.binding.worxlandroid.internal.cloud.CloudType;
import org.openhab.binding.worxlandroid.internal.cloud.PositecApiClient;
import org.openhab.binding.worxlandroid.internal.cloud.PositecAuthService;
import org.openhab.binding.worxlandroid.internal.mqtt.PositecMqttClient;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;

/**
 * Unit tests verifying {@link WorxLandroidBridgeHandler} lifecycle generation isolation during reconfiguration.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
class WorxLandroidBridgeHandlerTest {

    @Test
    void staleStartupTaskFromPreviousLifecycleDoesNotUseNewClientsOrOverwriteDevices() throws Exception {
        Bridge bridge = mock(Bridge.class);
        ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        Configuration currentConfig = new Configuration(
                Map.of("cloud", "worx", "username", "old@example.com", "password", "old-pass"));
        when(bridge.getUID()).thenReturn(new ThingUID("worxlandroid:bridge:test"));
        when(bridge.getConfiguration()).thenReturn(currentConfig);
        when(bridge.getThings()).thenReturn(List.of());

        PositecAuthService auth1 = mock(PositecAuthService.class);
        PositecApiClient api1 = mock(PositecApiClient.class);
        PositecMqttClient mqtt1 = mock(PositecMqttClient.class);

        PositecAuthService auth2 = mock(PositecAuthService.class);
        PositecApiClient api2 = mock(PositecApiClient.class);
        PositecMqttClient mqtt2 = mock(PositecMqttClient.class);

        CountDownLatch auth1Started = new CountDownLatch(1);
        CountDownLatch releaseAuth1 = new CountDownLatch(1);
        when(auth1.authenticate("old@example.com", "old-pass")).thenAnswer(inv -> {
            auth1Started.countDown();
            releaseAuth1.await(5, TimeUnit.SECONDS);
            return "old-token";
        });
        ProductItemStatus oldDevice = new ProductItemStatus();
        oldDevice.serialNumber = "OLD-SN";
        when(api1.getProductItems()).thenReturn(List.of(oldDevice));

        CountDownLatch auth2Done = new CountDownLatch(1);
        when(auth2.authenticate("new@example.com", "new-pass")).thenReturn("new-token");
        ProductItemStatus newDevice = new ProductItemStatus();
        newDevice.serialNumber = "NEW-SN";
        newDevice.mqttEndpoint = "iot.kress.example.com";
        newDevice.userId = "user-2";
        when(api2.getProductItems()).thenAnswer(inv -> {
            auth2Done.countDown();
            return List.of(newDevice);
        });

        Queue<PositecAuthService> authQueue = new ConcurrentLinkedQueue<>(List.of(auth1, auth2));
        Queue<PositecApiClient> apiQueue = new ConcurrentLinkedQueue<>(List.of(api1, api2));
        Queue<PositecMqttClient> mqttQueue = new ConcurrentLinkedQueue<>(List.of(mqtt1, mqtt2));

        WorxLandroidBridgeHandler handler = new WorxLandroidBridgeHandler(bridge, mock(HttpClient.class),
                new WorxApiDeserializer()) {
            @Override
            protected PositecAuthService createAuthService(CloudType resolvedCloud) {
                PositecAuthService next = authQueue.poll();
                return next != null ? next : super.createAuthService(resolvedCloud);
            }

            @Override
            protected PositecApiClient createApiClient(PositecAuthService auth) {
                PositecApiClient next = apiQueue.poll();
                return next != null ? next : super.createApiClient(auth);
            }

            @Override
            protected PositecMqttClient createMqttClient(CloudType resolvedCloud) {
                PositecMqttClient next = mqttQueue.poll();
                return next != null ? next : super.createMqttClient(resolvedCloud);
            }
        };
        handler.setCallback(callback);

        // Start generation 1 and wait until auth1 is in flight
        handler.initialize();
        assertTrue(auth1Started.await(5, TimeUnit.SECONDS));

        // Reconfigure bridge via thingUpdated() (dispose + initialize with generation 2) while generation 1 is in
        // flight
        Bridge updatedBridge = mock(Bridge.class);
        when(updatedBridge.getUID()).thenReturn(new ThingUID("worxlandroid:bridge:test"));
        when(updatedBridge.getConfiguration()).thenReturn(
                new Configuration(Map.of("cloud", "kress", "username", "new@example.com", "password", "new-pass")));
        when(updatedBridge.getThings()).thenReturn(List.of());
        handler.thingUpdated(updatedBridge);

        // Release generation 1's blocked authenticate() call and wait for generation 2 to finish
        releaseAuth1.countDown();
        assertTrue(auth2Done.await(5, TimeUnit.SECONDS));
        verify(callback, timeout(3000)).statusUpdated(eq(updatedBridge),
                argThat((ThingStatusInfo info) -> info.getStatus() == ThingStatus.ONLINE));

        // Generation 2's auth client must never receive generation 1's credentials
        verify(auth2, never()).authenticate(eq("old@example.com"), anyString());
        verify(auth2, times(1)).authenticate("new@example.com", "new-pass");

        // Generation 1 must never fetch devices or overwrite generation 2's device cache
        verify(api1, never()).getProductItems();
        verify(mqtt1, never()).connect(anyString(), anyString(), anyString());
        verify(mqtt1, atLeastOnce()).dispose();
        verify(auth1, atLeastOnce()).dispose();
        verify(mqtt2, timeout(3000)).connect("iot.kress.example.com", "user-2", "new-token");

        List<ProductItemStatus> cached = handler.getCachedDevices();
        assertEquals(1, cached.size());
        assertEquals("NEW-SN", cached.get(0).serialNumber);

        handler.dispose();
    }
}

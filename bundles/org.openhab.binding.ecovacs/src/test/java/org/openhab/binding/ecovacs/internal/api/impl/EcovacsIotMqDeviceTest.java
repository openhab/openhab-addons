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
package org.openhab.binding.ecovacs.internal.api.impl;

import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.openhab.binding.ecovacs.internal.api.EcovacsDevice.EventListener;
import org.openhab.binding.ecovacs.internal.api.impl.EcovacsApiImpl.MqttSubscriptionHandle;
import org.openhab.binding.ecovacs.internal.api.impl.dto.response.portal.Device;
import org.openhab.binding.ecovacs.internal.api.model.DeviceType;

import com.google.gson.Gson;

/**
 * Exercises disposal while an Ecovacs MQTT subscription is being established.
 *
 * @author Stefan Höhn - Initial contribution
 */
@NonNullByDefault
class EcovacsIotMqDeviceTest {

    @ParameterizedTest
    @EnumSource(value = DeviceType.class, names = { "VACUUM", "MOWER" })
    void releasesSubscriptionThatCompletesAfterDisconnect(DeviceType type) throws Exception {
        Device device = mock(Device.class);
        when(device.getName()).thenReturn("test-device");
        EcovacsApiImpl api = mock(EcovacsApiImpl.class);
        var description = new DeviceDescription("Test", "test", null, type, ProtocolVersion.JSON_V2, true, Set.of());
        var mqttDevice = new EcovacsIotMqDevice(device, description, api, new Gson());
        EventListener disposedListener = mock(EventListener.class);
        EventListener currentListener = mock(EventListener.class);
        var disposedSubscription = mock(MqttSubscriptionHandle.class);
        var currentSubscription = mock(MqttSubscriptionHandle.class);
        var subscribing = new CompletableFuture<MqttEventReceiver>();
        var brokerAcknowledgement = new CompletableFuture<MqttSubscriptionHandle>();
        var released = new CompletableFuture<Boolean>();

        when(api.subscribeForMqttEvents(eq(device), any())).thenAnswer(invocation -> {
            subscribing.complete(invocation.getArgument(1));
            return brokerAcknowledgement.get(10, TimeUnit.SECONDS);
        }).thenReturn(currentSubscription);
        doAnswer(invocation -> {
            released.complete(true);
            return null;
        }).when(disposedSubscription).unsubscribe();

        try (var scheduler = Executors.newSingleThreadScheduledExecutor()) {
            var connecting = scheduler.submit(() -> {
                mqttDevice.connect(disposedListener, scheduler);
                return null;
            });
            MqttEventReceiver oldReceiver = subscribing.get(10, TimeUnit.SECONDS);
            mqttDevice.disconnect(scheduler);

            oldReceiver.onEvent("onbattery", """
                    {"body":{"data":{"value":90}}}
                    """);
            oldReceiver.onEventStreamDisconnected(false, new IllegalStateException("Disconnected"));
            brokerAcknowledgement.complete(disposedSubscription);

            ExecutionException stopped = assertThrows(ExecutionException.class,
                    () -> connecting.get(10, TimeUnit.SECONDS));
            assertInstanceOf(CancellationException.class, stopped.getCause());
            released.get(10, TimeUnit.SECONDS);
            verifyNoInteractions(disposedListener);

            mqttDevice.connect(currentListener, scheduler);
            var activeReceiver = ArgumentCaptor.forClass(MqttEventReceiver.class);
            verify(api, times(2)).subscribeForMqttEvents(eq(device), activeReceiver.capture());
            activeReceiver.getValue().onEventStreamDisconnected(false, new IllegalStateException("Disconnected"));
            verify(currentListener).onEventStreamFailure(eq(mqttDevice), any(IllegalStateException.class));
            verify(currentSubscription, never()).unsubscribe();
            mqttDevice.disconnect(scheduler);
        }
        verify(currentSubscription).unsubscribe();
    }
}

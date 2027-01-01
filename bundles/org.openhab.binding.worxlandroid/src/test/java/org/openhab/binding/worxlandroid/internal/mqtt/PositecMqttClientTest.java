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
package org.openhab.binding.worxlandroid.internal.mqtt;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.nio.charset.StandardCharsets;
import java.time.ZoneOffset;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.paho.client.mqttv3.IMqttAsyncClient;
import org.eclipse.paho.client.mqttv3.IMqttDeliveryToken;
import org.eclipse.paho.client.mqttv3.IMqttToken;
import org.eclipse.paho.client.mqttv3.MqttCallbackExtended;
import org.eclipse.paho.client.mqttv3.MqttConnectOptions;
import org.eclipse.paho.client.mqttv3.MqttMessage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.openhab.binding.worxlandroid.internal.cloud.CloudType;

/**
 * Unit tests for {@link PositecMqttClient}.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
class PositecMqttClientTest {
    private IMqttAsyncClient mockPaho = mock(IMqttAsyncClient.class);
    private IMqttToken connectToken = mock(IMqttToken.class);
    private IMqttDeliveryToken publishToken = mock(IMqttDeliveryToken.class);
    private ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);
    private AtomicReference<MqttCallbackExtended> capturedCallback = new AtomicReference<>();

    @BeforeEach
    void setUp() throws Exception {
        doAnswer(inv -> {
            capturedCallback.set(inv.getArgument(0));
            return null;
        }).when(mockPaho).setCallback(any());
        when(mockPaho.connect(any(MqttConnectOptions.class))).thenReturn(connectToken);
        when(mockPaho.publish(anyString(), any(MqttMessage.class))).thenReturn(publishToken);
        when(mockPaho.isConnected()).thenReturn(true);
        when(mockPaho.disconnect(anyLong())).thenReturn(connectToken);
    }

    @Test
    void connectsWithWssUriAndUsernameOnlyCustomAuthorizer() throws Exception {
        AtomicReference<String> capturedUri = new AtomicReference<>("");
        PositecMqttClient client = new PositecMqttClient(CloudType.WORX, scheduler, new MqttEnvelopeCodec(),
                (uri, clientId) -> {
                    capturedUri.set(uri);
                    return mockPaho;
                });

        AtomicBoolean state = new AtomicBoolean(false);
        client.setConnectionStateListener(state::set);
        client.subscribe("WX/mower/out", msg -> {
        });

        client.connect("iot.eu-west-1.amazonaws.com", "999", "aaa.bbb.ccc");

        assertEquals("wss://iot.eu-west-1.amazonaws.com:443/mqtt", capturedUri.get());
        assertTrue(client.isConnected());
        assertTrue(state.get());

        ArgumentCaptor<MqttConnectOptions> optsCaptor = ArgumentCaptor.forClass(MqttConnectOptions.class);
        verify(mockPaho).connect(optsCaptor.capture());
        MqttConnectOptions opts = optsCaptor.getValue();
        assertEquals("bot?jwt=aaa.bbb&x-amz-customauthorizer-name=''&x-amz-customauthorizer-signature=ccc",
                opts.getUserName());
        assertNull(opts.getPassword());
        assertFalse(opts.isCleanSession());
        assertEquals(30, opts.getKeepAliveInterval());
        verify(mockPaho).subscribe("WX/mower/out", PositecMqttClient.QOS);

        client.dispose();
    }

    @Test
    void publishAndAwaitMatchesIncomingResponseId() throws Exception {
        PositecMqttClient client = new PositecMqttClient(CloudType.WORX, scheduler, new MqttEnvelopeCodec(),
                (uri, clientId) -> mockPaho);

        AtomicReference<String> receivedPayload = new AtomicReference<>("");
        client.subscribe("WX/mower/out", receivedPayload::set);
        client.connect("iot.example.com", "1", "a.b.c");

        doAnswer(inv -> {
            // Simulate mower echoing matching id=1024
            MqttCallbackExtended cb = capturedCallback.get();
            cb.messageArrived("WX/mower/out", new MqttMessage(
                    "{\"cfg\":{\"id\":1024,\"sn\":\"SN1\"},\"dat\":{\"ls\":7}}".getBytes(StandardCharsets.UTF_8)));
            return publishToken;
        }).when(mockPaho).publish(eq("WX/mower/in"), any(MqttMessage.class));

        boolean matched = client.publishAndAwait("WX/mower/in", 0, "SN1", "uuid-1", ZoneOffset.UTC, "{\"cmd\":1}",
                false, 5);
        assertTrue(matched);
        assertTrue(receivedPayload.get().contains("\"ls\":7"));

        // Immediate duplicate within 2s is deduplicated
        boolean second = client.publishAndAwait("WX/mower/in", 0, "SN1", "uuid-1", ZoneOffset.UTC, "{\"cmd\":1}", false,
                5);
        assertFalse(second);

        client.dispose();
    }

    @Test
    void staleGenerationDisconnectIsIgnoredAfterTokenRotation() throws Exception {
        IMqttAsyncClient firstClient = mock(IMqttAsyncClient.class);
        IMqttAsyncClient secondClient = mock(IMqttAsyncClient.class);
        AtomicReference<MqttCallbackExtended> firstCb = new AtomicReference<>();

        doAnswer(inv -> {
            firstCb.set(inv.getArgument(0));
            return null;
        }).when(firstClient).setCallback(any());
        when(firstClient.connect(any(MqttConnectOptions.class))).thenReturn(connectToken);
        when(firstClient.isConnected()).thenReturn(true);
        when(firstClient.disconnect(anyLong())).thenReturn(connectToken);

        when(secondClient.connect(any(MqttConnectOptions.class))).thenReturn(connectToken);
        when(secondClient.isConnected()).thenReturn(true);
        when(secondClient.disconnect(anyLong())).thenReturn(connectToken);

        int[] count = { 0 };
        PositecMqttClient client = new PositecMqttClient(CloudType.WORX, scheduler, new MqttEnvelopeCodec(),
                (uri, clientId) -> count[0]++ == 0 ? firstClient : secondClient);

        client.connect("iot.example.com", "1", "a.b.c");
        client.updateToken("d.e.f");
        assertTrue(client.isConnected());

        // Stale disconnect from first client must NOT mark current connection disconnected
        firstCb.get().connectionLost(new RuntimeException("old socket closed"));
        assertTrue(client.isConnected());

        client.dispose();
    }
}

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
package org.openhab.binding.net.internal;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.notNullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.openhab.binding.net.internal.NetBindingConstants.*;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.net.internal.handler.UdpServerHandler;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.thing.binding.builder.BridgeBuilder;

/**
 * Integration tests for {@link UdpServerHandler} using a real loopback UDP socket.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
class UdpServerHandlerTest {

    @Test
    void receivesUdpDatagramAndDispatchesHexPayload() throws Exception {
        ThingUID bridgeUID = new ThingUID(THING_TYPE_UDP_SERVER, "testudp");
        Bridge bridge = BridgeBuilder.create(THING_TYPE_UDP_SERVER, bridgeUID).withConfiguration(
                new Configuration(Map.of("port", 0, "bindAddress", "127.0.0.1", "encoding", "BINARY"))).build();

        ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        when(callback.isChannelLinked(any())).thenReturn(true);

        UdpServerHandler handler = new UdpServerHandler(bridge);
        handler.setCallback(callback);

        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<ReceivedFrame> received = new AtomicReference<>();
        handler.registerDataListener((uid, frame) -> {
            received.set(frame);
            latch.countDown();
        });

        try {
            handler.initialize();
            verify(callback, timeout(5000)).statusUpdated(eq(bridge),
                    eq(new ThingStatusInfo(ThingStatus.ONLINE, org.openhab.core.thing.ThingStatusDetail.NONE, null)));

            int port = handler.getBoundPort();
            byte[] payload = new byte[] { 0x0A, (byte) 0xBC, 0x12 };
            try (DatagramSocket sender = new DatagramSocket()) {
                DatagramPacket packet = new DatagramPacket(payload, payload.length, InetAddress.getByName("127.0.0.1"),
                        port);
                sender.send(packet);
            }

            assertThat(latch.await(5, TimeUnit.SECONDS), is(true));
            ReceivedFrame frame = received.get();
            assertThat(frame, is(notNullValue()));
            assertThat(frame.payload(), is("0ABC12"));
            assertThat(frame.sourceAddress(), is("127.0.0.1"));
            assertThat(frame.protocol(), is(PROTOCOL_UDP));

            verify(callback).channelTriggered(eq(bridge), eq(new ChannelUID(bridgeUID, CHANNEL_DATA_RECEIVED)),
                    eq("0ABC12"));
        } finally {
            handler.dispose();
        }
    }
}

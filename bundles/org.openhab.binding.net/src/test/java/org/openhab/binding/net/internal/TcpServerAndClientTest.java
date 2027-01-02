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
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.openhab.binding.net.internal.NetBindingConstants.*;

import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.net.internal.handler.TcpClientHandler;
import org.openhab.binding.net.internal.handler.TcpServerHandler;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.thing.binding.builder.BridgeBuilder;

/**
 * Loopback integration tests for {@link TcpServerHandler} and {@link TcpClientHandler}.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
class TcpServerAndClientTest {

    @Test
    void tcpServerReceivesDelimiterFramedMessages() throws Exception {
        ThingUID bridgeUID = new ThingUID(THING_TYPE_TCP_SERVER, "testtcpserver");
        Bridge bridge = BridgeBuilder.create(THING_TYPE_TCP_SERVER, bridgeUID)
                .withConfiguration(new Configuration(Map.of("port", 0, "bindAddress", "127.0.0.1", "encoding", "UTF-8",
                        "framing", "DELIMITER", "frameDelimiter", "\\n")))
                .build();

        ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        TcpServerHandler handler = new TcpServerHandler(bridge);
        handler.setCallback(callback);

        CountDownLatch latch = new CountDownLatch(2);
        List<String> payloads = new CopyOnWriteArrayList<>();
        handler.registerDataListener((uid, frame) -> {
            payloads.add(frame.payload());
            latch.countDown();
        });

        try {
            handler.initialize();
            verify(callback, timeout(5000)).statusUpdated(eq(bridge),
                    eq(new ThingStatusInfo(ThingStatus.ONLINE, ThingStatusDetail.NONE, null)));
            int port = handler.getBoundPort();

            try (Socket client = new Socket("127.0.0.1", port); OutputStream out = client.getOutputStream()) {
                out.write("frame1\nframe2\n".getBytes(StandardCharsets.UTF_8));
                out.flush();
            }

            assertThat(latch.await(5, TimeUnit.SECONDS), is(true));
            assertThat(payloads, hasSize(2));
            assertThat(payloads.get(0), is("frame1"));
            assertThat(payloads.get(1), is("frame2"));
        } finally {
            handler.dispose();
        }
    }

    @Test
    void tcpClientConnectsAndReceivesFixedLengthHexFrames() throws Exception {
        try (ServerSocket serverSocket = new ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))) {
            int port = serverSocket.getLocalPort();

            Thread serverThread = new Thread(() -> {
                try (Socket client = serverSocket.accept(); OutputStream out = client.getOutputStream()) {
                    out.write(new byte[] { 0x01, 0x02, 0x03, 0x04, 0x05, 0x06 });
                    out.flush();
                } catch (Exception ignored) {
                }
            });
            serverThread.setDaemon(true);
            serverThread.start();

            ThingUID bridgeUID = new ThingUID(THING_TYPE_TCP_CLIENT, "testtcpclient");
            Bridge bridge = BridgeBuilder.create(THING_TYPE_TCP_CLIENT, bridgeUID)
                    .withConfiguration(new Configuration(Map.of("host", "127.0.0.1", "port", port, "encoding", "BINARY",
                            "framing", "FIXED_LENGTH", "frameLength", 3, "reconnectInterval", 1)))
                    .build();

            TcpClientHandler handler = new TcpClientHandler(bridge);
            handler.setCallback(mock(ThingHandlerCallback.class));

            CountDownLatch latch = new CountDownLatch(2);
            List<String> payloads = new CopyOnWriteArrayList<>();
            handler.registerDataListener((uid, frame) -> {
                payloads.add(frame.payload());
                latch.countDown();
            });

            try {
                handler.initialize();
                assertThat(latch.await(5, TimeUnit.SECONDS), is(true));
                assertThat(payloads, hasSize(2));
                assertThat(payloads.get(0), is("010203"));
                assertThat(payloads.get(1), is("040506"));
            } finally {
                handler.dispose();
            }
        }
    }
}

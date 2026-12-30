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
package org.openhab.binding.broadlink.internal.socket;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.broadlink.internal.config.BroadlinkDeviceConfiguration;
import org.slf4j.LoggerFactory;

/**
 * Tests {@link RetryableSocket} against a local UDP echo server.
 *
 * @author Simmon Yau - Initial contribution
 */
@NonNullByDefault
public class RetryableSocketTest {

    @Test
    public void returnsFullLargeReplyWithoutTruncation() throws Exception {
        // A learnt IR code arrives in a 1272-byte datagram; the receive buffer must
        // not truncate it and the caller must receive exactly the bytes sent.
        byte[] reply = new byte[1272];
        for (int i = 0; i < reply.length; i++) {
            reply[i] = (byte) (i * 7 + 3);
        }

        try (DatagramSocket server = new DatagramSocket(0, InetAddress.getLoopbackAddress())) {
            AtomicBoolean serverDone = new AtomicBoolean(false);
            Thread serverThread = new Thread(() -> {
                try {
                    byte[] buffer = new byte[2048];
                    DatagramPacket request = new DatagramPacket(buffer, buffer.length);
                    server.receive(request);
                    server.send(new DatagramPacket(reply, reply.length, request.getAddress(), request.getPort()));
                    serverDone.set(true);
                } catch (Exception e) {
                    // Reported through serverDone / client assertion below.
                }
            });
            serverThread.setDaemon(true);
            serverThread.start();

            BroadlinkDeviceConfiguration config = new BroadlinkDeviceConfiguration();
            config.setIpAddress("127.0.0.1");
            config.setPort(server.getLocalPort());
            RetryableSocket socket = new RetryableSocket(config, LoggerFactory.getLogger(getClass()));

            byte[] result = socket.sendAndReceive(new byte[] { 0x01, 0x02, 0x03 }, "test");

            assertNotNull(result);
            assertEquals(reply.length, result.length);
            assertArrayEquals(reply, result);

            serverThread.join(TimeUnit.SECONDS.toMillis(5));
            assertEquals(true, serverDone.get());
        }
    }
}

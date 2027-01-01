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
package org.openhab.binding.jellyfin.internal.discovery;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.mockito.MockedConstruction;
import org.slf4j.LoggerFactory;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

/**
 * Tests discovery response error handling.
 *
 * @author Patrik Gfeller - Initial contribution
 */
@NonNullByDefault
class ServerDiscoveryTest {

    @Test
    void malformedResponseIsLoggedAndReceiveLoopStops() throws Exception {
        Logger logger = (Logger) LoggerFactory.getLogger(ServerDiscovery.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try (MockedConstruction<DatagramSocket> sockets = mockConstruction(DatagramSocket.class, (socket, context) -> {
            doAnswer(invocation -> {
                DatagramPacket packet = invocation.getArgument(0);
                byte[] malformed = "{\"Id\":".getBytes(StandardCharsets.UTF_8);
                packet.setData(malformed);
                return null;
            }).when(socket).receive(any(DatagramPacket.class));
        })) {
            ServerDiscovery discovery = new ServerDiscovery(7359, 1000, "who is JellyfinServer?");

            assertDoesNotThrow(() -> discovery.sendDiscoveryPacket(InetAddress.getLoopbackAddress()));

            DatagramSocket socket = sockets.constructed().getFirst();
            verify(socket).receive(any(DatagramPacket.class));
            verify(socket).close();
            assertTrue(appender.list.stream().anyMatch(event -> event.getLevel() == Level.WARN
                    && event.getFormattedMessage().startsWith("Error receiving discovery response:")));
        } finally {
            logger.detachAppender(appender);
            appender.stop();
        }
    }
}

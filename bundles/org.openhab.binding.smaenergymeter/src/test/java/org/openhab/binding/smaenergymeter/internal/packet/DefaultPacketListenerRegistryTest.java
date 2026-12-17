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
package org.openhab.binding.smaenergymeter.internal.packet;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.nio.ByteBuffer;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.openhab.binding.smaenergymeter.internal.packet.PacketListener.ReceivingTask;
import org.openhab.core.common.ThreadPoolManager;
import org.slf4j.LoggerFactory;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

/**
 * Tests for {@link DefaultPacketListenerRegistry}.
 *
 * @author Christian Schreiner - Initial contribution
 */
@NonNullByDefault
@Timeout(30)
public class DefaultPacketListenerRegistryTest {

    private final ch.qos.logback.classic.Logger poolLogger = // NOPMD UseSLF4J: needs the logback appender API
            (ch.qos.logback.classic.Logger) LoggerFactory.getLogger(ThreadPoolManager.class);
    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();
    private @Nullable Level previousLevel;

    @BeforeEach
    public void captureThreadPoolManagerLog() {
        previousLevel = poolLogger.getLevel();
        poolLogger.setLevel(Level.WARN);
        appender.start();
        poolLogger.addAppender(appender);
    }

    @AfterEach
    public void restoreThreadPoolManagerLog() {
        poolLogger.detachAppender(appender);
        poolLogger.setLevel(previousLevel);
        appender.stop();
    }

    @Test
    public void shutdownLeavesSharedThreadPoolAlone() throws Exception {
        new DefaultPacketListenerRegistry().shutdown();

        List<String> warnings = appender.list.stream().filter(event -> event.getLevel() == Level.WARN)
                .map(ILoggingEvent::getFormattedMessage).toList();
        assertEquals(List.of(), warnings);
    }

    @Test
    public void registryActivatedAfterShutdownStillReceivesTelegrams() throws Exception {
        new DefaultPacketListenerRegistry().shutdown();

        CompletableFuture<String> receivedSerialNumber = new CompletableFuture<>();
        PayloadHandler handler = meter -> receivedSerialNumber.complete(meter.getSerialNumber());
        try (DatagramSocket receiver = new DatagramSocket(0, InetAddress.getLoopbackAddress());
                DatagramSocket sender = new DatagramSocket()) {
            byte[] telegram = telegram(0x12345678);
            sender.send(new DatagramPacket(telegram, telegram.length, receiver.getLocalSocketAddress()));

            new DefaultPacketListenerRegistry().execute(new ReceivingTask(receiver, "loopback", List.of(handler)));

            assertEquals("305419896", receivedSerialNumber.get(20, TimeUnit.SECONDS));
        }
    }

    /**
     * Builds the smallest telegram the parser accepts: SMA header, energy meter protocol ID, serial number and no OBIS
     * records.
     */
    private static byte[] telegram(int serialNumber) {
        byte[] telegram = new byte[32];
        telegram[0] = 'S';
        telegram[1] = 'M';
        telegram[2] = 'A';
        telegram[16] = 0x60;
        telegram[17] = 0x69;
        ByteBuffer.wrap(telegram, 0x14, 4).putInt(serialNumber);
        return telegram;
    }
}

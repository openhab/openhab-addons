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
package org.openhab.binding.net.internal.transport;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.MulticastSocket;
import java.net.NetworkInterface;
import java.util.Arrays;
import java.util.function.BiConsumer;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.net.internal.config.UdpServerConfiguration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Pure-Java UDP receiver supporting unicast, broadcast, and multicast datagrams.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
public class UdpReceiver {

    private final Logger logger = LoggerFactory.getLogger(UdpReceiver.class);

    private final UdpServerConfiguration config;
    private final BiConsumer<byte[], @Nullable String> onDatagram;
    private final String threadName;

    private volatile boolean running;
    private @Nullable DatagramSocket socket;
    private @Nullable InetSocketAddress multicastGroupAddress;
    private @Nullable NetworkInterface multicastInterface;
    private @Nullable Thread receiverThread;

    public UdpReceiver(String threadName, UdpServerConfiguration config,
            BiConsumer<byte[], @Nullable String> onDatagram) {
        this.threadName = threadName;
        this.config = config;
        this.onDatagram = onDatagram;
    }

    public void start() throws IOException {
        if (config.bufferSize < 1 || config.bufferSize > 65507) {
            throw new IllegalArgumentException("bufferSize must be between 1 and 65507");
        }

        String bindAddr = config.bindAddress;
        InetSocketAddress bindSocketAddress = createBindAddress(bindAddr, config.port);
        String multicastGroup = config.multicastGroup;
        DatagramSocket boundSocket;

        if (multicastGroup != null && !multicastGroup.isBlank()) {
            MulticastSocket ms = new MulticastSocket(null);
            try {
                ms.setReuseAddress(true);
                ms.bind(new InetSocketAddress(config.port));

                InetAddress groupInet = InetAddress.getByName(multicastGroup.trim());
                InetSocketAddress groupAddr = new InetSocketAddress(groupInet, config.port);
                NetworkInterface netIf = null;
                if (bindAddr != null && !bindAddr.isBlank()) {
                    netIf = NetworkInterface.getByInetAddress(InetAddress.getByName(bindAddr.trim()));
                }
                ms.joinGroup(groupAddr, netIf);
                this.multicastGroupAddress = groupAddr;
                this.multicastInterface = netIf;
                boundSocket = ms;
            } catch (IOException | RuntimeException e) {
                ms.close();
                throw e;
            }
        } else {
            DatagramSocket ds = new DatagramSocket(null);
            try {
                ds.setReuseAddress(true);
                ds.bind(bindSocketAddress);
                boundSocket = ds;
            } catch (IOException | RuntimeException e) {
                ds.close();
                throw e;
            }
        }

        this.socket = boundSocket;
        this.running = true;

        Thread thread = new Thread(() -> receiveLoop(boundSocket), threadName);
        thread.setDaemon(true);
        this.receiverThread = thread;
        thread.start();
    }

    public int getLocalPort() {
        DatagramSocket s = this.socket;
        return s != null ? s.getLocalPort() : -1;
    }

    public void stop() {
        running = false;
        DatagramSocket s = this.socket;
        this.socket = null;
        if (s != null) {
            InetSocketAddress groupAddr = this.multicastGroupAddress;
            NetworkInterface netIf = this.multicastInterface;
            this.multicastGroupAddress = null;
            this.multicastInterface = null;
            if (s instanceof MulticastSocket ms && groupAddr != null) {
                try {
                    ms.leaveGroup(groupAddr, netIf);
                } catch (IOException e) {
                    logger.debug("Error leaving multicast group {}: {}", groupAddr, e.getMessage());
                }
            }
            s.close();
        }
        Thread thread = this.receiverThread;
        this.receiverThread = null;
        if (thread != null && !thread.equals(Thread.currentThread())) {
            try {
                thread.join(2000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private void receiveLoop(DatagramSocket boundSocket) {
        byte[] buffer = new byte[config.bufferSize];
        while (running && !boundSocket.isClosed()) {
            DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
            try {
                boundSocket.receive(packet);
                byte[] payload = Arrays.copyOf(packet.getData(), packet.getLength());
                InetAddress sender = packet.getAddress();
                String senderAddress = sender != null ? sender.getHostAddress() : null;
                onDatagram.accept(payload, senderAddress);
            } catch (IOException e) {
                if (running) {
                    logger.debug("UDP receive error on port {}: {}", boundSocket.getLocalPort(), e.getMessage());
                }
            }
        }
    }

    private static InetSocketAddress createBindAddress(@Nullable String bindAddress, int port) throws IOException {
        if (bindAddress != null && !bindAddress.isBlank()) {
            return new InetSocketAddress(InetAddress.getByName(bindAddress.trim()), port);
        }
        return new InetSocketAddress(port);
    }
}

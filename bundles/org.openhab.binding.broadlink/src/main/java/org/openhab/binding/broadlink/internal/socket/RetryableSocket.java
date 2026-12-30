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

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketTimeoutException;
import java.util.Arrays;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.broadlink.internal.config.BroadlinkDeviceConfiguration;
import org.slf4j.Logger;

/**
 * @author John Marshall - Initial contribution
 * @author Simmon Yau - Use a fresh socket per request with a 2 KiB receive buffer
 */
@NonNullByDefault
public class RetryableSocket {
    private final BroadlinkDeviceConfiguration thingConfig;
    private final Logger logger;

    // Learnt IR codes can be large: a 1204-byte code arrives in a 1272-byte
    // datagram. A 1024-byte buffer silently truncated such replies.
    private static final int RECEIVE_BUFFER_SIZE = 2048;

    public RetryableSocket(BroadlinkDeviceConfiguration thingConfig, Logger logger) {
        this.thingConfig = thingConfig;
        this.logger = logger;
    }

    /**
     * Send a packet to the device, and expect a response.
     * We'll try again if we fail to get any response.
     */
    public byte @Nullable [] sendAndReceive(byte message[], String purpose) {
        byte[] firstAttempt = sendAndReceiveOneTime(message, purpose);

        if (firstAttempt != null) {
            return firstAttempt;
        } else {
            return sendAndReceiveOneTime(message, purpose);
        }
    }

    private byte @Nullable [] sendAndReceiveOneTime(byte message[], String purpose) {
        // Use a fresh socket for each attempt. Broadlink replies are not
        // correlated with requests, so a socket shared between callers (e.g.
        // status polling and a learning command running concurrently) could
        // deliver one caller's reply to the other, and a reply to an
        // abandoned attempt would otherwise be read by the next caller.
        try (DatagramSocket socket = new DatagramSocket()) {
            socket.setBroadcast(true);
            socket.setReuseAddress(true);
            socket.setSoTimeout(5000);
            InetAddress host = InetAddress.getByName(thingConfig.getIpAddress());
            int port = thingConfig.getPort();
            socket.send(new DatagramPacket(message, message.length, new InetSocketAddress(host, port)));

            byte response[] = new byte[RECEIVE_BUFFER_SIZE];
            DatagramPacket receivePacket = new DatagramPacket(response, response.length);
            try {
                socket.receive(receivePacket);
            } catch (SocketTimeoutException ste) {
                logger.debug("No further {} response received for device", purpose);
                return null;
            }
            // Return only the bytes actually received, not the whole buffer.
            return Arrays.copyOfRange(response, receivePacket.getOffset(),
                    receivePacket.getOffset() + receivePacket.getLength());
        } catch (IOException e) {
            logger.warn("IO error during UDP command {}: {}", purpose, e.getMessage());
            return null;
        }
    }

    public void close() {
        // Sockets are created per request and closed when the request completes,
        // so there is nothing persistent to release.
    }
}

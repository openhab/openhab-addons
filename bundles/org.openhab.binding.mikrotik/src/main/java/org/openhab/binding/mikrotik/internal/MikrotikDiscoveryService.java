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
package org.openhab.binding.mikrotik.internal;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.core.config.discovery.AbstractDiscoveryService;
import org.openhab.core.config.discovery.DiscoveryResult;
import org.openhab.core.config.discovery.DiscoveryResultBuilder;
import org.openhab.core.config.discovery.DiscoveryService;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.util.UIDUtils;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Deactivate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The {@link MikrotikDiscoveryService} class Detects Bridge things when a scan is done via the inbox.
 *
 * @author Matthew Skinner - Initial contribution
 */
@NonNullByDefault
@Component(service = DiscoveryService.class, immediate = true, configurationPid = "binding.mikrotik")
public class MikrotikDiscoveryService extends AbstractDiscoveryService {
    private final Logger logger = LoggerFactory.getLogger(MikrotikDiscoveryService.class);
    private static final int MNDP_PORT = 5678;
    private static final int TIMEOUT_MS = 3500;
    private @Nullable ScheduledFuture<?> listenerJob;
    private @Nullable DatagramSocket rxSocket;

    public MikrotikDiscoveryService() {
        super(Set.of(MikrotikBindingConstants.THING_TYPE_ROUTEROS), 6);
    }

    @Override
    protected synchronized void startScan() {
        logger.debug("Starting MNDP discovery scan for MikroTik routers");
        stopAndCleanScan();
        Instant scanStartTime = Instant.now();
        listenerJob = scheduler.schedule(() -> listenForMndpPackets(scanStartTime), 0, TimeUnit.SECONDS);
    }

    private void listenForMndpPackets(Instant scanStartTime) {
        boolean scanCompleted = false;
        DatagramSocket localSocket = null;
        try {
            localSocket = new DatagramSocket(MNDP_PORT);
            synchronized (this) {
                if (Thread.currentThread().isInterrupted()) {
                    localSocket.close();
                    return;
                }
                this.rxSocket = localSocket;
            }
            localSocket.setBroadcast(true);
            localSocket.setSoTimeout(TIMEOUT_MS);

            // Broadcast the MNDP packet after the listening socket is bound
            byte[] requestBytes = new byte[] { 0x00, 0x00, 0x00, 0x00, 0x00, 0x06, 0x00, 0x00 };
            DatagramPacket pingPacket = new DatagramPacket(requestBytes, requestBytes.length,
                    InetAddress.getByName("255.255.255.255"), MNDP_PORT);
            localSocket.send(pingPacket);

            byte[] receiveBuffer = new byte[2048];
            while (!localSocket.isClosed() && !Thread.currentThread().isInterrupted()) {
                DatagramPacket responsePacket = new DatagramPacket(receiveBuffer, receiveBuffer.length);
                try {
                    localSocket.receive(responsePacket);
                    parseMndpPacket(responsePacket.getAddress(), responsePacket.getData());
                } catch (IOException e) {
                    logger.debug("MNDP discovery scan completed or socket closed.");
                    scanCompleted = !Thread.currentThread().isInterrupted();
                    break;
                }
            }
        } catch (IOException e) {
            logger.warn("MNDP Port 5678 access or I/O issue. Ensure another process isn't holding the port: {}",
                    e.getMessage());
        } finally {
            if (localSocket != null && !localSocket.isClosed()) {
                localSocket.close();
            }
            synchronized (this) {
                if (Objects.equals(this.rxSocket, localSocket)) {
                    this.rxSocket = null;
                    this.listenerJob = null;
                }
            }
            if (scanCompleted) {
                removeOlderResults(scanStartTime);
            }
        }
    }

    @Override
    protected void stopScan() {
        stopAndCleanScan();
        super.stopScan();
    }

    @Override
    @Deactivate
    protected void deactivate() {
        stopAndCleanScan();
        super.deactivate();
    }

    private synchronized void stopAndCleanScan() {
        DatagramSocket localSocket = rxSocket;
        if (localSocket != null) {
            localSocket.close();
            rxSocket = null;
        }
        ScheduledFuture<?> localListenerJob = listenerJob;
        if (localListenerJob != null) {
            localListenerJob.cancel(true);
            listenerJob = null;
        }
    }

    private @Nullable String extractID(byte[] data) {
        int length = data.length;
        ByteBuffer buf = ByteBuffer.wrap(data, 0, length);
        if (buf.remaining() > 4) {
            buf.position(4);
        }
        while (buf.remaining() >= 4) {
            int type = Short.toUnsignedInt(buf.getShort());
            int len = Short.toUnsignedInt(buf.getShort());
            if (len > buf.remaining()) {
                break;
            }
            if (type == 0x0005) {
                return new String(data, buf.position(), len, StandardCharsets.UTF_8);
            }
            buf.position(buf.position() + len);
        }
        return null;
    }

    private void parseMndpPacket(InetAddress routerOsIp, byte[] data) {
        String ipString = routerOsIp.getHostAddress();
        String id = extractID(data);
        if (id == null) {
            return; // Ignores 4-byte self-probes and non-MNDP packets
        }
        logger.debug("Discovered MikroTik {} successfully at: {}", id, ipString);
        String cleanedIP = UIDUtils.encode(ipString);
        ThingUID thingUID = new ThingUID(MikrotikBindingConstants.THING_TYPE_ROUTEROS, cleanedIP);
        Map<String, Object> properties = Map.of(MikrotikBindingConstants.CONFIG_HOSTNAME, ipString);
        DiscoveryResult discoveryResult = DiscoveryResultBuilder.create(thingUID)
                .withLabel("MikroTik " + id + "@" + ipString).withProperties(properties)
                .withRepresentationProperty(MikrotikBindingConstants.CONFIG_HOSTNAME).build();
        thingDiscovered(discoveryResult);
    }
}

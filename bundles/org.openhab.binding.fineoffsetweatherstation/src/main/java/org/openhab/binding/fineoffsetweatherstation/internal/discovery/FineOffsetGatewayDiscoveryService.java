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
package org.openhab.binding.fineoffsetweatherstation.internal.discovery;

import static org.openhab.binding.fineoffsetweatherstation.internal.FineOffsetWeatherStationBindingConstants.THING_TYPE_GATEWAY;
import static org.openhab.binding.fineoffsetweatherstation.internal.FineOffsetWeatherStationBindingConstants.THING_TYPE_SENSOR;
import static org.openhab.binding.fineoffsetweatherstation.internal.Utils.toUInt16;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketException;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.HttpClient;
import org.openhab.binding.fineoffsetweatherstation.internal.FineOffsetGatewayConfiguration;
import org.openhab.binding.fineoffsetweatherstation.internal.FineOffsetSensorConfiguration;
import org.openhab.binding.fineoffsetweatherstation.internal.FineOffsetWeatherStationBindingConstants;
import org.openhab.binding.fineoffsetweatherstation.internal.Utils;
import org.openhab.binding.fineoffsetweatherstation.internal.domain.Command;
import org.openhab.binding.fineoffsetweatherstation.internal.domain.Protocol;
import org.openhab.binding.fineoffsetweatherstation.internal.domain.response.MeasuredValue;
import org.openhab.binding.fineoffsetweatherstation.internal.domain.response.SensorDevice;
import org.openhab.binding.fineoffsetweatherstation.internal.service.EcowittHttpGatewayQueryService;
import org.openhab.binding.fineoffsetweatherstation.internal.service.GatewayQueryService;
import org.openhab.core.common.ThreadPoolManager;
import org.openhab.core.config.discovery.AbstractDiscoveryService;
import org.openhab.core.config.discovery.DiscoveryResult;
import org.openhab.core.config.discovery.DiscoveryResultBuilder;
import org.openhab.core.config.discovery.DiscoveryService;
import org.openhab.core.i18n.LocaleProvider;
import org.openhab.core.i18n.TranslationProvider;
import org.openhab.core.io.net.http.HttpClientFactory;
import org.openhab.core.net.NetUtil;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingUID;
import org.osgi.framework.Bundle;
import org.osgi.framework.FrameworkUtil;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Reference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * @author Andreas Berger - Initial contribution
 * @author Christopher Smith - Validate broadcast responses, cache protocol probes
 */
@NonNullByDefault
@Component(service = { DiscoveryService.class, FineOffsetGatewayDiscoveryService.class }, immediate = true)
public class FineOffsetGatewayDiscoveryService extends AbstractDiscoveryService {
    private static final int DISCOVERY_PORT = 46000;
    private static final int PROBE_TIMEOUT_SECONDS = 5;
    private static final long FAILED_PROBE_RETRY_NANOS = TimeUnit.HOURS.toNanos(1);
    private static final int BUFFER_LENGTH = 255;
    /** offset of the name length in a broadcast response; the name itself follows */
    private static final int NAME_LENGTH_OFFSET = 17;

    private final Logger logger = LoggerFactory.getLogger(FineOffsetGatewayDiscoveryService.class);

    private static final long REFRESH_INTERVAL = 600;
    /** a gateway that did not answer three background scans in a row is considered gone */
    private static final long RESULT_TTL = 3 * REFRESH_INTERVAL;
    private static final int DISCOVERY_TIME = 10;
    private final TranslationProvider translationProvider;
    private final LocaleProvider localeProvider;
    private final @Nullable Bundle bundle;
    private @Nullable DatagramSocket clientSocket;
    private @Nullable Thread socketReceiveThread;
    private @Nullable ScheduledFuture<?> discoveryJob;

    private final HttpClient httpClient;
    private volatile boolean deactivated;
    /**
     * The protocol found for a gateway, by its MAC, IP and port. Gateways answer every broadcast (and each scan sends
     * two), so without this every response would probe the gateway again over HTTP and TCP.
     */
    private final Map<String, Protocol> probedProtocols = new ConcurrentHashMap<>();
    /**
     * When a probe found no protocol, by the same key. Probing again right away would compete with a handler that is
     * already polling the gateway (some accept a single TCP client only), so a failed probe is only repeated after
     * {@link #FAILED_PROBE_RETRY_NANOS}.
     */
    private final Map<String, Long> failedProbes = new ConcurrentHashMap<>();
    private final Set<String> probesInProgress = ConcurrentHashMap.newKeySet();
    /** The sensors last reported per gateway, so those no longer paired can be withdrawn from the inbox. */
    private final Map<ThingUID, Set<ThingUID>> reportedSensors = new ConcurrentHashMap<>();
    /**
     * The protocol probes block on network requests; they run on the binding's own pool rather than on the discovery
     * scheduler shared by all bindings.
     */
    private final ExecutorService probeExecutor = ThreadPoolManager
            .getPool(FineOffsetWeatherStationBindingConstants.BINDING_ID + "-discovery");

    @Activate
    public FineOffsetGatewayDiscoveryService(@Reference TranslationProvider translationProvider,
            @Reference LocaleProvider localeProvider, @Reference HttpClientFactory httpClientFactory)
            throws IllegalArgumentException {
        super(Set.of(THING_TYPE_GATEWAY, THING_TYPE_SENSOR), DISCOVERY_TIME, true);
        this.translationProvider = translationProvider;
        this.localeProvider = localeProvider;
        this.httpClient = httpClientFactory.getCommonHttpClient();
        this.bundle = FrameworkUtil.getBundle(FineOffsetGatewayDiscoveryService.class);
    }

    @Override
    protected void startBackgroundDiscovery() {
        final @Nullable ScheduledFuture<?> discoveryJob = this.discoveryJob;
        if (discoveryJob == null || discoveryJob.isCancelled()) {
            this.discoveryJob = scheduler.scheduleWithFixedDelay(this::discover, 0, REFRESH_INTERVAL, TimeUnit.SECONDS);
        }
    }

    @Override
    protected void stopBackgroundDiscovery() {
        final @Nullable ScheduledFuture<?> discoveryJob = this.discoveryJob;
        if (discoveryJob != null) {
            discoveryJob.cancel(true);
            this.discoveryJob = null;
        }
    }

    @Override
    public void deactivate() {
        // probes still queued or running must not report gateways through a deactivated service
        deactivated = true;
        stopReceiverThread();
        final DatagramSocket clientSocket = this.clientSocket;
        if (clientSocket != null) {
            clientSocket.close();
        }
        this.clientSocket = null;
        super.deactivate();
    }

    @Override
    protected void startScan() {
        final DatagramSocket clientSocket = getSocket();
        if (clientSocket != null) {
            logger.debug("Discovery using socket on port {}", clientSocket.getLocalPort());
            discover();
        } else {
            logger.debug("Discovery not started. Client DatagramSocket null");
        }
    }

    private void discover() {
        startReceiverThread();
        NetUtil.getAllBroadcastAddresses().forEach(broadcastAddress -> {
            sendBroadcastPacket(broadcastAddress, Command.CMD_BROADCAST.getPayloadAlternative());
            scheduler.schedule(() -> sendBroadcastPacket(broadcastAddress, Command.CMD_BROADCAST.getPayload()), 5,
                    TimeUnit.SECONDS);
        });
    }

    /**
     * Reports the sensors currently paired with a gateway and withdraws the results of sensors that no longer are.
     *
     * @param ttlSeconds how long a result stays in the inbox without being reported again; this also removes results
     *            of sensors unpaired while openHAB was not running, which the withdrawal cannot know about
     */
    public void addSensors(ThingUID bridgeUID, Collection<SensorDevice> sensorDevices, long ttlSeconds) {
        Set<ThingUID> reported = new HashSet<>();
        for (SensorDevice sensorDevice : sensorDevices) {
            ThingUID uid = new ThingUID(FineOffsetWeatherStationBindingConstants.THING_TYPE_SENSOR, bridgeUID,
                    sensorDevice.getSensorGatewayBinding().name());
            reported.add(uid);

            String model = sensorDevice.getSensorGatewayBinding().getSensor().name();
            String prefix = "thing.sensor." + model;
            @Nullable
            String name = translationProvider.getText(bundle, prefix + ".label", model, localeProvider.getLocale());
            DiscoveryResultBuilder builder = DiscoveryResultBuilder.create(uid).withBridge(bridgeUID)
                    .withProperty(FineOffsetSensorConfiguration.SENSOR, sensorDevice.getSensorGatewayBinding().name())
                    .withProperty(Thing.PROPERTY_MODEL_ID, model)
                    .withRepresentationProperty(FineOffsetSensorConfiguration.SENSOR);

            @Nullable
            Integer channel = sensorDevice.getSensorGatewayBinding().getChannel();
            if (channel != null) {
                builder.withProperty("channel", channel);
                name += " " + translationProvider.getText(bundle, "channel", "channel", localeProvider.getLocale())
                        + " " + channel;
            }
            String userName = sensorDevice.getName();
            if (userName != null && !userName.isBlank()) {
                // the name the user gave the sensor on the gateway, e.g. "Planter (Soil Moisture Sensor channel 1)"
                name = userName + " (" + name + ")";
            }
            builder.withLabel(name).withTTL(ttlSeconds);

            DiscoveryResult result = builder.build();
            thingDiscovered(result);
        }
        // Withdraw explicitly only what is no longer reported. A timestamp-based removeOlderResults() would race the
        // asynchronous delivery of the results above and remove still-paired sensors from the inbox.
        Set<ThingUID> previous = reportedSensors.put(bridgeUID, reported);
        if (previous != null) {
            for (ThingUID uid : previous) {
                if (!reported.contains(uid)) {
                    thingRemoved(uid);
                }
            }
        }
    }

    /** A gateway's answer to CMD_BROADCAST. */
    record BroadcastReply(String ip, int port, byte[] mac, String name) {
    }

    /**
     * Parses a reply to CMD_BROADCAST: {@code 0xff 0xff 0x12 <size (2 bytes)> <MAC (6)> <IP (4)> <port (2)>
     * <name length (1)> <name> <checksum>}.
     *
     * @return the reply, or {@code null} if the message is no (complete) reply
     */
    static @Nullable BroadcastReply parseBroadcastReply(byte[] message) {
        if (!Command.CMD_BROADCAST.isHeaderValid(message) || message.length <= NAME_LENGTH_OFFSET) {
            return null;
        }
        String ip;
        try {
            ip = InetAddress.getByAddress(Arrays.copyOfRange(message, 11, 15)).getHostAddress();
        } catch (UnknownHostException e) {
            return null;
        }
        byte[] mac = Arrays.copyOfRange(message, 5, 5 + 6);
        int port = toUInt16(message, 15);
        int length = Math.min(Utils.toUInt8(message[NAME_LENGTH_OFFSET]), message.length - NAME_LENGTH_OFFSET - 1);
        String name = new String(message, NAME_LENGTH_OFFSET + 1, length, StandardCharsets.UTF_8);
        return new BroadcastReply(ip, port, mac, name);
    }

    private void discovered(String ip, int port, byte[] macAddr, String name) {
        if (deactivated) {
            return;
        }
        String id = String.valueOf(Utils.toUInt64(macAddr, 0));

        Map<String, Object> properties = new HashMap<>();
        properties.put(Thing.PROPERTY_MAC_ADDRESS, Utils.toHexString(macAddr, macAddr.length, ":"));
        properties.put(FineOffsetGatewayConfiguration.IP, ip);
        properties.put(FineOffsetGatewayConfiguration.PORT, port);
        String probeKey = properties.get(Thing.PROPERTY_MAC_ADDRESS) + "|" + ip + "|" + port;
        Protocol protocol = probedProtocols.get(probeKey);
        Long failedAt = failedProbes.get(probeKey);
        boolean recentlyFailed = failedAt != null && System.nanoTime() - failedAt < FAILED_PROBE_RETRY_NANOS;
        if (protocol == null && !recentlyFailed) {
            if (!probesInProgress.add(probeKey)) {
                // a probe triggered by an earlier response is still running and will report the gateway
                return;
            }
            try {
                FineOffsetGatewayConfiguration config = new FineOffsetGatewayConfiguration();
                config.ip = ip;
                config.port = port;
                // a probe only needs to tell whether the protocol answers at all
                config.timeout = PROBE_TIMEOUT_SECONDS;
                protocol = determineProtocol(config);
                if (protocol != null) {
                    probedProtocols.put(probeKey, protocol);
                    failedProbes.remove(probeKey);
                } else {
                    failedProbes.put(probeKey, System.nanoTime());
                }
            } finally {
                probesInProgress.remove(probeKey);
            }
        }
        if (protocol != null) {
            properties.put(FineOffsetGatewayConfiguration.PROTOCOL, protocol.name());
        }

        ThingUID uid = new ThingUID(THING_TYPE_GATEWAY, id);
        DiscoveryResult result = DiscoveryResultBuilder.create(uid).withProperties(properties).withTTL(RESULT_TTL)
                .withRepresentationProperty(Thing.PROPERTY_MAC_ADDRESS)
                .withLabel(translationProvider.getText(bundle, "thing.gateway.label", name, localeProvider.getLocale()))
                .build();
        if (deactivated) {
            // the probes above can take a while
            return;
        }
        thingDiscovered(result);
        logger.debug("Thing discovered '{}'", result);
    }

    @Nullable
    private Protocol determineProtocol(FineOffsetGatewayConfiguration config) {
        // prefer the Ecowitt HTTP API when the gateway supports it
        try (GatewayQueryService gatewayQueryService = Protocol.HTTP_ECOWITT.getGatewayQueryService(config, null,
                httpClient)) {
            if (gatewayQueryService instanceof EcowittHttpGatewayQueryService httpService
                    && httpService.isEcowittGateway()) {
                logger.trace("gateway supports the Ecowitt HTTP API");
                return Protocol.HTTP_ECOWITT;
            }
        } catch (IOException e) {
            logger.debug("error probing the Ecowitt HTTP API on {}: {}", config.ip, e.getMessage());
        }
        // fall back to the TCP binary protocols
        for (Protocol protocol : Protocol.values()) {
            if (protocol == Protocol.HTTP_ECOWITT) {
                continue;
            }
            try (GatewayQueryService gatewayQueryService = protocol.getGatewayQueryService(config, null, httpClient)) {
                Collection<MeasuredValue> result = gatewayQueryService.getMeasuredValues();
                logger.trace("found {} measured values via protocol {}", result == null ? 0 : result.size(), protocol);
                if (result != null && !result.isEmpty()) {
                    return protocol;
                }
            } catch (IOException e) {
                logger.debug("error probing protocol {} on {}: {}", protocol, config.ip, e.getMessage());
            }
        }
        return null;
    }

    synchronized @Nullable DatagramSocket getSocket() {
        DatagramSocket clientSocket = this.clientSocket;
        if (clientSocket != null && clientSocket.isBound()) {
            return clientSocket;
        }
        try {
            logger.debug("Getting new socket for discovery");
            clientSocket = new DatagramSocket();
            clientSocket.setReuseAddress(true);
            clientSocket.setBroadcast(true);
            this.clientSocket = clientSocket;
            return clientSocket;
        } catch (SocketException | SecurityException e) {
            logger.debug("Error getting socket for discovery: {}", e.getMessage());
        }
        return null;
    }

    private void closeSocket() {
        final @Nullable DatagramSocket clientSocket = this.clientSocket;
        if (clientSocket != null) {
            clientSocket.close();
        } else {
            return;
        }
        this.clientSocket = null;
    }

    private void sendBroadcastPacket(String broadcastAddress, byte[] requestMessage) {
        if (deactivated) {
            // a broadcast scheduled before deactivation must not open a new socket
            return;
        }
        final @Nullable DatagramSocket socket = getSocket();
        if (socket != null) {
            InetSocketAddress addr = new InetSocketAddress(broadcastAddress, DISCOVERY_PORT);
            DatagramPacket datagramPacket = new DatagramPacket(requestMessage, requestMessage.length, addr);
            logger.trace("sendBroadcastPacket: send request: {}",
                    Utils.toHexString(requestMessage, requestMessage.length, ""));
            try {
                socket.send(datagramPacket);
            } catch (IOException e) {
                logger.trace("Discovery on {} error: {}", broadcastAddress, e.getMessage());
            }
        }
    }

    /**
     * starts the {@link ReceiverThread} thread
     */
    private synchronized void startReceiverThread() {
        final Thread srt = socketReceiveThread;
        if (srt != null) {
            if (srt.isAlive() && !srt.isInterrupted()) {
                return;
            }
        }
        stopReceiverThread();
        Thread socketReceiveThread = new ReceiverThread();
        socketReceiveThread.start();
        this.socketReceiveThread = socketReceiveThread;
    }

    /**
     * Stops the {@link ReceiverThread} thread
     */
    private synchronized void stopReceiverThread() {
        final Thread socketReceiveThread = this.socketReceiveThread;
        if (socketReceiveThread != null) {
            socketReceiveThread.interrupt();
            this.socketReceiveThread = null;
        }
        closeSocket();
    }

    /**
     * The thread, which waits for data and submits the unique results addresses to the discovery results
     */
    private class ReceiverThread extends Thread {

        public ReceiverThread() {
            super(String.format("OH-binding-%s-%s", FineOffsetWeatherStationBindingConstants.BINDING_ID, "Receiver"));
            // must not keep the JVM alive
            setDaemon(true);
        }

        @Override
        public void run() {
            DatagramSocket socket = getSocket();
            if (socket != null) {
                logger.debug("Starting discovery receiver thread for socket on port {}", socket.getLocalPort());
                receiveData(socket);
            }
        }

        /**
         * This method waits for data and submits the unique results addresses to the discovery results
         *
         * @param socket - The multicast socket to (re)use
         */
        private void receiveData(DatagramSocket socket) {
            DatagramPacket receivePacket = new DatagramPacket(new byte[BUFFER_LENGTH], BUFFER_LENGTH);
            try {
                while (!interrupted()) {
                    logger.trace("Thread {} waiting for data on port {}", this, socket.getLocalPort());
                    socket.receive(receivePacket);
                    String hostAddress = receivePacket.getAddress().getHostAddress();
                    logger.trace("Received {} bytes response from {}:{} on Port {}", receivePacket.getLength(),
                            hostAddress, receivePacket.getPort(), socket.getLocalPort());

                    byte[] messageBuf = Arrays.copyOfRange(receivePacket.getData(), receivePacket.getOffset(),
                            receivePacket.getOffset() + receivePacket.getLength());
                    if (logger.isTraceEnabled()) {
                        logger.trace("Discovery response received: {}",
                                Utils.toHexString(messageBuf, messageBuf.length, ""));
                    }

                    BroadcastReply reply = parseBroadcastReply(messageBuf);
                    if (reply != null) {
                        probeExecutor.execute(() -> {
                            try {
                                discovered(reply.ip(), reply.port(), reply.mac(), reply.name());
                            } catch (RuntimeException e) {
                                logger.debug("Error submitting discovered device at {}", reply.ip(), e);
                            }
                        });
                    }
                }
            } catch (SocketException e) {
                logger.debug("Receiver thread received SocketException: {}", e.getMessage());
            } catch (IOException e) {
                logger.trace("Receiver thread was interrupted");
            }
            logger.debug("Receiver thread ended");
        }
    }
}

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
package org.openhab.binding.sinope.handler;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.sinope.SinopeBindingConstants;
import org.openhab.binding.sinope.internal.SinopeConfigStatusMessage;
import org.openhab.binding.sinope.internal.config.SinopeConfig;
import org.openhab.binding.sinope.internal.core.SinopeApiLoginAnswer;
import org.openhab.binding.sinope.internal.core.SinopeApiLoginRequest;
import org.openhab.binding.sinope.internal.core.SinopeAuthenticationKeyAnswer;
import org.openhab.binding.sinope.internal.core.SinopeAuthenticationKeyRequest;
import org.openhab.binding.sinope.internal.core.SinopeDeviceReportAnswer;
import org.openhab.binding.sinope.internal.core.SinopePingRequest;
import org.openhab.binding.sinope.internal.core.base.SinopeAnswer;
import org.openhab.binding.sinope.internal.core.base.SinopeDataAnswer;
import org.openhab.binding.sinope.internal.core.base.SinopeDataRequest;
import org.openhab.binding.sinope.internal.core.base.SinopeRequest;
import org.openhab.binding.sinope.internal.discovery.SinopeThingsDiscoveryService;
import org.openhab.binding.sinope.internal.util.ByteUtil;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.config.core.status.ConfigStatusMessage;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.binding.ConfigStatusBridgeHandler;
import org.openhab.core.thing.binding.ThingHandlerService;
import org.openhab.core.types.Command;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The {@link SinopeGatewayHandler} is responsible for handling commands for the Sinopé Gateway.
 *
 * @author Pascal Larin - Initial contribution
 */
@NonNullByDefault
public class SinopeGatewayHandler extends ConfigStatusBridgeHandler {

    enum ConnectionResult {
        CONNECTED,
        BUSY,
        AUTH_FAILED,
        INACTIVE
    }

    record PollContext(long generation, long scanGen) {
    }

    private record ClientConnection(long generation, long scanGen, Socket socket) {
    }

    private static final int TIMEOUT = 20000;
    private static final int MIN_PORT = 1;
    private static final int MAX_PORT = 65535;
    private static final int FIRST_POLL_INTERVAL = 1; // In seconds
    private static final int DEFAULT_REFRESH_INTERVAL = 60; // In seconds
    private static final int PAIRING_RETRY_DELAY_SECONDS = 2;
    private static final int PAIRING_ERROR_RETRY_DELAY_SECONDS = 10;
    private static final int EXPECTED_GATEWAY_ID_LENGTH = 8;
    private static final int EXPECTED_API_KEY_LENGTH = 8;
    private static final long IO_EXECUTOR_KEEP_ALIVE_SECONDS = 60;

    private final Logger logger = LoggerFactory.getLogger(SinopeGatewayHandler.class);
    private final Object configLock = new Object();
    private final Object connectLock = new Object();
    private final Object ioLock = new Object();
    private final Object statusLock = new Object();
    private final Object socketOwnershipLock = new Object();
    private final Object schedulerLock = new Object();
    private final AtomicLong lifecycleGeneration = new AtomicLong();
    private final AtomicLong searchGeneration = new AtomicLong();
    private final AtomicReference<@Nullable Socket> clientSocketRef = new AtomicReference<>();
    private final AtomicReference<@Nullable Socket> connectingSocket = new AtomicReference<>();
    private final AtomicReference<@Nullable Socket> searchSocket = new AtomicReference<>();
    private final AtomicReference<@Nullable Socket> pairingSocket = new AtomicReference<>();
    private final List<SinopeThermostatHandler> thermostatHandlers = new CopyOnWriteArrayList<>();

    private @Nullable ScheduledFuture<?> pollFuture;
    private @Nullable Future<?> connectFuture;
    private @Nullable ScheduledFuture<?> pairingFuture;
    private @Nullable Future<?> pairingTaskFuture;
    private @Nullable ScheduledFuture<?> pollSearch;
    private @Nullable Future<?> searchTaskFuture;
    private @Nullable ExecutorService ioExecutor;
    private long connectionEpoch;
    private long refreshInterval = DEFAULT_REFRESH_INTERVAL; // In seconds
    private int seq = 1;
    private volatile boolean searching;
    private volatile boolean pairing;
    private volatile boolean disposed;
    private volatile @Nullable String pairedApiKey;

    public SinopeGatewayHandler(final Bridge bridge) {
        super(bridge);
    }

    @Override
    public Collection<Class<? extends ThingHandlerService>> getServices() {
        return Set.of(SinopeThingsDiscoveryService.class);
    }

    private static boolean isValidPort(@Nullable Integer port) {
        return port != null && port >= MIN_PORT && port <= MAX_PORT;
    }

    private static byte @Nullable [] parseGatewayId(@Nullable String gatewayId) {
        if (gatewayId == null) {
            return null;
        }
        byte @Nullable [] bytes = SinopeConfig.convert(gatewayId);
        return bytes != null && bytes.length == EXPECTED_GATEWAY_ID_LENGTH ? bytes : null;
    }

    private boolean isActiveGeneration(long generation) {
        return !disposed && lifecycleGeneration.get() == generation;
    }

    private boolean isCurrentSearch(long lifecycleGen, long scanGen) {
        return isActiveGeneration(lifecycleGen) && searchGeneration.get() == scanGen;
    }

    boolean isValidPollContext(PollContext context) {
        return isActiveGeneration(context.generation()) && !searching && !pairing
                && searchGeneration.get() == context.scanGen();
    }

    boolean isBusy() {
        return searching || pairing;
    }

    private boolean hasValidConfiguration(SinopeConfig config) {
        String hostname = config.hostname;
        Integer port = config.port;
        String effectiveApiKey = getEffectiveApiKey(config);
        return hostname != null && !hostname.isBlank() && port != null && isValidPort(port)
                && parseGatewayId(config.gatewayId) != null && effectiveApiKey != null && !effectiveApiKey.isBlank()
                && SinopeConfig.convert(effectiveApiKey) != null;
    }

    private void publishLifecycleStatus(long generation, ThingStatus status, ThingStatusDetail detail,
            @Nullable String description) {
        synchronized (statusLock) {
            synchronized (socketOwnershipLock) {
                if (!isActiveGeneration(generation)) {
                    return;
                }
            }
            applyStatusUpdate(status, detail, description);
        }
    }

    private void publishConnectionStatus(long generation, long scanGen, long expectedEpoch, ThingStatus status,
            ThingStatusDetail detail, @Nullable String description) {
        synchronized (statusLock) {
            synchronized (socketOwnershipLock) {
                if (!isActiveGeneration(generation) || searching || pairing || searchGeneration.get() != scanGen
                        || connectionEpoch != expectedEpoch) {
                    return;
                }
            }
            applyStatusUpdate(status, detail, description);
        }
    }

    private void applyStatusUpdate(ThingStatus status, ThingStatusDetail detail, @Nullable String description) {
        if (status == ThingStatus.ONLINE && detail == ThingStatusDetail.NONE) {
            updateStatus(ThingStatus.ONLINE);
        } else if (status == ThingStatus.UNKNOWN && detail == ThingStatusDetail.NONE) {
            updateStatus(ThingStatus.UNKNOWN);
        } else if (description != null) {
            updateStatus(detail, description);
        } else {
            updateStatus(detail);
        }
    }

    @Override
    public void thingUpdated(Thing thing) {
        synchronized (configLock) {
            super.thingUpdated(thing);
        }
    }

    @Override
    public void initialize() {
        logger.debug("Initializing Sinope Gateway");
        Bridge currentThing;
        long generation;
        SinopeConfig config;
        synchronized (configLock) {
            currentThing = getThing();
            synchronized (socketOwnershipLock) {
                generation = lifecycleGeneration.incrementAndGet();
                searchGeneration.incrementAndGet();
                connectionEpoch++;
                disposed = false;
                pairing = false;
                searching = false;
                pairedApiKey = null;
            }
            config = getConfigAs(SinopeConfig.class);
        }

        Integer refresh = config.refresh;
        refreshInterval = (refresh != null && refresh > 0) ? refresh : DEFAULT_REFRESH_INTERVAL;

        String hostname = config.hostname;
        Integer port = config.port;
        String apiKey = config.apiKey;

        if (hostname == null || hostname.isBlank()) {
            publishLifecycleStatus(generation, ThingStatus.OFFLINE, ThingStatusDetail.CONFIGURATION_ERROR,
                    "Gateway hostname must be set");
            return;
        }
        if (port == null || !isValidPort(port)) {
            publishLifecycleStatus(generation, ThingStatus.OFFLINE, ThingStatusDetail.CONFIGURATION_ERROR,
                    "Gateway port must be between 1 and 65535");
            return;
        }
        byte @Nullable [] gatewayIdBytes = parseGatewayId(config.gatewayId);
        if (gatewayIdBytes == null) {
            publishLifecycleStatus(generation, ThingStatus.OFFLINE, ThingStatusDetail.CONFIGURATION_ERROR,
                    "Gateway ID must be a valid 8-byte hex value");
            return;
        }

        if (apiKey == null || apiKey.isBlank()) {
            publishLifecycleStatus(generation, ThingStatus.ONLINE, ThingStatusDetail.CONFIGURATION_PENDING,
                    "Press the WEB button on the Sinopé Gateway to obtain the API key.");
            startPairing(generation, currentThing, hostname, port, gatewayIdBytes);
            return;
        }

        if (SinopeConfig.convert(apiKey) == null) {
            publishLifecycleStatus(generation, ThingStatus.OFFLINE, ThingStatusDetail.CONFIGURATION_ERROR,
                    "API Key is invalid");
            return;
        }

        publishLifecycleStatus(generation, ThingStatus.UNKNOWN, ThingStatusDetail.NONE, null);
        scheduleConnect(generation);
    }

    private void scheduleConnect(long generation) {
        synchronized (schedulerLock) {
            if (!isActiveGeneration(generation)) {
                return;
            }
            cancelFuture(connectFuture, false);
            ExecutorService executor = ensureIoExecutorLocked();
            try {
                connectFuture = executor.submit(() -> connectAndStartPolling(generation));
            } catch (RejectedExecutionException e) {
                logger.debug("Connect task rejected because I/O executor was shut down");
            }
        }
    }

    private void connectAndStartPolling(long generation) {
        long scanGen;
        long initialEpoch;
        synchronized (socketOwnershipLock) {
            if (!isActiveGeneration(generation) || pairing || searching) {
                return;
            }
            scanGen = searchGeneration.get();
            initialEpoch = connectionEpoch;
        }
        try {
            ConnectionResult result = connectToBridge(generation, scanGen);
            if (result == ConnectionResult.CONNECTED) {
                long epoch;
                synchronized (socketOwnershipLock) {
                    if (!isActiveGeneration(generation) || pairing || searching || searchGeneration.get() != scanGen) {
                        return;
                    }
                    epoch = connectionEpoch;
                }
                schedulePoll(generation);
                publishConnectionStatus(generation, scanGen, epoch, ThingStatus.ONLINE, ThingStatusDetail.NONE, null);
            } else if (result == ConnectionResult.AUTH_FAILED) {
                publishConnectionStatus(generation, scanGen, initialEpoch, ThingStatus.OFFLINE,
                        ThingStatusDetail.CONFIGURATION_ERROR, "Gateway rejected login. Check Gateway ID and API Key.");
            }
        } catch (IOException e) {
            long errorEpoch;
            boolean shouldReport;
            synchronized (socketOwnershipLock) {
                shouldReport = isActiveGeneration(generation) && !pairing && !searching
                        && searchGeneration.get() == scanGen && clientSocketRef.get() == null;
                errorEpoch = connectionEpoch;
            }
            if (shouldReport) {
                logger.debug("Unable to connect to Sinopé Gateway: {}", e.getMessage());
                publishConnectionStatus(generation, scanGen, errorEpoch, ThingStatus.OFFLINE,
                        ThingStatusDetail.COMMUNICATION_ERROR,
                        "Can't connect to gateway. Please make sure that another instance is not connected.");
                schedulePoll(generation);
            }
        }
    }

    @Override
    public void dispose() {
        Socket oldPairing;
        Socket oldSearch;
        Socket oldConnecting;
        Socket oldClient;
        synchronized (configLock) {
            synchronized (socketOwnershipLock) {
                disposed = true;
                lifecycleGeneration.incrementAndGet();
                searchGeneration.incrementAndGet();
                connectionEpoch++;
                pairing = false;
                searching = false;
                oldPairing = pairingSocket.getAndSet(null);
                oldSearch = searchSocket.getAndSet(null);
                oldConnecting = connectingSocket.getAndSet(null);
                oldClient = clientSocketRef.getAndSet(null);
                synchronized (schedulerLock) {
                    cancelFuture(connectFuture, true);
                    connectFuture = null;
                    cancelFuture(pollFuture, true);
                    pollFuture = null;
                    shutdownIoExecutorLocked(true);
                }
            }
            pairedApiKey = null;
        }

        closeQuietly(oldPairing);
        closeQuietly(oldSearch);
        closeQuietly(oldConnecting);
        closeQuietly(oldClient);
        super.dispose();
    }

    private static void cancelFuture(@Nullable Future<?> future, boolean mayInterrupt) {
        if (future != null && !future.isCancelled()) {
            future.cancel(mayInterrupt);
        }
    }

    private ExecutorService ensureIoExecutorLocked() {
        ExecutorService executor = ioExecutor;
        if (executor == null || executor.isShutdown()) {
            String threadName = "OH-binding-" + getThing().getUID() + "-io";
            ThreadPoolExecutor threadPool = new ThreadPoolExecutor(1, 1, IO_EXECUTOR_KEEP_ALIVE_SECONDS,
                    TimeUnit.SECONDS, new LinkedBlockingQueue<>(), runnable -> {
                        Thread thread = new Thread(runnable, threadName);
                        thread.setDaemon(true);
                        return thread;
                    });
            threadPool.allowCoreThreadTimeOut(true);
            ioExecutor = threadPool;
            return threadPool;
        }
        return executor;
    }

    private void shutdownIoExecutorLocked(boolean interruptRunning) {
        cancelFuture(pairingFuture, interruptRunning);
        pairingFuture = null;
        cancelFuture(pollSearch, interruptRunning);
        pollSearch = null;
        if (interruptRunning) {
            cancelFuture(pairingTaskFuture, true);
            cancelFuture(searchTaskFuture, true);
        }
        pairingTaskFuture = null;
        searchTaskFuture = null;
        ExecutorService executor = ioExecutor;
        ioExecutor = null;
        if (executor != null) {
            if (interruptRunning) {
                executor.shutdownNow();
            } else {
                executor.shutdown();
            }
        }
    }

    private @Nullable Socket openRegisteredSocket(String hostname, int port, AtomicReference<@Nullable Socket> slot,
            BooleanSupplier stillValid) throws IOException {
        if (!isValidPort(port)) {
            throw new IOException("Invalid gateway port: " + port);
        }
        Socket socket = new Socket();
        Socket previous;
        synchronized (socketOwnershipLock) {
            if (!stillValid.getAsBoolean()) {
                closeQuietly(socket);
                return null;
            }
            previous = slot.getAndSet(socket);
        }
        closeQuietly(previous);
        try {
            socket.connect(new InetSocketAddress(hostname, port), TIMEOUT);
            socket.setSoTimeout(TIMEOUT);
            return socket;
        } catch (IOException e) {
            slot.compareAndSet(socket, null);
            closeQuietly(socket);
            throw e;
        }
    }

    private void startPairing(long generation, Bridge expectedThing, String hostname, int port, byte[] gatewayId) {
        ScheduledFuture<?> oldPoll;
        Socket oldConnecting;
        Socket oldClient;
        synchronized (socketOwnershipLock) {
            if (!isActiveGeneration(generation)) {
                return;
            }
            pairing = true;
            connectionEpoch++;
            oldConnecting = connectingSocket.getAndSet(null);
            oldClient = clientSocketRef.getAndSet(null);
            synchronized (schedulerLock) {
                oldPoll = pollFuture;
                pollFuture = null;
            }
        }
        cancelFuture(oldPoll, true);
        closeQuietly(oldConnecting);
        closeQuietly(oldClient);
        schedulePairingAttempt(generation, expectedThing, hostname, port, gatewayId, 0);
    }

    private void schedulePairingAttempt(long generation, Bridge expectedThing, String hostname, int port,
            byte[] gatewayId, long delaySeconds) {
        synchronized (schedulerLock) {
            if (!pairing || !isActiveGeneration(generation)) {
                return;
            }
            cancelFuture(pairingFuture, false);
            ensureIoExecutorLocked();
            pairingFuture = scheduler.schedule(
                    () -> submitPairingAttempt(generation, expectedThing, hostname, port, gatewayId), delaySeconds,
                    TimeUnit.SECONDS);
        }
    }

    private void submitPairingAttempt(long generation, Bridge expectedThing, String hostname, int port,
            byte[] gatewayId) {
        synchronized (schedulerLock) {
            if (!pairing || !isActiveGeneration(generation)) {
                return;
            }
            Future<?> currentTask = pairingTaskFuture;
            if (currentTask != null && !currentTask.isDone()) {
                pairingFuture = scheduler.schedule(
                        () -> submitPairingAttempt(generation, expectedThing, hostname, port, gatewayId),
                        PAIRING_RETRY_DELAY_SECONDS, TimeUnit.SECONDS);
                return;
            }
            ExecutorService executor = ensureIoExecutorLocked();
            try {
                pairingTaskFuture = executor
                        .submit(() -> attemptPairing(generation, expectedThing, hostname, port, gatewayId));
            } catch (RejectedExecutionException e) {
                logger.debug("Pairing task rejected because I/O executor was shut down");
            }
        }
    }

    private void attemptPairing(long generation, Bridge expectedThing, String hostname, int port, byte[] gatewayId) {
        if (!pairing || !isActiveGeneration(generation)) {
            return;
        }
        Socket socket = null;
        long retryDelaySeconds = -1;
        try {
            socket = openRegisteredSocket(hostname, port, pairingSocket,
                    () -> pairing && isActiveGeneration(generation));
            if (socket == null) {
                return;
            }

            // Gateway requires an initial ping before requesting an authentication key
            sendAndReceive(socket, new SinopePingRequest());

            logger.debug("Requesting authentication key from Sinopé Gateway - press WEB button");
            SinopeAuthenticationKeyAnswer answer = (SinopeAuthenticationKeyAnswer) sendAndReceive(socket,
                    new SinopeAuthenticationKeyRequest(gatewayId));

            byte[] apiKeyBytes = answer.getApiKey();
            if (answer.getStatus() >= 0 && answer.getStatus() != 0xFF && apiKeyBytes.length == EXPECTED_API_KEY_LENGTH
                    && !isAllZero(apiKeyBytes)) {
                String formattedApiKey = ByteUtil.toString(apiKeyBytes).trim();
                Socket socketToClose;
                synchronized (socketOwnershipLock) {
                    if (!pairing || !isActiveGeneration(generation)) {
                        return;
                    }
                    pairedApiKey = formattedApiKey;
                    pairing = false;
                    pairingSocket.compareAndSet(socket, null);
                    socketToClose = socket;
                    socket = null;
                }
                closeQuietly(socketToClose);

                updateBridgeApiKey(generation, expectedThing, hostname, port, gatewayId, formattedApiKey);
                if (isActiveGeneration(generation)) {
                    logger.info("Successfully paired with Sinopé Gateway and obtained API key.");
                    scheduleConnect(generation);
                }
                return;
            }

            logger.debug("Sinopé Gateway pairing not completed yet (status=0x{}, keyLen={}), retrying",
                    String.format("%02X", answer.getStatus()), apiKeyBytes.length);
            if (pairing && isActiveGeneration(generation)) {
                publishLifecycleStatus(generation, ThingStatus.ONLINE, ThingStatusDetail.CONFIGURATION_PENDING,
                        "Press the WEB button on the Sinopé Gateway to obtain the API key.");
                retryDelaySeconds = PAIRING_RETRY_DELAY_SECONDS;
            }
        } catch (SocketTimeoutException e) {
            if (pairing && isActiveGeneration(generation)) {
                logger.debug("Timed out waiting for WEB button press on Sinopé Gateway; retrying");
                publishLifecycleStatus(generation, ThingStatus.ONLINE, ThingStatusDetail.CONFIGURATION_PENDING,
                        "Press the WEB button on the Sinopé Gateway to obtain the API key.");
                retryDelaySeconds = PAIRING_RETRY_DELAY_SECONDS;
            }
        } catch (IOException e) {
            if (pairing && isActiveGeneration(generation)) {
                logger.debug("Communication error during Sinopé Gateway pairing: {}", e.getMessage());
                publishLifecycleStatus(generation, ThingStatus.ONLINE, ThingStatusDetail.CONFIGURATION_PENDING,
                        "Cannot reach Sinopé Gateway to pair. Press the WEB button once reachable.");
                retryDelaySeconds = PAIRING_ERROR_RETRY_DELAY_SECONDS;
            }
        } finally {
            pairingSocket.compareAndSet(socket, null);
            closeQuietly(socket);
        }

        if (retryDelaySeconds >= 0 && pairing && isActiveGeneration(generation)) {
            schedulePairingAttempt(generation, expectedThing, hostname, port, gatewayId, retryDelaySeconds);
        }
    }

    private void updateBridgeApiKey(long generation, Bridge expectedThing, String hostname, int port, byte[] gatewayId,
            String apiKey) {
        synchronized (configLock) {
            Bridge currentThing = getThing();
            if (!isActiveGeneration(generation) || !expectedThing.getUID().equals(currentThing.getUID())
                    || !expectedThing.getConfiguration().equals(currentThing.getConfiguration())) {
                logger.debug("Skipping API key persistence because gateway lifecycle changed");
                return;
            }
            SinopeConfig currentConfig = getConfigAs(SinopeConfig.class);
            byte @Nullable [] currentGatewayId = parseGatewayId(currentConfig.gatewayId);
            if (!Objects.equals(hostname, currentConfig.hostname) || !Objects.equals(port, currentConfig.port)
                    || currentGatewayId == null || !Arrays.equals(gatewayId, currentGatewayId)) {
                logger.debug("Skipping API key persistence because gateway configuration changed");
                return;
            }
            String existingKey = currentConfig.apiKey;
            if (existingKey != null && !existingKey.isBlank()) {
                return;
            }

            Configuration config = editConfiguration();
            config.put(SinopeBindingConstants.CONFIG_PROPERTY_API_KEY, apiKey);
            try {
                updateConfiguration(config);
                logger.debug("Updated configuration parameter '{}'", SinopeBindingConstants.CONFIG_PROPERTY_API_KEY);
            } catch (IllegalStateException e) {
                logger.trace("Configuration update failed.", e);
                logger.warn("Unable to persist Sinopé Gateway API key into read-only Thing configuration.");
            }
        }
    }

    private static boolean isAllZero(byte[] bytes) {
        for (byte b : bytes) {
            if (b != 0) {
                return false;
            }
        }
        return true;
    }

    private static SinopeAnswer sendAndReceive(Socket socket, SinopeRequest command) throws IOException {
        OutputStream outToServer = socket.getOutputStream();
        InputStream inputStream = socket.getInputStream();
        outToServer.write(command.getPayload());
        outToServer.flush();
        return command.getReplyAnswer(inputStream);
    }

    void schedulePoll() {
        schedulePoll(lifecycleGeneration.get());
    }

    private void schedulePoll(long generation) {
        if (!hasValidConfiguration(getConfigAs(SinopeConfig.class))) {
            return;
        }
        synchronized (schedulerLock) {
            if (searching || pairing || !isActiveGeneration(generation)) {
                return;
            }
            cancelFuture(pollFuture, false);
            logger.debug("Scheduling poll for {} s out, then every {} s", FIRST_POLL_INTERVAL, refreshInterval);
            pollFuture = scheduler.scheduleWithFixedDelay(() -> poll(generation), FIRST_POLL_INTERVAL, refreshInterval,
                    TimeUnit.SECONDS);
        }
    }

    void stopPoll() {
        synchronized (schedulerLock) {
            cancelFuture(pollFuture, true);
            pollFuture = null;
        }
    }

    private void poll(long generation) {
        long scanGen;
        long initialEpoch;
        synchronized (socketOwnershipLock) {
            if (searching || pairing || !isActiveGeneration(generation)) {
                return;
            }
            scanGen = searchGeneration.get();
            initialEpoch = connectionEpoch;
        }
        if (!hasValidConfiguration(getConfigAs(SinopeConfig.class))) {
            return;
        }
        if (!thermostatHandlers.isEmpty() || getThing().getStatus() != ThingStatus.ONLINE) {
            logger.debug("Polling for state");
            ConnectionResult result;
            try {
                result = connectToBridge(generation, scanGen);
            } catch (IOException e) {
                handleCommunicationError(generation, scanGen, null);
                if (isActiveGeneration(generation) && !searching && !pairing && searchGeneration.get() == scanGen) {
                    logger.debug("Polling issue", e);
                }
                return;
            }
            if (result == ConnectionResult.CONNECTED) {
                logger.debug("Connected to bridge");
                PollContext pollContext = new PollContext(generation, scanGen);
                for (SinopeThermostatHandler sinopeThermostatHandler : thermostatHandlers) {
                    if (!isValidPollContext(pollContext)) {
                        return;
                    }
                    try {
                        sinopeThermostatHandler.update(pollContext);
                    } catch (IOException e) {
                        if (isValidPollContext(pollContext)) {
                            logger.debug("Polling issue", e);
                        }
                        return;
                    }
                }
            } else if (result == ConnectionResult.AUTH_FAILED) {
                publishConnectionStatus(generation, scanGen, initialEpoch, ThingStatus.OFFLINE,
                        ThingStatusDetail.CONFIGURATION_ERROR, "Gateway rejected login. Check Gateway ID and API Key.");
            }
        } else {
            logger.debug("nothing to poll");
        }
    }

    private @Nullable String getEffectiveApiKey(SinopeConfig config) {
        String configKey = config.apiKey;
        if (configKey != null && !configKey.isBlank()) {
            return configKey;
        }
        return pairedApiKey;
    }

    boolean connectToBridge() throws UnknownHostException, IOException {
        return connectToBridgeForCommand() == ConnectionResult.CONNECTED;
    }

    ConnectionResult connectToBridgeForCommand() throws UnknownHostException, IOException {
        long generation;
        long scanGen;
        synchronized (socketOwnershipLock) {
            generation = lifecycleGeneration.get();
            scanGen = searchGeneration.get();
            if (!isActiveGeneration(generation)) {
                return ConnectionResult.INACTIVE;
            }
            if (searching || pairing) {
                return ConnectionResult.BUSY;
            }
        }
        try {
            return connectToBridge(generation, scanGen);
        } catch (IOException e) {
            handleCommunicationError(generation, scanGen, null);
            throw e;
        }
    }

    private ConnectionResult connectToBridge(long generation, long scanGen) throws UnknownHostException, IOException {
        synchronized (connectLock) {
            if (!isActiveGeneration(generation)) {
                return ConnectionResult.INACTIVE;
            }
            if (searching || pairing || searchGeneration.get() != scanGen) {
                return ConnectionResult.BUSY;
            }

            Socket existing = clientSocketRef.get();
            if (existing != null && existing.isConnected() && !existing.isClosed()) {
                return ConnectionResult.CONNECTED;
            }

            SinopeConfig config = getConfigAs(SinopeConfig.class);
            String hostname = config.hostname;
            Integer port = config.port;
            byte @Nullable [] gatewayId = parseGatewayId(config.gatewayId);
            String effectiveApiKey = getEffectiveApiKey(config);
            byte @Nullable [] apiKey = effectiveApiKey != null ? SinopeConfig.convert(effectiveApiKey) : null;
            if (hostname == null || hostname.isBlank() || port == null || !isValidPort(port) || gatewayId == null
                    || apiKey == null) {
                return ConnectionResult.INACTIVE;
            }

            // Connect and login while holding connectLock (serializing concurrent reconnects) but never
            // holding socketOwnershipLock/schedulerLock so dispose() and startSearch() can cancel promptly.
            Socket newSocket;
            try {
                newSocket = openRegisteredSocket(hostname, port, connectingSocket, () -> !searching && !pairing
                        && isActiveGeneration(generation) && searchGeneration.get() == scanGen);
            } catch (IOException e) {
                if (!isActiveGeneration(generation)) {
                    return ConnectionResult.INACTIVE;
                }
                if (searching || pairing || searchGeneration.get() != scanGen) {
                    return ConnectionResult.BUSY;
                }
                throw e;
            }
            if (newSocket == null) {
                return !isActiveGeneration(generation) ? ConnectionResult.INACTIVE : ConnectionResult.BUSY;
            }
            try {
                SinopeApiLoginRequest loginRequest = new SinopeApiLoginRequest(gatewayId, apiKey);
                SinopeApiLoginAnswer loginAnswer = (SinopeApiLoginAnswer) sendAndReceive(newSocket, loginRequest);
                if (loginAnswer.getStatus() != 0) {
                    if (!isActiveGeneration(generation)) {
                        return ConnectionResult.INACTIVE;
                    }
                    if (searching || pairing || searchGeneration.get() != scanGen) {
                        return ConnectionResult.BUSY;
                    }
                    return ConnectionResult.AUTH_FAILED;
                }

                Socket replaced;
                long connectedEpoch;
                synchronized (socketOwnershipLock) {
                    if (!isActiveGeneration(generation)) {
                        return ConnectionResult.INACTIVE;
                    }
                    if (searching || pairing || searchGeneration.get() != scanGen) {
                        return ConnectionResult.BUSY;
                    }
                    connectingSocket.compareAndSet(newSocket, null);
                    replaced = clientSocketRef.getAndSet(newSocket);
                    connectedEpoch = ++connectionEpoch;
                    newSocket = null;
                }
                closeQuietly(replaced);
                publishConnectionStatus(generation, scanGen, connectedEpoch, ThingStatus.ONLINE, ThingStatusDetail.NONE,
                        null);
                return ConnectionResult.CONNECTED;
            } catch (IOException e) {
                if (!isActiveGeneration(generation)) {
                    return ConnectionResult.INACTIVE;
                }
                if (searching || pairing || searchGeneration.get() != scanGen) {
                    return ConnectionResult.BUSY;
                }
                throw e;
            } finally {
                if (newSocket != null) {
                    connectingSocket.compareAndSet(newSocket, null);
                    closeQuietly(newSocket);
                }
            }
        }
    }

    private void closeQuietly(@Nullable Socket socket) {
        if (socket != null && !socket.isClosed()) {
            try {
                socket.close();
            } catch (IOException e) {
                logger.debug("Error closing gateway socket: {}", e.getMessage());
            }
        }
    }

    public byte[] newSeq() {
        synchronized (ioLock) {
            return ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(seq++).array();
        }
    }

    private ClientConnection acquireClientConnection(@Nullable PollContext pollContext)
            throws UnknownHostException, IOException {
        long generation;
        long scanGen;
        synchronized (socketOwnershipLock) {
            if (pollContext != null) {
                generation = pollContext.generation();
                scanGen = pollContext.scanGen();
                if (!isActiveGeneration(generation)) {
                    throw new IOException("Sinopé Gateway lifecycle changed");
                }
                if (searching || pairing || searchGeneration.get() != scanGen) {
                    throw new IOException("Sinopé Gateway is no longer in the original poll state");
                }
            } else {
                generation = lifecycleGeneration.get();
                scanGen = searchGeneration.get();
                if (!isActiveGeneration(generation)) {
                    throw new IOException("Sinopé Gateway is not active");
                }
                if (searching || pairing) {
                    throw new IOException("Sinopé Gateway is currently busy (discovery or pairing in progress)");
                }
            }
        }
        ConnectionResult result;
        try {
            result = connectToBridge(generation, scanGen);
        } catch (IOException e) {
            handleCommunicationError(generation, scanGen, null);
            throw e;
        }
        if (result == ConnectionResult.CONNECTED) {
            synchronized (socketOwnershipLock) {
                if (!isActiveGeneration(generation) || searching || pairing || searchGeneration.get() != scanGen) {
                    throw new IOException("Sinopé Gateway is not available for requests");
                }
                Socket localSocket = clientSocketRef.get();
                if (localSocket != null && localSocket.isConnected() && !localSocket.isClosed()) {
                    return new ClientConnection(generation, scanGen, localSocket);
                }
            }
        }
        throw new IOException("Could not create a socket to the gateway. Check host/ip/gateway Id");
    }

    SinopeAnswer execute(SinopeRequest command) throws UnknownHostException, IOException {
        ClientConnection conn = acquireClientConnection(null);
        try {
            synchronized (ioLock) {
                if (!isActiveGeneration(conn.generation()) || searching || pairing
                        || searchGeneration.get() != conn.scanGen()) {
                    throw new IOException("Sinopé Gateway is not available for requests");
                }
                return sendAndReceive(conn.socket(), command);
            }
        } catch (IOException e) {
            handleCommunicationError(conn.generation(), conn.scanGen(), conn.socket());
            throw e;
        }
    }

    SinopeAnswer execute(SinopeDataRequest command) throws UnknownHostException, IOException {
        return execute(command, null);
    }

    SinopeAnswer execute(SinopeDataRequest command, @Nullable PollContext pollContext)
            throws UnknownHostException, IOException {
        SinopeAnswer answer = executeIfValid(command, pollContext, () -> true);
        if (answer == null) {
            throw new IOException("Sinopé Gateway request was cancelled");
        }
        return answer;
    }

    @Nullable
    SinopeAnswer executeIfValid(SinopeDataRequest command, @Nullable PollContext pollContext,
            BooleanSupplier shouldExecute) throws UnknownHostException, IOException {
        if (!shouldExecute.getAsBoolean()) {
            return null;
        }
        ClientConnection conn = acquireClientConnection(pollContext);
        try {
            synchronized (ioLock) {
                if (!shouldExecute.getAsBoolean()) {
                    return null;
                }
                if (!isActiveGeneration(conn.generation()) || searching || pairing
                        || searchGeneration.get() != conn.scanGen()) {
                    throw new IOException("Sinopé Gateway is not available for requests");
                }
                OutputStream outToServer = conn.socket().getOutputStream();
                InputStream inputStream = conn.socket().getInputStream();
                if (logger.isDebugEnabled()) {
                    int leftBytes = inputStream.available();
                    if (leftBytes > 0) {
                        logger.debug("Hum... some leftovers: {} bytes", leftBytes);
                    }
                }
                outToServer.write(command.getPayload());
                outToServer.flush();

                SinopeDataAnswer answ = command.getReplyAnswer(inputStream);

                while (answ.getMore() == 0x01) {
                    answ = command.getReplyAnswer(inputStream);
                }
                return answ;
            }
        } catch (IOException e) {
            handleCommunicationError(conn.generation(), conn.scanGen(), conn.socket());
            throw e;
        }
    }

    public boolean registerThermostatHandler(SinopeThermostatHandler thermostatHandler) {
        if (!thermostatHandlers.contains(thermostatHandler)) {
            return thermostatHandlers.add(thermostatHandler);
        }
        return false;
    }

    public boolean unregisterThermostatHandler(SinopeThermostatHandler thermostatHandler) {
        return thermostatHandlers.remove(thermostatHandler);
    }

    @Override
    public void handleCommand(ChannelUID channelUID, Command command) {
    }

    @Override
    public Collection<ConfigStatusMessage> getConfigStatus() {
        Collection<ConfigStatusMessage> configStatusMessages = new LinkedList<>();

        SinopeConfig config = getConfigAs(SinopeConfig.class);
        if (config.hostname == null || config.hostname.isBlank()) {
            configStatusMessages.add(ConfigStatusMessage.Builder.error(SinopeBindingConstants.CONFIG_PROPERTY_HOST)
                    .withMessageKeySuffix(SinopeConfigStatusMessage.HOST_MISSING.getMessageKey())
                    .withArguments(SinopeBindingConstants.CONFIG_PROPERTY_HOST).build());
        }
        if (!isValidPort(config.port)) {
            configStatusMessages.add(ConfigStatusMessage.Builder.error(SinopeBindingConstants.CONFIG_PROPERTY_PORT)
                    .withMessageKeySuffix(SinopeConfigStatusMessage.PORT_MISSING.getMessageKey())
                    .withArguments(SinopeBindingConstants.CONFIG_PROPERTY_PORT).build());
        }

        if (parseGatewayId(config.gatewayId) == null) {
            configStatusMessages
                    .add(ConfigStatusMessage.Builder.error(SinopeBindingConstants.CONFIG_PROPERTY_GATEWAY_ID)
                            .withMessageKeySuffix(SinopeConfigStatusMessage.GATEWAY_ID_INVALID.getMessageKey())
                            .withArguments(SinopeBindingConstants.CONFIG_PROPERTY_GATEWAY_ID).build());
        }
        String apiKey = config.apiKey;
        if (apiKey != null && !apiKey.isBlank() && SinopeConfig.convert(apiKey) == null) {
            configStatusMessages.add(ConfigStatusMessage.Builder.error(SinopeBindingConstants.CONFIG_PROPERTY_API_KEY)
                    .withMessageKeySuffix(SinopeConfigStatusMessage.API_KEY_INVALID.getMessageKey())
                    .withArguments(SinopeBindingConstants.CONFIG_PROPERTY_API_KEY).build());
        }

        return configStatusMessages;
    }

    public void startSearch(final Consumer<byte[]> deviceDiscoveredCallback) throws UnknownHostException, IOException {
        SinopeConfig config = getConfigAs(SinopeConfig.class);
        if (!hasValidConfiguration(config)) {
            logger.debug("Cannot start device discovery: gateway configuration is incomplete");
            return;
        }

        long lifecycleGen;
        long scanGen;
        Socket oldSearch;
        Socket oldConnecting;
        Socket oldClient;
        ScheduledFuture<?> oldPollFuture;
        ScheduledFuture<?> oldPollSearch;
        Future<?> oldSearchTask;
        synchronized (socketOwnershipLock) {
            lifecycleGen = lifecycleGeneration.get();
            if (!isActiveGeneration(lifecycleGen) || pairing) {
                logger.debug("Cannot start device discovery while gateway is pairing or disposed");
                return;
            }
            scanGen = searchGeneration.incrementAndGet();
            this.searching = true;
            oldSearch = searchSocket.getAndSet(null);
            oldConnecting = connectingSocket.getAndSet(null);
            oldClient = clientSocketRef.getAndSet(null);
            synchronized (schedulerLock) {
                oldPollFuture = this.pollFuture;
                this.pollFuture = null;
                oldPollSearch = this.pollSearch;
                this.pollSearch = null;
                oldSearchTask = this.searchTaskFuture;
                this.searchTaskFuture = null;
                ensureIoExecutorLocked();
                this.pollSearch = scheduler.schedule(
                        () -> submitSearch(lifecycleGen, scanGen, deviceDiscoveredCallback), FIRST_POLL_INTERVAL,
                        TimeUnit.SECONDS);
            }
        }

        cancelFuture(oldPollFuture, true);
        cancelFuture(oldPollSearch, true);
        cancelFuture(oldSearchTask, true);
        closeQuietly(oldSearch);
        closeQuietly(oldConnecting);
        closeQuietly(oldClient);
    }

    private void submitSearch(long lifecycleGen, long scanGen, final Consumer<byte[]> deviceDiscoveredCallback) {
        synchronized (schedulerLock) {
            if (!isCurrentSearch(lifecycleGen, scanGen)) {
                return;
            }
            ExecutorService executor = ensureIoExecutorLocked();
            try {
                searchTaskFuture = executor.submit(() -> search(lifecycleGen, scanGen, deviceDiscoveredCallback));
            } catch (RejectedExecutionException e) {
                logger.debug("Discovery task rejected because I/O executor was shut down");
            }
        }
    }

    private void search(long lifecycleGen, long scanGen, final Consumer<byte[]> deviceDiscoveredCallback) {
        if (!isCurrentSearch(lifecycleGen, scanGen)) {
            return;
        }
        SinopeConfig config = getConfigAs(SinopeConfig.class);
        String hostname = config.hostname;
        Integer port = config.port;
        byte @Nullable [] gatewayId = parseGatewayId(config.gatewayId);
        String effectiveApiKey = getEffectiveApiKey(config);
        byte @Nullable [] apiKey = effectiveApiKey != null ? SinopeConfig.convert(effectiveApiKey) : null;

        if (hostname == null || hostname.isBlank() || port == null || !isValidPort(port) || gatewayId == null
                || apiKey == null) {
            finishSearch(lifecycleGen, scanGen);
            return;
        }

        Socket socket = null;
        try {
            socket = openRegisteredSocket(hostname, port, searchSocket, () -> isCurrentSearch(lifecycleGen, scanGen));
            if (socket == null) {
                return;
            }

            sendAndReceive(socket, new SinopePingRequest());

            SinopeApiLoginAnswer loginAnswer = (SinopeApiLoginAnswer) sendAndReceive(socket,
                    new SinopeApiLoginRequest(gatewayId, apiKey));
            if (loginAnswer.getStatus() != 0) {
                logger.debug("Gateway login failed during device discovery (status=0x{})",
                        String.format("%02X", loginAnswer.getStatus()));
                return;
            }

            logger.debug("Successful login for device discovery - press both buttons on device");
            // Disable read timeout while listening for unsolicited reports so partial frames are never split;
            // stopSearch() and dispose() close searchSocket to unblock readFully().
            socket.setSoTimeout(0);

            while (isCurrentSearch(lifecycleGen, scanGen) && socket.isConnected() && !socket.isClosed()) {
                SinopeDeviceReportAnswer answ = new SinopeDeviceReportAnswer(socket.getInputStream());
                if (!isCurrentSearch(lifecycleGen, scanGen)) {
                    break;
                }
                logger.debug("Got report answer: {}", answ);
                byte[] deviceId = answ.getDeviceId();
                if (deviceId.length > 0) {
                    logger.debug("Discovered Sinopé device id: {}", ByteUtil.toString(deviceId).trim());
                    deviceDiscoveredCallback.accept(deviceId);
                }
            }
        } catch (UnknownHostException e) {
            logger.warn("Unexpected error when searching for new devices", e);
        } catch (IOException e) {
            logger.debug("Network connection closed during device discovery: {}", e.getMessage());
        } finally {
            searchSocket.compareAndSet(socket, null);
            closeQuietly(socket);
            finishSearch(lifecycleGen, scanGen);
        }
    }

    private void finishSearch(long lifecycleGen, long scanGen) {
        boolean shouldResumePoll = false;
        synchronized (socketOwnershipLock) {
            if (searchGeneration.get() == scanGen && isActiveGeneration(lifecycleGen)) {
                searching = false;
                shouldResumePoll = true;
            }
        }
        if (shouldResumePoll) {
            schedulePendingCommandsFlush(lifecycleGen);
            schedulePoll(lifecycleGen);
        }
    }

    public void stopSearch() {
        Socket oldSearch;
        ScheduledFuture<?> oldPollSearch;
        Future<?> oldSearchTask;
        long generation;
        boolean shouldResumePoll;
        synchronized (socketOwnershipLock) {
            searchGeneration.incrementAndGet();
            this.searching = false;
            oldSearch = this.searchSocket.getAndSet(null);
            generation = lifecycleGeneration.get();
            shouldResumePoll = isActiveGeneration(generation);
            synchronized (schedulerLock) {
                oldPollSearch = this.pollSearch;
                this.pollSearch = null;
                oldSearchTask = this.searchTaskFuture;
                this.searchTaskFuture = null;
            }
        }
        cancelFuture(oldPollSearch, true);
        cancelFuture(oldSearchTask, true);
        closeQuietly(oldSearch);

        if (shouldResumePoll) {
            schedulePendingCommandsFlush(generation);
            schedulePoll(generation);
        }
    }

    void schedulePendingCommandsFlush() {
        schedulePendingCommandsFlush(lifecycleGeneration.get());
    }

    private void schedulePendingCommandsFlush(long generation) {
        if (thermostatHandlers.isEmpty() || !hasValidConfiguration(getConfigAs(SinopeConfig.class))) {
            return;
        }
        synchronized (schedulerLock) {
            if (!isActiveGeneration(generation) || searching || pairing) {
                return;
            }
            ExecutorService executor = ensureIoExecutorLocked();
            try {
                executor.submit(() -> flushPendingThermostatCommands(generation));
            } catch (RejectedExecutionException e) {
                logger.debug("Deferred command flush rejected because I/O executor was shut down");
            }
        }
    }

    private void flushPendingThermostatCommands(long generation) {
        for (SinopeThermostatHandler thermostatHandler : thermostatHandlers) {
            if (!isActiveGeneration(generation) || searching || pairing) {
                return;
            }
            thermostatHandler.flushPendingCommands();
        }
    }

    public Socket getClientSocket() throws UnknownHostException, IOException {
        return acquireClientConnection(null).socket();
    }

    private void handleCommunicationError(long generation, long scanGen, @Nullable Socket failedSocket) {
        Socket socketToClose = null;
        boolean shouldReportError = false;
        long errorEpoch;
        synchronized (socketOwnershipLock) {
            if (!isActiveGeneration(generation) || searching || pairing || searchGeneration.get() != scanGen) {
                return;
            }
            if (failedSocket != null) {
                if (clientSocketRef.compareAndSet(failedSocket, null)) {
                    socketToClose = failedSocket;
                    connectionEpoch++;
                    shouldReportError = true;
                }
            } else if (clientSocketRef.get() == null) {
                shouldReportError = true;
            }
            errorEpoch = connectionEpoch;
        }
        closeQuietly(socketToClose);
        if (shouldReportError) {
            publishConnectionStatus(generation, scanGen, errorEpoch, ThingStatus.OFFLINE,
                    ThingStatusDetail.COMMUNICATION_ERROR, null);
        }
    }

    public void setCommunicationError(boolean hasError) {
        if (!hasValidConfiguration(getConfigAs(SinopeConfig.class))) {
            return;
        }
        long generation;
        long scanGen;
        long epoch;
        Socket currentSocket = null;
        synchronized (socketOwnershipLock) {
            generation = lifecycleGeneration.get();
            scanGen = searchGeneration.get();
            if (!isActiveGeneration(generation) || searching || pairing) {
                return;
            }
            if (hasError) {
                currentSocket = clientSocketRef.getAndSet(null);
                connectionEpoch++;
            }
            epoch = connectionEpoch;
        }
        if (hasError) {
            closeQuietly(currentSocket);
            publishConnectionStatus(generation, scanGen, epoch, ThingStatus.OFFLINE,
                    ThingStatusDetail.COMMUNICATION_ERROR, null);
        } else {
            publishConnectionStatus(generation, scanGen, epoch, ThingStatus.ONLINE, ThingStatusDetail.NONE, null);
            schedulePoll(generation);
        }
    }
}

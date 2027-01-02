/*
 * Copyright (c) 2010-2027 Contributors to the openHAB project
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
package org.openhab.binding.lutron.internal.handler;

import static org.openhab.binding.lutron.internal.LutronBindingConstants.*;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.InetSocketAddress;
import java.net.UnknownHostException;
import java.security.KeyManagementException;
import java.security.KeyStore;
import java.security.KeyStoreException;
import java.security.NoSuchAlgorithmException;
import java.security.UnrecoverableKeyException;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.util.AbstractMap.SimpleEntry;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLException;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.lutron.internal.config.LeapBridgeConfig;
import org.openhab.binding.lutron.internal.discovery.LeapDeviceDiscoveryService;
import org.openhab.binding.lutron.internal.protocol.DeviceCommand;
import org.openhab.binding.lutron.internal.protocol.FanSpeedType;
import org.openhab.binding.lutron.internal.protocol.GroupCommand;
import org.openhab.binding.lutron.internal.protocol.LutronCommandNew;
import org.openhab.binding.lutron.internal.protocol.OutputCommand;
import org.openhab.binding.lutron.internal.protocol.TunableLightCommand;
import org.openhab.binding.lutron.internal.protocol.leap.LeapCommand;
import org.openhab.binding.lutron.internal.protocol.leap.LeapMessageParser;
import org.openhab.binding.lutron.internal.protocol.leap.LeapMessageParserCallbacks;
import org.openhab.binding.lutron.internal.protocol.leap.Request;
import org.openhab.binding.lutron.internal.protocol.leap.dto.Area;
import org.openhab.binding.lutron.internal.protocol.leap.dto.AwayStatus;
import org.openhab.binding.lutron.internal.protocol.leap.dto.ButtonGroup;
import org.openhab.binding.lutron.internal.protocol.leap.dto.ButtonGroupExpanded;
import org.openhab.binding.lutron.internal.protocol.leap.dto.ButtonStatus;
import org.openhab.binding.lutron.internal.protocol.leap.dto.ColorTuningStatus;
import org.openhab.binding.lutron.internal.protocol.leap.dto.Device;
import org.openhab.binding.lutron.internal.protocol.leap.dto.DeviceStatus;
import org.openhab.binding.lutron.internal.protocol.leap.dto.LedStatus;
import org.openhab.binding.lutron.internal.protocol.leap.dto.OccupancyGroup;
import org.openhab.binding.lutron.internal.protocol.leap.dto.Project;
import org.openhab.binding.lutron.internal.protocol.leap.dto.VirtualButton;
import org.openhab.binding.lutron.internal.protocol.leap.dto.Zone;
import org.openhab.binding.lutron.internal.protocol.leap.dto.ZoneExpanded;
import org.openhab.binding.lutron.internal.protocol.leap.dto.ZoneStatus;
import org.openhab.binding.lutron.internal.protocol.lip.LutronCommandType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.binding.ThingHandler;
import org.openhab.core.thing.binding.ThingHandlerService;
import org.openhab.core.types.Command;
import org.openhab.core.types.RefreshType;
import org.openhab.core.types.State;
import org.openhab.core.types.UnDefType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Bridge handler responsible for communicating with Lutron hubs that support the LEAP protocol, such as Caseta and
 * RA2 Select.
 *
 * @author Bob Adair - Initial contribution
 * @author Cody Cutrer - Automatic connection recovery
 * @author Christopher Smith - Smart Away, battery status, processor zones, keypads and scene names
 */
@NonNullByDefault
public class LeapBridgeHandler extends LutronBridgeHandler implements LeapMessageParserCallbacks {
    private static final int DEFAULT_RECONNECT_MINUTES = 5;
    // pylutron-caseta also pings every minute
    private static final int DEFAULT_HEARTBEAT_MINUTES = 1;
    private static final int CONNECTION_TIMEOUT_MILLIS = 30_000;
    private static final long KEEPALIVE_TIMEOUT_SECONDS = 30;
    // Battery levels change slowly, and it is not known whether the bridge reports a change to subscribers
    private static final long BATTERY_READ_HOURS = 24;
    private static final String UNKNOWN_BATTERY_LEVEL = "Unknown";

    private static final String OPEN_CLOSE_STOP = "OpenCloseStop";
    private static final String STATUS_INITIALIZING = "Initializing";
    // Processor-based systems describe their loads by area and zone, unlike the Caseta Smart Bridge
    private static final Set<String> PROCESSOR_PROJECTS = Set.of("Lutron RadioRA 3 Project", "Lutron HWQS Project",
            "Lutron Athena Project");

    /** Keypad device types of processors, as pylutron-caseta lists them, plus the international seeTouch keypad */
    public static final Set<String> KEYPAD_DEVICE_TYPES = Set.of("SeeTouchTabletopKeypad", "SunnataKeypad",
            "SunnataHybridKeypad", "SeeTouchHybridKeypad", "SeeTouchKeypad", "SeeTouchInternational", "HomeownerKeypad",
            "GrafikTHybridKeypad", "AlisseKeypad", "PalladiomKeypad", "PhantomKeypad");
    private static final Set<String> PICO_DEVICE_TYPES = Set.of("Pico1Button", "Pico2Button", "Pico2ButtonRaiseLower",
            "Pico3Button", "Pico3ButtonRaiseLower", "Pico4Button", "Pico4ButtonScene", "Pico4ButtonZone",
            "PaddleSwitchPico");

    /**
     * A keypad button that a processor reports in an expanded button group.
     *
     * @param led the ID of the button's LED, or 0 if it has none
     */
    public record KeypadButton(int button, String label, int led) {
    }

    private final Logger logger = LoggerFactory.getLogger(LeapBridgeHandler.class);

    private @NonNullByDefault({}) LeapBridgeConfig config;
    private int reconnectInterval;
    private int heartbeatInterval;
    private int sendDelay;
    private volatile boolean isProcessor = false;
    // Set once the project of the current connection is read, so that isProcessor is valid
    private volatile boolean projectKnown = false;
    // Set once the status list of every device arrives on the current connection
    private volatile boolean batteryLevelsRead = false;

    private @NonNullByDefault({}) SSLSocketFactory sslsocketfactory;
    private @Nullable SSLSocket sslsocket;
    private @Nullable SSLSocket connectingSocket;
    private boolean connectedOnce;
    private boolean connectionInitialized;
    // Workers and timer callbacks retain the generation of the connection attempt that started them.
    private long connectionGeneration;
    private long lifecycleGeneration;
    private @Nullable InetSocketAddress processorAddress;

    private @NonNullByDefault({}) LeapMessageParser leapMessageParser;

    private final LeapSendQueue sendQueue = new LeapSendQueue();

    private final ScheduledExecutorService connectionScheduler;

    private @Nullable Thread senderThread;
    private @Nullable Thread readerThread;

    private @Nullable ScheduledFuture<?> keepAliveJob;
    private @Nullable ScheduledFuture<?> batteryReadJob;
    private @Nullable ScheduledFuture<?> keepAliveReconnectJob;
    private @Nullable ScheduledFuture<?> connectRetryJob;
    private long keepAliveSequence;

    private final Map<Integer, Integer> zoneToDevice = new HashMap<>();
    private final Map<Integer, Integer> deviceToZone = new HashMap<>();
    private final Object zoneMapsLock = new Object();
    // Zones of a processor by ID, read per area. Processors number devices and zones from one sequence, so a zone that
    // no device claims, such as a panel load or a Ketra lamp, is addressed by its zone ID. Guarded by zoneMapsLock.
    private final Map<Integer, Zone> processorZones = new HashMap<>();

    private final Object zoneIdToNameLock = new Object();
    private final Map<Integer, String> zoneIdToName = new HashMap<>();
    public final Object areaIdToNameLock = new Object();
    public final Map<Integer, String> areaIdToName = new HashMap<>();

    private @Nullable Map<Integer, List<Integer>> deviceButtonMap;
    private Map<Integer, Integer> buttonToDevice = new HashMap<>();
    private final Object deviceButtonMapLock = new Object();
    // Buttons of processor keypads and Picos, which /buttongroup does not list, in the order of their index. Guarded by
    // deviceButtonMapLock.
    private final Map<Integer, List<KeypadButton>> expandedButtons = new HashMap<>();
    private final Map<Integer, Integer> expandedButtonToDevice = new HashMap<>();
    private final Map<Integer, Integer> ledToDevice = new HashMap<>();
    // Devices whose buttons and LEDs are subscribed on the current connection
    private final Set<Integer> subscribedKeypads = new HashSet<>();
    // Names of the programmed virtual buttons (scenes), by button number
    private volatile Map<Integer, String> sceneNames = Map.of();

    private volatile boolean deviceDataLoaded = false;
    private volatile boolean buttonDataLoaded = false;

    // Searched by the current integration ID, because an edit of a child changes its ID without a call to this handler
    private final CopyOnWriteArrayList<LutronHandler> childHandlers = new CopyOnWriteArrayList<>();
    private final CopyOnWriteArrayList<OGroupHandler> groupHandlers = new CopyOnWriteArrayList<>();
    // Last battery level reported for each device, for handlers that initialize after the report
    private final Map<Integer, String> batteryLevels = new ConcurrentHashMap<>();

    private @Nullable LeapDeviceDiscoveryService discoveryService;

    public void setDiscoveryService(LeapDeviceDiscoveryService discoveryService) {
        this.discoveryService = discoveryService;
    }

    public LeapBridgeHandler(Bridge bridge) {
        this(bridge, null);
    }

    LeapBridgeHandler(Bridge bridge, @Nullable ScheduledExecutorService connectionScheduler) {
        super(bridge);
        this.connectionScheduler = connectionScheduler == null ? scheduler : connectionScheduler;
        leapMessageParser = new LeapMessageParser(this);
    }

    @Override
    public Collection<Class<? extends ThingHandlerService>> getServices() {
        return Collections.singleton(LeapDeviceDiscoveryService.class);
    }

    @Override
    public synchronized void initialize() {
        if (connectRetryJob != null || sslsocket != null) {
            return;
        }
        SSLContext sslContext;

        batteryLevels.clear();
        batteryLevelsRead = false;

        // Children stay registered: editing the bridge Thing initializes this handler again but not its children, so
        // they would not register again. childHandlerDisposed() removes them.
        config = getConfigAs(LeapBridgeConfig.class);
        String keystorePassword = (config.keystorePassword == null) ? "" : config.keystorePassword;

        String ipAddress = config.ipAddress;
        if (ipAddress == null || ipAddress.isEmpty()) {
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "bridge address not specified");
            return;
        }

        if (config.port < 0 || config.port > 65535) {
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "@text/offline.config-error-invalid-port");
            return;
        }

        InetSocketAddress processorAddress = InetSocketAddress.createUnresolved(ipAddress, config.port);
        if (!Objects.equals(processorAddress, this.processorAddress)) {
            // Commands that children sent since dispose() were meant for the devices of the earlier processor
            forgetProcessor();
            this.processorAddress = processorAddress;
        }

        reconnectInterval = (config.reconnect > 0) ? config.reconnect : DEFAULT_RECONNECT_MINUTES;
        heartbeatInterval = (config.heartbeat > 0) ? config.heartbeat : DEFAULT_HEARTBEAT_MINUTES;
        sendDelay = (config.delay < 0) ? 0 : config.delay;

        if (config.keystore == null || keystorePassword == null) {
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "Keystore/keystore password not configured");
            return;
        } else {
            try (FileInputStream keystoreInputStream = new FileInputStream(config.keystore)) {
                logger.trace("Initializing keystore");
                KeyStore keystore = KeyStore.getInstance(KeyStore.getDefaultType());

                keystore.load(keystoreInputStream, keystorePassword.toCharArray());

                logger.trace("Initializing SSL Context");
                KeyManagerFactory kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
                kmf.init(keystore, keystorePassword.toCharArray());

                TrustManager[] trustManagers;
                if (config.certValidate) {
                    // Use default trust manager which will attempt to validate server certificate from hub
                    TrustManagerFactory tmf = TrustManagerFactory
                            .getInstance(TrustManagerFactory.getDefaultAlgorithm());
                    tmf.init(keystore);
                    trustManagers = tmf.getTrustManagers();
                } else {
                    // Use no-op trust manager which will not verify certificates
                    trustManagers = defineNoOpTrustManager();
                }

                sslContext = SSLContext.getInstance("TLS");
                sslContext.init(kmf.getKeyManagers(), trustManagers, null);

                sslsocketfactory = sslContext.getSocketFactory();
            } catch (FileNotFoundException e) {
                updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "Keystore file not found");
                return;
            } catch (CertificateException e) {
                updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "Certificate exception");
                return;
            } catch (UnrecoverableKeyException e) {
                updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "Key unrecoverable with supplied password");
                return;
            } catch (KeyManagementException e) {
                updateStatus(ThingStatus.OFFLINE, "Key management exception");
                logger.debug("Key management exception", e);
                return;
            } catch (KeyStoreException | NoSuchAlgorithmException | IOException e) {
                updateStatus(ThingStatus.OFFLINE, "Error initializing keystore");
                logger.debug("Error initializing keystore", e);
                return;
            }
        }

        scheduleConnect(0);
        updateStatus(ThingStatus.OFFLINE, "Connecting");
    }

    private void forgetProcessor() {
        synchronized (deviceButtonMapLock) {
            deviceButtonMap = null;
            buttonToDevice = new HashMap<>();
            expandedButtons.clear();
            expandedButtonToDevice.clear();
            ledToDevice.clear();
            sendQueue.clear();
        }
    }

    /**
     * Return a no-op SSL trust manager which will not verify server or client certificates.
     */
    private TrustManager[] defineNoOpTrustManager() {
        return new TrustManager[] { new X509TrustManager() {
            @Override
            public void checkClientTrusted(final X509Certificate @Nullable [] chain, final @Nullable String authType) {
                logger.debug("Assuming client certificate is valid");
                if (chain != null && logger.isTraceEnabled()) {
                    for (int cert = 0; cert < chain.length; cert++) {
                        logger.trace("Subject DN: {}", chain[cert].getSubjectX500Principal().getName());
                        logger.trace("Issuer DN: {}", chain[cert].getIssuerX500Principal().getName());
                        logger.trace("Serial number: {}", chain[cert].getSerialNumber());
                    }
                }
            }

            @Override
            public void checkServerTrusted(final X509Certificate @Nullable [] chain, final @Nullable String authType) {
                logger.debug("Assuming server certificate is valid");
                if (chain != null && logger.isTraceEnabled()) {
                    for (int cert = 0; cert < chain.length; cert++) {
                        logger.trace("Subject DN: {}", chain[cert].getSubjectX500Principal().getName());
                        logger.trace("Issuer DN: {}", chain[cert].getIssuerX500Principal().getName());
                        logger.trace("Serial number: {}", chain[cert].getSerialNumber());
                    }
                }
            }

            @Override
            public X509Certificate @Nullable [] getAcceptedIssuers() {
                return null;
            }
        } };
    }

    // Lets reconnect tests (package-private) inject mock sockets.
    SSLSocket createSocket(SSLSocketFactory factory) throws IOException {
        return (SSLSocket) factory.createSocket();
    }

    private void connect(long generation) {
        LeapBridgeConfig config;
        SSLSocketFactory factory;
        synchronized (this) {
            if (generation != connectionGeneration) {
                return;
            }
            config = this.config;
            factory = sslsocketfactory;
        }

        SSLSocket socket = null;
        try {
            String address = config.ipAddress;
            if (address == null) {
                return;
            }
            logger.debug("Opening SSL connection to {}:{}", address, config.port);
            SSLSocket candidate = createSocket(factory);
            socket = candidate;
            synchronized (this) {
                if (generation != connectionGeneration) {
                    return;
                }
                connectingSocket = candidate;
            }
            candidate.connect(new InetSocketAddress(address, config.port), CONNECTION_TIMEOUT_MILLIS);
            candidate.setSoTimeout(CONNECTION_TIMEOUT_MILLIS);
            candidate.startHandshake();
            candidate.setSoTimeout(0);
            BufferedWriter writer = new BufferedWriter(new OutputStreamWriter(candidate.getOutputStream()));
            BufferedReader reader = new BufferedReader(new InputStreamReader(candidate.getInputStream()));

            synchronized (this) {
                if (generation == connectionGeneration) {
                    connectingSocket = null;
                    connectRetryJob = null;
                    startConnection(generation, candidate, reader, writer);
                    socket = null;
                }
            }
        } catch (UnknownHostException e) {
            connectFailed(generation, e, true);
        } catch (IOException e) {
            connectFailed(generation, e, false);
        } finally {
            closeSocket(socket);
        }
    }

    private synchronized void connectFailed(long generation, IOException error, boolean unknownHost) {
        if (generation != connectionGeneration) {
            return;
        }
        connectingSocket = null;
        if (unknownHost && !connectedOnce) {
            connectRetryJob = null;
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "@text/offline.config-error-unknown-host");
        } else {
            scheduleConnect(reconnectInterval);
            if (error instanceof SSLException) {
                logger.warn("Error opening SSL connection: {}", error.getMessage());
                updateStatus(ThingStatusDetail.COMMUNICATION_ERROR, "Error opening SSL connection. Check log.");
            } else {
                logger.debug("Error opening SSL connection: {}", error.getMessage());
                updateStatus(ThingStatusDetail.COMMUNICATION_ERROR, "Error opening SSL connection");
            }
        }
    }

    private void startConnection(long generation, SSLSocket socket, BufferedReader reader, BufferedWriter writer) {
        sslsocket = socket;
        leapMessageParser.reset();
        connectedOnce = true;
        Thread readerThread = new Thread(() -> readerThreadJob(generation, reader),
                "OH-binding-" + getThing().getUID() + "-BridgeReader");
        readerThread.setDaemon(true);
        this.readerThread = readerThread;

        long lifecycle = lifecycleGeneration;
        Thread senderThread = new Thread(() -> senderThreadJob(generation, lifecycle, writer),
                "OH-binding-" + getThing().getUID() + "-BridgeSender");
        senderThread.setDaemon(true);
        this.senderThread = senderThread;

        keepAliveJob = connectionScheduler.scheduleWithFixedDelay(() -> sendKeepAlive(generation), heartbeatInterval,
                heartbeatInterval, TimeUnit.MINUTES);
        batteryReadJob = connectionScheduler.scheduleWithFixedDelay(() -> readBatteryLevels(generation),
                BATTERY_READ_HOURS, BATTERY_READ_HOURS, TimeUnit.HOURS);
        readerThread.start();
        senderThread.start();
        updateStatus(ThingStatus.OFFLINE, STATUS_INITIALIZING);
    }

    /**
     * Called by connect() and discovery service to request fresh discovery data
     */
    public void queryDiscoveryData() {
        sendCommand(new LeapCommand(Request.getAreas()));

        if (!isProcessor) {
            sendCommand(new LeapCommand(Request.getDevices()));
        } else {
            sendCommand(new LeapCommand(Request.getZoneStatuses()));
            sendCommand(new LeapCommand(Request.getDevices(false)));
        }
        sendCommand(new LeapCommand(Request.getOccupancyGroups()));
    }

    private void scheduleConnect(long waitMinutes) {
        long generation = ++connectionGeneration;
        logger.debug("Scheduling connection attempt in {} minutes", waitMinutes);
        connectRetryJob = connectionScheduler.schedule(() -> connect(generation), waitMinutes, TimeUnit.MINUTES);
    }

    private void disconnect() {
        ScheduledFuture<?> keepAliveJob = this.keepAliveJob;
        if (keepAliveJob != null) {
            keepAliveJob.cancel(false);
            this.keepAliveJob = null;
        }
        ScheduledFuture<?> batteryReadJob = this.batteryReadJob;
        if (batteryReadJob != null) {
            batteryReadJob.cancel(false);
            this.batteryReadJob = null;
        }
        cancelKeepAliveTimeout();

        SSLSocket socket = sslsocket;
        sslsocket = null;
        Thread senderThread = this.senderThread;
        this.senderThread = null;
        if (senderThread != null && !senderThread.equals(Thread.currentThread())) {
            senderThread.interrupt();
        }
        Thread readerThread = this.readerThread;
        this.readerThread = null;
        if (readerThread != null && !readerThread.equals(Thread.currentThread())) {
            readerThread.interrupt();
        }
        closeSocket(socket);
        connectionInitialized = false;
        deviceDataLoaded = false;
        buttonDataLoaded = false;
        projectKnown = false;
        // The bridge sends all levels again on the next connection
        batteryLevels.clear();
        batteryLevelsRead = false;
        // The zone of a device can change until the next connection, for example when a project transfer drops this one
        sendQueue.holdOutputs();
        synchronized (zoneMapsLock) {
            zoneToDevice.clear();
            deviceToZone.clear();
            processorZones.clear();
        }
    }

    private void closeSocket(@Nullable SSLSocket socket) {
        if (socket != null) {
            try {
                socket.close();
            } catch (IOException e) {
                logger.debug("Error closing SSL socket: {}", e.getMessage());
            }
        }
    }

    private synchronized void reconnect(long generation) {
        if (generation != connectionGeneration) {
            return;
        }
        long waitMinutes = connectionInitialized ? 0 : reconnectInterval;
        logger.debug("Connection lost, reconnecting to the bridge in {} minutes", waitMinutes);
        disconnect();
        scheduleConnect(waitMinutes);
        updateStatus(ThingStatusDetail.COMMUNICATION_ERROR, "@text/offline.connection-lost");
    }

    private synchronized void handleSendFailure(long generation, long lifecycle, LeapSendQueue.Entry entry) {
        if (lifecycle == lifecycleGeneration) {
            // A reader or heartbeat may already have started the next connection.
            sendQueue.putBack(entry);
            reconnect(generation);
        }
    }

    private void senderThreadJob(long generation, long lifecycle, BufferedWriter writer) {
        // Each connection starts with its own project request, independent of queued commands.
        try {
            writeCommand(writer, new LeapCommand(Request.getProject()));
        } catch (IOException e) {
            logger.debug("I/O error while requesting project data: {}", e.getMessage());
            reconnect(generation);
            return;
        }

        try {
            while (!Thread.currentThread().isInterrupted()) {
                if (sendDelay > 0) {
                    Thread.sleep(sendDelay); // introduce delay to throttle send rate
                }
                LeapSendQueue.Entry entry = sendQueue.take();
                LeapCommand command;
                synchronized (this) {
                    // Interrupting the sender can race with a command becoming available in the queue.
                    if (generation != connectionGeneration) {
                        if (lifecycle == lifecycleGeneration) {
                            sendQueue.putBack(entry);
                        }
                        return;
                    }
                    command = toRequest(entry);
                }
                if (command == null) {
                    continue;
                }
                try {
                    writeCommand(writer, command);
                } catch (IOException e) {
                    logger.debug("I/O error while sending: {}", e.getMessage());
                    handleSendFailure(generation, lifecycle, entry);
                    return;
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private @Nullable LeapCommand toRequest(LeapSendQueue.Entry entry) {
        return switch (entry) {
            case LeapSendQueue.RequestEntry request -> request.request();
            case LeapSendQueue.OutputEntry output ->
                output.command().leapCommand(this, deviceToZone(output.command().getIntegrationId()));
        };
    }

    private void writeCommand(BufferedWriter writer, LeapCommand command) throws IOException {
        logger.trace("Sending command {}", command);
        writer.write(command.toString() + "\n");
        writer.flush();
    }

    private void readerThreadJob(long generation, BufferedReader reader) {
        try {
            String message;
            while ((message = reader.readLine()) != null) {
                synchronized (this) {
                    if (generation != connectionGeneration) {
                        return;
                    }
                    leapMessageParser.handleMessage(message);
                }
            }
            logger.debug("End of input stream detected");
        } catch (IOException e) {
            logger.debug("I/O error while reading from stream: {}", e.getMessage());
        } catch (RuntimeException e) {
            logger.warn("Runtime exception in reader thread", e);
        }
        reconnect(generation);
    }

    /**
     * Called if NoContent response received for a buttongroup read request. Creates empty deviceButtonMap.
     */
    @Override
    public void handleEmptyButtonGroupDefinition() {
        logger.debug("No content in button group definition. Creating empty deviceButtonMap.");
        Map<Integer, List<Integer>> deviceButtonMap = new HashMap<>();
        synchronized (deviceButtonMapLock) {
            buttonToDevice.clear();
            this.deviceButtonMap = deviceButtonMap;
            buttonDataLoaded = true;
        }
        checkInitialized();
    }

    /**
     * Set state to online if offline/initializing and all required initialization info is loaded.
     * Currently this means device (zone) and button group data.
     */
    private void checkInitialized() {
        ThingStatusInfo statusInfo = getThing().getStatusInfo();
        if (statusInfo.getStatus() == ThingStatus.OFFLINE && STATUS_INITIALIZING.equals(statusInfo.getDescription())) {
            if (deviceDataLoaded && buttonDataLoaded) {
                connectionInitialized = true;
                updateStatus(ThingStatus.ONLINE);
            }
        }
    }

    /**
     * Notify child thing handler of a zonelevel update from a received zone status message.
     */
    @Override
    public void handleZoneUpdate(ZoneStatus zoneStatus) {
        logger.trace("Zone: {} level: {}", zoneStatus.getZone(), zoneStatus.level);
        Integer integrationId = zoneToDevice(zoneStatus.getZone());

        if (integrationId == null) {
            logger.debug("Unable to map zone {} to device", zoneStatus.getZone());
            return;
        }
        logger.trace("Zone {} mapped to device id {}", zoneStatus.getZone(), integrationId);

        // dispatch update to proper thing handler
        LutronHandler handler = findThingHandler(integrationId);
        if (handler != null) {
            if (zoneStatus.ccoLevel != null) {
                // A CCO zone reports Closed or Open instead of a level
                handler.handleUpdate(LutronCommandType.OUTPUT, OutputCommand.ACTION_STATE.toString(),
                        "Closed".equals(zoneStatus.ccoLevel) ? "100" : "0");
            } else if (zoneStatus.fanSpeed != null) {
                // handle fan controller
                FanSpeedType fanSpeed = zoneStatus.fanSpeed;
                try {
                    handler.handleUpdate(LutronCommandType.OUTPUT, OutputCommand.ACTION_ZONELEVEL.toString(),
                            Integer.valueOf(fanSpeed.speed()).toString());
                } catch (NumberFormatException e) {
                    logger.warn("Number format exception parsing update");
                } catch (RuntimeException e) {
                    logger.warn("Runtime exception while processing update");
                }
            } else {
                // handle switch/dimmer/shade/blind
                try {
                    Integer level = zoneStatus.level;
                    if (level != null) {
                        handler.handleUpdate(LutronCommandType.OUTPUT, OutputCommand.ACTION_ZONELEVEL.toString(),
                                level.toString());
                    }
                    Integer tilt = zoneStatus.tilt;
                    if (level == null && tilt == null && handler instanceof ShadeHandler shade
                            && !Boolean.FALSE.equals(isPositionless(integrationId))) {
                        shade.handleStatusWithoutPosition();
                    }
                    if (tilt != null) {
                        handler.handleUpdate(LutronCommandType.OUTPUT, OutputCommand.ACTION_TILTLEVEL.toString(),
                                tilt.toString());
                    }
                } catch (NumberFormatException e) {
                    logger.warn("Number format exception parsing update");
                } catch (RuntimeException e) {
                    logger.warn("Runtime exception while processing update");
                }
            }
            ColorTuningStatus colorTuning = zoneStatus.colorTuningStatus;
            if (colorTuning != null && handler instanceof TunableLightHandler tunableLight) {
                tunableLight.handleColorTuning(colorTuning);
            }
        } else {
            logger.debug("No thing configured for integration ID {}", integrationId);
        }
    }

    /**
     * Notify child group handler of a received occupancy group update.
     *
     * @param occupancyStatus
     * @param groupNumber
     */
    @Override
    public void handleGroupUpdate(int groupNumber, String occupancyStatus) {
        logger.trace("Group {} state update: {}", groupNumber, occupancyStatus);

        // dispatch update to proper handler
        OGroupHandler handler = findGroupHandler(groupNumber);
        if (handler != null) {
            try {
                switch (occupancyStatus) {
                    case "Occupied":
                        handler.handleUpdate(LutronCommandType.GROUP, GroupCommand.ACTION_GROUPSTATE.toString(),
                                GroupCommand.STATE_GRP_OCCUPIED.toString());
                        break;
                    case "Unoccupied":
                        handler.handleUpdate(LutronCommandType.GROUP, GroupCommand.ACTION_GROUPSTATE.toString(),
                                GroupCommand.STATE_GRP_UNOCCUPIED.toString());
                        break;
                    case "Unknown":
                        handler.handleUpdate(LutronCommandType.GROUP, GroupCommand.ACTION_GROUPSTATE.toString(),
                                GroupCommand.STATE_GRP_UNKNOWN.toString());
                        break;
                    default:
                        logger.debug("Unexpected occupancy status: {}", occupancyStatus);
                        return;
                }
            } catch (NumberFormatException e) {
                logger.warn("Number format exception parsing update");
            } catch (RuntimeException e) {
                logger.warn("Runtime exception while processing update");
            }
        } else {
            logger.debug("No group thing configured for group ID {}", groupNumber);
        }
    }

    @Override
    public void handleMultipleButtonGroupDefinition(List<ButtonGroup> buttonGroupList) {
        Map<Integer, List<Integer>> deviceButtonMap = new HashMap<>();
        Map<Integer, Integer> buttonToDevice = new HashMap<>();

        for (ButtonGroup buttonGroup : buttonGroupList) {
            int parentDevice = buttonGroup.getParentDevice();
            logger.trace("Found ButtonGroup: {} parent device: {}", buttonGroup.getButtonGroup(), parentDevice);
            List<Integer> buttonList = buttonGroup.getButtonList();
            // A device such as a keypad can have several button groups; keep the buttons of all of them.
            List<Integer> deviceButtons = deviceButtonMap.get(parentDevice);
            if (deviceButtons == null) {
                deviceButtons = new ArrayList<>();
                deviceButtonMap.put(parentDevice, deviceButtons);
            }
            deviceButtons.addAll(buttonList);
            for (Integer buttonId : buttonList) {
                buttonToDevice.put(buttonId, parentDevice);
                sendCommand(new LeapCommand(Request.subscribeButtonStatus(buttonId)));
            }
        }
        synchronized (deviceButtonMapLock) {
            this.deviceButtonMap = deviceButtonMap;
            this.buttonToDevice = buttonToDevice;
            buttonDataLoaded = true;
        }
        checkInitialized();
    }

    @Override
    public void handleDeviceDefinition(Device device) {
        synchronized (zoneMapsLock) {
            int deviceId = device.getDevice();
            int zoneId = device.getZone();

            if (zoneId > 0 && deviceId > 0 && claimsZone(device)) {
                zoneToDevice.put(zoneId, deviceId);
                deviceToZone.put(deviceId, zoneId);
            }

            if (deviceId == 1 || device.isThisDevice) {
                setBridgeProperties(device);
            }
        }

        checkInitialized();

        LeapDeviceDiscoveryService discoveryService = this.discoveryService;
        if (discoveryService != null) {
            discoveryService.processDeviceDefinitions(Arrays.asList(device), zoneIdToName, areaIdToName);
        }
    }

    /**
     * The read of the bridge's own device answers before the full device list. Going online on it would let children
     * query their zones before the zone maps are filled, so it only sets the bridge properties.
     */
    @Override
    public void handleThisDeviceDefinition(List<Device> deviceList) {
        deviceList.forEach(this::setBridgeProperties);
        LeapDeviceDiscoveryService discoveryService = this.discoveryService;
        if (discoveryService != null) {
            discoveryService.processDeviceDefinitions(deviceList, zoneIdToName, areaIdToName);
        }
    }

    @Override
    public void handleMultipleDeviceDefinition(List<Device> deviceList) {
        synchronized (zoneMapsLock) {
            zoneToDevice.clear();
            deviceToZone.clear();
            for (Device device : deviceList) {
                Integer zoneid = device.getZone();
                Integer deviceid = device.getDevice();
                logger.trace("Found device: {} id: {} zone: {}", device.name, deviceid, zoneid);
                if (zoneid > 0 && deviceid > 0 && claimsZone(device)) {
                    zoneToDevice.put(zoneid, deviceid);
                    deviceToZone.put(deviceid, zoneid);
                }
                if (deviceid == 1 || device.isThisDevice) { // ID 1 is the bridge
                    setBridgeProperties(device);
                }
            }
        }
        deviceDataLoaded = true;
        releaseOutputs();
        checkInitialized();

        LeapDeviceDiscoveryService discoveryService = this.discoveryService;
        if (discoveryService != null) {
            discoveryService.processDeviceDefinitions(deviceList, zoneIdToName, areaIdToName);
        }
        discoverUnclaimedZones();

        if (isProcessor) {
            if (discoveryService != null) {
                discoveryService.processOccupancySensorAreas(deviceList, areaIdToName);
            }
            for (Device device : deviceList) {
                int deviceId = device.getDevice();
                String deviceType = device.deviceType;
                if (deviceId > 0 && deviceType != null
                        && (KEYPAD_DEVICE_TYPES.contains(deviceType) || PICO_DEVICE_TYPES.contains(deviceType))) {
                    sendCommand(new LeapCommand(Request.getExpandedButtonGroups(deviceId)));
                }
            }
        }
    }

    @Override
    public void handleMultipleButtonGroupExpandedDefinition(List<ButtonGroupExpanded> buttonGroups) {
        Map<Integer, List<KeypadButton>> byDevice = new HashMap<>();
        for (ButtonGroupExpanded group : buttonGroups) {
            int deviceId = group.getParentDevice();
            ButtonGroupExpanded.Button[] groupButtons = group.buttons;
            if (deviceId <= 0 || groupButtons == null) {
                continue;
            }
            List<KeypadButton> buttons = new ArrayList<>(byDevice.getOrDefault(deviceId, List.of()));
            Arrays.stream(groupButtons).sorted(Comparator.comparingInt(button -> button.buttonNumber))
                    .map(button -> new KeypadButton(button.getButton(), button.getLabel(), button.getLed()))
                    .forEach(buttons::add);
            byDevice.put(deviceId, buttons);
        }

        // A discovery scan reads the buttons again, so only subscribe and notify when something changed
        Set<Integer> toSubscribe = new HashSet<>();
        Set<Integer> changed = new HashSet<>();
        synchronized (deviceButtonMapLock) {
            for (Entry<Integer, List<KeypadButton>> entry : byDevice.entrySet()) {
                int deviceId = entry.getKey();
                if (!entry.getValue().equals(expandedButtons.get(deviceId))) {
                    changed.add(deviceId);
                }
                if (subscribedKeypads.add(deviceId) || changed.contains(deviceId)) {
                    toSubscribe.add(deviceId);
                }
                expandedButtonToDevice.values().removeIf(device -> device == deviceId);
                ledToDevice.values().removeIf(device -> device == deviceId);
                expandedButtons.put(deviceId, List.copyOf(entry.getValue()));
                for (KeypadButton button : entry.getValue()) {
                    expandedButtonToDevice.put(button.button(), deviceId);
                    if (button.led() > 0) {
                        ledToDevice.put(button.led(), deviceId);
                    }
                }
            }
        }

        for (Entry<Integer, List<KeypadButton>> entry : byDevice.entrySet()) {
            if (toSubscribe.contains(entry.getKey())) {
                for (KeypadButton button : entry.getValue()) {
                    sendCommand(new LeapCommand(Request.subscribeButtonStatus(button.button())));
                    if (button.led() > 0) {
                        sendCommand(new LeapCommand(Request.subscribeLedStatus(button.led())));
                    }
                }
            }
            if (changed.contains(entry.getKey())
                    && findThingHandler(entry.getKey()) instanceof LeapKeypadHandler keypad) {
                keypad.buttonsChanged();
            }
        }
    }

    @Override
    public void handleLedStatus(LedStatus ledStatus) {
        int led = ledStatus.getLed();
        int deviceId;
        int index;
        synchronized (deviceButtonMapLock) {
            Integer device = ledToDevice.get(led);
            List<KeypadButton> buttons = device == null ? null : expandedButtons.get(device);
            if (device == null || buttons == null) {
                logger.debug("Unable to map LED {} to device", led);
                return;
            }
            deviceId = device;
            index = 1;
            while (index <= buttons.size() && buttons.get(index - 1).led() != led) {
                index++;
            }
            if (index > buttons.size()) {
                logger.debug("LED {} is not among the buttons of device {}", led, device);
                return;
            }
        }
        LutronHandler handler = findThingHandler(deviceId);
        if (handler != null) {
            handler.handleUpdate(LutronCommandType.DEVICE, String.valueOf(index),
                    DeviceCommand.ACTION_LED_STATE.toString(),
                    ("On".equals(ledStatus.state) ? DeviceCommand.LED_ON : DeviceCommand.LED_OFF).toString());
        } else {
            logger.debug("No thing configured for integration ID {}", deviceId);
        }
    }

    @Override
    public void handleMultipleVirtualButtonDefinition(List<VirtualButton> virtualButtons) {
        Map<Integer, String> names = new HashMap<>();
        for (VirtualButton virtualButton : virtualButtons) {
            String name = virtualButton.name;
            // Like pylutron-caseta, skip the unnamed virtual buttons of scene Picos
            if (virtualButton.isProgrammed && name != null && !name.isBlank() && virtualButton.getButton() > 0) {
                names.put(virtualButton.getButton(), name);
            }
        }
        if (names.equals(sceneNames)) {
            return;
        }
        sceneNames = Map.copyOf(names);
        for (LutronHandler handler : childHandlers) {
            if (handler instanceof VirtualKeypadHandler virtualKeypad) {
                virtualKeypad.sceneNamesChanged();
            }
        }
    }

    /**
     * Returns the name of the scene of a virtual button, or null if the button is not programmed.
     */
    public @Nullable String getSceneName(int virtualButton) {
        return sceneNames.get(virtualButton);
    }

    /**
     * Returns whether the bridge is a RadioRA 3, HomeWorks QSX or Athena processor rather than a Caseta or RA2 Select
     * bridge.
     */
    public boolean isProcessor() {
        return isProcessor;
    }

    /**
     * Returns whether the bridge is known to be a Caseta or RA2 Select bridge, which lacks the processor features of
     * RadioRA 3, HomeWorks QSX and Athena. Until the project of the current connection is read, this is false.
     */
    public boolean isKnownNonProcessor() {
        return projectKnown && !isProcessor;
    }

    /**
     * Returns the buttons that a processor reports for a keypad or Pico, in the order of their index.
     */
    public List<KeypadButton> getKeypadButtons(int deviceId) {
        synchronized (deviceButtonMapLock) {
            return expandedButtons.getOrDefault(deviceId, List.of());
        }
    }

    /**
     * Returns the ID of the LED of the button at an index, counted from 1, or 0 if there is none.
     */
    public int getLed(int deviceId, int index) {
        List<KeypadButton> buttons = getKeypadButtons(deviceId);
        return index >= 1 && index <= buttons.size() ? buttons.get(index - 1).led() : 0;
    }

    @Override
    public void handleMultipleZoneExpandedUpdate(List<ZoneExpanded> expandedZones) {
        synchronized (zoneIdToNameLock) {
            zoneIdToName.clear();
            for (ZoneExpanded zone : expandedZones) {
                int zoneId = zone.zone.getZone();
                if (zoneId > 0) {
                    zoneIdToName.put(zoneId, zone.zone.name);
                }
            }
        }
    }

    @Override
    public void handleMultipleAreaDefinition(List<Area> areaList) {
        synchronized (areaIdToNameLock) {
            areaIdToName.clear();
            for (Area area : areaList) {
                int areaId = area.getArea();
                if (areaId > 0) {
                    logger.debug("area[{}] == {}", areaId, area.name);
                    areaIdToName.put(areaId, area.name);
                }
            }
        }

        LeapDeviceDiscoveryService discoveryService = this.discoveryService;
        if (discoveryService != null) {
            discoveryService.setAreas(areaList);
        }

        if (isProcessor) {
            for (Area area : areaList) {
                int areaId = area.getArea();
                if (areaId > 0) {
                    sendCommand(new LeapCommand(Request.getAssociatedZones(areaId)));
                }
            }
        }
    }

    @Override
    public void handleMultipleZoneDefinition(List<Zone> zones) {
        List<Integer> unclaimedZones = new ArrayList<>();
        synchronized (zoneMapsLock) {
            for (Zone zone : zones) {
                int zoneId = zone.getZone();
                if (zoneId > 0 && processorZones.put(zoneId, zone) == null && !zoneToDevice.containsKey(zoneId)) {
                    unclaimedZones.add(zoneId);
                }
            }
        }
        // The status of these zones arrived before they could be mapped, and their Things' queries were dropped
        for (int zoneId : unclaimedZones) {
            sendCommand(new LeapCommand(Request.getZoneStatus(zoneId)));
        }
        if (deviceDataLoaded) {
            releaseOutputs();
            discoverUnclaimedZones();
        }
    }

    /**
     * Lets the sender send the output commands that were held for the device list. A processor lists the zones of each
     * area separately, so a command for a zone that no device claims waits until that zone is known.
     */
    private void releaseOutputs() {
        if (isProcessor) {
            sendQueue.releaseOutputs(command -> deviceToZone(command.getIntegrationId()) != null);
        } else {
            sendQueue.releaseOutputs();
        }
    }

    /**
     * Proposes the processor zones that no device claims. Zones are only proposed after the device list is complete,
     * so that a zone of a discovered device is not proposed a second time.
     */
    private void discoverUnclaimedZones() {
        LeapDeviceDiscoveryService discoveryService = this.discoveryService;
        if (discoveryService == null) {
            return;
        }
        List<Zone> unclaimed = new ArrayList<>();
        synchronized (zoneMapsLock) {
            for (Entry<Integer, Zone> entry : processorZones.entrySet()) {
                if (!zoneToDevice.containsKey(entry.getKey())) {
                    unclaimed.add(entry.getValue());
                }
            }
        }
        if (!unclaimed.isEmpty()) {
            discoveryService.processZoneDefinitions(unclaimed, areaIdToName);
        }
    }

    @Override
    public void handleMultipleOccupancyGroupDefinition(List<OccupancyGroup> oGroupList) {
        LeapDeviceDiscoveryService discoveryService = this.discoveryService;
        if (discoveryService != null) {
            discoveryService.setOccupancyGroups(oGroupList);
        }
    }

    @Override
    public void handleProjectDefinition(Project project) {
        isProcessor = project.productType != null && PROCESSOR_PROJECTS.contains(project.productType);
        projectKnown = true;
        // Read the zones of the areas again on each connection, so that zones removed from the project are dropped
        synchronized (zoneMapsLock) {
            processorZones.clear();
        }
        synchronized (deviceButtonMapLock) {
            subscribedKeypads.clear();
        }

        if (project.masterDeviceList.devices.length > 0 && project.masterDeviceList.devices[0].href != null) {
            sendCommand(new LeapCommand(Request.getDevices(true)));
        }

        sendCommand(new LeapCommand(Request.getButtonGroups()));
        sendCommand(new LeapCommand(Request.getVirtualButtons()));
        queryDiscoveryData();

        if (!isProcessor) {
            logger.debug("Caseta Bridge Detected: {}", project.productType);
            // Smart Away and device status are read the way pylutron-caseta reads them, on Caseta bridges only
            sendCommand(new LeapCommand(Request.subscribeAwayStatus()));
            sendCommand(new LeapCommand(Request.subscribeDeviceStatus()));
            // A subscribe response is not paged, so a read gets the levels of every device
            sendCommand(new LeapCommand(Request.getDeviceStatuses()));
        } else {
            logger.debug("Detected a processor-based system: {}", project.productType);
            sendCommand(new LeapCommand(Request.subscribeZoneStatus()));
            // Processors report occupancy per area, as pylutron-caseta reads it
            sendCommand(new LeapCommand(Request.subscribeAreaStatus()));
        }
        sendCommand(new LeapCommand(Request.subscribeOccupancyGroupStatus()));
    }

    /**
     * Notify child thing handler of a button update.
     */
    @Override
    public void handleButtonStatus(ButtonStatus buttonStatus) {
        int buttonId = buttonStatus.getButton();
        logger.trace("Button: {} eventType: {}", buttonId, buttonStatus.buttonEvent.eventType);
        Entry<Integer, Integer> entry = buttonToDeviceAndIndex(buttonId);

        if (entry == null) {
            logger.debug("Unable to map button {} to device", buttonId);
            return;
        }
        int integrationId = entry.getKey();
        int index = entry.getValue();
        logger.trace("Button {} mapped to device id {}, index {}", buttonId, integrationId, index);

        int action;
        if ("Press".equals(buttonStatus.buttonEvent.eventType)) {
            action = DeviceCommand.ACTION_PRESS;
        } else if ("Release".equals(buttonStatus.buttonEvent.eventType)) {
            action = DeviceCommand.ACTION_RELEASE;
        } else if ("LongHold".equals(buttonStatus.buttonEvent.eventType)) {
            action = DeviceCommand.ACTION_HOLD;
        } else if ("MultiTap".equals(buttonStatus.buttonEvent.eventType)) {
            action = DeviceCommand.ACTION_DBLTAP;
        } else {
            logger.warn("Unrecognized button event {} for button {} on device {}", buttonStatus.buttonEvent.eventType,
                    index, integrationId);
            return;
        }

        // dispatch update to proper thing handler
        LutronHandler handler = findThingHandler(integrationId);
        if (handler != null) {
            try {
                handler.handleUpdate(LutronCommandType.DEVICE, String.valueOf(index), String.valueOf(action));
            } catch (NumberFormatException e) {
                logger.warn("Number format exception parsing update");
            } catch (RuntimeException e) {
                logger.warn("Runtime exception while processing update");
            }
        } else {
            logger.debug("No thing configured for integration ID {}", integrationId);
        }
    }

    @Override
    public void handleAwayStatus(AwayStatus awayStatus) {
        State state;
        if ("Enabled".equals(awayStatus.enabledState)) {
            state = OnOffType.ON;
        } else if ("Disabled".equals(awayStatus.enabledState)) {
            state = OnOffType.OFF;
        } else {
            logger.debug("Unknown Smart Away state {}", awayStatus.enabledState);
            state = UnDefType.UNDEF;
        }
        updateState(CHANNEL_SMART_AWAY, state);
    }

    @Override
    public void handleDeviceStatus(DeviceStatus deviceStatus) {
        int deviceId = deviceStatus.getDevice();
        DeviceStatus.BatteryStatus batteryStatus = deviceStatus.batteryStatus;
        String level = batteryStatus == null ? null : batteryStatus.levelState;
        if (deviceId <= 0 || level == null) {
            return;
        }
        batteryLevels.put(deviceId, level);
        if (findThingHandler(deviceId) instanceof PicoKeypadHandler pico) {
            pico.handleBatteryLevel(level);
        }
    }

    /**
     * Replaces the battery levels with those of a complete status list. A device that the list leaves out, or reports
     * without a battery level, has an unknown level, so a Pico that the bridge no longer reports does not keep showing
     * its last level.
     */
    @Override
    public void handleDeviceStatuses(List<DeviceStatus> deviceStatuses) {
        Set<Integer> reported = new HashSet<>();
        for (DeviceStatus deviceStatus : deviceStatuses) {
            DeviceStatus.BatteryStatus batteryStatus = deviceStatus.batteryStatus;
            if (batteryStatus != null && batteryStatus.levelState != null) {
                reported.add(deviceStatus.getDevice());
            }
            handleDeviceStatus(deviceStatus);
        }
        batteryLevels.keySet().retainAll(reported);
        batteryLevelsRead = true;
        for (LutronHandler child : childHandlers) {
            if (child instanceof PicoKeypadHandler pico && !reported.contains(pico.getIntegrationId())) {
                pico.handleBatteryLevel(UNKNOWN_BATTERY_LEVEL);
            }
        }
    }

    /**
     * Returns the last battery level the bridge reported for a device, such as Good, Low or Unknown. A device that
     * the last status list left out has the level Unknown. Before the first list of a connection arrives, the level
     * is null.
     */
    @Nullable
    String getBatteryLevel(int deviceId) {
        String level = batteryLevels.get(deviceId);
        return level == null && batteryLevelsRead ? UNKNOWN_BATTERY_LEVEL : level;
    }

    /**
     * Whether the bridge reports battery levels: true on a Caseta bridge, false on a processor, and null until the
     * project of the current connection is read.
     */
    @Nullable
    Boolean reportsBatteryLevels() {
        return projectKnown ? !isProcessor : null;
    }

    private synchronized void readBatteryLevels(long generation) {
        if (generation == connectionGeneration && !isProcessor) {
            sendCommand(new LeapCommand(Request.getDeviceStatuses()));
        }
    }

    @Override
    public void sendRequest(String request) {
        sendCommand(new LeapCommand(request));
    }

    @Override
    public synchronized void validMessageReceived(String communiqueType) {
        cancelKeepAliveTimeout();
    }

    /**
     * Set informational bridge properties from the Device entry for the hub/repeater
     */
    private void setBridgeProperties(Device device) {
        if ((device.getDevice() == 1 && device.repeaterProperties != null) || (device.isThisDevice)) {
            Map<String, String> properties = editProperties();
            if (device.name != null) {
                properties.put(PROPERTY_PRODTYP, device.name);
            }
            if (device.modelNumber != null) {
                properties.put(Thing.PROPERTY_MODEL_ID, device.modelNumber);
            }
            if (device.serialNumber != null) {
                properties.put(Thing.PROPERTY_SERIAL_NUMBER, device.serialNumber);
            }
            if (device.firmwareImage != null && device.firmwareImage.firmware != null
                    && device.firmwareImage.firmware.displayName != null) {
                properties.put(Thing.PROPERTY_FIRMWARE_VERSION, device.firmwareImage.firmware.displayName);
            }
            updateProperties(properties);
        }
    }

    /**
     * Queue a LeapCommand for transmission by the sender thread.
     */
    public void sendCommand(@Nullable LeapCommand command) {
        if (command != null) {
            sendQueue.add(command);
        }
    }

    /**
     * Queue a LutronCommand for transmission by the sender thread, which looks up the zone of an output or tunable
     * light command. Other
     * commands are converted into a LeapCommand here.
     */
    @Override
    public void sendCommand(LutronCommandNew command) {
        logger.trace("Received request to send Lutron command: {}", command);
        if (command instanceof OutputCommand outputCommand) {
            sendQueue.add(outputCommand);
        } else if (command instanceof TunableLightCommand tunableLightCommand) {
            sendQueue.add(tunableLightCommand);
        } else {
            // Queued under the lock of forgetProcessor(), so a button cannot come from an earlier processor
            synchronized (deviceButtonMapLock) {
                sendCommand(command.leapCommand(this, null));
            }
        }
    }

    /**
     * Returns LEAP button number for given integrationID and component. Returns 0 if button number cannot be
     * determined.
     */
    public int getButton(int integrationID, int component) {
        synchronized (deviceButtonMapLock) {
            Map<Integer, List<Integer>> deviceButtonMap = this.deviceButtonMap;
            List<Integer> buttonList = deviceButtonMap == null ? null : deviceButtonMap.get(integrationID);
            List<KeypadButton> expanded = expandedButtons.get(integrationID);
            if (buttonList == null && expanded != null) {
                buttonList = expanded.stream().map(KeypadButton::button).toList();
            }
            if (buttonList != null && component >= 1 && component <= buttonList.size()) {
                return buttonList.get(component - 1);
            }
            logger.debug("Could not find button component {} for id {}", component, integrationID);
            return 0;
        }
    }

    private @Nullable LutronHandler findThingHandler(@Nullable Integer integrationId) {
        return integrationId == null ? null : findHandler(childHandlers, integrationId);
    }

    private @Nullable OGroupHandler findGroupHandler(int integrationId) {
        return findHandler(groupHandlers, integrationId);
    }

    private <T extends LutronHandler> @Nullable T findHandler(List<T> handlers, int integrationId) {
        @Nullable
        T match = null;
        for (T handler : handlers) {
            try {
                if (handler.getIntegrationId() == integrationId) {
                    match = handler; // the last one registered wins
                }
            } catch (IllegalStateException e) {
                logger.trace("Skipping {} without a valid configuration", handler.getThing().getUID());
            }
        }
        return match;
    }

    /**
     * Whether a device's Thing addresses the device's zone. On a processor, a device whose type discovery does not
     * turn into a load Thing leaves its zone to zone discovery, so the zone keeps its own ID. Several Ketra lamps, for
     * example, share one zone. On Caseta, every device claims its zone, because Caseta zones are only known through
     * devices.
     */
    private boolean claimsZone(Device device) {
        String type = device.deviceType;
        return !isProcessor || (type != null && LeapDeviceDiscoveryService.LOAD_DEVICE_TYPES.contains(type));
    }

    private @Nullable Integer zoneToDevice(int zone) {
        synchronized (zoneMapsLock) {
            Integer device = zoneToDevice.get(zone);
            if (device == null && processorZones.containsKey(zone) && !deviceToZone.containsKey(zone)) {
                return zone;
            }
            return device;
        }
    }

    private @Nullable Integer deviceToZone(@Nullable Integer device) {
        if (device == null) {
            return null;
        }
        synchronized (zoneMapsLock) {
            Integer zone = deviceToZone.get(device);
            if (zone == null && processorZones.containsKey(device) && !zoneToDevice.containsKey(device)) {
                return device;
            }
            return zone;
        }
    }

    /**
     * Whether the zone of a Thing is an OpenCloseStop zone, which accepts no level and may never report one. Returns
     * null while the zone is not known.
     */
    public @Nullable Boolean isPositionless(int integrationId) {
        synchronized (zoneMapsLock) {
            Integer zoneId = deviceToZone(integrationId);
            Zone zone = zoneId == null ? null : processorZones.get(zoneId);
            if (zone == null) {
                return isProcessor ? null : Boolean.FALSE;
            }
            return OPEN_CLOSE_STOP.equals(zone.controlType);
        }
    }

    private @Nullable Entry<Integer, Integer> buttonToDeviceAndIndex(int buttonId) {
        synchronized (deviceButtonMapLock) {
            Integer deviceId = buttonToDevice.get(buttonId);
            List<Integer> buttonList;
            if (deviceId != null) {
                Map<Integer, List<Integer>> deviceButtonMap = this.deviceButtonMap;
                buttonList = deviceButtonMap == null ? null : deviceButtonMap.get(deviceId);
            } else {
                deviceId = expandedButtonToDevice.get(buttonId);
                List<KeypadButton> expanded = deviceId == null ? null : expandedButtons.get(deviceId);
                buttonList = expanded == null ? null : expanded.stream().map(KeypadButton::button).toList();
            }
            if (deviceId == null) {
                return null;
            }
            int buttonIndex = buttonList == null ? -1 : buttonList.indexOf(buttonId);
            if (buttonIndex == -1) {
                return null;
            }

            return new SimpleEntry<>(deviceId, buttonIndex + 1);
        }
    }

    private synchronized void sendKeepAlive(long generation) {
        if (generation != connectionGeneration || keepAliveReconnectJob != null) {
            return;
        }
        long sequence = ++keepAliveSequence;
        keepAliveReconnectJob = connectionScheduler.schedule(() -> keepaliveTimeoutExpired(generation, sequence),
                KEEPALIVE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        logger.trace("Sending keepalive query");
        sendCommand(new LeapCommand(Request.ping()));
    }

    private void cancelKeepAliveTimeout() {
        ScheduledFuture<?> timeout = keepAliveReconnectJob;
        if (timeout != null) {
            timeout.cancel(false);
            keepAliveReconnectJob = null;
        }
    }

    private synchronized void keepaliveTimeoutExpired(long generation, long sequence) {
        if (generation == connectionGeneration && keepAliveReconnectJob != null && sequence == keepAliveSequence) {
            logger.debug("Keepalive response timeout expired");
            reconnect(generation);
        }
    }

    @Override
    public void handleCommand(ChannelUID channelUID, Command command) {
        if (channelUID.getId().equals(CHANNEL_COMMAND)) {
            if (command instanceof StringType) {
                sendCommand(new LeapCommand(command.toString()));
            }
        } else if (channelUID.getId().equals(CHANNEL_SMART_AWAY) && projectKnown && !isProcessor) {
            if (command instanceof OnOffType onOff) {
                sendCommand(new LeapCommand(Request.setAwayStatus(onOff == OnOffType.ON)));
            } else if (command instanceof RefreshType) {
                sendCommand(new LeapCommand(Request.getAwayStatus()));
            }
        }
    }

    @Override
    public void childHandlerInitialized(ThingHandler childHandler, Thing childThing) {
        // Groups are kept apart because their numbering is separate
        if (childHandler instanceof OGroupHandler groupHandler) {
            groupHandlers.addIfAbsent(groupHandler);
        } else {
            childHandlers.addIfAbsent((LutronHandler) childHandler);
        }
        logger.trace("Registered child handler for {}", childThing.getUID());
    }

    @Override
    public void childHandlerDisposed(ThingHandler childHandler, Thing childThing) {
        if (childHandler instanceof OGroupHandler groupHandler) {
            groupHandlers.remove(groupHandler);
        } else {
            childHandlers.remove(childHandler);
        }
        logger.trace("Unregistered child handler for {}", childThing.getUID());
    }

    @Override
    public synchronized void dispose() {
        lifecycleGeneration++;
        connectionGeneration++;
        ScheduledFuture<?> retry = connectRetryJob;
        if (retry != null) {
            retry.cancel(true);
            connectRetryJob = null;
        }
        closeSocket(connectingSocket);
        connectingSocket = null;
        connectedOnce = false;
        disconnect();
        sendQueue.clear();
    }
}

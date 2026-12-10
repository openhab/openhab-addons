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
package org.openhab.io.openhabcloud.internal.socketio;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.websocket.api.Callback;
import org.eclipse.jetty.websocket.api.Session;
import org.eclipse.jetty.websocket.api.StatusCode;
import org.eclipse.jetty.websocket.client.ClientUpgradeRequest;
import org.eclipse.jetty.websocket.client.WebSocketClient;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * A minimal Socket.IO client for the default namespace, as needed to talk to the openHAB Cloud service.
 * <p>
 * It speaks Engine.IO protocol revision 3 over the WebSocket transport only. Revision 3 is used on purpose: the client
 * sends the heartbeat pings, which the openHAB Cloud service relies on to detect that an openHAB instance is still
 * connected.
 * <p>
 * The client connects until it is {@link #close() closed}: whenever a connection attempt fails or an established
 * connection is lost, the next attempt is scheduled with an exponential backoff. Events that are emitted while the
 * client is not connected are dropped.
 * <p>
 * Listeners are called on WebSocket or scheduler threads and must not block. Events are delivered in the order they
 * were received.
 *
 * @author Holger Friedrich - Initial contribution
 */
@NonNullByDefault
public class SocketIoClient {

    /**
     * Receives the connection state changes of a {@link SocketIoClient}.
     */
    public interface ConnectionListener {

        /**
         * The client is connected and events can be emitted.
         */
        void onConnect();

        /**
         * An established connection was lost or closed.
         *
         * @param reason the reason, using the terms of Socket.IO, e.g. {@code transport close}
         */
        void onDisconnect(String reason);

        /**
         * A connection attempt failed.
         *
         * @param message the failure, e.g. the error returned by the server
         * @param retryDelay the time in milliseconds after which the next attempt is made
         */
        void onConnectError(String message, long retryDelay);
    }

    /**
     * Receives the events with a given name.
     */
    @FunctionalInterface
    public interface EventListener {

        /**
         * @param args the event arguments: JSON values as returned by {@link org.json.JSONTokener#nextValue()}, with
         *            binary values as {@code byte[]}
         */
        void onEvent(Object[] args);
    }

    /**
     * Receives the acknowledgement of an emitted event.
     */
    @FunctionalInterface
    public interface AckListener {

        /**
         * @param args the arguments of the acknowledgement, see {@link EventListener#onEvent(Object[])}
         */
        void onAck(Object[] args);
    }

    private static final String REASON_CLIENT_DISCONNECT = "io client disconnect";
    private static final String REASON_SERVER_DISCONNECT = "io server disconnect";
    private static final String REASON_TRANSPORT_CLOSE = "transport close";
    private static final String REASON_TRANSPORT_ERROR = "transport error";
    private static final String REASON_PARSE_ERROR = "parse error";
    private static final String REASON_PING_TIMEOUT = "ping timeout";

    private static final long RECONNECT_DELAY_MIN = 2_000;
    private static final long RECONNECT_DELAY_MAX = 60_000;
    private static final double RECONNECT_DELAY_JITTER = 0.75;

    /**
     * The time for the WebSocket upgrade, and for the server to open and accept the connection afterwards
     */
    private static final long HANDSHAKE_TIMEOUT = 60_000;

    /**
     * The message size limit of the openHAB Cloud service ({@code maxHttpBufferSize})
     */
    private static final long MAX_MESSAGE_SIZE = 100_000_000;

    /**
     * The amount of data that may wait to be written. Nothing slows down the senders, so the connection is given up
     * when it cannot keep up with them.
     */
    private static final long MAX_QUEUED_BYTES = 16 * 1024 * 1024;

    private static final char ENGINE_OPEN = '0';
    private static final char ENGINE_CLOSE = '1';
    private static final char ENGINE_PING = '2';
    private static final char ENGINE_PONG = '3';
    private static final char ENGINE_MESSAGE = '4';
    private static final char ENGINE_NOOP = '6';

    private final Logger logger = LoggerFactory.getLogger(SocketIoClient.class);

    private final WebSocketClient webSocketClient;
    private final ScheduledExecutorService scheduler;
    private final URI uri;
    private final Map<String, String> headers;
    private final ConnectionListener connectionListener;

    private final Map<String, EventListener> eventListeners = new ConcurrentHashMap<>();
    private final Map<Integer, AckListener> ackListeners = new ConcurrentHashMap<>();
    private final AtomicInteger ackIds = new AtomicInteger();

    private final Object lock = new Object();
    private final Backoff backoff = new Backoff(RECONNECT_DELAY_MIN, RECONNECT_DELAY_MAX, RECONNECT_DELAY_JITTER);
    private @Nullable Transport transport;
    private @Nullable ScheduledFuture<?> reconnectFuture;
    private boolean closed;

    private volatile @Nullable Transport connectedTransport;

    /**
     * @param webSocketClient the started WebSocket client to use
     * @param scheduler the scheduler for heartbeats, timeouts and reconnects
     * @param baseUri the {@code http} or {@code https} URI of the server; only its host and port are used
     * @param headers the headers to add to the WebSocket upgrade request
     * @param connectionListener the listener for connection state changes
     * @throws IllegalArgumentException if the URI is not a valid {@code http} or {@code https} URI
     */
    public SocketIoClient(WebSocketClient webSocketClient, ScheduledExecutorService scheduler, URI baseUri,
            Map<String, String> headers, ConnectionListener connectionListener) {
        this.webSocketClient = webSocketClient;
        this.scheduler = scheduler;
        this.uri = toWebSocketUri(baseUri);
        this.headers = Map.copyOf(headers);
        this.connectionListener = connectionListener;
    }

    private static URI toWebSocketUri(URI baseUri) {
        String scheme = baseUri.getScheme();
        String host = baseUri.getHost();
        if (host == null || !("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme))) {
            throw new IllegalArgumentException("Not a valid http or https URI: " + baseUri);
        }
        try {
            return new URI("https".equalsIgnoreCase(scheme) ? "wss" : "ws", null, host, baseUri.getPort(),
                    "/socket.io/", "EIO=3&transport=websocket", null);
        } catch (URISyntaxException e) {
            throw new IllegalArgumentException("Not a valid http or https URI: " + baseUri, e);
        }
    }

    /**
     * Registers the listener for the events with the given name, replacing a previously registered one.
     *
     * @param event the event name
     * @param listener the listener
     */
    public void on(String event, EventListener listener) {
        eventListeners.put(event, listener);
    }

    /**
     * Starts connecting. This has no effect if the client was started before or is closed.
     */
    public void connect() {
        openTransport();
    }

    /**
     * Disconnects and stops reconnecting. A closed client cannot be connected again.
     */
    public void close() {
        Transport transport;
        boolean wasConnected;
        synchronized (lock) {
            closed = true;
            ScheduledFuture<?> reconnectFuture = this.reconnectFuture;
            if (reconnectFuture != null) {
                reconnectFuture.cancel(false);
                this.reconnectFuture = null;
            }
            transport = this.transport;
            this.transport = null;
            wasConnected = transport != null && transport.equals(connectedTransport);
            connectedTransport = null;
        }
        ackListeners.clear();
        if (transport != null) {
            transport.shutdown();
        }
        if (wasConnected) {
            connectionListener.onDisconnect(REASON_CLIENT_DISCONNECT);
        }
    }

    /**
     * @return {@code true} if the client is connected and events can be emitted
     */
    public boolean isConnected() {
        return connectedTransport != null;
    }

    /**
     * Emits an event.
     *
     * @param event the event name
     * @param args the event arguments: values accepted by {@link JSONArray#put(Object)}, or {@code byte[]} for binary
     *            values, which may also be nested in a {@link JSONObject} or {@link JSONArray}
     * @return {@code false} if the event was dropped because the client is not connected
     */
    public boolean emit(String event, Object... args) {
        return emit(event, args, null);
    }

    /**
     * Emits an event and asks the server to acknowledge it. The listener is not called if the connection is lost
     * before the acknowledgement arrives.
     *
     * @param event the event name
     * @param ackListener the listener for the acknowledgement
     * @param args the event arguments, see {@link #emit(String, Object...)}
     * @return {@code false} if the event was dropped because the client is not connected
     */
    public boolean emitWithAck(String event, AckListener ackListener, Object... args) {
        return emit(event, args, ackListener);
    }

    private boolean emit(String event, Object[] args, @Nullable AckListener ackListener) {
        Transport transport = connectedTransport;
        if (transport == null) {
            logger.debug("Not connected, dropping event '{}'", event);
            return false;
        }
        Integer id = null;
        if (ackListener != null) {
            id = ackIds.incrementAndGet();
            ackListeners.put(id, ackListener);
        }
        List<byte[]> attachments = new ArrayList<>();
        SocketIoPacket packet = SocketIoPacket.event(event, args, id, attachments);
        if (!transport.send(ENGINE_MESSAGE + packet.encode(), attachments)) {
            logger.debug("Connection is closing, dropping event '{}'", event);
            if (id != null) {
                ackListeners.remove(id);
            }
            return false;
        }
        return true;
    }

    private void openTransport() {
        Transport transport;
        synchronized (lock) {
            if (closed || this.transport != null) {
                return;
            }
            reconnectFuture = null;
            transport = new Transport();
            this.transport = transport;
        }
        logger.debug("Socket.IO connecting to {}", uri);
        transport.open();
    }

    private void onNamespaceConnected(Transport transport) {
        synchronized (lock) {
            if (!transport.equals(this.transport)) {
                return;
            }
            backoff.reset();
            connectedTransport = transport;
        }
        connectionListener.onConnect();
    }

    private void onTransportFailed(Transport transport, String reason) {
        boolean wasConnected;
        long delay;
        synchronized (lock) {
            if (!transport.equals(this.transport)) {
                return;
            }
            this.transport = null;
            wasConnected = transport.equals(connectedTransport);
            connectedTransport = null;
            delay = backoff.nextDelay();
            try {
                reconnectFuture = scheduler.schedule(this::openTransport, delay, TimeUnit.MILLISECONDS);
            } catch (RejectedExecutionException e) {
                logger.debug("Not reconnecting, the scheduler is shut down");
            }
        }
        ackListeners.clear();
        if (wasConnected) {
            logger.debug("Socket.IO disconnected ({}), reconnecting in {} ms", reason, delay);
            connectionListener.onDisconnect(reason);
        } else {
            connectionListener.onConnectError(reason, delay);
        }
    }

    private void onPacket(SocketIoPacket packet, List<byte[]> binaries) {
        if (!(packet.reconstruct(binaries) instanceof JSONArray data)) {
            throw new IllegalArgumentException("Packet payload is not an array");
        }
        boolean isEvent = packet.type() == SocketIoPacket.Type.EVENT
                || packet.type() == SocketIoPacket.Type.BINARY_EVENT;
        Object[] args = new Object[Math.max(data.length() - (isEvent ? 1 : 0), 0)];
        for (int i = 0; i < args.length; i++) {
            args[i] = data.get(data.length() - args.length + i);
        }
        try {
            if (isEvent) {
                String event = data.optString(0);
                EventListener listener = eventListeners.get(event);
                if (listener != null) {
                    listener.onEvent(args);
                } else {
                    logger.debug("Ignoring event '{}' without listener", event);
                }
            } else {
                Integer id = packet.id();
                AckListener listener = id == null ? null : ackListeners.remove(id);
                if (listener != null) {
                    listener.onAck(args);
                } else {
                    logger.debug("Ignoring unexpected acknowledgement {}", id);
                }
            }
        } catch (RuntimeException e) {
            // a listener that cannot handle a message must not take the connection down
            logger.warn("Error handling a message from the server: {}", e.getMessage(), e);
        }
    }

    /**
     * A single WebSocket connection to the server, from the connection attempt until it ends.
     * <p>
     * The class is public because Jetty requires that of WebSocket listeners.
     */
    public final class Transport implements Session.Listener.AutoDemanding {

        private final AtomicBoolean ended = new AtomicBoolean();
        private final Object sendLock = new Object();
        private final AtomicLong queuedBytes = new AtomicLong();
        private final Object deadlineLock = new Object();

        private volatile @Nullable Session session;
        private volatile @Nullable ScheduledFuture<?> deadlineFuture;
        private volatile @Nullable ScheduledFuture<?> pingFuture;
        private volatile long deadline;
        private int deadlineChecks;
        private volatile long pingInterval;
        private volatile long pingTimeout;
        private volatile boolean namespaceConnected;

        // the binary packet that is waiting for its attachments, only used on the WebSocket thread
        private @Nullable SocketIoPacket binaryPacket;
        private final List<byte[]> binaries = new ArrayList<>();

        private Transport() {
        }

        private void open() {
            ClientUpgradeRequest request = new ClientUpgradeRequest(uri);
            headers.forEach(request::setHeader);
            request.setTimeout(HANDSHAKE_TIMEOUT, TimeUnit.MILLISECONDS);
            try {
                webSocketClient.connect(this, request).whenComplete((session, e) -> {
                    if (e != null) {
                        fail(describe(
                                e instanceof CompletionException && e.getCause() instanceof Throwable cause ? cause
                                        : e));
                    }
                });
            } catch (IOException | IllegalStateException e) {
                fail(describe(e));
            }
        }

        private String describe(Throwable e) {
            return e.getClass().getSimpleName() + " " + e.getMessage();
        }

        /**
         * Sends a packet and its binary attachments as consecutive WebSocket messages.
         */
        private boolean send(String text, List<byte[]> attachments) {
            Session session = this.session;
            if (session == null || ended.get()) {
                return false;
            }
            long size = text.length();
            for (byte[] attachment : attachments) {
                size += attachment.length;
            }
            if (queuedBytes.addAndGet(size) > MAX_QUEUED_BYTES) {
                logger.debug("More than {} bytes are waiting to be sent, closing the connection", MAX_QUEUED_BYTES);
                fail(REASON_TRANSPORT_ERROR);
                return false;
            }
            synchronized (sendLock) {
                session.sendText(text, sendCallback(text.length()));
                for (byte[] attachment : attachments) {
                    ByteBuffer message = ByteBuffer.allocate(attachment.length + 1);
                    message.put((byte) (ENGINE_MESSAGE - '0')).put(attachment).flip();
                    session.sendBinary(message, sendCallback(attachment.length));
                }
            }
            return true;
        }

        private Callback sendCallback(long size) {
            return Callback.from(() -> queuedBytes.addAndGet(-size), e -> {
                logger.debug("Sending failed: {}", e.getMessage());
                fail(REASON_TRANSPORT_ERROR);
            });
        }

        /**
         * Ends the transport because of a failure, or because the server ended it.
         */
        private void fail(String reason) {
            if (end()) {
                closeSession();
                onTransportFailed(this, reason);
            }
        }

        /**
         * Ends the transport on behalf of the client, telling the server that the client disconnects.
         */
        private void shutdown() {
            if (end()) {
                Session session = this.session;
                if (session != null && namespaceConnected) {
                    session.sendText(
                            ENGINE_MESSAGE + new SocketIoPacket(SocketIoPacket.Type.DISCONNECT, 0, null, null).encode(),
                            Callback.NOOP);
                }
                closeSession();
            }
        }

        private boolean end() {
            if (!ended.compareAndSet(false, true)) {
                return false;
            }
            cancel(deadlineFuture);
            cancel(pingFuture);
            return true;
        }

        private void closeSession() {
            Session session = this.session;
            if (session != null) {
                session.close(StatusCode.NORMAL, null, Callback.NOOP);
            }
        }

        private void cancel(@Nullable ScheduledFuture<?> future) {
            if (future != null) {
                future.cancel(false);
            }
        }

        private @Nullable ScheduledFuture<?> schedule(Runnable task, long delay) {
            if (ended.get()) {
                return null;
            }
            try {
                ScheduledFuture<?> future = scheduler.schedule(() -> {
                    if (!ended.get()) {
                        task.run();
                    }
                }, delay, TimeUnit.MILLISECONDS);
                if (ended.get()) {
                    future.cancel(false);
                }
                return future;
            } catch (RejectedExecutionException e) {
                return null;
            }
        }

        /**
         * Moves the deadline for the next packet. This is called for every packet, so the pending check is kept and
         * finds the new deadline when it runs.
         */
        private void extendDeadline(long millis) {
            deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(millis);
        }

        /**
         * Sets a deadline for the next packet that may be earlier than the current one.
         */
        private void setDeadline(long millis) {
            synchronized (deadlineLock) {
                extendDeadline(millis);
                scheduleDeadlineCheck(millis);
            }
        }

        private void scheduleDeadlineCheck(long delay) {
            int check = ++deadlineChecks;
            cancel(deadlineFuture);
            deadlineFuture = schedule(() -> checkDeadline(check), delay);
        }

        private void checkDeadline(int check) {
            synchronized (deadlineLock) {
                if (check != deadlineChecks) {
                    // replaced by a later check while this one was about to run
                    return;
                }
                long remaining = deadline - System.nanoTime();
                if (remaining > 0) {
                    scheduleDeadlineCheck(TimeUnit.NANOSECONDS.toMillis(remaining) + 1);
                    return;
                }
            }
            fail(namespaceConnected ? REASON_PING_TIMEOUT : "handshake timeout");
        }

        private void ping() {
            logger.trace("Socket.IO ping");
            if (send(String.valueOf(ENGINE_PING), List.of())) {
                setDeadline(pingTimeout);
            }
        }

        @Override
        public void onWebSocketOpen(@Nullable Session session) {
            if (session == null) {
                return;
            }
            // the default limits are too small, and the heartbeat detects a dead connection
            session.setMaxTextMessageSize(MAX_MESSAGE_SIZE);
            session.setMaxBinaryMessageSize(MAX_MESSAGE_SIZE);
            session.setMaxFrameSize(MAX_MESSAGE_SIZE);
            session.setIdleTimeout(Duration.ZERO);
            this.session = session;
            if (ended.get()) {
                closeSession();
                return;
            }
            setDeadline(HANDSHAKE_TIMEOUT);
        }

        @Override
        public void onWebSocketText(@Nullable String message) {
            if (message == null || message.isEmpty() || ended.get()) {
                return;
            }
            if (namespaceConnected) {
                extendDeadline(pingInterval + pingTimeout);
            }
            try {
                switch (message.charAt(0)) {
                    case ENGINE_OPEN -> onEngineOpen(new JSONObject(message.substring(1)));
                    case ENGINE_CLOSE -> fail(REASON_TRANSPORT_CLOSE);
                    case ENGINE_PONG -> {
                        logger.trace("Socket.IO pong");
                        if (namespaceConnected) {
                            pingFuture = schedule(this::ping, pingInterval);
                        }
                    }
                    case ENGINE_MESSAGE -> onSocketIoPacket(SocketIoPacket.decode(message.substring(1)));
                    case ENGINE_NOOP -> {
                    }
                    default -> logger.debug("Ignoring unexpected Engine.IO packet of type '{}'", message.charAt(0));
                }
            } catch (IllegalArgumentException | JSONException e) {
                logger.debug("Received an invalid packet: {}", e.getMessage());
                fail(REASON_PARSE_ERROR);
            }
        }

        @Override
        public void onWebSocketBinary(@Nullable ByteBuffer payload, @Nullable Callback callback) {
            byte[] binary = null;
            if (payload != null && payload.hasRemaining() && payload.get() == ENGINE_MESSAGE - '0') {
                binary = new byte[payload.remaining()];
                payload.get(binary);
            }
            if (callback != null) {
                callback.succeed();
            }
            if (ended.get()) {
                return;
            }
            if (namespaceConnected) {
                extendDeadline(pingInterval + pingTimeout);
            }
            SocketIoPacket packet = binaryPacket;
            if (binary == null || packet == null) {
                logger.debug("Received an unexpected binary message");
                fail(REASON_PARSE_ERROR);
                return;
            }
            binaries.add(binary);
            if (binaries.size() == packet.attachments()) {
                binaryPacket = null;
                try {
                    onPacket(packet, binaries);
                } catch (IllegalArgumentException e) {
                    logger.debug("Received an invalid packet: {}", e.getMessage());
                    fail(REASON_PARSE_ERROR);
                } finally {
                    binaries.clear();
                }
            }
        }

        @Override
        public void onWebSocketError(@Nullable Throwable cause) {
            if (cause != null) {
                logger.debug("WebSocket error: {} {}", cause.getClass().getSimpleName(), cause.getMessage());
            }
            fail(REASON_TRANSPORT_ERROR);
        }

        @Override
        public void onWebSocketClose(int statusCode, @Nullable String reason) {
            logger.debug("WebSocket closed: {} {}", statusCode, reason);
            fail(REASON_TRANSPORT_CLOSE);
        }

        private void onEngineOpen(JSONObject handshake) {
            long pingInterval = handshake.getLong("pingInterval");
            long pingTimeout = handshake.getLong("pingTimeout");
            if (pingInterval <= 0 || pingTimeout <= 0) {
                throw new IllegalArgumentException("Invalid heartbeat settings");
            }
            this.pingInterval = pingInterval;
            this.pingTimeout = pingTimeout;
            logger.debug("Socket.IO OPEN");
        }

        private void onSocketIoPacket(SocketIoPacket packet) {
            if (binaryPacket != null) {
                throw new IllegalArgumentException("Packet received while waiting for binary attachments");
            }
            switch (packet.type()) {
                case CONNECT -> {
                    if (pingInterval <= 0) {
                        throw new IllegalArgumentException("Connected before the connection was opened");
                    }
                    if (!namespaceConnected) {
                        namespaceConnected = true;
                        setDeadline(pingInterval + pingTimeout);
                        pingFuture = schedule(this::ping, pingInterval);
                        onNamespaceConnected(this);
                    }
                }
                case DISCONNECT -> fail(REASON_SERVER_DISCONNECT);
                case ERROR -> {
                    if (namespaceConnected) {
                        logger.warn("Error during communication: {}", packet.data());
                    } else {
                        fail(String.valueOf(packet.data()));
                    }
                }
                case EVENT, ACK -> onPacket(packet, List.of());
                case BINARY_EVENT, BINARY_ACK -> {
                    if (packet.attachments() > 0) {
                        binaryPacket = packet;
                    } else {
                        onPacket(packet, List.of());
                    }
                }
            }
        }
    }
}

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
package org.openhab.io.openhabcloud.internal;

import static org.junit.jupiter.api.Assertions.fail;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Predicate;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.server.Server;
import org.eclipse.jetty.server.ServerConnector;
import org.eclipse.jetty.websocket.api.Callback;
import org.eclipse.jetty.websocket.api.Session;
import org.eclipse.jetty.websocket.api.UpgradeRequest;
import org.eclipse.jetty.websocket.server.WebSocketUpgradeHandler;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Minimal stand-in for the openHAB Cloud Socket.IO server, speaking the wire protocol that the server at
 * https://github.com/openhab/openhab-cloud (src/socket/socket-server.ts) offers to openHAB: Engine.IO v3 over a
 * plain WebSocket (the server runs socket.io 4 with {@code allowEIO3}) carrying Socket.IO protocol v4 packets.
 * <p>
 * Like the real server, it authenticates the {@code uuid} and {@code secret} upgrade request headers, connects the
 * default namespace on its own, answers client pings and reports middleware failures as {@code CONNECT_ERROR}.
 * The real server renews its connection lock only when it receives a client ping, so tests can check
 * {@link Connection#pingCount()}.
 *
 * @author Holger Friedrich - Initial contribution
 */
@NonNullByDefault
public class FakeCloudServer implements AutoCloseable {

    static final Duration TIMEOUT = Duration.ofSeconds(30);

    /**
     * A Socket.IO event received from the client. Binary attachments are already merged back into the arguments as
     * {@code byte[]}.
     */
    record ReceivedEvent(String name, List<Object> args, @Nullable Integer ackId) {
        JSONObject jsonArg(int index) {
            return (JSONObject) args.get(index);
        }
    }

    record Handshake(Map<String, String> headers, Map<String, List<String>> query) {
        @Nullable
        String header(String name) {
            return headers.get(name.toLowerCase(Locale.ROOT));
        }

        @Nullable
        String queryParam(String name) {
            List<String> values = query.get(name);
            return values == null || values.isEmpty() ? null : values.getFirst();
        }
    }

    private final String uuid;
    private final String secret;
    private final Server server = new Server();
    private final ServerConnector connector = new ServerConnector(server);
    private final List<Handshake> handshakes = new CopyOnWriteArrayList<>();
    private final BlockingQueue<Connection> connections = new LinkedBlockingQueue<>();
    private final Map<String, BiConsumer<Connection, ReceivedEvent>> eventHandlers = new ConcurrentHashMap<>();
    private final List<String> protocolErrors = new CopyOnWriteArrayList<>();
    private final AtomicInteger rejectRemaining = new AtomicInteger();
    private volatile String rejectMessage = "not authorized";
    private volatile long pingIntervalMillis = 25_000;
    private volatile long pingTimeoutMillis = 20_000;

    FakeCloudServer(String uuid, String secret) {
        this.uuid = uuid;
        this.secret = secret;
    }

    void start() throws Exception {
        connector.setHost("127.0.0.1");
        server.addConnector(connector);
        server.setHandler(WebSocketUpgradeHandler.from(server,
                container -> container.addMapping("/socket.io/*", (request, response, callback) -> new Connection())));
        server.start();
    }

    @Override
    public void close() throws Exception {
        server.stop();
    }

    String baseUrl() {
        return "http://127.0.0.1:" + connector.getLocalPort() + "/";
    }

    /**
     * Sets the heartbeat parameters announced in the Engine.IO open packet of the following connections.
     */
    void setHeartbeat(Duration pingInterval, Duration pingTimeout) {
        pingIntervalMillis = pingInterval.toMillis();
        pingTimeoutMillis = pingTimeout.toMillis();
    }

    /**
     * Lets the next {@code count} connection attempts fail in the namespace middleware with the given message, as the
     * real server does for blocked, unauthorized or already connected instances.
     */
    void rejectNextConnections(int count, String message) {
        rejectMessage = message;
        rejectRemaining.set(count);
    }

    /**
     * Registers a handler for an event received on any connection, for example to acknowledge it.
     */
    void onEvent(String name, BiConsumer<Connection, ReceivedEvent> handler) {
        eventHandlers.put(name, handler);
    }

    List<Handshake> handshakes() {
        return List.copyOf(handshakes);
    }

    /**
     * Protocol violations detected on server threads, where a failed assertion would not reach the test.
     */
    List<String> protocolErrors() {
        return List.copyOf(protocolErrors);
    }

    /**
     * Waits for the next connection that completed the Socket.IO namespace connect.
     */
    Connection awaitConnection() throws InterruptedException {
        Connection connection = connections.poll(TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
        if (connection == null) {
            throw new AssertionError("openHAB did not connect to the fake openHAB Cloud within " + TIMEOUT);
        }
        return connection;
    }

    /**
     * Server side of one Engine.IO connection. Public because Jetty invokes the listener methods via method handles.
     */
    public final class Connection implements Session.Listener.AutoDemanding {
        private final String sid = UUID.randomUUID().toString();
        private final List<ReceivedEvent> events = new ArrayList<>();
        private final AtomicInteger pings = new AtomicInteger();
        private final CountDownLatch closed = new CountDownLatch(1);
        private volatile boolean answerPings = true;
        private @Nullable Session session;
        private @Nullable PendingBinaryPacket pendingBinary;

        private record PendingBinaryPacket(JSONArray data, @Nullable Integer ackId, int attachments,
                List<byte[]> received) {
        }

        @Override
        public void onWebSocketOpen(@Nullable Session session) {
            if (session == null) {
                return;
            }
            this.session = session;
            Handshake handshake = toHandshake(session.getUpgradeRequest());
            handshakes.add(handshake);
            if (!"3".equals(handshake.queryParam("EIO"))) {
                session.close(4000, "unsupported Engine.IO protocol " + handshake.queryParam("EIO"), Callback.NOOP);
                return;
            }
            JSONObject open = new JSONObject().put("sid", sid).put("upgrades", new JSONArray())
                    .put("pingInterval", pingIntervalMillis).put("pingTimeout", pingTimeoutMillis);
            sendText("0" + open);

            // socket.io 4 connects EIO3 clients to the default namespace itself and runs the middleware for it
            String error = null;
            if (!uuid.equals(handshake.header("uuid")) || !secret.equals(handshake.header("secret"))) {
                error = "not authorized";
            } else if (rejectRemaining.getAndUpdate(n -> Math.max(0, n - 1)) > 0) {
                error = rejectMessage;
            }
            if (error != null) {
                sendText("44" + JSONObject.quote(error));
            } else {
                sendText("40");
                connections.add(this);
            }
        }

        @Override
        public void onWebSocketText(@Nullable String message) {
            if (message == null || message.isEmpty()) {
                return;
            }
            switch (message.charAt(0)) {
                case '2' -> {
                    pings.incrementAndGet();
                    if (answerPings) {
                        sendText("3" + message.substring(1));
                    }
                }
                case '4' -> onSocketIoPacket(message.substring(1));
                case '1' -> disconnect();
                default -> {
                    // other Engine.IO packet types are not used by openHAB
                }
            }
        }

        @Override
        public void onWebSocketBinary(@Nullable ByteBuffer payload, @Nullable Callback callback) {
            if (payload != null) {
                byte[] frame = new byte[payload.remaining()];
                payload.get(frame);
                onBinaryAttachment(frame);
            }
            if (callback != null) {
                callback.succeed();
            }
        }

        @Override
        public void onWebSocketClose(int statusCode, @Nullable String reason) {
            closed.countDown();
        }

        @Override
        public void onWebSocketError(@Nullable Throwable cause) {
            closed.countDown();
        }

        /**
         * Number of Engine.IO pings received from the client on this connection.
         */
        int pingCount() {
            return pings.get();
        }

        /**
         * Leaves the following pings of the client unanswered, like a connection that died silently.
         */
        void stopAnsweringPings() {
            answerPings = false;
        }

        boolean awaitClosed() throws InterruptedException {
            return closed.await(TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
        }

        /**
         * Emits an event to the client; {@code byte[]} arguments are sent as binary attachments.
         */
        void emit(String event, Object... args) {
            JSONArray data = new JSONArray().put(event);
            List<byte[]> attachments = new ArrayList<>();
            for (Object arg : args) {
                if (arg instanceof byte[] bytes) {
                    data.put(new JSONObject().put("_placeholder", true).put("num", attachments.size()));
                    attachments.add(bytes);
                } else {
                    data.put(arg);
                }
            }
            synchronized (this) {
                if (attachments.isEmpty()) {
                    sendText("42" + data);
                } else {
                    sendText("45" + attachments.size() + "-" + data);
                    for (byte[] attachment : attachments) {
                        // EIO3 prefixes binary WebSocket frames with the Engine.IO packet type
                        ByteBuffer frame = ByteBuffer.allocate(attachment.length + 1);
                        frame.put((byte) 4).put(attachment).flip();
                        send(callback -> session().sendBinary(frame, callback));
                    }
                }
            }
        }

        /**
         * Acknowledges an event the client sent with an acknowledgement id.
         */
        void ack(@Nullable Integer ackId, Object... args) {
            if (ackId == null) {
                protocolErrors.add("Event to acknowledge was sent without acknowledgement id");
                return;
            }
            JSONArray data = new JSONArray();
            for (Object arg : args) {
                data.put(arg);
            }
            sendText("43" + ackId + data);
        }

        /**
         * Disconnects the client from the namespace while keeping the transport open, as the real server does when
         * it loses the connection lock.
         */
        void disconnectNamespace() {
            sendText("41");
        }

        /**
         * Drops the transport without any Socket.IO or WebSocket close handshake, like a network failure.
         */
        void dropTransport() {
            session().disconnect();
        }

        /**
         * Waits for the next event with the given name that matches the predicate and removes it.
         */
        ReceivedEvent awaitEvent(String name, Predicate<ReceivedEvent> predicate) throws InterruptedException {
            long deadline = System.nanoTime() + TIMEOUT.toNanos();
            synchronized (events) {
                while (true) {
                    Iterator<ReceivedEvent> iterator = events.iterator();
                    while (iterator.hasNext()) {
                        ReceivedEvent event = iterator.next();
                        if (event.name().equals(name) && predicate.test(event)) {
                            iterator.remove();
                            return event;
                        }
                    }
                    long remaining = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime());
                    if (remaining <= 0) {
                        fail("No '" + name + "' event received within " + TIMEOUT + ", got " + events);
                    }
                    events.wait(remaining);
                }
            }
        }

        ReceivedEvent awaitEvent(String name) throws InterruptedException {
            return awaitEvent(name, event -> true);
        }

        /**
         * Waits for an event whose first argument is a JSON object with the given request id.
         */
        ReceivedEvent awaitEvent(String name, int requestId) throws InterruptedException {
            return awaitEvent(name, event -> !event.args().isEmpty() && event.args().getFirst() instanceof JSONObject o
                    && o.optInt("id", -1) == requestId);
        }

        List<ReceivedEvent> receivedEvents(String name) {
            synchronized (events) {
                return events.stream().filter(event -> event.name().equals(name)).toList();
            }
        }

        /**
         * Waits until the given number of events with the given name have arrived, without removing them.
         */
        void awaitEventCount(String name, int count) throws InterruptedException {
            long deadline = System.nanoTime() + TIMEOUT.toNanos();
            synchronized (events) {
                while (events.stream().filter(event -> event.name().equals(name)).count() < count) {
                    long remaining = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime());
                    if (remaining <= 0) {
                        fail("Fewer than " + count + " '" + name + "' events received within " + TIMEOUT);
                    }
                    events.wait(remaining);
                }
            }
        }

        /**
         * Returns the names of the events about the given request, in the order they arrived.
         */
        List<String> eventNames(int requestId) {
            synchronized (events) {
                return events
                        .stream().filter(event -> !event.args().isEmpty()
                                && event.args().getFirst() instanceof JSONObject o && o.optInt("id", -1) == requestId)
                        .map(ReceivedEvent::name).toList();
            }
        }

        private void onSocketIoPacket(String packet) {
            int pos = 0;
            char type = packet.charAt(pos++);
            int attachments = 0;
            if (type == '5' || type == '6') {
                int dash = packet.indexOf('-', pos);
                attachments = Integer.parseInt(packet.substring(pos, dash));
                pos = dash + 1;
            }
            if (pos < packet.length() && packet.charAt(pos) == '/') {
                int comma = packet.indexOf(',', pos);
                pos = comma < 0 ? packet.length() : comma + 1;
            }
            int idStart = pos;
            while (pos < packet.length() && Character.isDigit(packet.charAt(pos))) {
                pos++;
            }
            Integer ackId = pos > idStart ? Integer.valueOf(packet.substring(idStart, pos)) : null;
            String json = packet.substring(pos);

            switch (type) {
                case '1' -> disconnect();
                case '2' -> dispatch(new JSONArray(json), ackId, List.of());
                case '5' ->
                    pendingBinary = new PendingBinaryPacket(new JSONArray(json), ackId, attachments, new ArrayList<>());
                default -> protocolErrors.add("Unexpected Socket.IO packet from openHAB: " + packet);
            }
        }

        private void onBinaryAttachment(byte[] frame) {
            PendingBinaryPacket pending = pendingBinary;
            if (pending == null) {
                protocolErrors.add("Binary frame without pending binary event");
                return;
            }
            if (frame.length == 0 || frame[0] != 4) {
                protocolErrors.add("EIO3 binary frame must start with the message packet type");
                return;
            }
            byte[] attachment = new byte[frame.length - 1];
            System.arraycopy(frame, 1, attachment, 0, attachment.length);
            pending.received().add(attachment);
            if (pending.received().size() == pending.attachments()) {
                pendingBinary = null;
                dispatch(pending.data(), pending.ackId(), pending.received());
            }
        }

        private void dispatch(JSONArray data, @Nullable Integer ackId, List<byte[]> attachments) {
            List<Object> args = new ArrayList<>();
            for (int i = 1; i < data.length(); i++) {
                args.add(reconstruct(data.get(i), attachments));
            }
            ReceivedEvent event = new ReceivedEvent(data.getString(0), List.copyOf(args), ackId);
            synchronized (events) {
                events.add(event);
                events.notifyAll();
            }
            BiConsumer<Connection, ReceivedEvent> handler = eventHandlers.get(event.name());
            if (handler != null) {
                handler.accept(this, event);
            }
        }

        private Object reconstruct(Object value, List<byte[]> attachments) {
            if (value instanceof JSONObject object) {
                if (object.optBoolean("_placeholder") && object.has("num")) {
                    return attachments.get(object.getInt("num"));
                }
                for (String key : object.keySet()) {
                    object.put(key, reconstruct(object.get(key), attachments));
                }
            } else if (value instanceof JSONArray array) {
                for (int i = 0; i < array.length(); i++) {
                    array.put(i, reconstruct(array.get(i), attachments));
                }
            }
            return value;
        }

        private void disconnect() {
            Session current = session;
            if (current != null) {
                current.close();
            }
        }

        private synchronized void sendText(String text) {
            send(callback -> session().sendText(text, callback));
        }

        private void send(Consumer<Callback> sender) {
            CompletableFuture<@Nullable Void> done = new CompletableFuture<>();
            sender.accept(Callback.from(() -> done.complete(null), done::completeExceptionally));
            try {
                done.get(TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (Exception e) {
                // the client may already be gone; tests observe that through events and connection state
            }
        }

        private Session session() {
            Session current = session;
            if (current == null) {
                throw new IllegalStateException("WebSocket not open");
            }
            return current;
        }

        private Handshake toHandshake(UpgradeRequest request) {
            Map<String, String> headers = new ConcurrentHashMap<>();
            request.getHeaders().forEach((name, values) -> {
                if (!values.isEmpty()) {
                    headers.put(name.toLowerCase(Locale.ROOT), values.getFirst());
                }
            });
            Map<String, List<String>> query = request.getParameterMap();
            return new Handshake(Map.copyOf(headers), query == null ? Map.of() : Map.copyOf(query));
        }

        @Override
        public String toString() {
            return "Connection[" + sid + "]";
        }
    }

    static String utf8(byte[] bytes) {
        return new String(bytes, StandardCharsets.UTF_8);
    }
}

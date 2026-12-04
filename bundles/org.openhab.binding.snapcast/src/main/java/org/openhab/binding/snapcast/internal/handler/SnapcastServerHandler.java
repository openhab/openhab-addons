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
package org.openhab.binding.snapcast.internal.handler;

import static org.openhab.binding.snapcast.internal.SnapcastBindingConstants.*;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.snapcast.internal.SnapcastJson;
import org.openhab.binding.snapcast.internal.SnapcastServerConfiguration;
import org.openhab.core.library.types.StringType;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.binding.BaseBridgeHandler;
import org.openhab.core.thing.binding.ThingHandler;
import org.openhab.core.types.Command;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;

/**
 * The {@link SnapcastServerHandler} connects to the JSON-RPC TCP interface of a Snapcast server, keeps the
 * connection alive and distributes the server status to the group and client things.
 *
 * @author Michael Loercher - Initial contribution
 */
@NonNullByDefault
public class SnapcastServerHandler extends BaseBridgeHandler {

    private static final int CONNECT_TIMEOUT_MS = 5000;
    private static final int REFRESH_DELAY_MS = 300;

    private final Logger logger = LoggerFactory.getLogger(SnapcastServerHandler.class);
    private final Gson gson = new Gson();
    private final AtomicInteger requestId = new AtomicInteger(1);

    private SnapcastServerConfiguration config = new SnapcastServerConfiguration();

    private final Object connectionLock = new Object();
    private @Nullable Socket socket;
    private @Nullable BufferedWriter writer;
    private volatile @Nullable ScheduledFuture<?> reconnectJob;
    private volatile @Nullable ScheduledFuture<?> refreshJob;
    private volatile int statusRequestId = -1;
    private volatile boolean disposed = true;

    public SnapcastServerHandler(Bridge bridge) {
        super(bridge);
    }

    @Override
    public void initialize() {
        config = getConfigAs(SnapcastServerConfiguration.class);
        if (config.hostname.isBlank()) {
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "@text/offline.no-hostname");
            return;
        }
        disposed = false;
        updateStatus(ThingStatus.UNKNOWN);
        scheduler.execute(this::connect);
    }

    @Override
    public void dispose() {
        disposed = true;
        ScheduledFuture<?> job = reconnectJob;
        if (job != null) {
            job.cancel(true);
            reconnectJob = null;
        }
        job = refreshJob;
        if (job != null) {
            job.cancel(true);
            refreshJob = null;
        }
        closeConnection();
    }

    @Override
    public void handleCommand(ChannelUID channelUID, Command command) {
        // the server channels are read-only
    }

    /**
     * Sends a JSON-RPC request to the server and schedules a status refresh afterwards.
     */
    public void sendRequest(String method, JsonObject params) {
        send(method, params);
        scheduleRefresh();
    }

    /**
     * Requests the server status (debounced).
     */
    public void scheduleRefresh() {
        if (disposed) {
            return;
        }
        ScheduledFuture<?> old = refreshJob;
        if (old != null) {
            old.cancel(false);
        }
        refreshJob = scheduler.schedule(this::requestStatus, REFRESH_DELAY_MS, TimeUnit.MILLISECONDS);
    }

    @SuppressWarnings("resource")
    private void connect() {
        if (disposed) {
            return;
        }
        synchronized (connectionLock) {
            try {
                logger.debug("Connecting to Snapcast server {}:{}", config.hostname, config.port);
                Socket newSocket = new Socket();
                newSocket.connect(new InetSocketAddress(config.hostname, config.port), CONNECT_TIMEOUT_MS);
                newSocket.setKeepAlive(true);
                writer = new BufferedWriter(
                        new OutputStreamWriter(newSocket.getOutputStream(), StandardCharsets.UTF_8));
                socket = newSocket;
                Thread reader = new Thread(() -> readLoop(newSocket), "OH-binding-" + getThing().getUID());
                reader.setDaemon(true);
                reader.start();
            } catch (IOException e) {
                logger.debug("Connection to Snapcast server failed: {}", e.getMessage());
                handleConnectionLost(e.getMessage());
                return;
            }
        }
        updateStatus(ThingStatus.ONLINE);
        requestStatus();
    }

    private void readLoop(Socket readSocket) {
        String reason = "Connection closed by server";
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(readSocket.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while (!disposed && (line = reader.readLine()) != null) {
                logger.trace("Received: {}", line);
                handleMessage(line);
            }
        } catch (IOException e) {
            reason = String.valueOf(e.getMessage());
        }
        synchronized (connectionLock) {
            if (disposed || !readSocket.equals(socket)) {
                return;
            }
        }
        handleConnectionLost(reason);
    }

    private void handleMessage(String line) {
        try {
            JsonElement element = JsonParser.parseString(line);
            if (!element.isJsonObject()) {
                return;
            }
            JsonObject message = element.getAsJsonObject();
            if (message.has("method") && !message.has("id")) {
                // notification: something changed on the server
                logger.debug("Notification: {}", SnapcastJson.string(message, "method", ""));
                scheduleRefresh();
            } else if (message.has("id")) {
                if (message.has("error")) {
                    logger.warn("Snapcast server returned an error: {}", message.get("error"));
                    return;
                }
                if (SnapcastJson.integer(message, "id", -1) == statusRequestId) {
                    JsonObject server = SnapcastJson.object(SnapcastJson.object(message, "result"), "server");
                    if (server != null) {
                        processStatus(server);
                    }
                }
            }
        } catch (JsonParseException | IllegalStateException | UnsupportedOperationException e) {
            logger.debug("Could not parse message '{}': {}", line, e.getMessage());
        }
    }

    private void requestStatus() {
        int id = requestId.getAndIncrement();
        statusRequestId = id;
        send(id, "Server.GetStatus", null);
    }

    private void send(String method, @Nullable JsonObject params) {
        send(requestId.getAndIncrement(), method, params);
    }

    private void send(int id, String method, @Nullable JsonObject params) {
        JsonObject request = new JsonObject();
        request.addProperty("id", id);
        request.addProperty("jsonrpc", "2.0");
        request.addProperty("method", method);
        if (params != null) {
            request.add("params", params);
        }
        String json = gson.toJson(request);
        synchronized (connectionLock) {
            BufferedWriter out = writer;
            if (out == null) {
                logger.debug("Not connected, dropping request {}", method);
                return;
            }
            try {
                logger.debug("Sending: {}", json);
                out.write(json);
                out.write("\r\n");
                out.flush();
            } catch (IOException e) {
                logger.debug("Sending {} failed: {}", method, e.getMessage());
                scheduler.execute(() -> handleConnectionLost(String.valueOf(e.getMessage())));
            }
        }
    }

    private void handleConnectionLost(@Nullable String reason) {
        if (disposed) {
            return;
        }
        closeConnection();
        updateStatus(ThingStatusDetail.COMMUNICATION_ERROR, reason == null ? "" : reason);
        ScheduledFuture<?> old = reconnectJob;
        if (old != null) {
            old.cancel(false);
        }
        reconnectJob = scheduler.schedule(this::connect, Math.max(1, config.reconnectInterval), TimeUnit.SECONDS);
    }

    private void closeConnection() {
        synchronized (connectionLock) {
            Socket s = socket;
            socket = null;
            writer = null;
            if (s != null) {
                try {
                    s.close();
                } catch (IOException e) {
                    logger.trace("Error closing socket: {}", e.getMessage());
                }
            }
        }
    }

    private void processStatus(JsonObject server) {
        JsonObject info = SnapcastJson.object(server, "server");
        JsonObject host = SnapcastJson.object(info, "host");
        JsonObject snapserver = SnapcastJson.object(info, "snapserver");
        updateState(CHANNEL_SERVER_VERSION, new StringType(SnapcastJson.string(snapserver, "version", "")));
        updateState(CHANNEL_SERVER_HOST_NAME, new StringType(SnapcastJson.string(host, "name", "")));
        updateState(CHANNEL_SERVER_NAME, new StringType(SnapcastJson.string(snapserver, "name", "")));
        updateState(CHANNEL_SERVER_PROTOCOL_VERSION,
                new StringType(SnapcastJson.string(snapserver, "protocolVersion", "")));
        updateState(CHANNEL_SERVER_CONTROL_PROTOCOL_VERSION,
                new StringType(SnapcastJson.string(snapserver, "controlProtocolVersion", "")));
        updateState(CHANNEL_SERVER_OS, new StringType(SnapcastJson.string(host, "os", "")));
        updateState(CHANNEL_SERVER_ARCH, new StringType(SnapcastJson.string(host, "arch", "")));
        updateState(CHANNEL_SERVER_IP, new StringType(SnapcastJson.string(host, "ip", "")));
        updateState(CHANNEL_SERVER_MAC, new StringType(SnapcastJson.string(host, "mac", "")));

        List<String> streamIds = new ArrayList<>();
        Map<String, JsonObject> streams = new HashMap<>();
        for (JsonElement stream : SnapcastJson.array(server, "streams")) {
            if (stream.isJsonObject()) {
                String streamId = SnapcastJson.string(stream.getAsJsonObject(), "id", "");
                streamIds.add(streamId);
                streams.put(streamId, stream.getAsJsonObject());
            }
        }
        updateState(CHANNEL_SERVER_STREAMS, new StringType(String.join(", ", streamIds)));

        Map<String, JsonObject> groups = new HashMap<>();
        Map<String, JsonObject> clients = new HashMap<>();
        Map<String, JsonObject> clientGroups = new HashMap<>();
        for (JsonElement groupElement : SnapcastJson.array(server, "groups")) {
            if (!groupElement.isJsonObject()) {
                continue;
            }
            JsonObject group = groupElement.getAsJsonObject();
            groups.put(SnapcastJson.string(group, "id", ""), group);
            for (JsonElement clientElement : SnapcastJson.array(group, "clients")) {
                if (clientElement.isJsonObject()) {
                    JsonObject client = clientElement.getAsJsonObject();
                    String clientId = SnapcastJson.string(client, "id", "");
                    clients.put(clientId, client);
                    clientGroups.put(clientId, group);
                }
            }
        }

        for (Thing child : getThing().getThings()) {
            ThingHandler handler = child.getHandler();
            if (handler instanceof SnapcastGroupHandler groupHandler) {
                JsonObject group = groups.get(groupHandler.getId());
                JsonObject stream = group == null ? null : streams.get(SnapcastJson.string(group, "stream_id", ""));
                groupHandler.update(group, stream);
            } else if (handler instanceof SnapcastClientHandler clientHandler) {
                clientHandler.update(clients.get(clientHandler.getId()), clientGroups.get(clientHandler.getId()));
            }
        }
    }
}

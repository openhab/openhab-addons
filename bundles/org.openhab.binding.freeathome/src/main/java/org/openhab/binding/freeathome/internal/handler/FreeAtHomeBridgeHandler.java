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
package org.openhab.binding.freeathome.internal.handler;

import java.io.IOException;
import java.io.StringReader;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.BasicAuthentication;
import org.eclipse.jetty.client.ContentResponse;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.HttpResponseException;
import org.eclipse.jetty.client.Request;
import org.eclipse.jetty.client.StringRequestContent;
import org.eclipse.jetty.http.HttpMethod;
import org.eclipse.jetty.http.HttpStatus;
import org.eclipse.jetty.websocket.api.Callback;
import org.eclipse.jetty.websocket.api.Session;
import org.eclipse.jetty.websocket.api.StatusCode;
import org.eclipse.jetty.websocket.api.annotations.OnWebSocketClose;
import org.eclipse.jetty.websocket.api.annotations.OnWebSocketError;
import org.eclipse.jetty.websocket.api.annotations.OnWebSocketMessage;
import org.eclipse.jetty.websocket.api.annotations.OnWebSocketOpen;
import org.eclipse.jetty.websocket.api.annotations.OnWebSocketPong;
import org.eclipse.jetty.websocket.api.annotations.WebSocket;
import org.eclipse.jetty.websocket.api.exceptions.UpgradeException;
import org.eclipse.jetty.websocket.client.ClientUpgradeRequest;
import org.eclipse.jetty.websocket.client.WebSocketClient;
import org.openhab.binding.freeathome.internal.FreeAtHomeDiscoveryService;
import org.openhab.binding.freeathome.internal.configuration.FreeAtHomeBridgeHandlerConfiguration;
import org.openhab.binding.freeathome.internal.datamodel.FreeAtHomeDeviceDescription;
import org.openhab.binding.freeathome.internal.util.FreeAtHomeHttpCommunicationException;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.binding.BaseBridgeHandler;
import org.openhab.core.thing.binding.ThingHandlerService;
import org.openhab.core.types.Command;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;

/**
 * The {@link FreeAtHomeBridgeHandler} is responsible for handling the free@home bridge and
 * its main communication.
 *
 * @author Andras Uhrin - Initial contribution
 * @author Abd Alrahman Qaroot - Fix websocket reconnection after reconfiguration
 *
 */
@NonNullByDefault
public class FreeAtHomeBridgeHandler extends BaseBridgeHandler {

    private final Logger logger = LoggerFactory.getLogger(FreeAtHomeBridgeHandler.class);

    private final Map<String, FreeAtHomeDeviceHandler> mapEventListeners = new ConcurrentHashMap<>();

    // Clients for the network communication
    private final HttpClient httpClient;
    private @Nullable WebSocketClient websocketClient = null;
    volatile @Nullable FreeAtHomeWebsocketMonitorThread socketMonitor = null;
    private boolean disposed = false;
    private Object currentInitialization = new Object();
    private volatile @Nullable Session websocketSession = null;
    private volatile @Nullable FreeAtHomeWebsocketListener websocketListener = null;

    private final String sysApUID = "00000000-0000-0000-0000-000000000000";
    private String ipAddress = "";
    private String username = "";
    private String password = "";
    private boolean sendKeepAliveMessage = true;

    private String baseUrl = "";

    private String sysapVersion = "";

    private final AtomicBoolean httpConnectionOK = new AtomicBoolean(false);
    private volatile long lastReceivedTime = 0;

    int numberOfComponents = 0;

    private static final int SYSAP_UNREACHABLE = -1;
    private static final int BRIDGE_HTTP_TIMEOUT = 15; // Seconds
    private static final int BRIDGE_HTTP_TOTAL_TIMEOUT = 60; // Seconds
    // A check has to outlast every request that was sent before it
    private static final int BRIDGE_HTTP_CHECK_TOTAL_TIMEOUT = 2 * BRIDGE_HTTP_TOTAL_TIMEOUT; // Seconds
    private static final int BRIDGE_HTTP_CHECK_INTERVAL = 30; // Seconds
    private static final int BRIDGE_WEBSOCKET_RECONNECT_DELAY = 5; // Seconds
    private static final int BRIDGE_REJECTED_RECONNECT_DELAY = 90; // Seconds
    private static final int BRIDGE_WEBSOCKET_TIMEOUT = 90; // Seconds
    private static final int BRIDGE_WEBSOCKET_KEEPALIVE = 10; // Seconds
    private static final String BRIDGE_URL_GETDEVICELIST = "/rest/devicelist";
    private static final String BRIDGE_URL_CONFIGURATION = "/rest/configuration";

    public FreeAtHomeBridgeHandler(Bridge thing, HttpClient client) {
        super(thing);

        httpClient = client;
    }

    /**
     * stub method for handlCommand
     */
    @Override
    public void handleCommand(ChannelUID channelUID, Command command) {
        logger.warn("Unknown handle command for the bridge - channellUID {}, command {}", channelUID, command);
    }

    @Override
    public Collection<Class<? extends ThingHandlerService>> getServices() {
        return List.of(FreeAtHomeDiscoveryService.class);
    }

    private ContentResponse send(Request request) throws InterruptedException, ExecutionException, TimeoutException {
        return send(request, BRIDGE_HTTP_TOTAL_TIMEOUT);
    }

    private ContentResponse send(Request request, int totalTimeout)
            throws InterruptedException, ExecutionException, TimeoutException {
        Object initialization = currentInitialization();
        try {
            // The total timeout includes the time that a request waits for the only connection
            ContentResponse response = request.idleTimeout(BRIDGE_HTTP_TIMEOUT, TimeUnit.SECONDS)
                    .timeout(totalTimeout, TimeUnit.SECONDS).send();
            if (HttpStatus.isServerError(response.getStatus())) {
                checkConnection();
            }
            return response;
        } catch (ExecutionException e) {
            if (isRejection(e)) {
                reportRejectedCredentials(initialization);
            } else {
                checkConnection();
            }
            throw e;
        } catch (TimeoutException e) {
            checkConnection();
            throw e;
        }
    }

    /**
     * Tells a SysAP that answers nothing, although its WebSocket is open, from one that failed a single request.
     */
    private void checkConnection() {
        FreeAtHomeWebsocketListener listener = websocketListener;
        if (listener != null && getThing().getStatus() == ThingStatus.ONLINE && listener.startsConnectionCheck()) {
            newConnectionCheck(BRIDGE_URL_CONFIGURATION).send(result -> {
                Throwable failure = result.getFailure();
                if (failure instanceof RejectedExecutionException) {
                    logger.debug("SysAP check not sent: {}", failure.getMessage());
                    listener.allowConnectionCheck();
                } else {
                    int httpStatus = failure == null ? result.getResponse().getStatus() : statusOf(failure);
                    finishConnectionCheck(listener, httpStatus);
                }
            });
        }
    }

    private synchronized void finishConnectionCheck(FreeAtHomeWebsocketListener listener, int httpStatus) {
        logger.debug("SysAP check after a failed request ended with status {}", httpStatus);
        if (listener.equals(websocketListener) && getThing().getStatus() == ThingStatus.ONLINE) {
            if (httpStatus == HttpStatus.UNAUTHORIZED_401) {
                reportHttpFailure(httpStatus);
            } else if (httpStatus != HttpStatus.OK_200) {
                reportMissingVersion();
            }
        }
    }

    private synchronized Object currentInitialization() {
        return currentInitialization;
    }

    private static boolean isRejection(ExecutionException e) {
        return e.getCause() instanceof HttpResponseException rejected
                && rejected.getResponse().getStatus() == HttpStatus.UNAUTHORIZED_401;
    }

    private synchronized void reportRejectedCredentials(Object initialization) {
        if (initialization.equals(currentInitialization)) {
            reportHttpFailure(HttpStatus.UNAUTHORIZED_401);
        }
    }

    /**
     * Method to fetch SysApp Version
     */
    public boolean fetchSysapVersion() throws FreeAtHomeHttpCommunicationException {
        Object initialization = currentInitialization();
        String url = baseUrl + BRIDGE_URL_CONFIGURATION;
        try {
            HttpClient client = httpClient;
            Request req = client.newRequest(url);

            if (req == null) {
                logger.debug("Invalid request object in fetchSysapVersion with the URL [ {} ]", url);
                return false;
            }

            ContentResponse response = req.timeout(BRIDGE_HTTP_TIMEOUT, TimeUnit.SECONDS).send();

            if (response.getStatus() != HttpStatus.OK_200) {
                logger.debug("HTTP request failed in fetchSysapVersion with status [{}] and reason [{}]",
                        response.getStatus(), response.getReason());
                return false;
            }

            String configString = response.getContentAsString();

            JsonReader reader = new JsonReader(new StringReader(configString));
            reader.setStrictness(Strictness.LENIENT);
            JsonElement jsonTree = JsonParser.parseReader(reader);

            if (!jsonTree.isJsonObject()) {
                logger.debug("Invalid jsonObject in fetchSysapVersion with the URL [ {} ]", url);
                return false;
            }

            JsonObject jsonObject = jsonTree.getAsJsonObject();
            JsonObject sysapObject = jsonObject.getAsJsonObject(sysApUID);

            if (sysapObject == null) {
                logger.debug("SysAP object not found in fetchSysapVersion with the URL [ {} ]", url);
                return false;
            }

            JsonObject sysapDetails = sysapObject.getAsJsonObject("sysap");
            if (sysapDetails == null) {
                logger.debug("SysAP details not found in fetchSysapVersion with the URL [ {} ]", url);
                return false;
            }

            JsonElement versionElement = sysapDetails.get("version");
            if (versionElement == null || !versionElement.isJsonPrimitive()) {
                logger.debug("Version not found or invalid in fetchSysapVersion with the URL [ {} ]", url);
                return false;
            }

            sysapVersion = versionElement.getAsString();
            logger.debug("SysAP version fetched: {}", sysapVersion);
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            logger.debug("Http communication interrupted in fetchSysapVersion: {}", e.getMessage());
            return false;
        } catch (ExecutionException e) {
            logger.debug("Http communication exception in fetchSysapVersion: {}", e.getMessage());
            if (isRejection(e)) {
                reportRejectedCredentials(initialization);
                throw new FreeAtHomeHttpCommunicationException(HttpStatus.UNAUTHORIZED_401, "Credentials rejected");
            }
            return false;
        } catch (TimeoutException e) {
            logger.debug("Http communication exception in fetchSysapVersion: {}", e.getMessage());
            return false;
        } catch (JsonParseException e) {
            logger.debug("Invalid JSON in fetchSysapVersion: {}", e.getMessage());
            return false;
        } catch (Exception e) {
            logger.debug("Unexpected error in fetchSysapVersion: {}", e.getMessage());
            return false;
        }
    }

    /**
     * Method to get the device list
     */
    public List<String> getDeviceDeviceList() throws FreeAtHomeHttpCommunicationException {
        fetchSysapVersion();

        List<String> listOfComponentId = new ArrayList<String>();
        boolean ret = false;

        listOfComponentId.clear();

        String url = baseUrl + BRIDGE_URL_GETDEVICELIST;

        // Perform a simple GET and wait for the response.
        try {
            HttpClient client = httpClient;

            Request req = client.newRequest(url);

            if (req == null) {
                throw new FreeAtHomeHttpCommunicationException(0,
                        "Invalid request object in getDeviceDeviceList with the URL [ " + url + " ]");
            }

            ContentResponse response = send(req);

            // Get component List
            String componentListString = response.getContentAsString();

            JsonElement jsonTree = JsonParser.parseString(componentListString);

            // check the output
            if (!jsonTree.isJsonObject()) {
                throw new FreeAtHomeHttpCommunicationException(0,
                        "Invalid jsonObject in getDeviceDeviceList with the URL [ " + url + " ]");
            }

            JsonObject jsonObject = jsonTree.getAsJsonObject();

            // Get the main object
            JsonElement listOfComponents = jsonObject.get(sysApUID);

            if (listOfComponents == null) {
                throw new FreeAtHomeHttpCommunicationException(0,
                        "Devices Section is missing in getDeviceDeviceList with the URL [ " + url + " ]");
            }

            JsonArray array = listOfComponents.getAsJsonArray();

            this.numberOfComponents = array.size();

            for (int i = 0; i < array.size(); i++) {
                JsonElement basicElement = array.get(i);

                listOfComponentId.add(basicElement.getAsString());
            }

            ret = true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            logger.debug("Error to build up the Component list [ {} ]", e.getMessage());

            throw new FreeAtHomeHttpCommunicationException(0,
                    "Http communication interrupted [ " + e.getMessage() + " ]");
        } catch (ExecutionException | TimeoutException e) {
            logger.debug("Error to build up the Component list [ {} ]", e.getMessage());

            throw new FreeAtHomeHttpCommunicationException(0,
                    "Http communication interrupted in getDeviceList [ " + e.getMessage() + " ]");
        }

        // Scan finished but error. clear the list
        if (!ret) {
            listOfComponentId.clear();
        }

        return listOfComponentId;
    }

    /**
     * Method to send http request to get the device description
     */
    public FreeAtHomeDeviceDescription getFreeatHomeDeviceDescription(String id)
            throws FreeAtHomeHttpCommunicationException {
        String url = baseUrl + "/rest/device/" + sysApUID + "/" + id;

        try {
            ContentResponse response = send(httpClient.newRequest(url));

            if (response.getStatus() != HttpStatus.OK_200) {
                throw new FreeAtHomeHttpCommunicationException(response.getStatus(),
                        "No description of device " + id + ": " + response.getReason());
            }

            if (JsonParser.parseString(response.getContentAsString()) instanceof JsonObject answer
                    && answer.get(sysApUID) instanceof JsonObject sysAp
                    && sysAp.get("devices") instanceof JsonObject devices
                    && devices.get(id) instanceof JsonObject device && device.get("channels") instanceof JsonObject) {
                return new FreeAtHomeDeviceDescription(devices, id);
            }

            throw new FreeAtHomeHttpCommunicationException(0, "No description of device " + id);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();

            throw new FreeAtHomeHttpCommunicationException(0,
                    "Http communication interrupted [ " + e.getMessage() + " ]");
        } catch (ExecutionException | TimeoutException | RuntimeException e) {
            throw new FreeAtHomeHttpCommunicationException(0, "No description of device " + id + ": " + e);
        }
    }

    /**
     * Method to get datapoint values for devices
     */
    public String getDatapoint(String deviceId, String channel, String datapoint)
            throws FreeAtHomeHttpCommunicationException {
        return getDatapoint(deviceId, channel, datapoint, BRIDGE_HTTP_TOTAL_TIMEOUT);
    }

    String getDatapoint(String deviceId, String channel, String datapoint, int totalTimeout)
            throws FreeAtHomeHttpCommunicationException {
        String url = baseUrl + "/rest/datapoint/" + sysApUID + "/" + deviceId + "." + channel + "." + datapoint;

        try {
            Request req = httpClient.newRequest(url);

            logger.debug("Get datapoint by url: {}", url);

            if (req == null) {
                throw new FreeAtHomeHttpCommunicationException(0,
                        "Invalid request object in getDatapoint with the URL [ " + url + " ]");
            }

            ContentResponse response = send(req, totalTimeout);

            if (response.getStatus() != HttpStatus.OK_200) {
                throw new FreeAtHomeHttpCommunicationException(response.getStatus(),
                        "Status " + response.getStatus() + ": " + response.getReason());
            }

            String deviceString = response.getContentAsString();

            JsonReader reader = new JsonReader(new StringReader(deviceString));
            reader.setStrictness(Strictness.LENIENT);
            JsonElement jsonTree = JsonParser.parseReader(reader);

            if (!jsonTree.isJsonObject()) {
                throw new FreeAtHomeHttpCommunicationException(response.getStatus(),
                        "No data is received by getDatapoint with the URL [ " + url + " ]");
            }

            if (jsonTree.getAsJsonObject().get(sysApUID) instanceof JsonObject sysAp
                    && sysAp.get("values") instanceof JsonArray values && !values.isEmpty()
                    && values.get(0) instanceof JsonPrimitive value) {
                return value.getAsString();
            }

            return "";
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();

            throw new FreeAtHomeHttpCommunicationException(0,
                    "Http communication interrupted [ " + e.getMessage() + " ]");
        } catch (ExecutionException | TimeoutException e) {
            throw new FreeAtHomeHttpCommunicationException(0,
                    "Http communication timout or execution interrupted [ " + e.getMessage() + " ]");
        } catch (JsonParseException e) {
            throw new FreeAtHomeHttpCommunicationException(0,
                    "Invalid JSON file is received by getDatapoint with the URL [ " + e.getMessage() + " ]");
        }
    }

    /**
     * Method to set datapoint values in channels
     */
    public boolean setDatapoint(String deviceId, String channel, String datapoint, String valueString)
            throws FreeAtHomeHttpCommunicationException {
        return setDatapoint(deviceId, channel, datapoint, valueString, BRIDGE_HTTP_TOTAL_TIMEOUT);
    }

    boolean setDatapoint(String deviceId, String channel, String datapoint, String valueString, int totalTimeout)
            throws FreeAtHomeHttpCommunicationException {
        String url = baseUrl + "/rest/datapoint/" + sysApUID + "/" + deviceId + "." + channel + "." + datapoint;

        try {
            Request req = httpClient.newRequest(url);

            if (req == null) {
                throw new FreeAtHomeHttpCommunicationException(0,
                        "Invalid request object in getDatapoint with the URL [ " + url + " ]");
            }

            req.body(new StringRequestContent(valueString));
            req.method(HttpMethod.PUT);

            logger.debug("Set datapoint by url: {} value: {}", url, valueString);

            ContentResponse response = send(req, totalTimeout);

            if (response.getStatus() != HttpStatus.OK_200) {
                throw new FreeAtHomeHttpCommunicationException(response.getStatus(),
                        "Status " + response.getStatus() + ": " + response.getReason());
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();

            throw new FreeAtHomeHttpCommunicationException(0,
                    "Http communication interrupted [ " + e.getMessage() + " ]");
        } catch (ExecutionException | TimeoutException e) {
            throw new FreeAtHomeHttpCommunicationException(0,
                    "Http communication interrupted [ " + e.getMessage() + " ]");
        }

        return true;
    }

    /**
     * Method to process socket events
     */
    public void setDatapointOnWebsocketFeedback(String receivedText) {
        JsonReader reader = new JsonReader(new StringReader(receivedText));
        reader.setStrictness(Strictness.LENIENT);
        JsonElement jsonTree = JsonParser.parseReader(reader);

        // check the output
        if (jsonTree.isJsonObject()) {
            JsonObject jsonObject = jsonTree.getAsJsonObject();

            jsonObject = jsonObject.getAsJsonObject(sysApUID);
            jsonObject = jsonObject.getAsJsonObject("datapoints");

            Set<String> keys = jsonObject.keySet();

            Iterator<String> iter = keys.iterator();

            while (iter.hasNext()) {
                String eventDatapointID = iter.next();

                JsonElement element = jsonObject.get(eventDatapointID);
                String value = element instanceof JsonPrimitive ? element.getAsString() : "";

                String[] parts = eventDatapointID.split("/");

                FreeAtHomeDeviceHandler deviceHandler = mapEventListeners.get(parts[0]);

                if (deviceHandler != null) {
                    deviceHandler.onDeviceStateChanged(eventDatapointID, value);
                    logger.debug("Socket event processed: event-datapoint-ID {} value {}", eventDatapointID, value);
                } else {
                    logger.debug("Socket event not processed: event-datapoint-ID {} value {}", eventDatapointID, value);
                }
            }
        }
    }

    private void applyScenesOnWebsocketFeedback(String receivedText) {
        JsonReader reader = new JsonReader(new StringReader(receivedText));
        reader.setStrictness(Strictness.LENIENT);

        if (JsonParser.parseReader(reader) instanceof JsonObject message
                && message.get(sysApUID) instanceof JsonObject sysAp
                && sysAp.get("scenesTriggered") instanceof JsonObject scenesTriggered) {
            for (Map.Entry<String, JsonElement> entry : scenesTriggered.entrySet()) {
                FreeAtHomeDeviceHandler deviceHandler = mapEventListeners.get(entry.getKey());

                if (deviceHandler != null && entry.getValue() instanceof JsonObject device
                        && device.get("channels") instanceof JsonObject channels) {
                    deviceHandler.onSceneTriggered(channels);
                }
            }
        }
    }

    public void markDeviceRemovedOnWebsocketFeedback(String receivedText) {
        for (FreeAtHomeDeviceHandler deviceHandler : findDeviceHandlers(receivedText, "devicesRemoved")) {
            deviceHandler.onDeviceRemoved();

            logger.debug("Device removal processed");
        }
    }

    private void announceAddedDevicesOnWebsocketFeedback(String receivedText) {
        findDeviceHandlers(receivedText, "devicesAdded").forEach(FreeAtHomeDeviceHandler::onDeviceAdded);
    }

    private List<String> readDeviceIds(String receivedText, String listName) {
        List<String> deviceIds = new ArrayList<>();
        JsonReader reader = new JsonReader(new StringReader(receivedText));
        reader.setStrictness(Strictness.LENIENT);

        if (JsonParser.parseReader(reader) instanceof JsonObject message
                && message.get(sysApUID) instanceof JsonObject sysAp
                && sysAp.get(listName) instanceof JsonArray devices) {
            for (JsonElement device : devices) {
                if (device instanceof JsonPrimitive deviceId && deviceId.isString()) {
                    deviceIds.add(deviceId.getAsString());
                }
            }
        }
        return deviceIds;
    }

    /**
     * A device handler registers as a listener only after it has read its device, so the Things are searched instead.
     */
    private List<FreeAtHomeDeviceHandler> findDeviceHandlers(String receivedText, String listName) {
        List<FreeAtHomeDeviceHandler> deviceHandlers = new ArrayList<>();
        for (String deviceId : readDeviceIds(receivedText, listName)) {
            for (Thing thing : getThing().getThings()) {
                if (thing.getHandler() instanceof FreeAtHomeDeviceHandler deviceHandler
                        && deviceHandler.isConfiguredFor(deviceId)) {
                    deviceHandlers.add(deviceHandler);
                }
            }
        }
        return deviceHandlers;
    }

    public void registerDeviceStateListener(String deviceID, FreeAtHomeDeviceHandler deviceHandler) {
        mapEventListeners.put(deviceID, deviceHandler);
    }

    public void unregisterDeviceStateListener(String deviceID, FreeAtHomeDeviceHandler listener) {
        mapEventListeners.remove(deviceID, listener);
    }

    /**
     * Asks the SysAP for its device list to find out whether it can be reached with the configured credentials.
     *
     * @return the HTTP status, or {@link #SYSAP_UNREACHABLE} if there was no answer
     */
    private int probeHttpConnection() {
        int status = SYSAP_UNREACHABLE;

        try {
            httpClient.getAuthenticationStore().addAuthenticationResult(
                    new BasicAuthentication.BasicResult(URI.create(baseUrl), username, password));

            status = newConnectionCheck(BRIDGE_URL_GETDEVICELIST).send().getStatus();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException e) {
            logger.debug("SysAP check failed: {}", e.getMessage());
            status = statusOf(e.getCause());
        } catch (TimeoutException | IllegalArgumentException e) {
            logger.debug("SysAP check failed: {}", e.getMessage());
        }

        logger.debug("SysAP check ended with status {}", status);
        return status;
    }

    private Request newConnectionCheck(String path) {
        return httpClient.newRequest(baseUrl + path).idleTimeout(BRIDGE_HTTP_TIMEOUT, TimeUnit.SECONDS)
                .timeout(BRIDGE_HTTP_CHECK_TOTAL_TIMEOUT, TimeUnit.SECONDS);
    }

    private static int statusOf(@Nullable Throwable failure) {
        // The SysAP rejects credentials without a WWW-Authenticate header, which Jetty reports as a failure
        return failure instanceof HttpResponseException rejected ? rejected.getResponse().getStatus()
                : SYSAP_UNREACHABLE;
    }

    private void reportMissingVersion() {
        updateStatus(ThingStatusDetail.COMMUNICATION_ERROR, "@text/comm-error.fetch-version-error");
    }

    private void reportHttpFailure(int httpStatus) {
        if (httpStatus == HttpStatus.UNAUTHORIZED_401) {
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "@text/comm-error.wrong-credentials");
        } else {
            updateStatus(ThingStatusDetail.COMMUNICATION_ERROR, "@text/comm-error.http-wrongpass-or-ip");
        }
    }

    /**
     * Method to connect the WebSocket session.
     * Attempts to establish a WebSocket connection to the SysAP and handles authentication.
     *
     * @param monitor the monitor thread that requests the connection, the attempt is dropped if it was replaced
     * @return the connection attempt, already failed if it could not be started
     */
    CompletableFuture<Session> connectWebsocketSession(FreeAtHomeWebsocketMonitorThread monitor) {
        CompletableFuture<Session> connectionAttempt = CompletableFuture
                .failedFuture(new IllegalStateException("The connection was closed"));

        // Create the WebSocket URI using the configured IP address
        URI uri = URI.create("ws://" + ipAddress + "/fhapi/v1/api/ws");

        // Combine username and password for authentication
        String authString = username + ":" + password;

        // Create a Base64 encoder
        Base64.Encoder bas64Encoder = Base64.getEncoder();

        // Encode the authentication string to Base64
        String authStringEnc = bas64Encoder.encodeToString(authString.getBytes(StandardCharsets.UTF_8));

        // Set the Authorization header value
        String authField = "Basic " + authStringEnc;

        WebSocketClient localWebsocketClient = monitor.client;

        try {
            // Set the connection timeout for the WebSocket client.
            // This defines how long the client should wait before considering the connection attempt as failed.
            // Like the idle timeout, the value is converted from seconds to milliseconds.
            localWebsocketClient.setConnectTimeout(BRIDGE_WEBSOCKET_TIMEOUT * 1000); // milliseconds
            localWebsocketClient.start();

            FreeAtHomeWebsocketListener listener = new FreeAtHomeWebsocketListener();

            boolean isCurrentConnection;
            synchronized (this) {
                isCurrentConnection = monitor.equals(socketMonitor) && localWebsocketClient.equals(websocketClient);
                if (isCurrentConnection) {
                    replaceWebsocketListener(listener);
                }
            }

            if (!isCurrentConnection) {
                localWebsocketClient.stop();
                return connectionAttempt;
            }

            ClientUpgradeRequest request = new ClientUpgradeRequest(uri);
            request.setHeader("Authorization", authField);

            // Set the timeout for the WebSocket upgrade process (i.e., the time allowed for the handshake to
            // complete).
            // Unlike `setConnectTimeout()`, which applies to the lower-level network connection, this timeout
            // applies specifically to the WebSocket upgrade request.
            // The timeout is specified in SECONDS, using `TimeUnit.SECONDS`.
            request.setTimeout(BRIDGE_WEBSOCKET_TIMEOUT, TimeUnit.SECONDS);
            connectionAttempt = localWebsocketClient.connect(listener, request);

            logger.debug("WebSocket connection attempt initiated, timeout: {} seconds", BRIDGE_WEBSOCKET_TIMEOUT);
        } catch (Exception e) {
            logger.debug("Error by opening Websocket connection [{}]", e.getMessage());
            connectionAttempt = CompletableFuture.failedFuture(e);

            try {
                localWebsocketClient.stop();
            } catch (Exception e1) {
                logger.debug("Error by opening Websocket connection [{}]", e1.getMessage());
            }
        }

        return connectionAttempt;
    }

    /**
     * Method to close the websocket connection
     */
    public void closeWebSocketConnection() {
        FreeAtHomeWebsocketMonitorThread localSocketMonitor;
        WebSocketClient localWebSocketClient;

        synchronized (this) {
            localSocketMonitor = socketMonitor;
            localWebSocketClient = websocketClient;
            socketMonitor = null;
            websocketClient = null;
            replaceWebsocketListener(null);
        }

        if (localSocketMonitor != null) {
            localSocketMonitor.interrupt();
        }

        if (localWebSocketClient != null) {
            try {
                localWebSocketClient.stop();
            } catch (Exception e2) {
                logger.debug("Error by closing Websocket connection [{}]", e2.getMessage());
            }
        }
    }

    private synchronized void replaceWebsocketListener(@Nullable FreeAtHomeWebsocketListener listener) {
        Session previousSession = websocketSession;

        websocketListener = listener;
        websocketSession = null;
        lastReceivedTime = 0;

        if (previousSession != null) {
            previousSession.close(StatusCode.NORMAL, "Connection replaced", Callback.NOOP);
        }
    }

    /**
     * Opens a WebSocket connection to the free@home system.
     * This method creates the WebSocket client if it does not exist yet.
     *
     * @return true if the WebSocket connection is successfully opened or already exists, false otherwise.
     */
    public synchronized boolean openWebSocketConnection() {
        boolean ret = false;

        try {
            logger.debug("Current Jetty version: {}", org.eclipse.jetty.util.Jetty.VERSION);

            if (disposed) {
                return false;
            }

            WebSocketClient localWebsocketClient = websocketClient;

            if (localWebsocketClient == null) {
                // A client built on an HttpClient runs on that client's executor. Handing it one of its
                // own would replace the executor of a client that has already been started.
                logger.debug("Creating new WebSocketClient with Jetty version {}",
                        org.eclipse.jetty.util.Jetty.VERSION);
                localWebsocketClient = new WebSocketClient(httpClient);
                websocketClient = localWebsocketClient;
                // Do not start the client here; let connectWebsocketSession() handle it, see
                // localWebsocketClient.start() there
            }

            if (socketMonitor == null) {
                FreeAtHomeWebsocketMonitorThread localSocketMonitor = new FreeAtHomeWebsocketMonitorThread(
                        localWebsocketClient);
                socketMonitor = localSocketMonitor;
                localSocketMonitor.start();
            }
            ret = true;
        } catch (Exception e) {
            logger.warn("Error in openWebSocketConnection: {}", e.getMessage());
            ret = false;
        }

        return ret;
    }

    /**
     * Method to initialize the bridge
     */
    @Override
    public void initialize() {
        Object initialization = new Object();

        synchronized (this) {
            disposed = false;
            currentInitialization = initialization;
        }

        httpConnectionOK.set(false);

        // load configuration
        FreeAtHomeBridgeHandlerConfiguration locConfig = getConfigAs(FreeAtHomeBridgeHandlerConfiguration.class);

        sendKeepAliveMessage = locConfig.sendKeepAliveMessage;

        ipAddress = locConfig.ipAddress;
        if (ipAddress.isBlank()) {
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "@text/conf-error.ip-address-missing");
            return;
        }

        password = locConfig.password;
        if (password.isBlank()) {
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "@text/conf-error.password-missing");
            return;
        }

        username = locConfig.username;
        if (username.isBlank()) {
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "@text/conf-error.username-missing");
            return;
        }

        // build base URL
        baseUrl = "http://" + ipAddress + "/fhapi/v1/api";

        updateStatus(ThingStatus.UNKNOWN);

        scheduler.execute(() -> {
            // Open Http connection
            int httpStatus = probeHttpConnection();

            synchronized (this) {
                if (!initialization.equals(currentInitialization)) {
                    return;
                }

                httpConnectionOK.set(httpStatus == HttpStatus.OK_200);

                boolean thingReachable = true;

                if (httpStatus != HttpStatus.OK_200) {
                    reportHttpFailure(httpStatus);

                    thingReachable = false;
                }

                // Open the websocket connection for immediate status updates
                if (!openWebSocketConnection()) {
                    updateStatus(ThingStatusDetail.COMMUNICATION_ERROR,
                            "@text/comm-error.not-able-open-websocketconnection");

                    thingReachable = false;
                }

                if (thingReachable) {
                    updateStatus(ThingStatus.ONLINE);
                }
            }
        });
    }

    /**
     * Method to dispose
     */
    @Override
    public void dispose() {
        synchronized (this) {
            disposed = true;
            currentInitialization = new Object();
        }

        // let run out the thread
        logger.debug("Dispose called, interrupting socket monitor thread and closing WebSocket connection");
        closeWebSocketConnection();
    }

    /**
     * Inner class implementing the WebSocket monitor thread.
     * This thread continuously monitors the WebSocket connection and attempts to reconnect if it fails.
     */
    class FreeAtHomeWebsocketMonitorThread extends Thread {

        private final WebSocketClient client;

        // AtomicInteger to manage the delay (in seconds) before attempting to reconnect the WebSocket.
        // This ensures thread-safe updates to the reconnect delay value across multiple threads.
        private final AtomicInteger reconnectDelay = new AtomicInteger();

        /**
         * Constructor for the FreeAtHomeWebsocketMonitorThread.
         * The reconnectDelay is implicitly initialized to 0 by AtomicInteger's default constructor.
         *
         * @param client the client that this monitor connects
         */
        FreeAtHomeWebsocketMonitorThread(WebSocketClient client) {
            super("OH-binding-" + getThing().getUID());
            this.client = client;
            setDaemon(true);
        }

        /**
         * Main execution method of the monitor thread.
         * Runs a loop that checks the HTTP connection status and manages WebSocket reconnection attempts.
         */
        @Override
        public void run() {
            // Initialize reconnect delay to 0
            reconnectDelay.set(0);
            int reconnectCounter = 0; // Counter for reconnection attempts

            while (!isInterrupted() && equals(socketMonitor)) {
                try {
                    if (httpConnectionOK.get()) {
                        reconnectCounter++;
                        logger.debug("httpConnectionOK: {}", httpConnectionOK.get());
                        logger.debug("Attempting WebSocket connection, attempt #{}", reconnectCounter);

                        // Attempt to establish the WebSocket connection
                        if (connectSession()) {
                            logger.debug("WebSocket connection established, starting monitoring");
                            int aliveCounter = 0; // Counter for successful alive checks

                            // Inner loop to monitor the active WebSocket connection
                            while (equals(socketMonitor) && isSocketConnectionAlive()) {
                                logger.debug(
                                        "isSocketConnectionAlive is true, aliveCounter {}, (re)connectCounter {}, sleeping for {}s, SysApp Version {}, jetty {}, lastReceived {}ms ago",
                                        aliveCounter++, reconnectCounter, BRIDGE_WEBSOCKET_KEEPALIVE, sysapVersion,
                                        org.eclipse.jetty.util.Jetty.VERSION,
                                        lastReceivedTime == 0 ? "nothing recieved yet"
                                                : System.currentTimeMillis() - lastReceivedTime);

                                // Sleep for the keep-alive interval to periodically check the connection
                                TimeUnit.SECONDS.sleep(BRIDGE_WEBSOCKET_KEEPALIVE);

                                // Send keep-alive message or ping based on configuration
                                if (sendKeepAliveMessage) {
                                    logger.debug("Sending keep-alive message, System.currentTimeMillis {}ms",
                                            System.currentTimeMillis());
                                    sendWebsocketKeepAliveMessage("keep-alive");
                                } else {
                                    logger.debug("Sending ping message, System.currentTimeMillis {}ms",
                                            System.currentTimeMillis());
                                    sendWebsocketPing();
                                }

                                FreeAtHomeWebsocketListener localListener = websocketListener;
                                if (localListener != null && isSocketConnectionAlive()
                                        && getThing().getStatus() != ThingStatus.ONLINE) {
                                    updateConnectionStatus(localListener);
                                }
                            }
                            logger.debug("Socket connection closed - isSocketConnectionAlive == false");
                        } else {
                            // Log if the connection attempt failed
                            logger.debug("WebSocket connection attempt failed");
                        }

                        // Delay before the next reconnect attempt
                        logger.debug("Delaying (re)connect request by {} seconds", BRIDGE_WEBSOCKET_RECONNECT_DELAY);
                        TimeUnit.SECONDS.sleep(BRIDGE_WEBSOCKET_RECONNECT_DELAY);
                    } else {
                        repeatHttpCheck();
                    }
                } catch (InterruptedException e) {
                    // Handle thread interruption (e.g., during shutdown)
                    Thread.currentThread().interrupt();
                    logger.debug("WebSocket monitor thread interrupted as expected during shutdown");
                } catch (IOException e) {
                    // Handle IO errors (e.g., from sendWebsocketKeepAliveMessage or sendWebsocketPing)
                    logger.warn("Error in WebSocket communication: {}", e.getMessage());
                    try {
                        // Delay before retrying after an IO error
                        logger.debug("Retrying after IO error in {} seconds", BRIDGE_WEBSOCKET_RECONNECT_DELAY);
                        TimeUnit.SECONDS.sleep(BRIDGE_WEBSOCKET_RECONNECT_DELAY);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        logger.debug("Interrupted during IO error recovery {}", ie.getMessage());
                    }
                }
            }
            // Log when the thread stops
            logger.debug("WebSocket monitor thread stopped");
        }

        private void repeatHttpCheck() throws InterruptedException {
            TimeUnit.SECONDS.sleep(BRIDGE_WEBSOCKET_RECONNECT_DELAY);

            int httpStatus = probeHttpConnection();

            synchronized (FreeAtHomeBridgeHandler.this) {
                if (!equals(socketMonitor)) {
                    return;
                }
                httpConnectionOK.set(httpStatus == HttpStatus.OK_200);
                if (httpStatus != HttpStatus.OK_200) {
                    reportHttpFailure(httpStatus);
                }
            }

            if (httpStatus == HttpStatus.UNAUTHORIZED_401) {
                TimeUnit.SECONDS.sleep(BRIDGE_REJECTED_RECONNECT_DELAY);
            }
        }

        private boolean connectSession() throws InterruptedException {
            int delay = reconnectDelay.get();

            if (delay > 0) {
                logger.debug("Delaying (re)connect request by {} seconds.", delay);
                TimeUnit.SECONDS.sleep(delay);
            }

            if (!equals(socketMonitor)) {
                return false;
            }

            logger.debug("Server connecting to websocket");

            CompletableFuture<Session> connectionAttempt = connectWebsocketSession(this);
            boolean rejected = false;

            try {
                connectionAttempt.get(BRIDGE_WEBSOCKET_TIMEOUT, TimeUnit.SECONDS);

                if (isSocketConnectionAlive()) {
                    logger.debug("WebSocket session successfully established");
                    reconnectDelay.set(0); // Reset delay on successful connection
                    return true;
                }
            } catch (ExecutionException | TimeoutException e) {
                logger.debug("WebSocket connection failed: {}", e.toString());
                rejected = e.getCause() instanceof UpgradeException refusal
                        && refusal.getResponseStatusCode() == HttpStatus.UNAUTHORIZED_401;
            } finally {
                connectionAttempt.cancel(true);
            }

            reportConnectionFailure(rejected);
            return false;
        }

        private void reportConnectionFailure(boolean rejected) {
            synchronized (FreeAtHomeBridgeHandler.this) {
                if (equals(socketMonitor)) {
                    if (rejected) {
                        updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "@text/comm-error.wrong-credentials");
                    } else {
                        updateStatus(ThingStatusDetail.COMMUNICATION_ERROR, "@text/comm-error.general-websocket-issue");
                    }
                }
            }
            reconnectDelay.set(rejected ? BRIDGE_REJECTED_RECONNECT_DELAY : BRIDGE_WEBSOCKET_RECONNECT_DELAY);
        }
    }

    /**
     * Send keep-alive message to SysAp
     */
    public void sendWebsocketKeepAliveMessage(String message) throws IOException {
        Session localSession = websocketSession;

        if (localSession != null) {
            localSession.sendText(message, Callback.NOOP);
        }
    }

    /**
     * Send ping message to SysAp
     */
    public void sendWebsocketPing() throws IOException {
        Session localSession = websocketSession;

        if (localSession != null) {
            localSession.sendPing(ByteBuffer.wrap("ping".getBytes(StandardCharsets.UTF_8)), Callback.NOOP);
        }
    }

    /**
     * Get socket alive state
     *
     * @throws InterruptedException
     */
    public boolean isSocketConnectionAlive() {
        Session localSession = websocketSession;

        if (localSession == null) {
            logger.debug("Socket connection is null");
            return false;
        } else if (!localSession.isOpen()) {
            logger.debug("Socket connection is closed");
            return false;
        } else if (lastReceivedTime != 0) {
            long timeSinceLastReceived = System.currentTimeMillis() - lastReceivedTime;
            if (timeSinceLastReceived > BRIDGE_WEBSOCKET_TIMEOUT * 1000) {
                logger.warn("No data received for {} ms, assuming connection is dead", timeSinceLastReceived);
                localSession.close(StatusCode.ABNORMAL, "No data received", Callback.NOOP);
                return false;
            }
            return true;
        }
        return true;
    }

    /**
     * Socket closed. Report the state
     */
    private void onWebSocketClose(int statusCode, @Nullable String reason) {
        websocketSession = null;
        lastReceivedTime = 0;
        logger.warn("Socket Closed: [ {} ] {}", statusCode, reason);
    }

    /**
     * Socket connected. store the session for later use
     */
    private void onWebSocketConnect(FreeAtHomeWebsocketListener listener, @Nullable Session session) {
        Session localSession = session;

        if (localSession != null) {
            synchronized (this) {
                if (!listener.equals(websocketListener)) {
                    localSession.close(StatusCode.NORMAL, "Connection replaced", Callback.NOOP);
                    return;
                }
                websocketSession = localSession;
                lastReceivedTime = System.currentTimeMillis();
            }
            localSession.setIdleTimeout(java.time.Duration.ofSeconds(2L * BRIDGE_WEBSOCKET_KEEPALIVE));
            // Unit is milliseconds,
            // sendWebsocketPing() and
            // sendWebsocketKeepAliveMessage() are
            // called every
            // BRIDGE_WEBSOCKET_KEEPALIVE, so the
            // timeout should be at least 2 times
            // that
            logger.debug("WebSocket connection to SysAP established successfully, timeout: {} ms",
                    localSession.getIdleTimeout());

            updateConnectionStatus(listener);
        } else {
            logger.debug("Socket Connected - Timeout (invalid) - session: (invalid)");
        }
    }

    /**
     * Fetches the SysAP version over an established connection and sets the gateway status accordingly.
     */
    private void updateConnectionStatus(FreeAtHomeWebsocketListener listener) {
        boolean versionFetched;
        try {
            versionFetched = fetchSysapVersion();
        } catch (FreeAtHomeHttpCommunicationException e) {
            // The request has already reported the rejected credentials
            return;
        }

        synchronized (this) {
            if (!listener.equals(websocketListener) || websocketSession == null) {
                return;
            }

            if (versionFetched) {
                logger.debug("SysAP version fetched successfully after reconnect: {}", sysapVersion);
                updateStatus(ThingStatus.ONLINE); // Set the status to ONLINE
            } else {
                logger.debug("Failed to fetch SysAP version after successful reconnect");
                reportMissingVersion();
            }
        }
    }

    /**
     * Error caused. Report the state
     */
    private void onWebSocketError(@Nullable Throwable cause) {
        Session localSession = websocketSession;

        // Log the error with details if available
        if (cause != null) {
            logger.warn("WebSocket error occurred: {}", cause.getLocalizedMessage());
        } else {
            logger.warn("WebSocket error occurred: unknown cause");
        }

        // Check and close the session if it is still open
        if (localSession != null && localSession.isOpen()) {
            try {
                localSession.close(StatusCode.ABNORMAL, "Closed due to error", Callback.NOOP);
                logger.debug("WebSocket session closed due to error");
            } catch (Exception e) {
                logger.warn("Failed to close WebSocket session: {}", e.getMessage());
            }
        }

        // Set the session to null to indicate it is no longer valid
        websocketSession = null;

        // Update the thing status to OFFLINE with error details
        updateStatus(ThingStatusDetail.COMMUNICATION_ERROR,
                "WebSocket connection failed: " + (cause != null ? cause.getMessage() : "unknown error"));
    }

    /**
     * Binary message received. It shall not happen with the free@home SysAp
     */
    private void onWebSocketBinary(ByteBuffer payload, Callback callback) {
        logger.warn("Binary message received via websocket - It shall not happen with the free@home SysAp");
        callback.succeed();
    }

    private void onPong(ByteBuffer payload) {
        lastReceivedTime = System.currentTimeMillis();
        logger.debug("WebSocket pong received");
    }

    /**
     * Text message received. Processing will be started
     */
    void onWebSocketText(@Nullable String message) {
        if (message != null) {
            logger.debug("Received websocket text: {} ", message);

            setDatapointOnWebsocketFeedback(message);

            markDeviceRemovedOnWebsocketFeedback(message);

            announceAddedDevicesOnWebsocketFeedback(message);

            applyScenesOnWebsocketFeedback(message);
        } else {
            logger.debug("Invalid message string");
        }
    }

    @WebSocket
    public class FreeAtHomeWebsocketListener {

        private final AtomicLong connectionCheckDue = new AtomicLong(System.nanoTime());
        private volatile @Nullable Session session = null;

        private boolean startsConnectionCheck() {
            long now = System.nanoTime();
            long due = connectionCheckDue.get();
            long nextDue = now + TimeUnit.SECONDS.toNanos(BRIDGE_HTTP_CHECK_INTERVAL);
            return now - due >= 0 && connectionCheckDue.compareAndSet(due, nextDue);
        }

        private void allowConnectionCheck() {
            connectionCheckDue.set(System.nanoTime());
        }

        @OnWebSocketOpen
        public void onOpen(@Nullable Session session) {
            this.session = session;
            onWebSocketConnect(this, session);
        }

        @OnWebSocketClose
        public void onClose(int statusCode, @Nullable String reason) {
            synchronized (FreeAtHomeBridgeHandler.this) {
                if (equals(websocketListener)) {
                    onWebSocketClose(statusCode, reason);
                }
            }
        }

        @OnWebSocketError
        public void onError(@Nullable Throwable cause) {
            synchronized (FreeAtHomeBridgeHandler.this) {
                if (equals(websocketListener)) {
                    onWebSocketError(cause);
                }
            }
        }

        @OnWebSocketMessage
        public void onBinary(ByteBuffer payload, Callback callback) {
            onWebSocketBinary(payload, callback);
        }

        @OnWebSocketPong
        public void onPongReceived(ByteBuffer payload) {
            synchronized (FreeAtHomeBridgeHandler.this) {
                if (equals(websocketListener)) {
                    onPong(payload);
                }
            }
        }

        @OnWebSocketMessage
        public void onText(@Nullable String message) {
            synchronized (FreeAtHomeBridgeHandler.this) {
                if (!equals(websocketListener)) {
                    return;
                }
                if (message != null) {
                    lastReceivedTime = System.currentTimeMillis();
                }
            }

            if (message != null && message.toLowerCase(Locale.US).contains("bye")) {
                Session localSession = session;

                if (localSession != null) {
                    localSession.close(StatusCode.NORMAL, "Thanks", Callback.NOOP);
                }

                logger.debug("Websocket connection closed: {} ", message);
            } else {
                onWebSocketText(message);
            }
        }
    }
}

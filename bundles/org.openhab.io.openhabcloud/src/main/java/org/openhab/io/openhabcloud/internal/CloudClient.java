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

import java.io.IOException;
import java.net.MalformedURLException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import java.util.function.Supplier;

import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.BytesRequestContent;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.HttpResponseException;
import org.eclipse.jetty.client.ProtocolHandler;
import org.eclipse.jetty.client.Request;
import org.eclipse.jetty.client.Response;
import org.eclipse.jetty.client.Result;
import org.eclipse.jetty.client.transport.HttpConversation;
import org.eclipse.jetty.client.transport.HttpRequest;
import org.eclipse.jetty.client.transport.HttpResponse;
import org.eclipse.jetty.client.transport.ResponseListeners;
import org.eclipse.jetty.http.HttpField;
import org.eclipse.jetty.http.HttpFields;
import org.eclipse.jetty.http.HttpHeader;
import org.eclipse.jetty.http.HttpMethod;
import org.eclipse.jetty.http.HttpStatus;
import org.eclipse.jetty.io.AbstractConnection;
import org.eclipse.jetty.io.ByteBufferPool;
import org.eclipse.jetty.io.Connection;
import org.eclipse.jetty.io.EndPoint;
import org.eclipse.jetty.io.RetainableByteBuffer;
import org.eclipse.jetty.util.BufferUtil;
import org.eclipse.jetty.util.Callback;
import org.eclipse.jetty.util.URIUtil;
import org.eclipse.jetty.util.thread.AutoLock;
import org.eclipse.jetty.websocket.client.WebSocketClient;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.openhab.core.common.ThreadPoolManager;
import org.openhab.core.events.AbstractEvent;
import org.openhab.core.io.rest.Webhook;
import org.openhab.io.openhabcloud.internal.socketio.SocketIoClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * This class provides communication between openHAB and the openHAB Cloud service.
 * It also implements async http proxy for serving requests from user to
 * openHAB through the openHAB Cloud. It uses Socket.IO connection to connect to
 * the openHAB Cloud service and Jetty Http client to send local http requests to
 * openHAB.
 *
 * @author Victor Belov - Initial contribution
 * @author Kai Kreuzer - migrated code to new Jetty client and ESH APIs
 * @author Dan Cunningham - Extended notification enhancements
 * @author Miguel Álvarez Díez - Proxy upgraded WebSocket connections
 * @author Holger Friedrich - Replaced the Socket.IO library by a client based on Jetty
 */
public class CloudClient {

    /*
     * Logger for this class
     */
    private final Logger logger = LoggerFactory.getLogger(CloudClient.class);

    /*
     * This variable holds base URL for the openHAB Cloud connections
     */
    private final String baseURL;

    /*
     * This variable holds openHAB's UUID for authenticating and connecting to the openHAB Cloud
     */
    private final String uuid;

    /*
     * This variable holds openHAB's secret for authenticating and connecting to the openHAB Cloud
     */
    private final String secret;

    /*
     * This variable holds the openHAB version reported to the openHAB Cloud
     */
    private final String openhabVersion;

    /*
     * This variable holds local openHAB's base URL for connecting to the local openHAB instance
     */
    private final String localBaseUrl;

    /*
     * This variable holds instance of Jetty HTTP client to make requests to local openHAB
     */
    private final HttpClient jettyClient;

    /*
     * This variable holds instance of Jetty WebSocket client to connect to the openHAB Cloud
     */
    private final WebSocketClient webSocketClient;

    /*
     * This map holds HTTP requests to local openHAB which are currently running
     */
    private final Map<Integer, Request> runningRequests = new ConcurrentHashMap<>();
    /*
     * This weak map holds HTTP requests identifiers
     */
    private final Map<Request, Integer> requestIds = Collections.synchronizedMap(new WeakHashMap<>());
    /*
     * This weak map holds HTTP requests upgraded websocket connection
     */
    private final Map<HttpRequest, OpenHABWebSocketConnection> websocketConnections = Collections
            .synchronizedMap(new WeakHashMap<>());

    /*
     * Webhook emit operations queued while disconnected; drained on next onConnect()
     * or failed in shutdown().
     */
    private record PendingWebhookEmit(CompletableFuture<?> future, Runnable emit) {
    }

    private final ConcurrentLinkedDeque<PendingWebhookEmit> pendingWebhookEmits = new ConcurrentLinkedDeque<>();

    /*
     * Max time a queued webhook operation will wait for the cloud to (re)connect before failing.
     */
    private static final int WEBHOOK_QUEUE_WAIT_SECONDS = 60;

    /*
     * This variable holds instance of Socket.IO client class which provides communication
     * with the openHAB Cloud
     */
    private volatile SocketIoClient socket;

    /*
     * The protocol of the openHAB-cloud URL.
     */
    private String protocol = "https";

    /*
     * This variable holds instance of CloudClientListener which provides callbacks to communicate
     * certain events from the openHAB Cloud back to openHAB
     */
    private CloudClientListener listener;
    private boolean remoteAccessEnabled;
    private Set<String> exposedItems;

    /*
     * Scheduler for the heartbeat and the reconnects of the openHAB Cloud connection, and for webhook timeouts
     */
    protected final ScheduledExecutorService scheduler = ThreadPoolManager
            .getScheduledPool(ThreadPoolManager.THREAD_POOL_NAME_COMMON);

    /**
     * Constructor of CloudClient
     *
     * @param httpClient started HTTP client for the requests to the local openHAB
     * @param webSocketClient started WebSocket client for the connection to the openHAB Cloud
     * @param uuid openHAB's UUID to connect to the openHAB Cloud
     * @param secret openHAB's Secret to connect to the openHAB Cloud
     * @param openhabVersion openHAB version reported to the openHAB Cloud
     * @param remoteAccessEnabled Allow the openHAB Cloud to be used as a remote proxy
     * @param exposedItems Items that are made available to apps connected to the openHAB Cloud
     */
    public CloudClient(HttpClient httpClient, WebSocketClient webSocketClient, String uuid, String secret,
            String openhabVersion, String baseURL, String localBaseUrl, boolean remoteAccessEnabled,
            Set<String> exposedItems) {
        this.uuid = uuid;
        this.secret = secret;
        this.openhabVersion = openhabVersion;
        this.baseURL = baseURL;
        this.localBaseUrl = localBaseUrl;
        this.remoteAccessEnabled = remoteAccessEnabled;
        this.exposedItems = exposedItems;
        this.jettyClient = httpClient;
        this.webSocketClient = webSocketClient;
        // configure websocket upgrade handler
        jettyClient.getProtocolHandlers()
                .put(new WebSocketProxyUpgrade(() -> socket, requestIds, websocketConnections, httpClient));
    }

    /**
     * Connect to the openHAB Cloud
     */

    public void connect() {
        SocketIoClient socket;
        try {
            URI baseUri = new URI(baseURL);
            protocol = baseUri.toURL().getProtocol();
            Map<String, String> headers = Map.of( //
                    "uuid", uuid, //
                    "secret", secret, //
                    "openhabversion", openhabVersion, //
                    "clientversion", CloudService.clientVersion, //
                    "remoteaccess", Boolean.toString(remoteAccessEnabled));
            socket = new SocketIoClient(webSocketClient, scheduler, baseUri, headers,
                    new SocketIoClient.ConnectionListener() {
                        @Override
                        public void onConnect() {
                            logger.debug("Socket.IO connected");
                            CloudClient.this.onConnect();
                        }

                        @Override
                        public void onDisconnect(String reason) {
                            logger.warn("Socket.IO disconnected: {}", reason);
                            CloudClient.this.onDisconnect();
                        }

                        @Override
                        public void onConnectError(String message, long retryDelay) {
                            logger.warn("Error connecting to the openHAB Cloud instance: {}. Reconnecting after {} ms.",
                                    message, retryDelay);
                        }
                    });
        } catch (URISyntaxException | MalformedURLException | IllegalArgumentException e) {
            logger.error("Error creating Socket.IO: {}", e.getMessage());
            return;
        }
        socket.on("request", args -> onEvent("request", (JSONObject) args[0]));
        socket.on("websocket", args -> onWSEvent((Integer) args[0], (byte[]) args[1]));
        socket.on("cancel", args -> onEvent("cancel", (JSONObject) args[0]));
        socket.on("command", args -> onEvent("command", (JSONObject) args[0]));
        this.socket = socket;
        socket.connect();
    }

    /**
     * Callback method for socket.io client which is called when connection is established
     */

    public void onConnect() {
        logger.info("Connected to the openHAB Cloud service (UUID = {}, base URL = {})", censored(this.uuid),
                this.localBaseUrl);
        drainPendingWebhookEmits();
    }

    private void drainPendingWebhookEmits() {
        if (pendingWebhookEmits.isEmpty()) {
            return;
        }
        logger.debug("Draining {} queued webhook operation(s) after cloud connect", pendingWebhookEmits.size());
        PendingWebhookEmit pending;
        while ((pending = pendingWebhookEmits.poll()) != null) {
            try {
                pending.emit().run();
            } catch (RuntimeException e) {
                logger.debug("Queued webhook emit threw: {}", e.getMessage(), e);
            }
        }
    }

    private void failPendingWebhookEmits(String reason) {
        if (pendingWebhookEmits.isEmpty()) {
            return;
        }
        logger.debug("Failing {} queued webhook operation(s): {}", pendingWebhookEmits.size(), reason);
        PendingWebhookEmit pending;
        while ((pending = pendingWebhookEmits.poll()) != null) {
            if (!pending.future().isDone()) {
                pending.future().completeExceptionally(new IOException(reason));
            }
        }
    }

    /**
     * Callback method for socket.io client which is called when disconnect occurs
     */

    public void onDisconnect() {
        logger.info("Disconnected from the openHAB Cloud service (UUID = {}, base URL = {})", censored(this.uuid),
                this.localBaseUrl);
        // And clean up the list of running requests
        runningRequests.clear();
    }

    /**
     * Callback method for socket.io client which is called when a message is received
     */

    public void onEvent(String event, JSONObject data) {
        logger.debug("on(): {}", event);
        if ("command".equals(event)) {
            handleCommandEvent(data);
            return;
        }
        if (remoteAccessEnabled) {
            if ("request".equals(event)) {
                handleRequestEvent(data);
            } else if ("cancel".equals(event)) {
                handleCancelEvent(data);
            } else {
                logger.warn("Unsupported event from openHAB Cloud: {}", event);
            }
        } else {
            logger.warn("Ignoring incoming {} event, remote access not enabled", event);
        }
    }

    /**
     * Callback method for socket.io client which handles the websocket connection data events,
     * it writes the data to the upgraded request connection.
     */
    public void onWSEvent(int requestId, byte[] data) {
        logger.trace("on({}): websocket incoming {} bytes", requestId, data.length);
        var request = runningRequests.get(requestId);
        if (request == null) {
            logger.debug("Received ws data for missed request {}", requestId);
            return;
        }
        OpenHABWebSocketConnection webSocketConnection = websocketConnections.get(request);
        if (webSocketConnection == null) {
            logger.debug("WebSocket connection missed for request {}", requestId);
            return;
        }
        if (remoteAccessEnabled) {
            try {
                webSocketConnection.write(ByteBuffer.wrap(data));
            } catch (IOException e) {
                logger.debug("IOException writing WebSocket data: {}", e.getMessage());
                webSocketConnection.close();
            }
        } else {
            logger.warn("Ignoring incoming WebSocket data, remote access not enabled");
        }
    }

    private void handleRequestEvent(JSONObject data) {
        try {
            // Get unique request Id
            int requestId = data.getInt("id");
            logger.debug("Got request {}", requestId);
            // Get request path
            String requestPath = data.getString("path");
            logger.debug("Path {}", requestPath);
            // Get request method
            String requestMethod = data.getString("method");
            logger.debug("Method {}", requestMethod);
            // Get JSONObject for request headers
            JSONObject requestHeadersJson = data.getJSONObject("headers");
            logger.debug("Headers: {}", requestHeadersJson.toString());
            // Get request body
            String requestBody = data.getString("body");
            logger.trace("Body {}", requestBody);
            // Get JSONObject for request query parameters
            JSONObject requestQueryJson = data.getJSONObject("query");
            logger.debug("Query {}", requestQueryJson.toString());
            // Create URI builder with base request URI of openHAB and path from request
            String newPath = URIUtil.addPaths(localBaseUrl, requestPath);

            String source = null;
            if (requestHeadersJson.has("x-openhab-source")) {
                source = requestHeadersJson.getString("x-openhab-source");
            }
            if (source == null && requestQueryJson.has("source")) {
                source = requestQueryJson.getString("source");
            }
            String userId = null;
            if (data.has("userId")) {
                userId = data.getString("userId");
            }
            requestHeadersJson.put("x-openhab-source",
                    AbstractEvent.buildDelegatedSource(source, CloudService.CLOUD_EVENT_SOURCE, userId));

            Iterator<String> queryIterator = requestQueryJson.keys();
            // Add query parameters to URI builder, if any
            if (queryIterator.hasNext()) {
                newPath += "?";
                while (queryIterator.hasNext()) {
                    String queryName = queryIterator.next();
                    newPath += queryName;
                    newPath += "=";
                    newPath += URLEncoder.encode(requestQueryJson.getString(queryName), "UTF-8");
                    if (queryIterator.hasNext()) {
                        newPath += "&";
                    }
                }
            }
            // Finally get the future request URI
            URI requestUri = new URI(newPath);
            // All preparations which are common for different methods are done
            // Now perform the request to openHAB
            // If method is GET
            logger.debug("Request method is {}", requestMethod);
            Request request = jettyClient.newRequest(requestUri);
            setRequestHeaders(request, requestHeadersJson);
            final String proto = data.has("protocol") ? data.getString("protocol") : protocol;
            request.headers(headers -> headers.put("X-Forwarded-Proto", proto));
            HttpMethod method = HttpMethod.fromString(requestMethod);
            if (method == null) {
                logger.debug("Unsupported request method {}", requestMethod);
                return;
            }
            request.method(method);
            if (!requestBody.isEmpty()) {
                request.body(new BytesRequestContent(requestBody.getBytes(StandardCharsets.UTF_8)));
            }

            request.onResponseHeaders(response -> {
                logger.debug("onHeaders {}", requestId);
                JSONObject responseJson = new JSONObject();
                try {
                    responseJson.put("id", requestId);
                    responseJson.put("headers", getJSONHeaders(response.getHeaders()));
                    responseJson.put("responseStatusCode", response.getStatus());
                    responseJson.put("responseStatusText", response.getReason());
                    socket.emit("responseHeader", responseJson);
                    logger.trace("Sent headers to request {}", requestId);
                    logger.trace("{}", responseJson.toString());
                } catch (JSONException e) {
                    logger.debug("{}", e.getMessage());
                }
            }).onResponseContent((theResponse, content) -> {
                logger.debug("onResponseContent: {}, content size {}", requestId, String.valueOf(content.remaining()));
                JSONObject responseJson = new JSONObject();
                try {
                    responseJson.put("id", requestId);
                    responseJson.put("body", BufferUtil.toArray(content));
                    if (logger.isTraceEnabled()) {
                        logger.trace("{}", StandardCharsets.UTF_8.decode(content).toString());
                    }
                    socket.emit("responseContentBinary", responseJson);
                    logger.trace("Sent content to request {}", requestId);
                } catch (JSONException e) {
                    logger.debug("{}", e.getMessage());
                }
            }).onRequestFailure((origRequest, failure) -> {
                logger.debug("onRequestFailure: {},  {}", requestId, failure.getMessage());
                JSONObject responseJson = new JSONObject();
                try {
                    responseJson.put("id", requestId);
                    responseJson.put("responseStatusText", "openHAB connection error: " + failure.getMessage());
                    socket.emit("responseError", responseJson);
                } catch (JSONException e) {
                    logger.debug("{}", e.getMessage());
                }
            }).send(result -> {
                logger.debug("onComplete: {}", requestId);
                // Remove this request from list of running requests
                runningRequests.remove(requestId);
                if ((result != null && result.isFailed())
                        && (result.getResponse() != null && result.getResponse().getStatus() != HttpStatus.OK_200)) {
                    if (result.getFailure() != null) {
                        logger.debug("Jetty request {} failed: {}", requestId, result.getFailure().getMessage());
                    }
                    if (result.getRequestFailure() != null) {
                        logger.debug("Request Failure: {}", result.getRequestFailure().getMessage());
                    }
                    if (result.getResponseFailure() != null) {
                        logger.debug("Response Failure: {}", result.getResponseFailure().getMessage());
                    }
                }
                JSONObject responseJson = new JSONObject();
                try {
                    responseJson.put("id", requestId);
                    socket.emit("responseFinished", responseJson);
                    logger.debug("Finished responding to request {}", requestId);
                } catch (JSONException e) {
                    logger.debug("{}", e.getMessage());
                }
            });

            // If successfully submitted request to http client, add it to the list of currently
            // running requests to be able to cancel it if needed
            runningRequests.put(requestId, request);
            // To recover id from request instance
            requestIds.put(request, requestId);
        } catch (JSONException | IOException | URISyntaxException e) {
            logger.debug("{}", e.getMessage());
        }
    }

    private void setRequestHeaders(Request request, JSONObject requestHeadersJson) {
        Iterator<String> headersIterator = requestHeadersJson.keys();
        // Convert JSONObject of headers into Header ArrayList
        while (headersIterator.hasNext()) {
            String headerName = headersIterator.next();
            String headerValue;
            try {
                headerValue = requestHeadersJson.getString(headerName);
                logger.debug("Jetty set header {} = {}", headerName, headerValue);
                if (!"Content-Length".equalsIgnoreCase(headerName)) {
                    request.headers(headers -> headers.put(headerName, headerValue));
                }
            } catch (JSONException e) {
                logger.warn("Error processing request headers: {}", e.getMessage());
            }
        }
    }

    private void handleCancelEvent(JSONObject data) {
        try {
            int requestId = data.getInt("id");
            logger.debug("Received cancel for request {}", requestId);
            // Find and abort running request
            Request request = runningRequests.get(requestId);
            if (request != null) {
                var webSocketConnection = websocketConnections.get((HttpRequest) request);
                if (webSocketConnection == null) {
                    request.abort(new InterruptedException());
                } else {
                    webSocketConnection.closeQuietly();
                }
                runningRequests.remove(requestId);
            }
        } catch (JSONException e) {
            logger.debug("{}", e.getMessage());
        }
    }

    private void handleCommandEvent(JSONObject data) {
        String itemName = data.getString("item");
        if (exposedItems.contains(itemName)) {
            try {
                logger.debug("Received command {} for item {}.", data.getString("command"), itemName);
                if (this.listener != null) {
                    this.listener.sendCommand(itemName, data.getString("command"), data.getString("source"),
                            data.getString("userId"));
                }
            } catch (JSONException e) {
                logger.debug("{}", e.getMessage());
            }
        } else {
            logger.warn("Received command from openHAB Cloud for item '{}', which is not exposed.", itemName);
        }
    }

    /**
     * This method sends notification to the openHAB Cloud
     *
     * @param userId openHAB Cloud user id
     * @param message notification message text
     * @param icon name of the icon for this notification
     * @param tag name for this notification (formerly severity)
     * @param title for the notification
     * @param referenceId an identifier used to collapse and hide notifications
     * @param onClickAction the action to perform when clicked
     * @param mediaAttachmentUrl the media to attach to a notification
     * @param actionButton1 an action button in the format "Title=Action"
     * @param actionButton2 an action button in the format "Title=Action"
     * @param actionButton3 an action button in the format "Title=Action"
     */
    public void sendNotification(String userId, String message, @Nullable String icon, @Nullable String tag,
            @Nullable String title, @Nullable String referenceId, @Nullable String onClickAction,
            @Nullable String mediaAttachmentUrl, @Nullable String actionButton1, @Nullable String actionButton2,
            @Nullable String actionButton3) {
        sendNotificationInternal(userId, message, icon, tag, title, referenceId, onClickAction, mediaAttachmentUrl,
                actionButton1, actionButton2, actionButton3);
    }

    /**
     * This method sends broadcast notification to the openHAB Cloud
     *
     * @param message notification message text
     * @param icon name of the icon for this notification
     * @param tag name for this notification (formerly severity)
     * @param title for this notification
     * @param referenceId an identifier used to collapse and hide notifications
     * @param onClickAction the action to perform when clicked
     * @param mediaAttachmentUrl the media to attach to a notification
     * @param actionButton1 an action button in the format "Title=Action"
     * @param actionButton2 an action button in the format "Title=Action"
     * @param actionButton3 an action button in the format "Title=Action"
     */
    public void sendBroadcastNotification(String message, @Nullable String icon, @Nullable String tag,
            @Nullable String title, @Nullable String referenceId, @Nullable String onClickAction,
            @Nullable String mediaAttachmentUrl, @Nullable String actionButton1, @Nullable String actionButton2,
            @Nullable String actionButton3) {
        sendNotificationInternal(null, message, icon, tag, title, referenceId, onClickAction, mediaAttachmentUrl,
                actionButton1, actionButton2, actionButton3);
    }

    private void sendNotificationInternal(@Nullable String userId, String message, @Nullable String icon,
            @Nullable String tag, @Nullable String title, @Nullable String referenceId, @Nullable String onClickAction,
            @Nullable String mediaAttachmentUrl, @Nullable String actionButton1, @Nullable String actionButton2,
            @Nullable String actionButton3) {
        if (isConnected()) {
            JSONObject notificationMessage = new JSONObject();
            try {
                if (userId != null) {
                    notificationMessage.put("userId", userId);
                }

                notificationMessage.put("type", "notification");
                notificationMessage.put("message", message);

                if (icon != null) {
                    notificationMessage.put("icon", icon);
                }
                if (tag != null) {
                    notificationMessage.put("tag", tag);
                }
                if (referenceId != null) {
                    notificationMessage.put("reference-id", referenceId);
                }
                if (title != null) {
                    notificationMessage.put("title", title);
                }
                if (onClickAction != null) {
                    notificationMessage.put("on-click", onClickAction);
                }
                if (mediaAttachmentUrl != null) {
                    notificationMessage.put("media-attachment-url", mediaAttachmentUrl);
                }
                JSONArray actionArray = createActionArray(actionButton1, actionButton2, actionButton3);
                if (!actionArray.isEmpty()) {
                    notificationMessage.put("actions", actionArray);
                }
                socket.emit(userId == null ? "broadcastnotification" : "notification", notificationMessage);
            } catch (JSONException e) {
                logger.debug("{}", e.getMessage());
            }
        } else {
            logger.debug("No connection, notification is not sent");
        }
    }

    /**
     * This method sends log notification to the openHAB Cloud
     *
     * @param message notification message text
     * @param icon name of the icon for this notification
     * @param severity severity name for this notification
     */
    public void sendLogNotification(String message, @Nullable String icon, @Nullable String severity) {
        if (isConnected()) {
            JSONObject notificationMessage = new JSONObject();
            try {
                notificationMessage.put("message", message);
                notificationMessage.put("icon", icon);
                notificationMessage.put("severity", severity);
                socket.emit("lognotification", notificationMessage);
            } catch (JSONException e) {
                logger.debug("{}", e.getMessage());
            }
        } else {
            logger.debug("No connection, notification is not sent");
        }
    }

    /**
     * This method hides a notification by its reference id for a single user
     *
     * @param userId openHAB Cloud user id
     * @param referenceId the reference id
     */
    public void hideNotificationByReferenceId(String userId, String referenceId) {
        hideNotificationInternal(userId, referenceId, null);
    }

    /**
     * This method hides a notification by its reference id for all users
     *
     * @param referenceId the reference id
     */
    public void hideBroadcastNotificationByReferenceId(String referenceId) {
        hideNotificationInternal(null, referenceId, null);
    }

    /**
     * This method hides a notification by its tag for all users
     *
     * @param userId openHAB Cloud user id
     * @param tag severity name for this notification
     */
    public void hideNotificationByTag(String userId, String tag) {
        hideNotificationInternal(userId, null, tag);
    }

    /**
     * This method hides a notification by its tag for all users
     *
     * @param tag name for this notification
     */
    public void hideBroadcastNotificationByTag(String tag) {
        hideNotificationInternal(null, null, tag);
    }

    private void hideNotificationInternal(@Nullable String userId, @Nullable String referenceId, @Nullable String tag) {
        if (isConnected()) {
            JSONObject notificationMessage = new JSONObject();
            try {
                notificationMessage.put("type", "hideNotification");

                if (userId != null) {
                    notificationMessage.put("userId", userId);
                }
                if (referenceId != null) {
                    notificationMessage.put("reference-id", referenceId);
                }
                if (tag != null) {
                    notificationMessage.put("tag", tag);
                }
                socket.emit(userId == null ? "broadcastnotification" : "notification", notificationMessage);
            } catch (JSONException e) {
                logger.debug("{}", e.getMessage());
            }
        } else {
            logger.debug("No connection, notification is not sent");
        }
    }

    /**
     * Send item update to openHAB Cloud
     *
     * @param itemName the name of the item
     * @param itemState updated item state
     *
     */
    public void sendItemUpdate(String itemName, String itemState) {
        if (isConnected()) {
            logger.debug("Sending update '{}' for item '{}'", itemState, itemName);
            JSONObject itemUpdateMessage = new JSONObject();
            try {
                itemUpdateMessage.put("itemName", itemName);
                itemUpdateMessage.put("itemStatus", itemState);
                socket.emit("itemupdate", itemUpdateMessage);
            } catch (JSONException e) {
                logger.debug("{}", e.getMessage());
            }
        } else {
            logger.debug("No connection, Item update is not sent");
        }
    }

    /**
     * Register a webhook with the openHAB Cloud for the given local path.
     *
     * @param localPath the local path to forward webhook requests to
     * @param future the future to complete with the {@link Webhook} or an error
     */
    protected void registerWebhook(String localPath, CompletableFuture<Webhook> future) {
        emitWebhookEvent("webhook:register", localPath, future, CloudClient::toWebhook,
                "Webhook registration timed out");
    }

    private static Webhook toWebhook(JSONObject response) {
        try {
            URL url = new URL(response.getString("webhookUrl"));
            Instant expiresAt = response.has("expiresAt") ? Instant.parse(response.getString("expiresAt"))
                    : Instant.now().plus(Duration.ofDays(30));
            return new Webhook(url, expiresAt);
        } catch (MalformedURLException e) {
            throw new IllegalArgumentException("Invalid webhook URL from openHAB Cloud", e);
        }
    }

    /**
     * Remove a webhook from the openHAB Cloud for the given local path.
     *
     * @param localPath the local path whose webhook should be removed
     * @param future the future to complete when the webhook is removed or on error
     */
    public void removeWebhook(String localPath, CompletableFuture<Void> future) {
        emitWebhookEvent("webhook:remove", localPath, future, response -> null, "Webhook removal timed out");
    }

    private <T> void emitWebhookEvent(String eventName, String localPath, CompletableFuture<T> future,
            Function<JSONObject, T> successHandler, String timeoutMessage) {
        Runnable emit = () -> doEmitWebhookEvent(eventName, localPath, future, successHandler, timeoutMessage);
        if (isConnected()) {
            emit.run();
            return;
        }
        // Cloud connection is bouncing (e.g. during CloudService.modified()); queue and let onConnect drain.
        logger.debug("Queueing {} for localPath {} until cloud is connected", eventName, localPath);
        PendingWebhookEmit pending = new PendingWebhookEmit(future, emit);
        pendingWebhookEmits.add(pending);
        scheduler.schedule(() -> {
            if (pendingWebhookEmits.remove(pending) && !future.isDone()) {
                future.completeExceptionally(new IOException("Timed out waiting for cloud connection"));
            }
        }, WEBHOOK_QUEUE_WAIT_SECONDS, TimeUnit.SECONDS);
    }

    private <T> void doEmitWebhookEvent(String eventName, String localPath, CompletableFuture<T> future,
            Function<JSONObject, T> successHandler, String timeoutMessage) {
        try {
            JSONObject data = new JSONObject();
            data.put("localPath", localPath);
            logger.debug("Emitting {} for localPath {}", eventName, localPath);
            boolean sent = socket.emitWithAck(eventName, args -> {
                try {
                    if (args.length == 0 || !(args[0] instanceof JSONObject)) {
                        future.completeExceptionally(new IOException("Missing or invalid response from openHAB Cloud"));
                        return;
                    }
                    JSONObject response = (JSONObject) args[0];
                    boolean success = response.optBoolean("success");
                    logger.debug("{} for {} success={}{}", eventName, localPath, success,
                            response.has("expiresAt") ? " expiresAt=" + response.optString("expiresAt") : "");
                    if (success) {
                        future.complete(successHandler.apply(response));
                    } else {
                        future.completeExceptionally(new IOException(response.optString("error", "Unknown error")));
                    }
                } catch (RuntimeException e) {
                    logger.debug("Failed to parse {} response for {}", eventName, localPath, e);
                    future.completeExceptionally(new IOException("Invalid response from cloud", e));
                }
            }, data);
            if (!sent) {
                future.completeExceptionally(new IOException("Not connected to the openHAB Cloud"));
                return;
            }
            scheduler.schedule(() -> {
                if (!future.isDone()) {
                    future.completeExceptionally(new IOException(timeoutMessage));
                }
            }, 30, TimeUnit.SECONDS);
        } catch (JSONException e) {
            future.completeExceptionally(new IOException("Failed to build webhook request", e));
        }
    }

    /**
     * Returns true if openHAB Cloud connection is active
     */
    public boolean isConnected() {
        SocketIoClient socket = this.socket;
        return socket != null && socket.isConnected();
    }

    /**
     * Disconnect from openHAB Cloud
     */
    public void shutdown() {
        logger.info("Shutting down openHAB Cloud service connection");
        failPendingWebhookEmits("Cloud connector shut down");
        SocketIoClient socket = this.socket;
        if (socket != null) {
            socket.close();
        }
    }

    public void setListener(CloudClientListener listener) {
        this.listener = listener;
    }

    private JSONObject getJSONHeaders(HttpFields httpFields) {
        JSONObject headersJSON = new JSONObject();
        try {
            for (HttpField field : httpFields) {
                headersJSON.put(field.getName(), field.getValue());
            }
        } catch (JSONException e) {
            logger.warn("Error forming response headers: {}", e.getMessage());
        }
        return headersJSON;
    }

    private JSONArray createActionArray(@Nullable String... actionStrings) {
        JSONArray actionArray = new JSONArray();
        for (String actionString : actionStrings) {
            if (actionString == null) {
                continue;
            }
            String[] parts = actionString.split("=", 2);
            if (parts.length == 2) {
                JSONObject action = new JSONObject();
                action.put("title", parts[0]);
                action.put("action", parts[1]);
                actionArray.put(action);
            }
        }
        return actionArray;
    }

    private static String censored(String secret) {
        if (secret.length() < 4) {
            return "*******";
        }
        return secret.substring(0, 2) + "..." + secret.substring(secret.length() - 2, secret.length());
    }

    /**
     * A {@link ProtocolHandler} implementation that intercept websocket upgraded connections and
     * creates {@link OpenHABWebSocketConnection} instances to proxy the WebSocket data between the Cloud Connector
     * and the OpenHAB server.
     *
     * @author Miguel Álvarez Díez - Initial contribution
     */
    private static class WebSocketProxyUpgrade implements ProtocolHandler {
        private final Logger logger = LoggerFactory.getLogger(WebSocketProxyUpgrade.class);
        private final String name = "upgrade";
        private final List<String> protocols = List.of("websocket");
        private final Supplier<SocketIoClient> ioSocketSupplier;
        private final Map<Request, Integer> requestIds;
        private final Map<HttpRequest, OpenHABWebSocketConnection> websocketConnections;
        private final HttpClient client;

        public WebSocketProxyUpgrade(Supplier<SocketIoClient> ioSocketSupplier, Map<Request, Integer> requestIds,
                Map<HttpRequest, OpenHABWebSocketConnection> websocketConnections, HttpClient httpClient) {
            this.ioSocketSupplier = ioSocketSupplier;
            this.requestIds = requestIds;
            this.websocketConnections = websocketConnections;
            this.client = httpClient;
        }

        @Override
        public String getName() {
            return name;
        }

        @Override
        public boolean accept(Request request, Response response) {
            boolean upgraded = HttpStatus.SWITCHING_PROTOCOLS_101 == response.getStatus();
            return upgraded && checkProtocol(request);
        }

        protected boolean checkProtocol(Request request) {
            HttpField requestUpgrade = request.getHeaders().getField(HttpHeader.UPGRADE);
            return requestUpgrade != null && protocols.stream().anyMatch(requestUpgrade::contains);
        }

        @Override
        public Response.Listener getResponseListener() {
            return new Response.Listener() {
                @Override
                public void onComplete(Result result) {
                    HttpResponse response = (HttpResponse) result.getResponse();
                    HttpRequest request = (HttpRequest) response.getRequest();
                    if (result.isSucceeded()) {
                        if (!requestIds.containsKey(request)) {
                            throw new HttpResponseException("Upgrade without request id", response);
                        }
                        int requestId = requestIds.get(request);
                        logger.debug("Upgrading request {}", requestId);
                        try {
                            HttpConversation conversation = request.getConversation();
                            EndPoint endPoint = (EndPoint) conversation.getAttribute(EndPoint.class.getName());
                            if (endPoint == null) {
                                throw new HttpResponseException("Upgrade without " + EndPoint.class.getSimpleName(),
                                        response);
                            }
                            OpenHABWebSocketConnection ohWebSocketConnection = new OpenHABWebSocketConnection(requestId,
                                    endPoint, response, ioSocketSupplier, client);
                            websocketConnections.put(request, ohWebSocketConnection);
                            endPoint.upgrade(ohWebSocketConnection);
                            // disable further request listeners
                            conversation.updateResponseListeners(null);
                        } catch (Throwable x) {
                            forwardFailureComplete(request, null, response, x);
                        }
                    } else {
                        forwardFailureComplete(request, result.getRequestFailure(), response,
                                result.getResponseFailure());
                    }
                }
            };
        }

        private void forwardFailureComplete(HttpRequest request, Throwable requestFailure, Response response,
                Throwable responseFailure) {
            HttpConversation conversation = request.getConversation();
            ResponseListeners responseListeners = new ResponseListeners(conversation.getResponseListeners());
            conversation.updateResponseListeners(null);
            responseListeners.emitFailureComplete(new Result(request, requestFailure, response, responseFailure));
        }
    }

    /**
     * A {@link Connection} implementation used to proxy WebSocket connections between OpenHAB and the Cloud connector.
     * It emits the response headers to the connector on initialization, then emits the incoming socket data and
     * allows to write to the socket.
     */
    private static class OpenHABWebSocketConnection extends AbstractConnection
            implements Runnable, Connection.UpgradeTo {
        private final Logger logger = LoggerFactory.getLogger(OpenHABWebSocketConnection.class);
        private final int requestId;
        private final EndPoint endPoint;
        private final HttpResponse upgradeResponse;
        private final Supplier<SocketIoClient> socketIOSupplier;
        private final AutoLock lock;
        private final ByteBufferPool byteBufferPool;
        private final AtomicBoolean isFilling = new AtomicBoolean(false);
        private final AtomicBoolean writing = new AtomicBoolean(false);
        private final ConcurrentLinkedDeque<ByteBuffer> writeQueue = new ConcurrentLinkedDeque<>();
        private @Nullable RetainableByteBuffer networkBuffer;

        public OpenHABWebSocketConnection(int requestId, EndPoint endPoint, HttpResponse upgradeResponse,
                Supplier<SocketIoClient> socketIOSupplier, HttpClient client) {
            super(endPoint, client.getExecutor());
            this.requestId = requestId;
            this.endPoint = endPoint;
            this.upgradeResponse = upgradeResponse;
            this.socketIOSupplier = socketIOSupplier;
            this.byteBufferPool = client.getByteBufferPool();
            this.lock = new AutoLock();
            setInputBufferSize(4 * 1024); // Default jetty WebSocket network transport read size
            emitUpgradeHeaders();
        }

        private void emitUpgradeHeaders() {
            logger.debug("onUpgradeHeaders {}", requestId);
            JSONObject upgradeJson = new JSONObject();
            JSONObject headersJSON = new JSONObject();
            try {
                for (HttpField field : upgradeResponse.getHeaders()) {
                    headersJSON.put(field.getName(), field.getValue());
                }
                upgradeJson.put("id", requestId);
                upgradeJson.put("headers", headersJSON);
                upgradeJson.put("responseStatusCode", upgradeResponse.getStatus());
                upgradeJson.put("responseStatusText", upgradeResponse.getReason());
            } catch (JSONException e) {
                logger.debug("Error writing upgrade headers: {}", e.getMessage());
                close();
                return;
            }
            var socketIO = socketIOSupplier.get();
            if (socketIO == null || !socketIO.isConnected()) {
                logger.warn("Missing socket");
                close();
                return;
            }
            socketIO.emit("responseHeader", upgradeJson);
        }

        public synchronized void write(ByteBuffer byteBuffer) throws IOException {
            if (writing.compareAndSet(false, true)) {
                // No write in progress — write directly
                endPoint.write(Callback.from(this::writeNext, this::onWriteError), byteBuffer);
            } else {
                // Write in progress — queue for later
                writeQueue.add(byteBuffer);
            }
        }

        private synchronized void writeNext() {
            if (writeQueue.isEmpty()) {
                writing.set(false);
            } else {
                endPoint.write(Callback.from(this::writeNext, this::onWriteError), writeQueue.pollFirst());
            }
        }

        private void onWriteError(Throwable throwable) {
            logger.warn("WebSocket write error: {}", throwable.getMessage());
            close();
        }

        @Override
        public void run() {
            startReadAsync();
        }

        private void startReadAsync() {
            acquireNetworkBuffer();
            try {
                int totalRead = 0;
                while (true) {
                    if (!getEndPoint().isOpen()) {
                        releaseNetworkBuffer();
                        return;
                    }
                    assert (networkBuffer != null);
                    int read = endPoint.fill(networkBuffer.getByteBuffer());
                    if (read == 0) {
                        emitDataToConnector(networkBuffer.getByteBuffer(), totalRead);
                        releaseNetworkBuffer();
                        isFilling.set(false);
                        fillInterested();
                        return;
                    } else if (read > 0) {
                        if (networkBuffer.hasRemaining()) {
                            totalRead += read;
                        } else {
                            emitDataToConnector(networkBuffer.getByteBuffer(), networkBuffer.getByteBuffer().limit());
                            networkBuffer.getByteBuffer().clear();
                            totalRead = 0;
                        }
                    } else {
                        logger.debug("WebSocket {} is closed, stop reading", requestId);
                        releaseNetworkBuffer();
                        isFilling.set(false);
                        return;
                    }
                }
            } catch (IOException e) {
                logger.warn("IOException reading socket data");
                releaseNetworkBuffer();
                isFilling.set(false);
            }
        }

        private void emitDataToConnector(ByteBuffer dataBuffer, int length) {
            byte[] data = new byte[length];
            dataBuffer.get(0, data, 0, length);
            var socket = socketIOSupplier.get();
            if (socket != null) {
                socket.emit("websocket", requestId, data);
            }
        }

        @Override
        public void onFillable() {
            if (isFilling.compareAndSet(false, true)) {
                getExecutor().execute(this);
            }
        }

        @Override
        public boolean onIdleExpired(TimeoutException timeoutException) {
            // no idle timeout for websocket
            return false;
        }

        @Override
        protected boolean onReadTimeout(TimeoutException timeoutException) {
            // no read timeout for websocket
            return false;
        }

        @Override
        public EndPoint getEndPoint() {
            return endPoint;
        }

        @Override
        public void close() {
            logger.debug("Closing websocket connection {}", requestId);
            // emit websocketClose to notify the connector
            JSONObject responseJson = new JSONObject();
            try {
                responseJson.put("id", requestId);
                var socketIO = socketIOSupplier.get();
                if (socketIO != null && socketIO.isConnected()) {
                    socketIO.emit("websocketClose", responseJson);
                }
            } catch (JSONException e) {
                logger.debug("{}", e.getMessage());
            }
            super.close();
        }

        /**
         * Close the connection without emitting an event to the connector.
         * Used for server-initiated cancels to prevent event ping-pong.
         */
        public void closeQuietly() {
            logger.debug("Quietly closing websocket connection {}", requestId);
            super.close();
        }

        @Override
        public void onUpgradeTo(ByteBuffer byteBuffer) {
            // Handle data emitted on endPoint upgrade
            emitDataToConnector(byteBuffer, byteBuffer.limit());
        }

        @Override
        public void onOpen() {
            super.onOpen();
            // start data read
            fillInterested();
        }

        private void acquireNetworkBuffer() {
            try (var l = lock.lock()) {
                if (networkBuffer == null) {
                    networkBuffer = byteBufferPool.acquire(getInputBufferSize(), true);
                }
            }
        }

        private void releaseNetworkBuffer() {
            try (var l = lock.lock()) {
                if (networkBuffer == null) {
                    throw new IllegalStateException();
                }
                networkBuffer.release();
                networkBuffer = null;
            }
        }
    }
}

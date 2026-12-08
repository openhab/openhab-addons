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

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.greaterThanOrEqualTo;
import static org.hamcrest.Matchers.startsWith;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.openhab.io.openhabcloud.internal.FakeCloudServer.utf8;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.websocket.client.WebSocketClient;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.openhab.core.events.AbstractEvent;
import org.openhab.core.io.rest.Webhook;
import org.openhab.core.test.java.JavaTest;
import org.openhab.io.openhabcloud.internal.FakeCloudServer.Connection;
import org.openhab.io.openhabcloud.internal.FakeCloudServer.Handshake;
import org.openhab.io.openhabcloud.internal.FakeCloudServer.ReceivedEvent;

/**
 * Tests the communication of {@link CloudClient} with the openHAB Cloud on the wire, against {@link FakeCloudServer}
 * and a local HTTP server standing in for openHAB. The tests only rely on the public behaviour of the connector and
 * on the protocol the openHAB Cloud server expects, so that they also apply to a different Socket.IO client
 * implementation.
 *
 * @author Holger Friedrich - Initial contribution
 */
@NonNullByDefault
@Timeout(value = 2, unit = TimeUnit.MINUTES)
class CloudClientTest extends JavaTest {

    private static final String UUID = "a1b2c3d4-uuid";
    private static final String SECRET = "s3cr3t";
    private static final String OPENHAB_VERSION = "5.3.0";
    private static final String CLIENT_VERSION = "5.3.1";
    private static final String USER = "user@example.com";
    private static final String EXPOSED_ITEM = "Lamp";

    private final FakeCloudServer cloud = new FakeCloudServer(UUID, SECRET);
    private final LocalOpenHabServer local = new LocalOpenHabServer();
    private final CloudClientListener listener = mock(CloudClientListener.class);
    private final List<CloudClient> clients = new ArrayList<>();
    private final List<HttpClient> httpClients = new ArrayList<>();
    private final WebSocketClient webSocketClient = new WebSocketClient();

    @BeforeEach
    void setUp() throws Exception {
        CloudService.clientVersion = CLIENT_VERSION;
        cloud.start();
        local.start();
        webSocketClient.start();
    }

    @AfterEach
    void tearDown() throws Exception {
        for (CloudClient client : clients) {
            client.shutdown();
        }
        for (HttpClient httpClient : httpClients) {
            httpClient.stop();
        }
        webSocketClient.stop();
        local.close();
        cloud.close();
        assertEquals(List.of(), cloud.protocolErrors());
    }

    // connection lifecycle

    @Test
    void connectsWithCredentialsInUpgradeRequestHeaders() throws Exception {
        connect(createClient());

        Handshake handshake = cloud.handshakes().getFirst();
        assertEquals(UUID, handshake.header("uuid"));
        assertEquals(SECRET, handshake.header("secret"));
        assertEquals(OPENHAB_VERSION, handshake.header("openhabversion"));
        assertEquals(CLIENT_VERSION, handshake.header("clientversion"));
        assertEquals("true", handshake.header("remoteaccess"));
        assertEquals("3", handshake.queryParam("EIO"));
        assertEquals("websocket", handshake.queryParam("transport"));
    }

    @Test
    void announcesDisabledRemoteAccess() throws Exception {
        connect(createClient(false, local.baseUrl()));

        assertEquals("false", cloud.handshakes().getFirst().header("remoteaccess"));
    }

    @Test
    void sendsHeartbeatPingsWhileConnected() throws Exception {
        // the cloud renews its connection lock only when it receives a ping from openHAB
        cloud.setHeartbeat(Duration.ofMillis(200), Duration.ofSeconds(10));

        Connection connection = connect(createClient());

        awaitAssert(() -> assertThat(connection.pingCount(), greaterThanOrEqualTo(3)));
    }

    @Test
    void reconnectsAfterTransportIsDropped() throws Exception {
        CloudClient client = createClient();
        Connection first = connect(client);

        first.dropTransport();

        Connection second = cloud.awaitConnection();
        assertNotSame(first, second);
        awaitAssert(() -> assertTrue(client.isConnected()));
    }

    @Test
    void reconnectsAfterCloudDisconnectsTheSocket() throws Exception {
        CloudClient client = createClient();
        Connection first = connect(client);

        first.disconnectNamespace();

        Connection second = cloud.awaitConnection();
        assertNotSame(first, second);
        awaitAssert(() -> assertTrue(client.isConnected()));
    }

    @Test
    void reconnectsAfterHeartbeatIsNotAnswered() throws Exception {
        cloud.setHeartbeat(Duration.ofMillis(200), Duration.ofMillis(500));
        CloudClient client = createClient();
        Connection first = connect(client);

        first.stopAnsweringPings();

        assertTrue(first.awaitClosed());
        Connection second = cloud.awaitConnection();
        assertNotSame(first, second);
        awaitAssert(() -> assertTrue(client.isConnected()));
    }

    @Test
    void staysConnectedAfterEventThatCannotBeHandled() throws Exception {
        Connection connection = connect(createClient());

        connection.emit("command", "not a JSON object");
        connection.emit("command", new JSONObject().put("item", EXPOSED_ITEM).put("command", "ON")
                .put("source", "org.openhab.ui").put("userId", USER));

        verify(listener, timeout(FakeCloudServer.TIMEOUT.toMillis())).sendCommand(EXPOSED_ITEM, "ON", "org.openhab.ui",
                USER);
        assertEquals(1, cloud.handshakes().size());
    }

    @Test
    void staysConnectedAfterEventWithObjectThatLooksLikeBinaryPlaceholder() throws Exception {
        Connection connection = connect(createClient());

        connection.emit("request", request(10, "GET", "/rest/echo").put("query",
                new JSONObject().put("a", new JSONObject().put("_placeholder", true).put("num", 0))));
        connection.emit("command", new JSONObject().put("item", EXPOSED_ITEM).put("command", "ON")
                .put("source", "org.openhab.ui").put("userId", USER));

        verify(listener, timeout(FakeCloudServer.TIMEOUT.toMillis())).sendCommand(EXPOSED_ITEM, "ON", "org.openhab.ui",
                USER);
        assertEquals(1, cloud.handshakes().size());
    }

    @ParameterizedTest
    @ValueSource(strings = { "not authorized", "already connected", "try again in 60 seconds" })
    void retriesAfterConnectError(String message) throws Exception {
        cloud.rejectNextConnections(2, message);

        connect(createClient());

        assertEquals(3, cloud.handshakes().size());
    }

    @Test
    void shutdownDisconnectsAndDoesNotReconnect() throws Exception {
        CloudClient client = createClient();
        Connection connection = connect(client);

        client.shutdown();
        clients.remove(client);

        assertTrue(connection.awaitClosed());
        awaitAssert(() -> assertFalse(client.isConnected()));
        // automatic reconnection attempts start after at most 3.5 seconds
        Thread.sleep(5000);
        assertEquals(1, cloud.handshakes().size());
    }

    // messages from openHAB to the cloud

    @Test
    void sendsItemUpdate() throws Exception {
        CloudClient client = createClient();
        Connection connection = connect(client);

        client.sendItemUpdate(EXPOSED_ITEM, "ON");

        JSONObject update = connection.awaitEvent("itemupdate").jsonArg(0);
        assertEquals(EXPOSED_ITEM, update.getString("itemName"));
        assertEquals("ON", update.getString("itemStatus"));
    }

    @Test
    void sendsNotificationToUser() throws Exception {
        CloudClient client = createClient();
        Connection connection = connect(client);

        client.sendNotification(USER, "Door open", "door", "security", "Alert", "ref-1", "ui:/page/door",
                "https://example.com/door.jpg", "Close=command:Door:CLOSE", "invalid", "Ignore=ui:/");

        JSONObject notification = connection.awaitEvent("notification").jsonArg(0);
        assertEquals(USER, notification.getString("userId"));
        assertEquals("notification", notification.getString("type"));
        assertEquals("Door open", notification.getString("message"));
        assertEquals("door", notification.getString("icon"));
        assertEquals("security", notification.getString("tag"));
        assertEquals("Alert", notification.getString("title"));
        assertEquals("ref-1", notification.getString("reference-id"));
        assertEquals("ui:/page/door", notification.getString("on-click"));
        assertEquals("https://example.com/door.jpg", notification.getString("media-attachment-url"));
        JSONArray actions = notification.getJSONArray("actions");
        assertEquals(2, actions.length());
        assertEquals("Close", actions.getJSONObject(0).getString("title"));
        assertEquals("command:Door:CLOSE", actions.getJSONObject(0).getString("action"));
        assertEquals("Ignore", actions.getJSONObject(1).getString("title"));
        assertEquals("ui:/", actions.getJSONObject(1).getString("action"));
    }

    @Test
    void sendsBroadcastNotificationWithoutOptionalFields() throws Exception {
        CloudClient client = createClient();
        Connection connection = connect(client);

        client.sendBroadcastNotification("Washing machine done", null, null, null, null, null, null, null, null, null);

        JSONObject notification = connection.awaitEvent("broadcastnotification").jsonArg(0);
        assertEquals(Set.of("type", "message"), notification.keySet());
        assertEquals("notification", notification.getString("type"));
        assertEquals("Washing machine done", notification.getString("message"));
    }

    @Test
    void sendsLogNotification() throws Exception {
        CloudClient client = createClient();
        Connection connection = connect(client);

        client.sendLogNotification("Backup finished", "info", "low");

        JSONObject notification = connection.awaitEvent("lognotification").jsonArg(0);
        assertEquals("Backup finished", notification.getString("message"));
        assertEquals("info", notification.getString("icon"));
        assertEquals("low", notification.getString("severity"));
    }

    @Test
    void sendsHideNotificationRequests() throws Exception {
        CloudClient client = createClient();
        Connection connection = connect(client);

        client.hideNotificationByReferenceId(USER, "ref-1");
        client.hideNotificationByTag(USER, "security");
        client.hideBroadcastNotificationByReferenceId("ref-2");
        client.hideBroadcastNotificationByTag("weather");

        JSONObject byReference = connection.awaitEvent("notification").jsonArg(0);
        assertEquals(new JSONObject().put("type", "hideNotification").put("userId", USER).put("reference-id", "ref-1")
                .toMap(), byReference.toMap());
        JSONObject byTag = connection.awaitEvent("notification").jsonArg(0);
        assertEquals(
                new JSONObject().put("type", "hideNotification").put("userId", USER).put("tag", "security").toMap(),
                byTag.toMap());
        JSONObject broadcastByReference = connection.awaitEvent("broadcastnotification").jsonArg(0);
        assertEquals(new JSONObject().put("type", "hideNotification").put("reference-id", "ref-2").toMap(),
                broadcastByReference.toMap());
        JSONObject broadcastByTag = connection.awaitEvent("broadcastnotification").jsonArg(0);
        assertEquals(new JSONObject().put("type", "hideNotification").put("tag", "weather").toMap(),
                broadcastByTag.toMap());
    }

    // commands from the cloud

    @Test
    void forwardsCommandForExposedItem() throws Exception {
        Connection connection = connect(createClient());

        connection.emit("command", new JSONObject().put("item", EXPOSED_ITEM).put("command", "ON")
                .put("source", "org.openhab.ui").put("userId", USER));

        verify(listener, timeout(FakeCloudServer.TIMEOUT.toMillis())).sendCommand(EXPOSED_ITEM, "ON", "org.openhab.ui",
                USER);
    }

    @Test
    void ignoresCommandForItemThatIsNotExposed() throws Exception {
        Connection connection = connect(createClient());

        connection.emit("command", new JSONObject().put("item", "Alarm").put("command", "OFF")
                .put("source", "org.openhab.ui").put("userId", USER));
        // events are handled in order, so once this command arrives the previous one has been handled
        connection.emit("command", new JSONObject().put("item", EXPOSED_ITEM).put("command", "ON")
                .put("source", "org.openhab.ui").put("userId", USER));

        verify(listener, timeout(FakeCloudServer.TIMEOUT.toMillis())).sendCommand(eq(EXPOSED_ITEM), any(), any(),
                any());
        verify(listener, never()).sendCommand(eq("Alarm"), any(), any(), any());
    }

    // webhooks

    @Test
    void registersWebhook() throws Exception {
        cloud.onEvent("webhook:register",
                (connection, event) -> connection.ack(event.ackId(),
                        new JSONObject().put("success", true).put("webhookUrl", "https://cloud.example/api/hooks/abc")
                                .put("uuid", "abc").put("expiresAt", "2027-01-05T10:00:00.000Z")));
        CloudClient client = createClient();
        Connection connection = connect(client);

        CompletableFuture<Webhook> future = new CompletableFuture<>();
        client.registerWebhook("/rest/hooks/test", future);

        Webhook webhook = future.get(FakeCloudServer.TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
        assertEquals("https://cloud.example/api/hooks/abc", webhook.url().toString());
        assertEquals(Instant.parse("2027-01-05T10:00:00Z"), webhook.expiresAt());
        assertEquals("/rest/hooks/test", connection.awaitEvent("webhook:register").jsonArg(0).getString("localPath"));
    }

    @Test
    void reportsFailedWebhookRegistration() throws Exception {
        cloud.onEvent("webhook:register", (connection, event) -> connection.ack(event.ackId(),
                new JSONObject().put("success", false).put("error", "Failed to register webhook")));
        CloudClient client = createClient();
        connect(client);

        CompletableFuture<Webhook> future = new CompletableFuture<>();
        client.registerWebhook("/rest/hooks/test", future);

        ExecutionException e = assertThrows(ExecutionException.class,
                () -> future.get(FakeCloudServer.TIMEOUT.toMillis(), TimeUnit.MILLISECONDS));
        IOException cause = assertInstanceOf(IOException.class, e.getCause());
        assertEquals("Failed to register webhook", cause.getMessage());
    }

    @Test
    void removesWebhook() throws Exception {
        cloud.onEvent("webhook:remove",
                (connection, event) -> connection.ack(event.ackId(), new JSONObject().put("success", true)));
        CloudClient client = createClient();
        Connection connection = connect(client);

        CompletableFuture<Void> future = new CompletableFuture<>();
        client.removeWebhook("/rest/hooks/test", future);

        future.get(FakeCloudServer.TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
        assertEquals("/rest/hooks/test", connection.awaitEvent("webhook:remove").jsonArg(0).getString("localPath"));
    }

    @Test
    void queuesWebhookRegistrationUntilConnected() throws Exception {
        cloud.onEvent("webhook:register", (connection, event) -> connection.ack(event.ackId(),
                new JSONObject().put("success", true).put("webhookUrl", "https://cloud.example/api/hooks/def")));
        CloudClient client = createClient();

        CompletableFuture<Webhook> future = new CompletableFuture<>();
        client.registerWebhook("/rest/hooks/queued", future);
        connect(client);

        Webhook webhook = future.get(FakeCloudServer.TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
        assertEquals("https://cloud.example/api/hooks/def", webhook.url().toString());
    }

    @Test
    void shutdownFailsQueuedWebhookOperations() throws Exception {
        cloud.rejectNextConnections(Integer.MAX_VALUE, "not authorized");
        CloudClient client = createClient();
        client.connect();

        CompletableFuture<Webhook> future = new CompletableFuture<>();
        client.registerWebhook("/rest/hooks/test", future);
        client.shutdown();
        clients.remove(client);

        ExecutionException e = assertThrows(ExecutionException.class,
                () -> future.get(FakeCloudServer.TIMEOUT.toMillis(), TimeUnit.MILLISECONDS));
        assertInstanceOf(IOException.class, e.getCause());
    }

    // requests proxied from the cloud to the local openHAB

    @Test
    void proxiesRequestToLocalOpenHab() throws Exception {
        Connection connection = connect(createClient());

        connection.emit("request",
                request(1, "POST", "/rest/echo")
                        .put("headers",
                                new JSONObject().put("content-type", "application/json").put("x-test", "yes")
                                        .put("Content-Length", "999"))
                        .put("query", new JSONObject().put("q", "a b&c")).put("body", "{\"state\":\"ON\"}")
                        .put("userId", USER));

        JSONObject header = connection.awaitEvent("responseHeader", 1).jsonArg(0);
        assertEquals(200, header.getInt("responseStatusCode"));
        assertEquals("OK", header.getString("responseStatusText"));
        assertEquals("openHAB", header.getJSONObject("headers").getString("X-Local-Server"));

        JSONObject echo = new JSONObject(utf8(awaitResponseBody(connection, 1)));
        assertEquals("POST", echo.getString("method"));
        assertEquals("q=a+b%26c", echo.getString("query"));
        assertEquals("{\"state\":\"ON\"}", echo.getString("body"));
        JSONObject headers = echo.getJSONObject("headers");
        assertEquals("yes", headers.getString("x-test"));
        assertEquals("14", headers.getString("content-length"));
        assertEquals("http", headers.getString("x-forwarded-proto"));
        assertEquals(AbstractEvent.buildDelegatedSource(null, CloudService.CLOUD_EVENT_SOURCE, USER),
                headers.getString("x-openhab-source"));
    }

    @Test
    void forwardsRequestSourceAndProtocol() throws Exception {
        Connection connection = connect(createClient());

        connection.emit("request",
                request(2, "GET", "/rest/echo")
                        .put("headers", new JSONObject().put("x-openhab-source", "org.openhab.ui"))
                        .put("protocol", "https").put("userId", USER));

        JSONObject headers = new JSONObject(utf8(awaitResponseBody(connection, 2))).getJSONObject("headers");
        assertEquals("https", headers.getString("x-forwarded-proto"));
        assertEquals(AbstractEvent.buildDelegatedSource("org.openhab.ui", CloudService.CLOUD_EVENT_SOURCE, USER),
                headers.getString("x-openhab-source"));
    }

    @Test
    void forwardsErrorStatus() throws Exception {
        Connection connection = connect(createClient());

        connection.emit("request", request(3, "GET", "/rest/missing"));

        assertEquals(404, connection.awaitEvent("responseHeader", 3).jsonArg(0).getInt("responseStatusCode"));
        assertEquals("not found", utf8(awaitResponseBody(connection, 3)));
    }

    @Test
    void reportsConnectionFailureToLocalOpenHab() throws Exception {
        int closedPort;
        try (ServerSocket socket = new ServerSocket(0)) {
            closedPort = socket.getLocalPort();
        }
        Connection connection = connect(createClient(true, "http://127.0.0.1:" + closedPort));

        connection.emit("request", request(4, "GET", "/rest/echo"));

        assertThat(connection.awaitEvent("responseError", 4).jsonArg(0).getString("responseStatusText"),
                startsWith("openHAB connection error"));
        connection.awaitEvent("responseFinished", 4);
    }

    @Test
    void cancelAbortsRunningRequest() throws Exception {
        Connection connection = connect(createClient());

        connection.emit("request", request(5, "GET", "/rest/slow"));
        assertEquals(200, connection.awaitEvent("responseHeader", 5).jsonArg(0).getInt("responseStatusCode"));
        assertTrue(local.awaitSlowRequestStarted());

        connection.emit("cancel", new JSONObject().put("id", 5));

        // the local server still holds the response, so it can only have finished through the abort
        connection.awaitEvent("responseFinished", 5);
    }

    @Test
    void ignoresRequestsWhenRemoteAccessIsDisabled() throws Exception {
        Connection connection = connect(createClient(false, local.baseUrl()));

        connection.emit("request", request(6, "GET", "/rest/echo"));
        // events are handled in order, so once this command arrives the request has been handled
        connection.emit("command", new JSONObject().put("item", EXPOSED_ITEM).put("command", "ON")
                .put("source", "org.openhab.ui").put("userId", USER));
        verify(listener, timeout(FakeCloudServer.TIMEOUT.toMillis())).sendCommand(eq(EXPOSED_ITEM), any(), any(),
                any());

        // the request to the local openHAB would be sent asynchronously
        assertFalse(local.awaitRequest(Duration.ofSeconds(2)));
        assertEquals(List.of(), connection.receivedEvents("responseHeader"));
    }

    @Test
    void proxiesMessagesLargerThanTheDefaultWebSocketLimits() throws Exception {
        Connection connection = connect(createClient());
        String body = "0123456789".repeat(100_000);

        connection.emit("request", request(8, "POST", "/rest/echo").put("body", body));

        JSONObject echo = new JSONObject(utf8(awaitResponseBody(connection, 8)));
        assertEquals(body.length(), echo.getString("body").length());
        assertTrue(body.equals(echo.getString("body")));
    }

    @Test
    void proxiesWebSocketConnection() throws Exception {
        Connection connection = connect(createClient());

        connection.emit("request", webSocketUpgradeRequest(7));

        JSONObject header = connection.awaitEvent("responseHeader", 7).jsonArg(0);
        assertEquals(101, header.getInt("responseStatusCode"));
        assertEquals("s3pPLMBiTxaQ9kYGzzhZRbK+xOo=",
                headerValue(header.getJSONObject("headers"), "sec-websocket-accept"));
        assertTrue(local.awaitWebSocketOpened());

        connection.emit("websocket", 7, maskedTextFrame("hello cloud"));

        assertEquals("hello cloud", awaitWebSocketTextFrame(connection, 7));

        connection.emit("cancel", new JSONObject().put("id", 7));

        assertTrue(local.awaitWebSocketClosed());
    }

    @Test
    void proxiesWebSocketDataLargerThanTheDefaultWebSocketLimits() throws Exception {
        Connection connection = connect(createClient());
        connection.emit("request", webSocketUpgradeRequest(9));
        connection.awaitEvent("responseHeader", 9);
        assertTrue(local.awaitWebSocketOpened());
        String text = "0123456789".repeat(10);
        int frames = 2_000;
        ByteArrayOutputStream masked = new ByteArrayOutputStream();
        ByteArrayOutputStream unmasked = new ByteArrayOutputStream();
        for (int i = 0; i < frames; i++) {
            masked.writeBytes(maskedTextFrame(text));
            unmasked.write(0x81);
            unmasked.write(text.length());
            unmasked.writeBytes(text.getBytes(StandardCharsets.UTF_8));
        }

        connection.emit("websocket", 9, masked.toByteArray());

        ByteArrayOutputStream echoed = new ByteArrayOutputStream();
        while (echoed.size() < unmasked.size()) {
            ReceivedEvent event = connection.awaitEvent("websocket",
                    e -> e.args().size() == 2 && Integer.valueOf(9).equals(e.args().getFirst()));
            echoed.writeBytes((byte[]) event.args().get(1));
        }
        assertArrayEquals(unmasked.toByteArray(), echoed.toByteArray());
    }

    private CloudClient createClient() throws Exception {
        return createClient(true, local.baseUrl());
    }

    private CloudClient createClient(boolean remoteAccessEnabled, String localBaseUrl) throws Exception {
        // CloudClient installs its own protocol handler, so each client gets its own HTTP client
        HttpClient httpClient = new HttpClient();
        httpClient.start();
        httpClients.add(httpClient);
        CloudClient client = new CloudClient(httpClient, webSocketClient, UUID, SECRET, OPENHAB_VERSION,
                cloud.baseUrl(), localBaseUrl, remoteAccessEnabled, Set.of(EXPOSED_ITEM));
        client.setListener(listener);
        clients.add(client);
        return client;
    }

    private Connection connect(CloudClient client) throws InterruptedException {
        client.connect();
        Connection connection = cloud.awaitConnection();
        awaitAssert(() -> assertTrue(client.isConnected()));
        return connection;
    }

    private void awaitAssert(Runnable assertion) {
        waitForAssert(assertion, FakeCloudServer.TIMEOUT.toMillis(), 50);
    }

    private static JSONObject request(int id, String method, String path) {
        return new JSONObject().put("id", id).put("method", method).put("path", path).put("headers", new JSONObject())
                .put("query", new JSONObject()).put("body", "");
    }

    private static JSONObject webSocketUpgradeRequest(int id) {
        return request(id, "GET", "/ws/echo").put("headers",
                new JSONObject().put("upgrade", "websocket").put("connection", "Upgrade")
                        .put("sec-websocket-key", "dGhlIHNhbXBsZSBub25jZQ==").put("sec-websocket-version", "13"));
    }

    /**
     * Waits until the response is finished and returns the concatenated body chunks.
     */
    private static byte[] awaitResponseBody(Connection connection, int requestId) throws InterruptedException {
        connection.awaitEvent("responseFinished", requestId);
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        for (ReceivedEvent event : connection.receivedEvents("responseContentBinary")) {
            JSONObject content = event.jsonArg(0);
            if (content.getInt("id") == requestId) {
                body.writeBytes((byte[]) content.get("body"));
            }
        }
        return body.toByteArray();
    }

    private static String headerValue(JSONObject headers, String name) {
        for (String key : headers.keySet()) {
            if (key.equalsIgnoreCase(name)) {
                return headers.getString(key);
            }
        }
        fail("Header " + name + " missing in " + headers);
        return "";
    }

    /**
     * Builds a masked WebSocket text frame, as a browser sends it through the cloud to openHAB.
     */
    private static byte[] maskedTextFrame(String text) {
        byte[] payload = text.getBytes(StandardCharsets.UTF_8);
        byte[] mask = { 0x12, 0x34, 0x56, 0x78 };
        byte[] frame = new byte[6 + payload.length];
        frame[0] = (byte) 0x81;
        frame[1] = (byte) (0x80 | payload.length);
        System.arraycopy(mask, 0, frame, 2, 4);
        for (int i = 0; i < payload.length; i++) {
            frame[6 + i] = (byte) (payload[i] ^ mask[i % 4]);
        }
        return frame;
    }

    /**
     * Collects the WebSocket data openHAB sends through the cloud until it contains a complete unmasked text frame
     * and returns its text.
     */
    private static String awaitWebSocketTextFrame(Connection connection, int requestId) throws InterruptedException {
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        while (true) {
            ReceivedEvent event = connection.awaitEvent("websocket",
                    e -> e.args().size() == 2 && Integer.valueOf(requestId).equals(e.args().getFirst()));
            data.writeBytes((byte[]) event.args().get(1));
            byte[] bytes = data.toByteArray();
            if (bytes.length >= 2 && bytes.length >= 2 + (bytes[1] & 0x7f)) {
                assertEquals((byte) 0x81, bytes[0], "expected a final text frame");
                return new String(bytes, 2, bytes[1] & 0x7f, StandardCharsets.UTF_8);
            }
        }
    }
}

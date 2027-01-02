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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.openhab.binding.freeathome.internal.FreeAtHomeBindingConstants.BRIDGE_TYPE_UID;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.http.HttpStatus;
import org.eclipse.jetty.server.Handler;
import org.eclipse.jetty.server.Request;
import org.eclipse.jetty.server.Response;
import org.eclipse.jetty.server.Server;
import org.eclipse.jetty.server.ServerConnector;
import org.eclipse.jetty.util.Callback;
import org.eclipse.jetty.websocket.api.Session;
import org.eclipse.jetty.websocket.server.WebSocketUpgradeHandler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.openhab.binding.freeathome.internal.util.FreeAtHomeHttpCommunicationException;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.thing.binding.builder.BridgeBuilder;

/**
 * Tests that the gateway reports a failed connection attempt, connects as soon as the SysAP is ready and goes OFFLINE
 * when the SysAP stays silent or rejects the credentials.
 *
 * @author Martin Littkovsky - Initial contribution
 */
@NonNullByDefault
@ExtendWith(MockitoExtension.class)
public class FreeAtHomeBridgeHandlerRecoveryTest {

    private static final int TIMEOUT_SECONDS = 60;

    private static final String ADDRESS_WRONG = "@text/comm-error.http-wrongpass-or-ip";
    private static final String CREDENTIALS_WRONG = "@text/comm-error.wrong-credentials";
    private static final String WEBSOCKET_FAILED = "@text/comm-error.general-websocket-issue";
    private static final String VERSION_MISSING = "@text/comm-error.fetch-version-error";

    private final FakeSysAp sysAp = new FakeSysAp();
    private final HttpClient httpClient = new HttpClient();
    private @Mock @NonNullByDefault({}) ThingHandlerCallback callback;
    private @Nullable FreeAtHomeBridgeHandler handler;

    @BeforeEach
    @SuppressWarnings("null")
    public void setUp() throws Exception {
        doAnswer(invocation -> {
            invocation.getArgument(0, Bridge.class).setStatusInfo(invocation.getArgument(1));
            return null;
        }).when(callback).statusUpdated(any(), any());
        sysAp.start();
        httpClient.setMaxConnectionsPerDestination(1);
        httpClient.start();
    }

    @AfterEach
    public void tearDown() throws Exception {
        FreeAtHomeBridgeHandler localHandler = handler;
        if (localHandler != null) {
            localHandler.dispose();
        }
        httpClient.stop();
        sysAp.stop();
    }

    @Test
    public void refusedUpgradeIsReportedAndRepeated() throws Exception {
        sysAp.upgradeStatus = HttpStatus.SERVICE_UNAVAILABLE_503;
        initializeGateway();
        awaitStatus(ThingStatus.OFFLINE, WEBSOCKET_FAILED);

        sysAp.upgradeStatus = HttpStatus.SWITCHING_PROTOCOLS_101;

        sysAp.awaitConnection();
    }

    @Test
    public void sysApThatStartsLaterIsFound() throws Exception {
        sysAp.disconnect();
        initializeGateway();
        awaitStatus(ThingStatus.OFFLINE, ADDRESS_WRONG);

        sysAp.reconnect();

        sysAp.awaitConnection();
        awaitStatus(ThingStatus.ONLINE, null);
    }

    @Test
    public void droppedConnectionIsOpenedAgain() throws Exception {
        initializeGateway();

        sysAp.awaitConnection().disconnect();

        sysAp.awaitConnection();
    }

    @Test
    public void sysApThatAnswersTheVersionRequestLaterIsFound() throws Exception {
        sysAp.versionStatus = HttpStatus.SERVICE_UNAVAILABLE_503;
        initializeGateway();
        awaitStatus(ThingStatus.OFFLINE, VERSION_MISSING);

        clearInvocations(callback);
        sysAp.versionStatus = HttpStatus.OK_200;

        awaitStatus(ThingStatus.ONLINE, null);
    }

    @Test
    public void rejectedCredentialsAreReportedByTheFirstRequest() throws Exception {
        sysAp.restStatus = HttpStatus.UNAUTHORIZED_401;
        initializeGateway();

        awaitStatus(ThingStatus.OFFLINE, CREDENTIALS_WRONG);
    }

    @Test
    @SuppressWarnings("null")
    public void credentialsRejectedLaterAreReportedUntilTheyAreAccepted() throws Exception {
        FreeAtHomeBridgeHandler gateway = initializeGateway();
        awaitVersionOverOpenWebSocket();
        sysAp.restStatus = HttpStatus.UNAUTHORIZED_401;
        sysAp.versionStatus = HttpStatus.UNAUTHORIZED_401;

        assertThrows(FreeAtHomeHttpCommunicationException.class,
                () -> gateway.getDatapoint("ABB0003", "ch0000", "odp0000"));
        awaitStatus(ThingStatus.OFFLINE, CREDENTIALS_WRONG);

        clearInvocations(callback);
        awaitStatus(ThingStatus.OFFLINE, CREDENTIALS_WRONG);
        verify(callback, never()).statusUpdated(any(), argThat(info -> VERSION_MISSING.equals(info.getDescription())));

        clearInvocations(callback);
        sysAp.restStatus = HttpStatus.OK_200;
        sysAp.versionStatus = HttpStatus.OK_200;
        awaitStatus(ThingStatus.ONLINE, null);
    }

    @Test
    public void rejectedCredentialsAreReportedByTheUpgrade() throws Exception {
        sysAp.upgradeStatus = HttpStatus.UNAUTHORIZED_401;
        initializeGateway();

        awaitStatus(ThingStatus.OFFLINE, CREDENTIALS_WRONG);
    }

    @Test
    public void savingTheSettingsDropsAnUnansweredUpgrade() throws Exception {
        sysAp.upgradeStatus = FakeSysAp.UNANSWERED;
        FreeAtHomeBridgeHandler gateway = initializeGateway();
        sysAp.awaitUnansweredUpgrade();

        sysAp.upgradeStatus = HttpStatus.SWITCHING_PROTOCOLS_101;
        gateway.dispose();
        gateway.initialize();

        sysAp.awaitConnection();
    }

    @Test
    @Timeout(TIMEOUT_SECONDS)
    @SuppressWarnings("null")
    public void requestsBehindAnUnansweredOneAreStillAnswered() throws Exception {
        FreeAtHomeBridgeHandler gateway = initializeGateway();
        awaitVersionOverOpenWebSocket();
        CompletableFuture<Void> unanswered = CompletableFuture
                .runAsync(() -> assertThrows(FreeAtHomeHttpCommunicationException.class,
                        () -> gateway.getDatapoint("ABB0001", "ch0000", "odp0000")));
        sysAp.awaitUnansweredValue();

        assertEquals("1", gateway.getDatapoint("ABB0002", "ch0000", "odp0000"),
                "The wait for the connection must not use up the 15 seconds");

        unanswered.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        gateway.getDatapoint("ABB0002", "ch0000", "odp0000"); // waits behind the check of the gateway
        verify(callback, never()).statusUpdated(any(), argThat(info -> info.getStatus() == ThingStatus.OFFLINE));
    }

    @Test
    @SuppressWarnings("null")
    public void fullQueueOnlyPostponesTheCheckOfTheGateway() throws Exception {
        httpClient.setMaxRequestsQueuedPerDestination(1);
        FreeAtHomeBridgeHandler gateway = initializeGateway();
        awaitVersionOverOpenWebSocket();
        sendWithoutWaiting("/ABB0001.ch0000.odp0000");
        sysAp.awaitUnansweredValue();
        CountDownLatch queuedRequestEnded = sendWithoutWaiting("/queued");

        assertThrows(FreeAtHomeHttpCommunicationException.class,
                () -> gateway.getDatapoint("ABB0003", "ch0000", "odp0000"));
        verify(callback, never()).statusUpdated(any(), argThat(info -> info.getStatus() == ThingStatus.OFFLINE));

        sysAp.restStatus = HttpStatus.SERVICE_UNAVAILABLE_503;
        sysAp.versionStatus = HttpStatus.SERVICE_UNAVAILABLE_503;
        sysAp.answerTheUnansweredValue();
        assertTrue(queuedRequestEnded.await(TIMEOUT_SECONDS, TimeUnit.SECONDS));
        assertThrows(FreeAtHomeHttpCommunicationException.class,
                () -> gateway.getDatapoint("ABB0003", "ch0000", "odp0000"));
        awaitStatus(ThingStatus.OFFLINE, VERSION_MISSING);
    }

    @ParameterizedTest
    @ValueSource(ints = { HttpStatus.SERVICE_UNAVAILABLE_503, FakeSysAp.UNANSWERED })
    public void sysApThatFailsEveryRequestIsReportedAndFoundAgain(int failure) throws Exception {
        FreeAtHomeBridgeHandler gateway = initializeGateway();
        awaitVersionOverOpenWebSocket();
        sysAp.restStatus = failure;
        sysAp.versionStatus = failure;

        assertThrows(FreeAtHomeHttpCommunicationException.class,
                () -> gateway.getDatapoint("ABB0003", "ch0000", "odp0000"));
        awaitStatus(ThingStatus.OFFLINE, VERSION_MISSING);

        clearInvocations(callback);
        sysAp.restStatus = HttpStatus.OK_200;
        sysAp.versionStatus = HttpStatus.OK_200;
        awaitStatus(ThingStatus.ONLINE, null);
    }

    @Test
    @SuppressWarnings("null")
    public void sysApIsAskedOnceForItsVersionAfterFailedRequests() throws Exception {
        FreeAtHomeBridgeHandler gateway = initializeGateway();
        awaitVersionOverOpenWebSocket();
        sysAp.restStatus = HttpStatus.SERVICE_UNAVAILABLE_503;
        int versionRequests = sysAp.versionRequests.get();

        int failedRequests = 3;
        for (int request = 1; request <= failedRequests; request++) {
            assertThrows(FreeAtHomeHttpCommunicationException.class,
                    () -> gateway.getDatapoint("ABB0003", "ch0000", "odp0000"));
        }

        assertEquals(versionRequests + 1, sysAp.versionRequests.get());
        verify(callback, never()).statusUpdated(any(), argThat(info -> info.getStatus() == ThingStatus.OFFLINE));
    }

    private CountDownLatch sendWithoutWaiting(String path) {
        CountDownLatch ended = new CountDownLatch(1);
        httpClient.newRequest("http://" + sysAp.address() + path).send(result -> ended.countDown());
        return ended;
    }

    private FreeAtHomeBridgeHandler initializeGateway() {
        Bridge bridge = BridgeBuilder.create(BRIDGE_TYPE_UID, "gateway").withConfiguration(
                new Configuration(Map.of("ipAddress", sysAp.address(), "username", "user", "password", "secret")))
                .build();
        FreeAtHomeBridgeHandler gateway = new FreeAtHomeBridgeHandler(bridge, httpClient);
        gateway.setCallback(callback);
        gateway.initialize();
        handler = gateway;
        return gateway;
    }

    @SuppressWarnings("null")
    private void awaitVersionOverOpenWebSocket() {
        int onlineByFirstRequestAndByVersion = 2;
        verify(callback, timeout(TimeUnit.SECONDS.toMillis(TIMEOUT_SECONDS)).atLeast(onlineByFirstRequestAndByVersion))
                .statusUpdated(any(), argThat(info -> info.getStatus() == ThingStatus.ONLINE));
    }

    @SuppressWarnings("null")
    private void awaitStatus(ThingStatus status, @Nullable String description) {
        verify(callback, timeout(TimeUnit.SECONDS.toMillis(TIMEOUT_SECONDS)).atLeastOnce()).statusUpdated(any(),
                argThat(info -> info.getStatus() == status
                        && (description == null || description.equals(info.getDescription()))));
    }

    private static class FakeSysAp {
        private static final int UNANSWERED = 0;
        private static final String VERSION_PATH = "/fhapi/v1/api/rest/configuration";
        private static final String CONFIGURATION = """
                {"00000000-0000-0000-0000-000000000000": {"sysap": {"version": "3.4.2"}, "values": ["1"]}}
                """;

        private final Server server = new Server();
        private final ServerConnector connector = new ServerConnector(server);
        private final BlockingQueue<Session> connections = new LinkedBlockingQueue<>();
        private final CountDownLatch upgradeLeftUnanswered = new CountDownLatch(1);
        private final CountDownLatch valueLeftUnanswered = new CountDownLatch(1);
        private final CountDownLatch valueAnswered = new CountDownLatch(1);
        private final CountDownLatch stopped = new CountDownLatch(1);
        private final AtomicInteger versionRequests = new AtomicInteger();
        private volatile int restStatus = HttpStatus.OK_200;
        private volatile int versionStatus = HttpStatus.OK_200;
        private volatile int upgradeStatus = HttpStatus.SWITCHING_PROTOCOLS_101;

        void start() throws Exception {
            connector.setHost("127.0.0.1");
            server.addConnector(connector);
            WebSocketUpgradeHandler upgradeHandler = WebSocketUpgradeHandler.from(server,
                    container -> container.addMapping("/fhapi/v1/api/ws", (request, response, callback) -> {
                        if (upgradeStatus == UNANSWERED) {
                            upgradeLeftUnanswered.countDown();
                            stopped.await();
                            return null;
                        }
                        if (upgradeStatus != HttpStatus.SWITCHING_PROTOCOLS_101) {
                            Response.writeError(request, response, callback, upgradeStatus);
                            return null;
                        }
                        return new Connection(connections);
                    }));
            upgradeHandler.setHandler(new Handler.Abstract() {
                @Override
                public boolean handle(@Nullable Request request, @Nullable Response response,
                        @Nullable Callback callback) throws InterruptedException {
                    if (request == null || response == null || callback == null) {
                        return false;
                    }
                    if (Request.getPathInContext(request).endsWith("ABB0001.ch0000.odp0000")) {
                        valueLeftUnanswered.countDown();
                        valueAnswered.await();
                        return false;
                    }
                    if (Request.getPathInContext(request).endsWith("ABB0002.ch0000.odp0000")) {
                        TimeUnit.SECONDS.sleep(1);
                    }
                    int status = restStatus;
                    if (VERSION_PATH.equals(Request.getPathInContext(request))) {
                        versionRequests.incrementAndGet();
                        status = versionStatus;
                    }
                    if (status == UNANSWERED) {
                        stopped.await();
                        return false;
                    }
                    response.setStatus(status);
                    response.write(true, StandardCharsets.UTF_8.encode(CONFIGURATION), callback);
                    return true;
                }
            });
            server.setHandler(upgradeHandler);
            server.start();
            connector.setPort(connector.getLocalPort());
        }

        void stop() throws Exception {
            valueAnswered.countDown();
            stopped.countDown();
            server.stop();
        }

        void disconnect() throws Exception {
            connector.stop();
        }

        void reconnect() throws Exception {
            connector.start();
        }

        String address() {
            return "127.0.0.1:" + connector.getPort();
        }

        void awaitUnansweredUpgrade() throws InterruptedException {
            assertTrue(upgradeLeftUnanswered.await(TIMEOUT_SECONDS, TimeUnit.SECONDS),
                    "The gateway did not try to open a WebSocket connection");
        }

        void awaitUnansweredValue() throws InterruptedException {
            assertTrue(valueLeftUnanswered.await(TIMEOUT_SECONDS, TimeUnit.SECONDS),
                    "The gateway did not ask for the value");
        }

        void answerTheUnansweredValue() {
            valueAnswered.countDown();
        }

        Session awaitConnection() throws InterruptedException {
            return Objects.requireNonNull(connections.poll(TIMEOUT_SECONDS, TimeUnit.SECONDS),
                    "The gateway did not open a WebSocket connection");
        }
    }

    /**
     * SysAP side of the WebSocket connection. Public because Jetty calls the listener method from its own module.
     */
    public static class Connection implements Session.Listener.AutoDemanding {
        private final BlockingQueue<Session> connections;

        Connection(BlockingQueue<Session> connections) {
            this.connections = connections;
        }

        @Override
        public void onWebSocketOpen(@Nullable Session session) {
            if (session != null) {
                connections.add(session);
            }
        }
    }
}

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
package org.openhab.binding.nuki.internal.handler;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.after;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.verify;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jetty.client.HttpClient;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.openhab.binding.nuki.internal.constants.NukiBindingConstants;
import org.openhab.binding.nuki.internal.dataexchange.NukiHttpClient;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.thing.binding.builder.BridgeBuilder;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/**
 * Tests that disposing {@link NukiBridgeHandler} is not held up by a Bridge which does not answer.
 *
 * @author Jan Vybíral - Initial contribution
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@NonNullByDefault
@Timeout(value = 60, unit = TimeUnit.SECONDS)
class NukiBridgeHandlerDisposeTest {

    // far longer than the tests: only cancelling the requests can make them finish in time
    private static final int REQUEST_TIMEOUT_SECONDS = 120;
    private static final String INFO_JSON = """
            {"bridgeType":1,"ids":{"hardwareId":123,"serverId":456},\
            "versions":{"firmwareVersion":"1.2.3","wifiFirmwareVersion":"4.5.6"},\
            "uptime":10,"currentTime":"2026-01-01T00:00:00Z","serverConnected":true,"scanResults":[]}""";
    private static final String CALLBACK_URL = "http://192.168.0.10:8080/nuki/bcb?callbackId=instance-1";

    private @Mock @NonNullByDefault({}) ThingHandlerCallback callback;

    private final HttpClient httpClient = new HttpClient();
    private final ExecutorService serverExecutor = Executors.newCachedThreadPool();
    private final CountDownLatch releaseHandlers = new CountDownLatch(1);
    private final CountDownLatch infoRequestReceived = new CountDownLatch(1);
    private final CountDownLatch callbackListRequestReceived = new CountDownLatch(1);
    private volatile boolean answerInfo;
    private final List<String> requestedPaths = new CopyOnWriteArrayList<>();
    private final HttpServer server = createServer();

    private static HttpServer createServer() {
        try {
            return HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @BeforeEach
    void setUp() throws Exception {
        server.setExecutor(serverExecutor);
        // a Bridge which accepts requests and never answers them (until teardown)
        server.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            requestedPaths.add(path);
            if ("/info".equals(path)) {
                infoRequestReceived.countDown();
                if (answerInfo) {
                    byte[] body = INFO_JSON.getBytes(StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().add("Content-Type", "application/json");
                    exchange.sendResponseHeaders(200, body.length);
                    exchange.getResponseBody().write(body);
                    exchange.close();
                    return;
                }
            } else if ("/callback/list".equals(path)) {
                callbackListRequestReceived.countDown();
            }
            holdUntilReleased(exchange);
        });
        server.start();
        httpClient.start();
    }

    /** Keeps the request unanswered until the test ends, which is what a Bridge busy with another client does. */
    @SuppressWarnings("ResultOfMethodCallIgnored")
    private void holdUntilReleased(HttpExchange exchange) {
        try (exchange) {
            releaseHandlers.await(30, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @AfterEach
    void tearDown() throws Exception {
        releaseHandlers.countDown();
        server.stop(0);
        serverExecutor.shutdownNow();
        httpClient.stop();
    }

    private NukiBridgeHandler createHandler() {
        Bridge bridge = BridgeBuilder
                .create(NukiBindingConstants.THING_TYPE_BRIDGE,
                        new ThingUID(NukiBindingConstants.THING_TYPE_BRIDGE, "b"))
                .withConfiguration(new Configuration(Map.of("ip", server.getAddress().getHostString(), "port",
                        server.getAddress().getPort(), "apiToken", "token", "secureToken", false, "manageCallbacks",
                        true, "timeout", REQUEST_TIMEOUT_SECONDS)))
                .build();
        NukiBridgeHandler handler = new NukiBridgeHandler(bridge, httpClient, CALLBACK_URL);
        handler.setCallback(callback);
        return handler;
    }

    @Test
    void disposeIsNotDelayedByRunningAndQueuedRequests() throws Exception {
        NukiBridgeHandler handler = createHandler();
        handler.initialize();
        // initialization is now waiting for the Bridge to answer
        assertTrue(infoRequestReceived.await(10, TimeUnit.SECONDS));
        NukiHttpClient client = handler.getNukiHttpClient();
        assertNotNull(client);
        // a request from another thread, waiting for the one which is running
        CompletableFuture<?> queued = CompletableFuture.supplyAsync(client::getBridgeInfo);
        assertFalse(queued.isDone());

        long start = System.nanoTime();
        handler.dispose();
        long elapsedSeconds = TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - start);

        // the unregistration reached the Bridge although other requests were waiting in front of it, and it was
        // given up after its short timeout instead of the configured one
        assertTrue(callbackListRequestReceived.await(10, TimeUnit.SECONDS), "callback unregistration did not start");
        assertTrue(elapsedSeconds < 15, "dispose took " + elapsedSeconds + "s");
        // the queued request was cancelled instead of being sent
        ExecutionException e = assertThrows(ExecutionException.class, () -> queued.get(10, TimeUnit.SECONDS));
        assertInstanceOf(CancellationException.class, e.getCause());
        assertEquals(1, requestedPaths.stream().filter("/info"::equals).count(),
                "queued request must not be sent after dispose");
    }

    @Test
    void cancelledInitializationDoesNotReportCommunicationError() throws Exception {
        NukiBridgeHandler handler = createHandler();
        handler.initialize();
        assertTrue(infoRequestReceived.await(10, TimeUnit.SECONDS));

        handler.dispose();
        // let the cancelled initialization finish
        assertTrue(callbackListRequestReceived.await(10, TimeUnit.SECONDS));
        TimeUnit.MILLISECONDS.sleep(200);

        ArgumentCaptor<ThingStatusInfo> statuses = ArgumentCaptor.forClass(ThingStatusInfo.class);
        verify(callback, atLeast(0)).statusUpdated(any(Thing.class), statuses.capture());
        for (ThingStatusInfo status : statuses.getAllValues()) {
            assertNotEquals(ThingStatus.OFFLINE, status.getStatus(), "stale status published: " + status);
        }
    }

    @Test
    void initializationInterruptedByDisposeDoesNotReportOnline() throws Exception {
        // the Bridge answers, but disposal cancels the callback management which comes next
        answerInfo = true;
        NukiBridgeHandler handler = createHandler();
        handler.initialize();
        assertTrue(callbackListRequestReceived.await(10, TimeUnit.SECONDS));

        handler.dispose();

        // generous, as there is nothing to wait for if the stale initialization behaves correctly
        verify(callback, after(1000).never()).statusUpdated(any(Thing.class),
                argThat((ThingStatusInfo status) -> status.getStatus() == ThingStatus.ONLINE));
    }

    private long infoRequests() {
        return requestedPaths.stream().filter("/info"::equals).count();
    }

    @Test
    void concurrentInitializationIsSkippedInsteadOfWaiting() throws Exception {
        NukiBridgeHandler handler = createHandler();
        handler.initialize();
        assertTrue(infoRequestReceived.await(10, TimeUnit.SECONDS));

        // the Thing is not online, so this tries to initialize while the first initialization is still running
        CompletableFuture.runAsync(handler::checkBridgeOnline).get(10, TimeUnit.SECONDS);

        assertEquals(1, infoRequests(), "initialization must not be repeated while it is running");
        handler.dispose();
    }
}

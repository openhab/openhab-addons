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
package org.openhab.binding.nuki.internal.dataexchange;

import static java.util.Objects.requireNonNull;
import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.http.HttpStatus;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.openhab.binding.nuki.internal.constants.NukiLinkBuilder;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/**
 * @author Reto Hui - Initial contribution
 * @author Leo Siepel - Request timeout and shutdown coverage
 */
@NonNullByDefault
@Timeout(20)
class NukiHttpClientTest {
    private static final String CALLBACK_URL = "http://example.invalid/nuki";
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private final HttpClient httpClient = new HttpClient();
    private final HttpServer bridge = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    private final CountDownLatch releaseRequests = new CountDownLatch(1);

    NukiHttpClientTest() throws IOException {
    }

    @BeforeEach
    void startBridge() throws Exception {
        bridge.setExecutor(executor);
        bridge.start();
        httpClient.start();
    }

    @AfterEach
    void stopBridge() throws Exception {
        releaseRequests.countDown();
        bridge.stop(0);
        try {
            httpClient.stop();
        } finally {
            executor.close();
        }
    }

    @Test
    void hungRequestTimesOutAndAllowsNextRequest() throws Exception {
        CountDownLatch infoReceived = new CountDownLatch(1);
        bridge.createContext("/info", exchange -> stall(exchange, infoReceived));
        bridge.createContext("/callback/list", exchange -> respond(exchange, "{\"callbacks\":[]}"));
        NukiHttpClient client = newClient(2_000);

        Future<BridgeInfoResponse> info = executor.submit(client::getBridgeInfo);
        assertTrue(infoReceived.await(5, TimeUnit.SECONDS), "bridge did not receive the info request");
        Future<BridgeCallbackListResponse> callbacks = executor.submit(client::getBridgeCallbackList);

        assertEquals(HttpStatus.REQUEST_TIMEOUT_408, requireNonNull(info.get(5, TimeUnit.SECONDS)).getStatus());
        assertTrue(requireNonNull(callbacks.get(5, TimeUnit.SECONDS)).isSuccess());
    }

    @Test
    void closeAbortsInFlightRequestAndOnlyRemovesItsCallback() throws Exception {
        CountDownLatch infoReceived = new CountDownLatch(1);
        CountDownLatch listQueued = new CountDownLatch(1);
        AtomicInteger listRequests = new AtomicInteger();
        List<String> removed = new CopyOnWriteArrayList<>();
        bridge.createContext("/info", exchange -> stall(exchange, infoReceived));
        bridge.createContext("/list", exchange -> {
            listRequests.incrementAndGet();
            respond(exchange, "[]");
        });
        bridge.createContext("/callback/list", exchange -> respond(exchange, """
                {"callbacks":[{"id":1,"url":"http://example.invalid/nuki"},
                              {"id":2,"url":"http://example.invalid/other"}]}
                """));
        bridge.createContext("/callback/remove", exchange -> {
            removed.add(exchange.getRequestURI().getQuery());
            respond(exchange, "{\"success\":true}");
        });
        NukiHttpClient client = newClient(45_000);

        Future<BridgeInfoResponse> info = executor.submit(client::getBridgeInfo);
        assertTrue(infoReceived.await(5, TimeUnit.SECONDS));
        Future<BridgeListResponse> queued = executor.submit(() -> client.getList(() -> {
            listQueued.countDown();
            return true;
        }));
        assertTrue(listQueued.await(5, TimeUnit.SECONDS));

        executor.submit(() -> client.close(CALLBACK_URL)).get(5, TimeUnit.SECONDS);

        assertEquals(HttpStatus.REQUEST_TIMEOUT_408, requireNonNull(info.get(5, TimeUnit.SECONDS)).getStatus());
        assertEquals(HttpStatus.REQUEST_TIMEOUT_408, requireNonNull(queued.get(5, TimeUnit.SECONDS)).getStatus());
        assertEquals(0, listRequests.get());
        assertEquals(1, removed.size());
        assertTrue(removed.getFirst().contains("id=1"));
    }

    @Test
    void hungCallbackCleanupDoesNotDelayShutdownBeyondItsOwnBudget() throws Exception {
        CountDownLatch callbackListReceived = new CountDownLatch(1);
        bridge.createContext("/callback/list", exchange -> stall(exchange, callbackListReceived));
        NukiHttpClient client = newClient(45_000);

        Future<?> closing = executor.submit(() -> client.close(CALLBACK_URL));
        assertTrue(callbackListReceived.await(5, TimeUnit.SECONDS));
        closing.get(5, TimeUnit.SECONDS);
    }

    @Test
    void requestQueuedBeforeDeviceReinitializationIsDiscarded() throws Exception {
        CountDownLatch callbackListReceived = new CountDownLatch(1);
        CountDownLatch listQueued = new CountDownLatch(1);
        AtomicInteger listRequests = new AtomicInteger();
        AtomicBoolean active = new AtomicBoolean(true);
        bridge.createContext("/callback/list", exchange -> {
            if (waitForRelease(callbackListReceived)) {
                respond(exchange, "{\"callbacks\":[]}");
            } else {
                exchange.close();
            }
        });
        bridge.createContext("/list", exchange -> {
            listRequests.incrementAndGet();
            respond(exchange, "[]");
        });
        NukiHttpClient client = newClient(45_000);

        Future<BridgeCallbackListResponse> blockingCall = executor.submit(client::getBridgeCallbackList);
        assertTrue(callbackListReceived.await(5, TimeUnit.SECONDS));
        Future<BridgeListResponse> queued = executor.submit(() -> client.getList(() -> {
            boolean wasActive = active.get();
            listQueued.countDown();
            return wasActive;
        }));
        assertTrue(listQueued.await(5, TimeUnit.SECONDS));

        active.set(false);
        releaseRequests.countDown();
        assertEquals(HttpStatus.OK_200, requireNonNull(blockingCall.get(5, TimeUnit.SECONDS)).getStatus());
        assertEquals(HttpStatus.REQUEST_TIMEOUT_408, requireNonNull(queued.get(5, TimeUnit.SECONDS)).getStatus());
        assertEquals(0, listRequests.get());
        assertTrue(client.getList(() -> true).isSuccess());
    }

    private NukiHttpClient newClient(long timeoutMs) {
        NukiLinkBuilder links = new NukiLinkBuilder("127.0.0.1", bridge.getAddress().getPort(), "token", false);
        return new NukiHttpClient(httpClient, links, timeoutMs);
    }

    private void stall(HttpExchange exchange, CountDownLatch received) {
        try (exchange) {
            waitForRelease(received);
        }
    }

    private boolean waitForRelease(CountDownLatch received) {
        received.countDown();
        try {
            return releaseRequests.await(15, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private static void respond(HttpExchange exchange, String json) throws IOException {
        try (exchange) {
            byte[] body = json.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(HttpStatus.OK_200, body.length);
            exchange.getResponseBody().write(body);
        }
    }
}

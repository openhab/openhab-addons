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

import static org.junit.jupiter.api.Assertions.*;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.http.HttpStatus;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.openhab.binding.nuki.internal.constants.NukiLinkBuilder;

import com.sun.net.httpserver.HttpServer;

/**
 * @author Reto Hui - Initial contribution
 * @author Leo Siepel - Focus the test on request timeout and recovery
 */
@NonNullByDefault
class NukiHttpClientTest {

    @Test
    @Timeout(20)
    void hungRequestTimesOutAndAllowsNextRequest() throws Exception {
        CountDownLatch infoReceived = new CountDownLatch(1);
        CountDownLatch releaseInfo = new CountDownLatch(1);
        HttpServer bridge = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        HttpClient httpClient = new HttpClient();

        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            try {
                bridge.setExecutor(executor);
                bridge.createContext("/info", exchange -> {
                    try (exchange) {
                        infoReceived.countDown();
                        releaseInfo.await(15, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                });
                bridge.createContext("/callback/list", exchange -> {
                    try (exchange) {
                        byte[] body = "{\"callbacks\":[]}".getBytes(StandardCharsets.UTF_8);
                        exchange.sendResponseHeaders(HttpStatus.OK_200, body.length);
                        exchange.getResponseBody().write(body);
                    }
                });
                bridge.start();
                httpClient.start();

                NukiLinkBuilder links = new NukiLinkBuilder("127.0.0.1", bridge.getAddress().getPort(), "token", false);
                NukiHttpClient client = new NukiHttpClient(httpClient, links, 2_000);
                Future<BridgeInfoResponse> info = executor.submit(client::getBridgeInfo);
                assertTrue(infoReceived.await(5, TimeUnit.SECONDS), "bridge did not receive the info request");

                Future<BridgeCallbackListResponse> callbacks = executor.submit(client::getBridgeCallbackList);
                assertEquals(HttpStatus.REQUEST_TIMEOUT_408, info.get(5, TimeUnit.SECONDS).getStatus());
                assertTrue(callbacks.get(5, TimeUnit.SECONDS).isSuccess());
            } finally {
                releaseInfo.countDown();
                bridge.stop(0);
                httpClient.stop();
            }
        }
    }
}

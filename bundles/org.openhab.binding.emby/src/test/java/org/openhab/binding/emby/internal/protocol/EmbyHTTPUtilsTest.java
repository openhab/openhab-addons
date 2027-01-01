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
package org.openhab.binding.emby.internal.protocol;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.net.ConnectException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jetty.client.HttpClient;
import org.junit.jupiter.api.Test;

import com.sun.net.httpserver.HttpServer;

/**
 * @author Zachary Christiansen - Initial contribution
 */
@NonNullByDefault
public class EmbyHTTPUtilsTest {

    @Test
    public void endpointUriUsesHttpByDefault() throws URISyntaxException {
        URI uri = EmbyHTTPUtils.endpointUri(false, "192.168.30.152", 8096, "/Sessions/abc/Playing/Pause");
        assertThat(uri.toString(), is("http://192.168.30.152:8096/Sessions/abc/Playing/Pause"));
    }

    @Test
    public void endpointUriUsesHttpsWhenConfigured() throws URISyntaxException {
        URI uri = EmbyHTTPUtils.endpointUri(true, "emby.local", 8920, "/Sessions/x");
        assertThat(uri.getScheme(), is("https"));
        assertThat(uri.getPort(), is(8920));
        assertThat(uri.getPath(), is("/Sessions/x"));
    }

    @Test
    public void websocketSchemeFollowsHttpsFlag() {
        assertThat(EmbyHTTPUtils.websocketScheme(false), is("ws"));
        assertThat(EmbyHTTPUtils.websocketScheme(true), is("wss"));
        assertThat(EmbyHTTPUtils.httpScheme(true), is("https"));
    }

    @Test
    public void websocketUriDoesNotPutApiKeyInHostValidationErrors() {
        URISyntaxException thrown = assertThrows(URISyntaxException.class,
                () -> EmbyHTTPUtils.websocketUri(false, "bad host", 8096, "SUPERSECRET"));
        assertThat(String.valueOf(thrown.getInput()), not(containsString("SUPERSECRET")));
        assertThat(thrown.getMessage(), not(containsString("SUPERSECRET")));
        assertThat(String.valueOf(thrown.getReason()), not(containsString("SUPERSECRET")));
    }

    @Test
    public void onlyIdempotentPlayerCommandsAreSafeToReplay() {
        assertThat(EmbyHTTPUtils.isSafeToReplay("/Sessions/x/Playing/Pause"), is(true));
        assertThat(EmbyHTTPUtils.isSafeToReplay("/Sessions/x/Playing/Unpause"), is(true));
        assertThat(EmbyHTTPUtils.isSafeToReplay("/Sessions/x/Playing/Stop"), is(true));
        assertThat(EmbyHTTPUtils.isSafeToReplay("/Sessions/x/Command/Mute"), is(true));
        assertThat(EmbyHTTPUtils.isSafeToReplay("/Sessions/x/Command/Unmute"), is(true));
        assertThat(EmbyHTTPUtils.isSafeToReplay("/Sessions/x/Playing/NextTrack"), is(false));
        assertThat(EmbyHTTPUtils.isSafeToReplay("/Sessions/x/Playing/PreviousTrack"), is(false));
        assertThat(EmbyHTTPUtils.isSafeToReplay("/Sessions/x/Playing/FastForward"), is(false));
        assertThat(EmbyHTTPUtils.isSafeToReplay("/Sessions/x/Playing/Rewind"), is(false));
        assertThat(EmbyHTTPUtils.isSafeToReplay("/Sessions/x/Playing"), is(false));
        assertThat(EmbyHTTPUtils.isSafeToReplay("/Sessions/x/Command/ToggleMute"), is(false));
        assertThat(EmbyHTTPUtils.isSafeToReplay("/Sessions/x/Command/PlayNext"), is(false));
    }

    @Test
    public void onlyConnectionSetupFailuresArePreDelivery() {
        assertThat(EmbyHTTPUtils.isPreDeliveryFailure(new IOException(new ConnectException("Connection refused"))),
                is(true));
        assertThat(EmbyHTTPUtils.isPreDeliveryFailure(new IOException(new TimeoutException("read timed out"))),
                is(false));
        assertThat(EmbyHTTPUtils.isPreDeliveryFailure(new IOException("Emby POST returned HTTP 500")), is(false));
    }

    @Test
    public void nextTrackDoesNotRetryAfterReadTimeout() throws Exception {
        AtomicInteger hits = new AtomicInteger();
        withHangingServer(hits, (host, port) -> {
            HttpClient client = new HttpClient();
            client.start();
            try {
                EmbyHTTPUtils utils = new EmbyHTTPUtils(client, 1, "token", host, port, false);
                assertThrows(EmbyHttpRetryExceeded.class, () -> utils.doPost("/Sessions/x/Playing/NextTrack", "", 2));
                assertThat(hits.get(), is(1));
            } finally {
                client.stop();
            }
        });
    }

    @Test
    public void toggleMuteDoesNotRetryAfterReadTimeout() throws Exception {
        AtomicInteger hits = new AtomicInteger();
        withHangingServer(hits, (host, port) -> {
            HttpClient client = new HttpClient();
            client.start();
            try {
                EmbyHTTPUtils utils = new EmbyHTTPUtils(client, 1, "token", host, port, false);
                assertThrows(EmbyHttpRetryExceeded.class, () -> utils.doPost("/Sessions/x/Command/ToggleMute", "", 2));
                assertThat(hits.get(), is(1));
            } finally {
                client.stop();
            }
        });
    }

    @Test
    public void sendPlayDoesNotRetryAfterReadTimeout() throws Exception {
        AtomicInteger hits = new AtomicInteger();
        withHangingServer(hits, (host, port) -> {
            HttpClient client = new HttpClient();
            client.start();
            try {
                EmbyHTTPUtils utils = new EmbyHTTPUtils(client, 1, "token", host, port, false);
                assertThrows(EmbyHttpRetryExceeded.class, () -> utils.doPost("/Sessions/x/Playing", "{}", 2));
                assertThat(hits.get(), is(1));
            } finally {
                client.stop();
            }
        });
    }

    @Test
    public void authenticatedPostDoesNotFollowRedirects() throws Exception {
        AtomicInteger authedHits = new AtomicInteger();
        AtomicInteger leakedHits = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/Sessions/x/Playing/Pause", exchange -> {
            authedHits.incrementAndGet();
            exchange.getResponseHeaders().add("Location",
                    "http://127.0.0.1:" + server.getAddress().getPort() + "/leaked");
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        });
        server.createContext("/leaked", exchange -> {
            leakedHits.incrementAndGet();
            exchange.sendResponseHeaders(204, -1);
            exchange.close();
        });
        server.start();
        HttpClient client = new HttpClient();
        client.start();
        try {
            EmbyHTTPUtils utils = new EmbyHTTPUtils(client, 5, "token", "127.0.0.1", server.getAddress().getPort(),
                    false);
            assertThrows(EmbyHttpRetryExceeded.class, () -> utils.doPost("/Sessions/x/Playing/Pause", "", 0));
            assertThat(authedHits.get(), is(1));
            assertThat(leakedHits.get(), is(0));
        } finally {
            client.stop();
            server.stop(0);
        }
    }

    @Test
    public void pauseStillRetriesAfterReadTimeout() throws Exception {
        AtomicInteger hits = new AtomicInteger();
        withHangingServer(hits, (host, port) -> {
            HttpClient client = new HttpClient();
            client.start();
            try {
                EmbyHTTPUtils utils = new EmbyHTTPUtils(client, 1, "token", host, port, false);
                assertThrows(EmbyHttpRetryExceeded.class, () -> utils.doPost("/Sessions/x/Playing/Pause", "", 2));
                assertThat(hits.get(), is(3));
            } finally {
                client.stop();
            }
        });
    }

    private static void withHangingServer(AtomicInteger hits, ServerTask task) throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        ExecutorService executor = Executors.newCachedThreadPool();
        server.setExecutor(executor);
        server.createContext("/", exchange -> {
            hits.incrementAndGet();
            try {
                Thread.sleep(10_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            try {
                exchange.sendResponseHeaders(204, -1);
            } catch (IOException ignored) {
            }
            exchange.close();
        });
        server.start();
        try {
            task.run("127.0.0.1", server.getAddress().getPort());
        } finally {
            server.stop(0);
            executor.shutdownNow();
        }
    }

    @FunctionalInterface
    private interface ServerTask {
        void run(String host, int port) throws Exception;
    }
}

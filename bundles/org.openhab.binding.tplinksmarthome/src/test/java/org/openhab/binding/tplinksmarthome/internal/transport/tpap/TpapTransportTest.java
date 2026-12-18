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
package org.openhab.binding.tplinksmarthome.internal.transport.tpap;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import org.eclipse.jetty.client.HttpClient;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openhab.binding.tplinksmarthome.internal.ConnectionClosedException;
import org.openhab.binding.tplinksmarthome.internal.klap.TPLinkCredentials;
import org.openhab.binding.tplinksmarthome.internal.transport.TransportAuthenticationException;

import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/**
 * Tests the login steps of {@link TpapTransport} that end before the SPAKE2+ exchange, against a fake device that
 * answers each step with a canned reply. The SPAKE2+ math and the session cipher are covered by {@link Spake2pTest}
 * and {@link TpapSessionTest}.
 *
 * @author Christopher Smith - Initial contribution
 */
class TpapTransportTest {
    private static final TPLinkCredentials ACCOUNT = new TPLinkCredentials("user@example.com", "account-password");
    private static final String DISCOVER_USERPW = "{\"error_code\":0,\"result\":{\"sub_method\":\"discover\","
            + "\"mac\":\"00-11-22-33-44-55\",\"tpap\":{\"tls\":0,\"dac\":0,\"pake\":[2]}}}";

    private final HttpClient httpClient = new HttpClient();
    private final List<String> steps = new CopyOnWriteArrayList<>();
    private volatile Map<String, String> replies = Map.of();
    private volatile String closeOnStep = "";
    private HttpServer server;
    private TpapTransport transport;

    @BeforeEach
    void setUp() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", this::handle);
        server.start();
        httpClient.start();
        transport = new TpapTransport(httpClient, "127.0.0.1:" + server.getAddress().getPort(), () -> ACCOUNT);
    }

    @AfterEach
    void tearDown() throws Exception {
        httpClient.stop();
        server.stop(0);
    }

    private void handle(HttpExchange exchange) throws IOException {
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        String step = JsonParser.parseString(body).getAsJsonObject().getAsJsonObject("params").get("sub_method")
                .getAsString();
        steps.add(step);
        if (step.equals(closeOnStep)) {
            transport.close();
        }
        byte[] reply = replies.getOrDefault(step, "{\"error_code\":-1}").getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(200, reply.length);
        try (OutputStream output = exchange.getResponseBody()) {
            output.write(reply);
        }
    }

    @Test
    void selectsPasscodeTypeFromAnnouncedList() {
        assertEquals("default_userpw", TpapTransport.selectPasscodeType(List.of(0, 2)));
        assertEquals("userpw", TpapTransport.selectPasscodeType(List.of(2)));
        assertEquals("userpw", TpapTransport.selectPasscodeType(List.of(5)));
        assertEquals("shared_token", TpapTransport.selectPasscodeType(List.of(3)));
        assertEquals("default_userpw", TpapTransport.selectPasscodeType(List.of()));
    }

    @Test
    void stopsBeforeRegisteringWhenTheDeviceAsksForTls() {
        replies = Map.of("discover", DISCOVER_USERPW.replace("\"tls\":0", "\"tls\":1"));

        IOException e = assertThrows(IOException.class, () -> transport.exchange("{}"));
        assertThat(e instanceof TransportAuthenticationException, is(false));
        assertThat(steps, is(List.of("discover")));
    }

    @Test
    void stopsBeforeRegisteringWhenTheDeviceAnnouncesNoPasscodeType() {
        replies = Map.of("discover", DISCOVER_USERPW.replace(",\"pake\":[2]", ""));

        assertThrows(IOException.class, () -> transport.exchange("{}"));
        assertThat(steps, is(List.of("discover")));
    }

    @Test
    void stopsTheLoginWhenClosedMeanwhile() {
        replies = Map.of("discover", DISCOVER_USERPW);
        closeOnStep = "discover";

        assertThrows(ConnectionClosedException.class, () -> transport.exchange("{}"));
        assertThat(steps, is(List.of("discover")));
    }

    @Test
    void sendsNothingWhenClosedAfterTheClosedCheck() {
        replies = Map.of("discover", DISCOVER_USERPW);
        // close() runs after the request passed the closed check, while send() queues it
        httpClient.getRequestListeners().addQueuedListener(request -> transport.close());

        assertThrows(ConnectionClosedException.class, () -> transport.exchange("{}"));
        assertThat(steps.isEmpty(), is(true));
    }

    @Test
    void reportsALockedDeviceAsAuthenticationError() {
        replies = Map.of("discover", DISCOVER_USERPW, "pake_register",
                "{\"error_code\":-40413,\"error_info\":{\"lockedMinute\":30}}");

        TransportAuthenticationException e = assertThrows(TransportAuthenticationException.class,
                () -> transport.exchange("{}"));
        assertThat(String.valueOf(e.getMessage()).contains("30 minutes"), is(true));
        assertThat(steps, is(List.of("discover", "pake_register")));
    }

    @Test
    void reportsRejectedCredentialsAsAuthenticationError() {
        replies = Map.of("discover", DISCOVER_USERPW, "pake_register", "{\"error_code\":-1501}");

        assertThrows(TransportAuthenticationException.class, () -> transport.exchange("{}"));
    }

    @Test
    void failsWithoutRegisteringWhenThereAreNoCredentials() {
        replies = Map.of("discover", DISCOVER_USERPW);
        TpapTransport noAccount = new TpapTransport(httpClient, "127.0.0.1:" + server.getAddress().getPort(),
                () -> new TPLinkCredentials("", ""));

        assertThrows(TransportAuthenticationException.class, () -> noAccount.exchange("{}"));
        assertThat(steps, is(List.of("discover")));
    }
}

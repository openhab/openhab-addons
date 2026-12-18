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
package org.openhab.binding.mhiwfrac.internal.protocol;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.HttpClient;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.google.gson.JsonObject;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/**
 * The transport against a local plain-HTTP server: request format, fallback from HTTPS to HTTP and error
 * handling.
 *
 * @author Thomas May - Initial contribution
 */
@NonNullByDefault
class HttpWfracTransportTest {
    private final List<String> requests = new CopyOnWriteArrayList<>();
    private @Nullable HttpServer server;
    private @Nullable HttpClient httpClient;
    private volatile int status = 200;
    private volatile String answer = "{\"result\":0,\"contents\":{\"airconId\":\"abc\"}}";

    @BeforeEach
    void setUp() throws Exception {
        HttpServer s = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        s.createContext("/beaver/command/", this::handle);
        s.start();
        server = s;
        HttpClient c = new HttpClient();
        c.setSslContextFactory(HttpWfracTransport.sslContextFactory());
        c.start();
        httpClient = c;
    }

    @AfterEach
    void tearDown() throws Exception {
        HttpClient c = httpClient;
        if (c != null) {
            c.stop();
        }
        HttpServer s = server;
        if (s != null) {
            s.stop(0);
        }
    }

    private void handle(HttpExchange exchange) throws IOException {
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        requests.add(exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath() + " "
                + exchange.getRequestHeaders().getFirst("Content-Type") + " " + body);
        byte[] out = answer.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(status, out.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(out);
        }
    }

    private HttpWfracTransport transport() {
        HttpClient c = httpClient;
        HttpServer s = server;
        assertNotNull(c);
        assertNotNull(s);
        return new HttpWfracTransport(c, "127.0.0.1", s.getAddress().getPort());
    }

    private static JsonObject body() {
        JsonObject body = new JsonObject();
        body.addProperty("apiVer", "1.0");
        return body;
    }

    @Test
    void postsJsonAndFallsBackToHttp() throws IOException {
        HttpWfracTransport transport = transport();
        JsonObject result = transport.post("getDeviceInfo", body(), 3000);

        assertEquals("abc", result.getAsJsonObject("contents").get("airconId").getAsString());
        assertEquals(List.of("POST /beaver/command/getDeviceInfo application/json {\"apiVer\":\"1.0\"}"), requests);

        // HTTP is remembered: the second request goes straight to it
        transport.post("getAirconStat", body(), 3000);
        assertEquals(2, requests.size());
        assertTrue(requests.get(1).startsWith("POST /beaver/command/getAirconStat "));
    }

    @Test
    void failureTriesBothProtocolsAgain() throws IOException {
        HttpWfracTransport transport = transport();
        transport.post("getDeviceInfo", body(), 3000);
        assertEquals("http", transport.protocol());

        status = 500;
        assertThrows(IOException.class, () -> transport.post("getAirconStat", body(), 3000));
        assertNull(transport.protocol(), "a failed request forgets the protocol");

        status = 200;
        transport.post("getAirconStat", body(), 3000);
        assertEquals("http", transport.protocol());
    }

    @Test
    void httpErrorStatusFails() {
        status = 500;
        IOException e = assertThrows(IOException.class, () -> transport().post("getDeviceInfo", body(), 3000));
        assertEquals("HTTP 500", e.getMessage());
    }

    @Test
    void invalidJsonFails() {
        answer = "not json";
        assertThrows(IOException.class, () -> transport().post("getDeviceInfo", body(), 3000));
    }

    @Test
    void oversizedResponseFails() {
        answer = "{\"x\":\"" + "a".repeat(300 * 1024) + "\"}";
        assertThrows(IOException.class, () -> transport().post("getDeviceInfo", body(), 3000));
    }
}

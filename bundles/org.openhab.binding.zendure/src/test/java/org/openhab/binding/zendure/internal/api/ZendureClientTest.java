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
package org.openhab.binding.zendure.internal.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jetty.client.HttpClient;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpServer;

/**
 * Tests for {@link ZendureClient}.
 *
 * @author Michael Haener - Initial contribution
 */
@NonNullByDefault
public class ZendureClientTest {

    private final HttpClient httpClient = new HttpClient();
    private @NonNullByDefault({}) HttpServer server;
    private @NonNullByDefault({}) ZendureClient client;

    private volatile int status = 200;
    private volatile String answer = "";
    private volatile String request = "";
    private volatile String requestBody = "";

    @BeforeEach
    public void setUp() throws Exception {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/properties/report", exchange -> {
            byte[] body = answer.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.createContext("/properties/write", exchange -> {
            request = exchange.getRequestMethod() + " " + exchange.getRequestHeaders().getFirst("Content-Type");
            requestBody = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, -1);
            exchange.close();
        });
        server.start();
        httpClient.start();
        client = new ZendureClient(httpClient);
    }

    @AfterEach
    public void tearDown() throws Exception {
        httpClient.stop();
        server.stop(0);
    }

    private ZendureReportDTO getReport() throws ZendureException, InterruptedException {
        return client.getReport(server.getAddress().getHostString(), server.getAddress().getPort());
    }

    @Test
    public void readsReportAndIgnoresUnknownFields() throws Exception {
        answer = """
                {"new":1,"sn":"A1","properties":{"electricLevel":42,"BatVolt":4807,"new":[1]},"packData":[null,{"socLevel":41}]}
                """;
        ZendureReportDTO report = getReport();

        assertEquals("A1", report.sn);
        assertEquals(42, report.properties.electricLevel);
        assertEquals(4807, report.properties.batVolt);
        assertEquals(41, report.packData.getFirst().socLevel);
    }

    @Test
    public void invalidAnswersAreReported() {
        for (String invalid : new String[] { "", "{}", "[]", "<html></html>", "{\"properties\":{\"minSoc\":\"x\"}}",
                "{\"properties\":{" }) {
            answer = invalid;
            assertThrows(ZendureException.class, this::getReport, invalid);
        }
    }

    @Test
    public void httpErrorIsReported() {
        status = 503;
        answer = "{\"properties\":{}}";
        assertThrows(ZendureException.class, this::getReport);
    }

    @Test
    public void writesProperties() throws Exception {
        client.writeProperties(server.getAddress().getHostString(), server.getAddress().getPort(), "A1",
                Map.of("minSoc", 200));

        assertEquals("POST application/json", request);
        assertEquals(JsonParser.parseString("{\"sn\":\"A1\",\"properties\":{\"minSoc\":200}}"),
                JsonParser.parseString(requestBody));
    }

    @Test
    public void refusedWriteIsReported() {
        status = 400;
        assertThrows(ZendureException.class, () -> client.writeProperties(server.getAddress().getHostString(),
                server.getAddress().getPort(), "A1", Map.of("minSoc", 200)));
    }

    @Test
    public void unreachableDeviceIsReported() throws IOException {
        server.stop(0);
        assertThrows(ZendureException.class, this::getReport);
    }
}

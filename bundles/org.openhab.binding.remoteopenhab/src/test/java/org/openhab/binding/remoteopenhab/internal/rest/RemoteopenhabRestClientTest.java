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
package org.openhab.binding.remoteopenhab.internal.rest;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jetty.client.HttpClient;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.openhab.core.i18n.TranslationProvider;
import org.osgi.service.jakartars.client.SseEventSourceFactory;

import com.google.gson.Gson;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import jakarta.ws.rs.client.ClientBuilder;

/**
 * Tests for {@link RemoteopenhabRestClient}.
 *
 * @author Holger Friedrich - Initial contribution
 */
@ExtendWith(MockitoExtension.class)
@NonNullByDefault
public class RemoteopenhabRestClientTest {

    private static final String ROOT_RESPONSE = "{\"version\":\"8\",\"links\":[]}";

    private @Mock @NonNullByDefault({}) ClientBuilder clientBuilder;
    private @Mock @NonNullByDefault({}) SseEventSourceFactory eventSourceFactory;
    private @Mock @NonNullByDefault({}) TranslationProvider i18nProvider;

    private final HttpClient httpClient = new HttpClient();
    private final HttpServer server = createServer();
    private @NonNullByDefault({}) RemoteopenhabRestClient client;

    private static HttpServer createServer() {
        try {
            return HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @BeforeEach
    public void setUp() throws Exception {
        // openHAB 5.3 and later answer a request for /rest with a relative redirect to /rest/
        server.createContext("/relative", exchange -> redirect(exchange, "/rest/"));
        server.createContext("/absolute", exchange -> redirect(exchange, baseUrl() + "/rest/"));
        server.createContext("/rest/", this::sendRoot);
        server.start();
        httpClient.start();
        client = new RemoteopenhabRestClient(httpClient, clientBuilder, eventSourceFactory, new Gson(), i18nProvider);
    }

    @AfterEach
    public void tearDown() throws Exception {
        httpClient.stop();
        server.stop(0);
    }

    @Test
    public void relativeRedirectIsResolvedAgainstRequestUrl() throws Exception {
        client.setRestUrl(baseUrl() + "/relative");

        client.tryApi();

        assertEquals("8", client.getRestApiVersion());
    }

    @Test
    public void absoluteRedirectIsFollowed() throws Exception {
        client.setRestUrl(baseUrl() + "/absolute");

        client.tryApi();

        assertEquals("8", client.getRestApiVersion());
    }

    private String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    private void redirect(HttpExchange exchange, String location) throws IOException {
        exchange.getResponseHeaders().add("Location", location);
        exchange.sendResponseHeaders(302, -1);
        exchange.close();
    }

    private void sendRoot(HttpExchange exchange) throws IOException {
        byte[] body = ROOT_RESPONSE.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(200, body.length);
        try (OutputStream output = exchange.getResponseBody()) {
            output.write(body);
        }
    }
}

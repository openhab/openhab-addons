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
package org.openhab.binding.solaredge.internal.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.Request;
import org.eclipse.jetty.client.Result;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openhab.binding.solaredge.internal.config.SolarEdgeConfiguration;
import org.openhab.binding.solaredge.internal.connector.StatusUpdateListener;

import com.sun.net.httpserver.HttpServer;

/**
 * Tests that {@link AbstractCommand} hands the complete response body to the response handling.
 *
 * @author Holger Friedrich - Initial contribution
 */
@NonNullByDefault
public class AbstractCommandContentTest {

    private static final String BODY_START = "{\"siteCurrentPowerFlow\":";
    private static final String BODY_END = "{\"unit\":\"kW\"}}";

    private @NonNullByDefault({}) HttpServer server;
    private @NonNullByDefault({}) HttpClient httpClient;

    @BeforeEach
    public void setUp() throws Exception {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            // length 0 selects chunked encoding; two writes give two chunks
            exchange.sendResponseHeaders(200, 0);
            try (OutputStream out = exchange.getResponseBody()) {
                writeAndFlush(out, BODY_START);
                writeAndFlush(out, BODY_END);
            }
        });
        server.start();
        httpClient = new HttpClient();
        httpClient.start();
    }

    @AfterEach
    public void tearDown() throws Exception {
        httpClient.stop();
        server.stop(0);
    }

    @Test
    public void completeBodyIsHandled() throws Exception {
        CompletableFuture<String> content = new CompletableFuture<>();
        String url = "http://" + server.getAddress().getHostString() + ":" + server.getAddress().getPort() + "/";
        AbstractCommand command = new AbstractCommand(new SolarEdgeConfiguration(), mock(StatusUpdateListener.class)) {
            @Override
            protected void handleResponse(@Nullable Result result) {
                content.complete(getContentAsString());
            }

            @Override
            protected Request prepareRequest(Request requestToPrepare) {
                return requestToPrepare;
            }

            @Override
            protected String getURL() {
                return url;
            }
        };

        httpClient.newRequest(url).send(command);

        assertEquals(BODY_START + BODY_END, content.get(10, TimeUnit.SECONDS));
    }

    private static void writeAndFlush(OutputStream out, String text) throws IOException {
        out.write(text.getBytes(StandardCharsets.UTF_8));
        out.flush();
    }
}

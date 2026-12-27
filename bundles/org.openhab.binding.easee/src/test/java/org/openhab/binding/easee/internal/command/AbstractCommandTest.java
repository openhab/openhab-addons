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
package org.openhab.binding.easee.internal.command;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.Request;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.openhab.binding.easee.internal.command.AbstractCommand.ProcessFailureResponse;
import org.openhab.binding.easee.internal.command.AbstractCommand.RetryOnFailure;
import org.openhab.binding.easee.internal.handler.EaseeThingHandler;

import com.google.gson.JsonObject;
import com.sun.net.httpserver.HttpServer;

/**
 * Tests that {@link AbstractCommand} passes the complete response body on to the result processing.
 *
 * @author Holger Friedrich - Initial contribution
 */
@NonNullByDefault
@ExtendWith(MockitoExtension.class)
public class AbstractCommandTest {

    private static final String BODY_START = "{\"accessToken\":\"token\",";
    private static final String BODY_END = "\"expiresIn\":86400}";

    private @Mock @NonNullByDefault({}) EaseeThingHandler handler;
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
    public void completeBodyIsProcessed() throws Exception {
        CompletableFuture<JsonObject> result = new CompletableFuture<>();
        String url = "http://" + server.getAddress().getHostString() + ":" + server.getAddress().getPort() + "/";
        AbstractCommand command = new AbstractCommand(handler, RetryOnFailure.NO, ProcessFailureResponse.NO,
                (status, json) -> result.complete(json)) {
            @Override
            protected Request prepareRequest(Request requestToPrepare) {
                return requestToPrepare;
            }

            @Override
            protected String getChannelGroup() {
                return "";
            }

            @Override
            protected String getURL() {
                return url;
            }
        };

        httpClient.newRequest(url).send(command);

        assertEquals(BODY_START + BODY_END, result.get(10, TimeUnit.SECONDS).toString());
    }

    private static void writeAndFlush(OutputStream out, String text) throws IOException {
        out.write(text.getBytes(StandardCharsets.UTF_8));
        out.flush();
    }
}

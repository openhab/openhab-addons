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
package org.openhab.binding.gowa.internal;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

import com.sun.net.httpserver.HttpServer;

/**
 * A minimal local HTTP server that records the last request and answers with a configurable response.
 *
 * @author Hakan Tandogan - Initial contribution
 */
@NonNullByDefault
public class FakeGoWAServer implements AutoCloseable {

    public final AtomicReference<@Nullable String> lastPath = new AtomicReference<>();
    public final AtomicReference<@Nullable String> lastBody = new AtomicReference<>();
    public final AtomicReference<@Nullable String> lastAuth = new AtomicReference<>();
    public final AtomicReference<@Nullable String> lastDevice = new AtomicReference<>();
    public volatile int status = 200;
    public volatile String response = "{}";
    public volatile @Nullable String retryAfter;

    private final HttpServer server;

    public FakeGoWAServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            lastPath.set(exchange.getRequestURI().getRawPath());
            lastBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            lastAuth.set(exchange.getRequestHeaders().getFirst("Authorization"));
            lastDevice.set(exchange.getRequestHeaders().getFirst("X-Device-Id"));
            if (status == 401) {
                exchange.getResponseHeaders().add("WWW-Authenticate", "Basic realm=\"gowa\"");
            }
            String retry = retryAfter;
            if (retry != null) {
                exchange.getResponseHeaders().add("Retry-After", retry);
            }
            byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
            if (bytes.length > 0) {
                exchange.getResponseBody().write(bytes);
            }
            exchange.close();
        });
        server.start();
    }

    public String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @Override
    public void close() {
        server.stop(0);
    }
}

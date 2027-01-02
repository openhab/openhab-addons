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
package org.openhab.voice.parakeetstt.internal.util;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jetty.client.HttpClient;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/**
 * Local HTTP server providing model files for download tests.
 *
 * @author Florian Hotze - Initial contribution
 */
@NonNullByDefault
public final class ModelTestServer implements AutoCloseable {
    /** Contents of the files available for download by filename. */
    public final Map<String, byte[]> files = new ConcurrentHashMap<>();
    /** Filenames requested from the server. */
    public final List<String> requests = new CopyOnWriteArrayList<>();
    /** Filename whose response stalls after the first half until {@link #resume} is counted down. */
    public volatile String stalledFile = "";
    public final CountDownLatch stalled = new CountDownLatch(1);
    public final CountDownLatch resume = new CountDownLatch(1);

    private final HttpServer server;
    private final ExecutorService executor = Executors.newCachedThreadPool();
    private final HttpClient httpClient = new HttpClient();

    public ModelTestServer() throws Exception {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.setExecutor(executor);
        server.createContext("/files/", this::handleFile);
        // Like Hugging Face, redirect to the actual storage
        server.createContext("/resolve/", exchange -> {
            String filename = filename(exchange);
            requests.add(filename);
            if (files.containsKey(filename)) {
                exchange.getResponseHeaders().add("Location", "/files/" + filename);
                exchange.sendResponseHeaders(302, -1);
            } else {
                exchange.sendResponseHeaders(404, -1);
            }
            exchange.close();
        });
        server.start();
        httpClient.start();
    }

    public ModelDownloader createDownloader(Duration idleTimeout) {
        String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort() + "/resolve/";
        return new ModelDownloader(httpClient, baseUrl, idleTimeout);
    }

    private static String filename(HttpExchange exchange) {
        String path = exchange.getRequestURI().getPath();
        return path.substring(path.lastIndexOf('/') + 1);
    }

    private void handleFile(HttpExchange exchange) throws IOException {
        String filename = filename(exchange);
        byte[] content = files.getOrDefault(filename, new byte[0]);
        exchange.sendResponseHeaders(200, content.length == 0 ? -1 : content.length);
        try (OutputStream out = exchange.getResponseBody()) {
            int offset = 0;
            if (filename.equals(stalledFile)) {
                offset = content.length / 2;
                out.write(content, 0, offset);
                out.flush();
                stalled.countDown();
                resume.await(30, TimeUnit.SECONDS);
            }
            out.write(content, offset, content.length - offset);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public void close() throws Exception {
        resume.countDown();
        httpClient.stop();
        server.stop(0);
        executor.shutdownNow();
    }
}

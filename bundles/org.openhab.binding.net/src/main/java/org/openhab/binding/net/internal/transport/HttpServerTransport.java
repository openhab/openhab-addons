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
package org.openhab.binding.net.internal.transport;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

import javax.net.ssl.SSLContext;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.server.Handler;
import org.eclipse.jetty.server.Request;
import org.eclipse.jetty.server.Response;
import org.eclipse.jetty.server.Server;
import org.eclipse.jetty.server.ServerConnector;
import org.eclipse.jetty.util.Callback;
import org.eclipse.jetty.util.ssl.SslContextFactory;
import org.eclipse.jetty.util.thread.QueuedThreadPool;
import org.openhab.binding.net.internal.config.HttpServerConfiguration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Lightweight standalone HTTP / HTTPS server backed by Jetty (provided by the openHAB runtime) using a bounded
 * daemon thread pool, bounded request body size, and constant-time Bearer token comparison.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
public class HttpServerTransport {

    private static final int MAX_REQUEST_BYTES = 1024 * 1024;
    private static final int MIN_THREADS = 1;
    private static final int MAX_THREADS = 8;

    @FunctionalInterface
    public interface RequestCallback {
        void onRequest(byte[] body, @Nullable String remoteAddress, @Nullable String requestPath);
    }

    private final Logger logger = LoggerFactory.getLogger(HttpServerTransport.class);

    private final String threadName;
    private final HttpServerConfiguration config;
    private final RequestCallback onRequest;
    private final Set<String> allowedMethods;
    private final String contextPath;

    private @Nullable Server server;
    private @Nullable ServerConnector connector;

    public HttpServerTransport(String threadName, HttpServerConfiguration config, RequestCallback onRequest) {
        this.threadName = threadName;
        this.config = config;
        this.onRequest = onRequest;
        this.contextPath = normalizePath(config.path);
        this.allowedMethods = Arrays.stream(config.methods.split(",")) //
                .map(String::trim) //
                .filter(s -> !s.isEmpty()) //
                .map(s -> s.toUpperCase(Locale.ROOT)) //
                .collect(Collectors.toSet());
    }

    public void start() throws IOException, GeneralSecurityException {
        QueuedThreadPool threadPool = new QueuedThreadPool(MAX_THREADS, MIN_THREADS);
        threadPool.setName(threadName);
        threadPool.setDaemon(true);

        Server jettyServer = new Server(threadPool);
        ServerConnector serverConnector;

        if (config.tls) {
            SSLContext sslContext = TlsContextHelper.createServerContext(config.keystorePath, config.keystorePassword);
            SslContextFactory.Server sslContextFactory = new SslContextFactory.Server();
            sslContextFactory.setSslContext(sslContext);
            serverConnector = new ServerConnector(jettyServer, sslContextFactory);
        } else {
            serverConnector = new ServerConnector(jettyServer);
        }

        String bindAddr = config.bindAddress;
        if (bindAddr != null && !bindAddr.isBlank()) {
            serverConnector.setHost(bindAddr.trim());
        }
        serverConnector.setPort(config.port);

        jettyServer.addConnector(serverConnector);
        jettyServer.setHandler(new RequestHandler());

        try {
            jettyServer.start();
        } catch (Exception e) {
            try {
                jettyServer.stop();
            } catch (Exception ignored) {
                // ignore cleanup failure
            }
            if (e instanceof IOException ioe) {
                throw ioe;
            }
            throw new IOException("Failed to start HTTP server: " + e.getMessage(), e);
        }

        this.connector = serverConnector;
        this.server = jettyServer;
    }

    public int getLocalPort() {
        ServerConnector c = this.connector;
        return c != null ? c.getLocalPort() : -1;
    }

    public void stop() {
        this.connector = null;
        Server s = this.server;
        this.server = null;
        if (s != null) {
            try {
                s.stop();
            } catch (Exception e) {
                logger.debug("Error stopping HTTP server: {}", e.getMessage());
            }
        }
    }

    @NonNullByDefault({})
    private class RequestHandler extends Handler.Abstract {

        @Override
        public boolean handle(Request request, Response response, Callback callback) {
            try {
                String requestPath = request.getHttpURI().getPath();
                if (!matchesContextPath(requestPath)) {
                    response.setStatus(404);
                    callback.succeeded();
                    return true;
                }

                String method = request.getMethod().toUpperCase(Locale.ROOT);
                if (!allowedMethods.isEmpty() && !allowedMethods.contains(method)) {
                    response.setStatus(405);
                    callback.succeeded();
                    return true;
                }

                if (!isAuthorized(request)) {
                    response.setStatus(401);
                    callback.succeeded();
                    return true;
                }

                byte[] payloadBytes;
                if ("GET".equals(method)) {
                    String query = request.getHttpURI().getQuery();
                    payloadBytes = query != null ? query.getBytes(StandardCharsets.UTF_8) : new byte[0];
                } else {
                    try (InputStream bodyStream = Request.asInputStream(request)) {
                        payloadBytes = readBounded(bodyStream, MAX_REQUEST_BYTES);
                    }
                    if (payloadBytes == null) {
                        response.setStatus(413);
                        callback.succeeded();
                        return true;
                    }
                }

                String remoteAddress = Request.getRemoteAddr(request);
                onRequest.onRequest(payloadBytes, remoteAddress, requestPath);
                response.setStatus(200);
                callback.succeeded();
            } catch (Exception e) {
                logger.warn("Error handling HTTP request: {}", e.getMessage(), e);
                response.setStatus(500);
                callback.succeeded();
            }
            return true;
        }
    }

    private static byte @Nullable [] readBounded(InputStream in, int maxBytes) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int total = 0;
        int read;
        while ((read = in.read(buf)) != -1) {
            total += read;
            if (total > maxBytes) {
                return null;
            }
            out.write(buf, 0, read);
        }
        return out.toByteArray();
    }

    private boolean matchesContextPath(@Nullable String requestPath) {
        if ("/".equals(contextPath)) {
            return true;
        }
        if (requestPath == null) {
            return false;
        }
        return requestPath.equals(contextPath) || requestPath.startsWith(contextPath + "/");
    }

    private boolean isAuthorized(Request request) {
        String token = config.authToken;
        if (token == null || token.isBlank()) {
            return true;
        }
        String authHeader = request.getHeaders().get("Authorization");
        if (authHeader == null) {
            return false;
        }
        byte[] expected = ("Bearer " + token.trim()).getBytes(StandardCharsets.UTF_8);
        byte[] actual = authHeader.trim().getBytes(StandardCharsets.UTF_8);
        return MessageDigest.isEqual(expected, actual);
    }

    private static String normalizePath(String path) {
        String trimmed = path.trim();
        if (trimmed.isEmpty() || "/".equals(trimmed)) {
            return "/";
        }
        String withLeading = trimmed.startsWith("/") ? trimmed : "/" + trimmed;
        return withLeading.endsWith("/") ? withLeading.substring(0, withLeading.length() - 1) : withLeading;
    }
}

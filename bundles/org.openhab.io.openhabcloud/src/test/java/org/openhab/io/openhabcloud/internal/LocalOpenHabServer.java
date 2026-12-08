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
package org.openhab.io.openhabcloud.internal;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.http.HttpHeader;
import org.eclipse.jetty.http.HttpStatus;
import org.eclipse.jetty.io.Content;
import org.eclipse.jetty.server.Handler;
import org.eclipse.jetty.server.Request;
import org.eclipse.jetty.server.Response;
import org.eclipse.jetty.server.Server;
import org.eclipse.jetty.server.ServerConnector;
import org.eclipse.jetty.util.Callback;
import org.eclipse.jetty.util.FutureCallback;
import org.eclipse.jetty.websocket.api.Session;
import org.eclipse.jetty.websocket.server.WebSocketUpgradeHandler;
import org.json.JSONObject;

/**
 * Local HTTP server standing in for openHAB, which the cloud connector forwards proxied requests to.
 *
 * <ul>
 * <li>{@code /rest/echo} answers with a JSON description of the received request</li>
 * <li>{@code /rest/missing} answers with 404</li>
 * <li>{@code /rest/slow} sends headers and a first chunk, then holds the response until released</li>
 * <li>{@code /ws/echo} is a WebSocket endpoint echoing text messages</li>
 * </ul>
 *
 * @author Holger Friedrich - Initial contribution
 */
@NonNullByDefault
public class LocalOpenHabServer implements AutoCloseable {

    static final String SLOW_FIRST_CHUNK = "first chunk";

    private final Server server = new Server();
    private final ServerConnector connector = new ServerConnector(server);
    private final Semaphore requests = new Semaphore(0);
    private final CountDownLatch slowRequestStarted = new CountDownLatch(1);
    private final CountDownLatch releaseSlowRequest = new CountDownLatch(1);
    private final CountDownLatch webSocketOpened = new CountDownLatch(1);
    private final CountDownLatch webSocketClosed = new CountDownLatch(1);

    void start() throws Exception {
        connector.setHost("127.0.0.1");
        server.addConnector(connector);
        WebSocketUpgradeHandler webSocketHandler = WebSocketUpgradeHandler.from(server,
                container -> container.addMapping("/ws/echo", (request, response, callback) -> new EchoSocket()));
        webSocketHandler.setHandler(new RestHandler());
        server.setHandler(webSocketHandler);
        server.start();
    }

    @Override
    public void close() throws Exception {
        releaseSlowRequest.countDown();
        server.stop();
    }

    String baseUrl() {
        return "http://127.0.0.1:" + connector.getLocalPort();
    }

    /**
     * Waits for a request that was not waited for before.
     *
     * @return {@code false} if no request arrived within the timeout
     */
    boolean awaitRequest(Duration timeout) throws InterruptedException {
        return requests.tryAcquire(timeout.toMillis(), TimeUnit.MILLISECONDS);
    }

    boolean awaitSlowRequestStarted() throws InterruptedException {
        return slowRequestStarted.await(FakeCloudServer.TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
    }

    void releaseSlowRequest() {
        releaseSlowRequest.countDown();
    }

    boolean awaitWebSocketOpened() throws InterruptedException {
        return webSocketOpened.await(FakeCloudServer.TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
    }

    boolean awaitWebSocketClosed() throws InterruptedException {
        return webSocketClosed.await(FakeCloudServer.TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
    }

    @NonNullByDefault({})
    private class RestHandler extends Handler.Abstract {
        @Override
        public boolean handle(Request request, Response response, Callback callback) throws Exception {
            requests.release();
            switch (Request.getPathInContext(request)) {
                case "/rest/echo" -> echo(request, response, callback);
                case "/rest/slow" -> slow(response, callback);
                default -> {
                    response.setStatus(HttpStatus.NOT_FOUND_404);
                    Content.Sink.write(response, true, "not found", callback);
                }
            }
            return true;
        }

        private void echo(Request request, Response response, Callback callback) throws Exception {
            JSONObject headers = new JSONObject();
            request.getHeaders().forEach(field -> headers.put(field.getLowerCaseName(), field.getValue()));
            JSONObject echo = new JSONObject().put("method", request.getMethod())
                    .put("query", String.valueOf(request.getHttpURI().getQuery()))
                    .put("body", Content.Source.asString(request, StandardCharsets.UTF_8)).put("headers", headers);
            response.setStatus(HttpStatus.OK_200);
            response.getHeaders().put(HttpHeader.CONTENT_TYPE, "application/json");
            response.getHeaders().put("X-Local-Server", "openHAB");
            Content.Sink.write(response, true, echo.toString(), callback);
        }

        private void slow(Response response, Callback callback) throws Exception {
            response.setStatus(HttpStatus.OK_200);
            response.getHeaders().put(HttpHeader.CONTENT_TYPE, "text/plain");
            FutureCallback firstChunk = new FutureCallback();
            Content.Sink.write(response, false, SLOW_FIRST_CHUNK, firstChunk);
            firstChunk.get(FakeCloudServer.TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
            slowRequestStarted.countDown();
            // hold longer than tests wait for events, so a response finished early can only come from an abort
            releaseSlowRequest.await(2 * FakeCloudServer.TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
            Content.Sink.write(response, true, "last chunk", callback);
        }
    }

    // public because Jetty invokes the listener methods via method handles
    public class EchoSocket implements Session.Listener.AutoDemanding {
        private @Nullable Session session;

        @Override
        public void onWebSocketOpen(@Nullable Session session) {
            this.session = session;
            webSocketOpened.countDown();
        }

        @Override
        public void onWebSocketText(@Nullable String message) {
            Session current = session;
            if (current != null && message != null) {
                current.sendText(message, org.eclipse.jetty.websocket.api.Callback.NOOP);
            }
        }

        @Override
        public void onWebSocketClose(int statusCode, @Nullable String reason) {
            webSocketClosed.countDown();
        }

        @Override
        public void onWebSocketError(@Nullable Throwable cause) {
            webSocketClosed.countDown();
        }
    }
}

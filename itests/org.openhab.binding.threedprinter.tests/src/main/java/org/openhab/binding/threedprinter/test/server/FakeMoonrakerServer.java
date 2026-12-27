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
package org.openhab.binding.threedprinter.test.server;

import java.io.IOException;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.http.HttpHeader;
import org.eclipse.jetty.io.Content;
import org.eclipse.jetty.server.Handler;
import org.eclipse.jetty.server.Request;
import org.eclipse.jetty.server.Response;
import org.eclipse.jetty.server.Server;
import org.eclipse.jetty.server.ServerConnector;
import org.eclipse.jetty.server.handler.ContextHandler;
import org.eclipse.jetty.util.Callback;
import org.eclipse.jetty.websocket.server.WebSocketUpgradeHandler;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

/**
 * A loopback Moonraker simulator with controllable HTTP, authentication and WebSocket failures.
 *
 * @author Martin Grześlowski - Initial contribution
 */
@NonNullByDefault
public final class FakeMoonrakerServer implements AutoCloseable {
    public enum Authentication {
        TRUSTED,
        API_KEY,
        JWT,
        CREDENTIALS
    }

    public record RecordedRequest(String path, String method, @Nullable String apiKey, @Nullable String bearer,
            String body, @Nullable String query) {
    }

    public record DelayedQuery(CountDownLatch captured, CountDownLatch release, boolean fail) {
    }

    private static final byte[] PNG_FIXTURE = Base64.getDecoder()
            .decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+jRVIASUVORK5CYII=");

    private final FakePrinter printer = new FakePrinter();
    private final Server jetty = new Server();
    private final ServerConnector connector = new ServerConnector(jetty);
    private final List<RecordedRequest> requests = new CopyOnWriteArrayList<>();
    private final List<FakeMoonrakerWebSocket> sockets = new CopyOnWriteArrayList<>();
    private final AtomicInteger subscriptions = new AtomicInteger();
    private final AtomicInteger cameraWakes = new AtomicInteger();
    private volatile boolean snapmakerCamera;
    private volatile boolean cameraFrameFresh;
    private final AtomicReference<@Nullable DelayedQuery> delay = new AtomicReference<>();
    private final AtomicReference<@Nullable DelayedQuery> commandDelay = new AtomicReference<>();
    private final AtomicReference<@Nullable DelayedQuery> cameraDelay = new AtomicReference<>();
    private final AtomicReference<@Nullable URI> upgradeRedirect = new AtomicReference<>();
    private final AtomicReference<@Nullable String> notFound = new AtomicReference<>();
    private final AtomicReference<@Nullable String> malformed = new AtomicReference<>();
    private final AtomicReference<@Nullable String> error = new AtomicReference<>();
    private final Authentication authentication;
    private volatile boolean available = true;
    private volatile boolean webSocketsAvailable = true;
    private volatile boolean refreshAccepted = true;
    private final AtomicInteger tokenGeneration = new AtomicInteger(1);
    private volatile int issuedGeneration = 1;

    public FakeMoonrakerServer(Authentication authentication) throws Exception {
        this.authentication = authentication;
        connector.setHost("127.0.0.1");
        connector.setPort(0);
        jetty.addConnector(connector);
        ContextHandler context = new ContextHandler("/proxy");
        jetty.setHandler(context);
        WebSocketUpgradeHandler upgrade = WebSocketUpgradeHandler.from(jetty, context,
                container -> container.addMapping("/websocket", (request, response, callback) -> {
                    record(request, "/websocket", "");
                    URI redirect = upgradeRedirect.get();
                    if (redirect != null) {
                        response.setStatus(302);
                        response.getHeaders().put(HttpHeader.LOCATION, redirect.toString());
                    } else if (!available || !webSocketsAvailable) {
                        response.setStatus(503);
                    } else if (unauthorized(request)) {
                        response.setStatus(401);
                    } else {
                        return new FakeMoonrakerWebSocket(this);
                    }
                    callback.succeeded();
                    return null;
                }));
        upgrade.setHandler(new HttpHandler());
        context.setHandler(upgrade);
        jetty.start();
    }

    public URI url() {
        return URI.create("http://127.0.0.1:" + connector.getLocalPort() + "/proxy");
    }

    public FakePrinter printer() {
        return printer;
    }

    public List<RecordedRequest> requests() {
        return List.copyOf(requests);
    }

    public int subscriptionCount() {
        return subscriptions.get();
    }

    public int socketCount() {
        return sockets.size();
    }

    void opened(FakeMoonrakerWebSocket socket) {
        sockets.add(socket);
    }

    void closed(FakeMoonrakerWebSocket socket) {
        sockets.remove(socket);
    }

    void subscribed() {
        subscriptions.incrementAndGet();
    }

    public void advertiseSnapmakerCamera() {
        snapmakerCamera = true;
    }

    public void cameraFrameFresh(boolean fresh) {
        cameraFrameFresh = fresh;
    }

    public int cameraWakeCount() {
        return cameraWakes.get();
    }

    void wakeCamera() {
        cameraWakes.incrementAndGet();
    }

    public void available(boolean online) {
        available = online;
        if (!online) {
            disconnectWebSockets();
        }
    }

    public void webSocketsAvailable(boolean online) {
        webSocketsAvailable = online;
        if (!online) {
            disconnectWebSockets();
        }
    }

    public void disconnectWebSockets() {
        sockets.forEach(FakeMoonrakerWebSocket::disconnect);
    }

    public void expireToken(boolean allowRenewal) {
        refreshAccepted = allowRenewal;
        tokenGeneration.incrementAndGet();
    }

    public DelayedQuery delayNextQuery() {
        return delayQuery(false);
    }

    public DelayedQuery delayNextFailedQuery() {
        return delayQuery(true);
    }

    private DelayedQuery delayQuery(boolean fail) {
        DelayedQuery pending = new DelayedQuery(new CountDownLatch(1), new CountDownLatch(1), fail);
        delay.set(pending);
        return pending;
    }

    public DelayedQuery delayNextCommand() {
        DelayedQuery pending = new DelayedQuery(new CountDownLatch(1), new CountDownLatch(1), false);
        commandDelay.set(pending);
        return pending;
    }

    public DelayedQuery delayNextSnapshot() {
        DelayedQuery pending = new DelayedQuery(new CountDownLatch(1), new CountDownLatch(1), false);
        cameraDelay.set(pending);
        return pending;
    }

    public void redirectUpgrade(URI location) {
        upgradeRedirect.set(location);
    }

    public void notFoundNext(String path) {
        notFound.set(path);
    }

    public void malformNext(String path) {
        malformed.set(path);
    }

    public void failNext(String path) {
        error.set(path);
    }

    public void publish(JsonObject change) {
        var params = printer.apply(change);
        sockets.forEach(socket -> socket.notification("notify_status_update", params));
    }

    public void updateWithoutNotification(JsonObject change) {
        printer.apply(change);
    }

    public void klippy(String state) {
        printer.klippy(state);
        String notification = switch (state) {
            case "ready" -> "notify_klippy_ready";
            case "shutdown" -> "notify_klippy_shutdown";
            default -> "notify_klippy_disconnected";
        };
        sockets.forEach(socket -> socket.notification(notification, null));
    }

    private final class HttpHandler extends Handler.Abstract {
        @Override
        public boolean handle(@NonNullByDefault({}) Request request, @NonNullByDefault({}) Response response,
                @NonNullByDefault({}) Callback callback) throws Exception {
            String path = Request.getPathInContext(request);
            String body = "POST".equals(request.getMethod()) ? Content.Source.asString(request, StandardCharsets.UTF_8)
                    : "";
            record(request, path, body);

            if (!available || consume(error, path)) {
                send(response, callback, 503, "{}");
                return true;
            }
            if (consume(notFound, path)) {
                send(response, callback, 404, "{}");
                return true;
            }
            if (consume(malformed, path)) {
                send(response, callback, 200, "{malformed");
                return true;
            }
            if ("/access/login".equals(path) || "/access/refresh_jwt".equals(path)) {
                authenticate(path, response, callback, body);
                return true;
            }
            if ("/camera/discovered.png".equals(path) || "/camera/manual.png".equals(path)) {
                awaitRelease(cameraDelay.getAndSet(null));
                image(response, callback);
                return true;
            }
            if ("/server/files/camera/monitor.jpg".equals(path)) {
                long now = System.currentTimeMillis();
                response.getHeaders().putDate(HttpHeader.DATE, now);
                response.getHeaders().putDate(HttpHeader.LAST_MODIFIED, cameraFrameFresh ? now : now - 60_000);
                image(response, callback);
                return true;
            }
            if ("/camera/page".equals(path)) {
                send(response, callback, 200, "{}");
                return true;
            }
            if (unauthorized(request)) {
                send(response, callback, 401, "{}");
                return true;
            }

            if ("/server/files/camera/protected.png".equals(path)
                    || "/server/files/gcodes/models/.thumbs/preview.png".equals(path)) {
                image(response, callback);
                return true;
            }

            if ("/printer/objects/query".equals(path)) {
                DelayedQuery pending = delay.getAndSet(null);
                JsonObject snapshot = query(request);
                awaitRelease(pending);
                if (pending != null && pending.fail()) {
                    send(response, callback, 503, "{}");
                } else {
                    result(response, callback, snapshot);
                }
                return true;
            }

            JsonElement result = switch (path) {
                case "/server/info" -> printer.info();
                case "/printer/info" -> FakePrinter.fixture("printer");
                case "/printer/objects/list" -> printer.names();
                case "/server/files/metadata" -> FakePrinter.fixture("metadata");
                case "/server/webcams/list" -> snapmakerCamera ? FakePrinter.json("""
                        {"webcams":[{"enabled":true,"snapshot_url":"/proxy/server/files/camera/monitor.jpg"}]}
                        """) : FakePrinter.json("""
                        {"webcams":[
                          {"enabled":false,"snapshot_url":"/proxy/camera/disabled.png"},
                          {"enabled":true,"snapshot_url":"","stream_url":"/proxy/camera/stream"},
                          {"enabled":true,"snapshot_url":"/proxy/camera/discovered.png?action=snapshot"}
                        ]}
                        """);
                case "/machine/proc_stats" -> FakePrinter.fixture("system");
                case "/server/files/directory" -> FakePrinter.fixture("disk");
                case "/printer/print/start" -> {
                    String filename = FakePrinter.json(body).get("filename").getAsString();
                    publish(printer.job("printing", filename, 0, 0));
                    yield new JsonPrimitive("ok");
                }
                case "/printer/print/pause", "/printer/print/resume", "/printer/print/cancel" -> {
                    String state = switch (path) {
                        case "/printer/print/pause" -> "paused";
                        case "/printer/print/resume" -> "printing";
                        default -> "cancelled";
                    };
                    publish(printer.jobTransition(state));
                    yield new JsonPrimitive("ok");
                }
                case "/printer/gcode/script" -> {
                    awaitRelease(commandDelay.getAndSet(null));
                    gcode(FakePrinter.json(body).get("script").getAsString());
                    yield new JsonPrimitive("ok");
                }
                default -> null;
            };
            if (result == null) {
                send(response, callback, 404, "{}");
            } else {
                result(response, callback, result);
            }
            return true;
        }

        private void gcode(String script) {
            if (script.startsWith("SET_HEATER_TEMPERATURE HEATER=")) {
                String[] fields = script.split(" ");
                String heater = fields[1].substring("HEATER=".length());
                double target = Double.parseDouble(fields[2].substring("TARGET=".length()));
                JsonObject patch = new JsonObject();
                JsonObject values = new JsonObject();
                values.addProperty("target", target);
                patch.add(heater, values);
                publish(patch);
            } else if (script.startsWith("M106 S")) {
                double fraction = Double.parseDouble(script.substring("M106 S".length())) / 255;
                publish(FakePrinter.json("{\"fan\":{\"speed\":" + fraction + "}}"));
            } else if (script.startsWith("M220 S") || script.startsWith("M221 S")) {
                String factor = script.startsWith("M220 S") ? "speed_factor" : "extrude_factor";
                double value = Double.parseDouble(script.substring(6)) / 100;
                publish(FakePrinter.json("{\"gcode_move\":{\"" + factor + "\":" + value + "}}"));
            }
        }

        private JsonObject query(Request request) {
            JsonObject selection = new JsonObject();
            for (var field : Request.extractQueryParameters(request)) {
                String attributes = field.getValue();
                if (attributes == null || attributes.isEmpty()) {
                    selection.add(field.getName(), JsonNull.INSTANCE);
                } else {
                    JsonArray names = new JsonArray();
                    Arrays.stream(attributes.split(",")) //
                            .forEachOrdered(names::add);
                    selection.add(field.getName(), names);
                }
            }
            return printer.snapshot(selection);
        }

        private static void awaitRelease(@Nullable DelayedQuery pending) throws InterruptedException, IOException {
            if (pending != null) {
                pending.captured().countDown();
                if (!pending.release().await(8, TimeUnit.SECONDS)) {
                    throw new IOException("Test did not release its delayed response");
                }
            }
        }

        private void authenticate(String path, Response response, Callback callback, String body) {
            JsonObject submitted = FakePrinter.json(body);
            boolean login = "/access/login".equals(path);
            boolean valid = login
                    ? authentication == Authentication.CREDENTIALS
                            && new JsonPrimitive("printer-user").equals(submitted.get("username"))
                            && new JsonPrimitive("printer-password").equals(submitted.get("password"))
                    : refreshAccepted && new JsonPrimitive("refresh-token").equals(submitted.get("refresh_token"));
            if (!valid) {
                send(response, callback, 401, "{}");
                return;
            }
            JsonObject tokens = new JsonObject();
            issuedGeneration = tokenGeneration.get();
            tokens.addProperty("token", "access-" + issuedGeneration);
            if (login) {
                tokens.addProperty("refresh_token", "refresh-token");
            }
            result(response, callback, tokens);
        }

        private static boolean consume(AtomicReference<@Nullable String> fault, String path) {
            String armed = fault.get();
            return path.equals(armed) && fault.compareAndSet(armed, null);
        }

        private static void result(Response response, Callback callback, JsonElement value) {
            JsonObject envelope = new JsonObject();
            envelope.add("result", value);
            send(response, callback, 200, envelope.toString());
        }

        private static void image(Response response, Callback callback) {
            response.setStatus(200);
            response.getHeaders().put(HttpHeader.CONTENT_TYPE, "image/png");
            response.write(true, ByteBuffer.wrap(PNG_FIXTURE), callback);
        }

        private static void send(Response response, Callback callback, int status, String body) {
            response.setStatus(status);
            response.getHeaders().put(HttpHeader.CONTENT_TYPE, "application/json");
            Content.Sink.write(response, true, body, callback);
        }
    }

    private boolean unauthorized(Request request) {
        return switch (authentication) {
            case TRUSTED -> false;
            case API_KEY -> !"printer-key".equals(request.getHeaders().get("X-Api-Key"));
            case JWT, CREDENTIALS -> issuedGeneration != tokenGeneration.get() || !("Bearer access-" + issuedGeneration)
                    .equals(request.getHeaders().get(HttpHeader.AUTHORIZATION));
        };
    }

    private void record(Request request, String path, String body) {
        requests.add(new RecordedRequest(path, request.getMethod(), request.getHeaders().get("X-Api-Key"),
                request.getHeaders().get(HttpHeader.AUTHORIZATION), body, request.getHttpURI().getQuery()));
    }

    @Override
    public void close() throws Exception {
        DelayedQuery command = commandDelay.getAndSet(null);
        if (command != null) {
            command.release().countDown();
        }
        DelayedQuery pending = delay.getAndSet(null);
        if (pending != null) {
            pending.release().countDown();
        }
        jetty.stop();
    }
}

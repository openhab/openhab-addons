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
package org.openhab.binding.threedprinter.internal.api;

import java.io.Serial;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.stream.Collectors;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.ContentResponse;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.HttpResponseException;
import org.eclipse.jetty.client.Request;
import org.eclipse.jetty.client.StringRequestContent;
import org.openhab.binding.threedprinter.internal.config.KlipperConfiguration.ConnectionConfiguration;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;

/**
 * Executes Moonraker HTTP requests using the shared openHAB HTTP client.
 *
 * @author Martin Grześlowski - Initial contribution
 */
@NonNullByDefault
public final class MoonrakerRestClient implements AutoCloseable {
    private final Object communicationLock = new Object();
    private final HttpClient client;
    private final ConnectionConfiguration connection;
    private final Set<Request> pending = new HashSet<>();
    private boolean closed;

    public MoonrakerRestClient(HttpClient client, ConnectionConfiguration connection) {
        this.client = client;
        this.connection = connection;
    }

    JsonElement request(String path, Map<String, String> query, @Nullable JsonObject body,
            Map<String, String> headers) {
        String encoded = query.entrySet().stream().map(entry -> encode(entry.getKey()) + "=" + encode(entry.getValue()))
                .collect(Collectors.joining("&", query.isEmpty() ? "" : "?", ""));
        ContentResponse response = exchange(connection.endpoint(path + encoded), body, headers);
        try {
            JsonElement envelope = JsonParser.parseString(response.getContentAsString());
            if (!envelope.isJsonObject() || !envelope.getAsJsonObject().has("result")) {
                throw new Failure(0, "Invalid Moonraker response");
            }
            return envelope.getAsJsonObject().get("result");
        } catch (JsonParseException e) {
            throw new Failure(0, "Invalid Moonraker JSON");
        }
    }

    byte[] bytes(String path, Map<String, String> headers) {
        return exchange(connection.endpoint(path), null, headers).getContent();
    }

    @Nullable
    URI cameraUrl(String snapshotUrl) {
        return connection.cameraUrl(snapshotUrl);
    }

    boolean isSnapmakerSnapshot(URI url) {
        return connection.endpoint("/server/files/camera/monitor.jpg").equals(url);
    }

    boolean isMoonrakerFile(URI url) {
        URI files = connection.endpoint("/server/files/");
        String path = url.getPath();
        int defaultPort = "https".equalsIgnoreCase(files.getScheme()) ? 443 : 80;
        int moonrakerPort = files.getPort() < 0 ? defaultPort : files.getPort();
        int snapshotPort = url.getPort() < 0 ? defaultPort : url.getPort();
        return files.getScheme().equalsIgnoreCase(url.getScheme()) && files.getHost().equalsIgnoreCase(url.getHost())
                && moonrakerPort == snapshotPort && url.getRawUserInfo() == null
                && url.getRawPath().startsWith(files.getRawPath()) && !path.contains("\\") && !path.contains("%")
                && !path.contains(";") && Arrays.stream(path.split("/")) //
                        .noneMatch(segment -> ".".equals(segment) || "..".equals(segment));
    }

    ContentResponse snapshot(URI url, Map<String, String> headers) {
        return exchange(url, null, headers);
    }

    private ContentResponse exchange(URI uri, @Nullable JsonObject body, Map<String, String> headers) {
        Request request = client.newRequest(uri).method(body == null ? "GET" : "POST").followRedirects(false)
                .timeout(connection.timeout().toMillis(), TimeUnit.MILLISECONDS);
        request.headers(fields -> headers.forEach(fields::put));
        if (body != null) {
            request.body(new StringRequestContent("application/json", body.toString()));
        }
        synchronized (communicationLock) {
            if (closed) {
                throw new Failure(0, "Moonraker connection closed");
            }
            pending.add(request);
        }
        try {
            ContentResponse response = request.send();
            int status = response.getStatus();
            if (status < 200 || status >= 300) {
                throw new Failure(status, "Moonraker HTTP " + status);
            }
            return response;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            request.abort(e);
            throw new Failure(0, "Moonraker request interrupted");
        } catch (ExecutionException e) {
            // Jetty represents a 401 without a challenge header as a failed HTTP exchange.
            if (e.getCause() instanceof HttpResponseException rejected) {
                int status = rejected.getResponse().getStatus();
                throw new Failure(status, "Moonraker HTTP " + status);
            }
            throw new Failure(0, "Moonraker request failed");
        } catch (TimeoutException e) {
            throw new Failure(0, "Moonraker request failed");
        } finally {
            synchronized (communicationLock) {
                pending.remove(request);
            }
        }
    }

    @Override
    public void close() {
        Set<Request> requests;
        synchronized (communicationLock) {
            closed = true;
            requests = Set.copyOf(pending);
        }
        requests.forEach(request -> request.abort(new IllegalStateException("Moonraker connection closed")));
    }

    static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }

    /**
     * A protocol or transport failure with an optional HTTP status.
     *
     * @author Martin Grześlowski - Initial contribution
     */
    public static final class Failure extends RuntimeException {
        @Serial
        private static final long serialVersionUID = 1L;
        private final int status;

        public Failure(int status, String message) {
            super(message);
            this.status = status;
        }

        public int status() {
            return status;
        }
    }
}

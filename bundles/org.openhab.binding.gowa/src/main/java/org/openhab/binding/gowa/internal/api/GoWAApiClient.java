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
package org.openhab.binding.gowa.internal.api;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Objects;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.ContentResponse;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.Request;
import org.eclipse.jetty.client.StringRequestContent;
import org.eclipse.jetty.http.HttpHeader;
import org.eclipse.jetty.http.HttpMethod;
import org.eclipse.jetty.http.HttpStatus;
import org.openhab.binding.gowa.internal.api.GoWAApiException.Kind;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.Gson;
import com.google.gson.JsonSyntaxException;
import com.google.gson.annotations.SerializedName;

/**
 * The {@link GoWAApiClient} calls the documented REST API of a GoWA gateway
 * (text message, device status).
 *
 * @author Hakan Tandogan - Initial contribution
 */
@NonNullByDefault
public class GoWAApiClient {

    private static final String DEVICE_HEADER = "X-Device-Id";
    private static final String JSON = "application/json";
    private static final int TIMEOUT_SECONDS = 15;

    private final Logger logger = LoggerFactory.getLogger(GoWAApiClient.class);
    private final Gson gson = new Gson();

    private final HttpClient httpClient;
    private final String baseUrl;
    private final String authorization;
    private final String deviceId;

    public GoWAApiClient(HttpClient httpClient, String baseUrl, String username, String password, String deviceId) {
        this.httpClient = httpClient;
        this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        this.authorization = "Basic "
                + Base64.getEncoder().encodeToString((username + ":" + password).getBytes(StandardCharsets.UTF_8));
        this.deviceId = deviceId;
    }

    /**
     * Sends a text message.
     *
     * @param recipient phone number with country code, or a full WhatsApp JID
     * @return the id of the sent message
     */
    public String sendMessage(String recipient, String text) throws GoWAApiException {
        SendResponse response = post("/send/message", new GoWADto.TextMessage(recipient, text));
        return messageId(response);
    }

    /**
     * Reads the connection state of the configured device.
     */
    public GoWADeviceStatus getDeviceStatus() throws GoWAApiException {
        String body = execute(newRequest("/devices/" + encode(deviceId) + "/status").method(HttpMethod.GET));
        DeviceStatusResponse response = parse(body, DeviceStatusResponse.class);
        DeviceStatusResponse.Results results = response.results;
        if (results == null) {
            throw new GoWAApiException(Kind.REQUEST, "Device status response has no results");
        }
        return new GoWADeviceStatus(results.isConnected, results.isLoggedIn);
    }

    private SendResponse post(String path, Object payload) throws GoWAApiException {
        Request request = newRequest(path).method(HttpMethod.POST)
                .body(new StringRequestContent(JSON, gson.toJson(payload), StandardCharsets.UTF_8));
        return parse(execute(request), SendResponse.class);
    }

    private String messageId(SendResponse response) throws GoWAApiException {
        SendResponse.Results results = response.results;
        String id = results == null ? null : results.messageId;
        if (id == null || id.isBlank()) {
            throw new GoWAApiException(Kind.REQUEST, "Send response has no message id");
        }
        return id;
    }

    private Request newRequest(String path) {
        return httpClient.newRequest(URI.create(baseUrl + path)).timeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .headers(h -> h.put(HttpHeader.AUTHORIZATION, authorization).put(DEVICE_HEADER, deviceId)
                        .put(HttpHeader.ACCEPT, JSON));
    }

    private String execute(Request request) throws GoWAApiException {
        try {
            ContentResponse response = request.send();
            int status = response.getStatus();
            logger.trace("{} {} -> HTTP {}", request.getMethod(), request.getPath(), status);
            if (HttpStatus.isSuccess(status)) {
                return response.getContentAsString();
            }
            if (status == HttpStatus.UNAUTHORIZED_401 || status == HttpStatus.FORBIDDEN_403) {
                throw new GoWAApiException(Kind.AUTHENTICATION, "Credentials rejected (HTTP " + status + ")");
            }
            if (status == HttpStatus.TOO_MANY_REQUESTS_429) {
                String retryAfter = response.getHeaders().get(HttpHeader.RETRY_AFTER);
                throw new GoWAApiException(Kind.RATE_LIMITED,
                        "Rate limited by the gateway" + (retryAfter == null ? "" : ", retry after " + retryAfter),
                        parseSeconds(retryAfter));
            }
            throw new GoWAApiException(Kind.REQUEST, "HTTP " + status + ": " + errorMessage(response));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new GoWAApiException(Kind.COMMUNICATION, "Interrupted", e);
        } catch (TimeoutException | ExecutionException e) {
            throw new GoWAApiException(Kind.COMMUNICATION, String.valueOf(e.getMessage()), e);
        }
    }

    private static long parseSeconds(@Nullable String retryAfter) {
        if (retryAfter == null) {
            return 0;
        }
        try {
            return Math.max(0, Long.parseLong(retryAfter.trim()));
        } catch (NumberFormatException e) {
            return 0; // an HTTP date or garbage: use the default pause
        }
    }

    private String errorMessage(ContentResponse response) {
        try {
            ErrorResponse error = gson.fromJson(response.getContentAsString(), ErrorResponse.class);
            String message = error == null ? null : error.message;
            if (message != null) {
                return message;
            }
        } catch (JsonSyntaxException e) {
            // not a JSON error body, fall through to the HTTP reason
        }
        return response.getReason();
    }

    private <T> T parse(String body, Class<T> type) throws GoWAApiException {
        try {
            @Nullable
            T value = gson.fromJson(body, type);
            if (value == null) {
                throw new GoWAApiException(Kind.REQUEST, "Empty response");
            }
            return Objects.requireNonNull(value);
        } catch (JsonSyntaxException e) {
            throw new GoWAApiException(Kind.REQUEST, "Unexpected response: " + e.getMessage(), e);
        }
    }

    private static String encode(String pathSegment) {
        return URLEncoder.encode(pathSegment, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private static class ErrorResponse {
        public @Nullable String message;
    }

    private static class SendResponse {
        public @Nullable Results results;

        private static class Results {
            @SerializedName("message_id")
            public @Nullable String messageId;
        }
    }

    private static class DeviceStatusResponse {
        public @Nullable Results results;

        private static class Results {
            @SerializedName("is_connected")
            public boolean isConnected;
            @SerializedName("is_logged_in")
            public boolean isLoggedIn;
        }
    }
}

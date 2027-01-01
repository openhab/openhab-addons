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

package org.openhab.binding.tedee.internal.api;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jetty.client.ContentResponse;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.Request;
import org.eclipse.jetty.client.StringRequestContent;
import org.eclipse.jetty.http.HttpMethod;
import org.eclipse.jetty.http.HttpStatus;
import org.openhab.binding.tedee.internal.TedeeBindingConstants;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * 
 * Provides access to the Tedee Bridge local API.
 *
 * @author Alex Goll - Initial contribution
 * @author Alexander Goll - PIN creation support
 */
@NonNullByDefault
public class TedeeApi implements TedeeClient {
    private static final int REQUEST_TIMEOUT_SECONDS = 10;
    // The bridge reads the PINs from the lock over Bluetooth, which takes about 45 seconds for 250 PINs.
    private static final int PIN_LIST_TIMEOUT_SECONDS = 60;
    private static final String LOCK_PATH = "/lock/";
    private static final String PIN_PATH = "/pin";
    private static final String LOCK_ERROR_CODE = "error-code";
    // Result codes of the lock from the Bridge API 1.19, starting with code 1.
    private static final List<String> LOCK_ERRORS = List.of("INVALID_PARAM", "ERROR", "BUSY", "NOT_FOUND",
            "NOT_CALIBRATED", "UNLOCK_ALREADY_CALLED_BY_AUTOUNLOCK", "NO_PERMISSION", "NOT_CONFIGURED", "DISMOUNTED",
            "UNLOCK_ALREADY_CALLED_BY_OTHER_OPERATION", "FLASH_MEMORY_FULL", "DATA_LIMIT_REACHED",
            "BATTERY_TOO_LOW_FOR_UPDATE");
    private static final int LOCK_ERROR_NOT_CONFIGURED = 8;

    private final HttpClient client;
    private final Gson gson = new Gson();
    private final String baseUrl;
    private final String apiToken;

    public TedeeApi(HttpClient client, String host, int port, String apiToken) {
        this.client = client;
        baseUrl = "http://" + host + ":" + port + "/v1.0";
        this.apiToken = apiToken;
    }

    public TedeeLock getLock(int id) throws TedeeApiException {
        ContentResponse response = executeGet("/lock/" + id);
        if (response.getStatus() != HttpStatus.OK_200) {
            throw error(response);
        }
        String content = response.getContentAsString();

        TedeeLock lock = gson.fromJson(content, TedeeLock.class);
        if (lock == null) {
            throw new TedeeApiException("Invalid Tedee lock response", HttpStatus.INTERNAL_SERVER_ERROR_500);
        }
        return lock;
    }

    public List<TedeeLock> getLocks() throws TedeeApiException {
        ContentResponse response = execute(newRequest("/lock", HttpMethod.GET));
        if (response.getStatus() != HttpStatus.OK_200) {
            throw error(response);
        }

        String content = response.getContentAsString();

        JsonElement root;
        try {
            root = JsonParser.parseString(content);
        } catch (RuntimeException e) {
            throw new TedeeApiException("Invalid Tedee lock list response", HttpStatus.INTERNAL_SERVER_ERROR_500, e);
        }

        List<TedeeLock> locks = new ArrayList<>();

        if (root.isJsonArray()) {
            for (JsonElement element : root.getAsJsonArray()) {
                TedeeLock lock = gson.fromJson(element, TedeeLock.class);
                if (lock != null) {
                    locks.add(lock);
                }
            }
        } else if (root.isJsonObject()) {
            JsonElement lockArray = root.getAsJsonObject().get("locks");

            if (lockArray != null && lockArray.isJsonArray()) {
                for (JsonElement element : lockArray.getAsJsonArray()) {
                    TedeeLock lock = gson.fromJson(element, TedeeLock.class);
                    if (lock != null) {
                        locks.add(lock);
                    }
                }
            } else {
                TedeeLock lock = gson.fromJson(root, TedeeLock.class);
                if (lock != null) {
                    locks.add(lock);
                }
            }
        } else {
            throw new TedeeApiException("Invalid Tedee lock list response", HttpStatus.INTERNAL_SERVER_ERROR_500);
        }

        return locks;
    }

    public int bridgeStatus() throws TedeeApiException {
        return execute(newRequest("/bridge", HttpMethod.GET)).getStatus();
    }

    public void lock(int id) throws TedeeApiException {
        post("/lock/" + id + "/lock");
    }

    public void unlock(int id) throws TedeeApiException {
        post("/lock/" + id + "/unlock");
    }

    public void unlockWithoutPull(int id) throws TedeeApiException {
        post("/lock/" + id + "/unlock?mode=3");
    }

    public void pull(int id) throws TedeeApiException {
        post("/lock/" + id + "/pull");
    }

    public void unlockOrPull(int id) throws TedeeApiException {
        post("/lock/" + id + "/unlock?mode=4");
    }

    @Override
    public void createPin(int id, JsonObject pin) throws TedeeApiException {
        JsonObject localPin = pin.deepCopy();
        // The bridge treats an omitted field as unbounded but its schema does not allow null values.
        localPin.entrySet().removeIf(entry -> entry.getValue().isJsonNull());
        if (localPin.has("weekDays") && !localPin.has("weekdays")) {
            localPin.add("weekdays", localPin.remove("weekDays"));
        }
        Request request = newRequest("/lock/" + id + "/pin", HttpMethod.POST);
        request.headers(headers -> headers.put("Content-Type", "application/json"));
        request.body(new StringRequestContent("application/json", localPin.toString(), StandardCharsets.UTF_8));
        ContentResponse response = execute(request);
        if (response.getStatus() < HttpStatus.OK_200 || response.getStatus() >= HttpStatus.MULTIPLE_CHOICES_300) {
            throw pinError(response);
        }
        TedeePin.requireId(parse(response));
    }

    @Override
    public List<TedeePin> getPins(int id) throws TedeeApiException {
        ContentResponse response = execute(newRequest(LOCK_PATH + id + PIN_PATH, HttpMethod.GET)
                .timeout(PIN_LIST_TIMEOUT_SECONDS, TimeUnit.SECONDS));
        if (response.getStatus() != HttpStatus.OK_200) {
            throw pinError(response);
        }
        return TedeePin.parseList(parse(response));
    }

    @Override
    public void deletePin(int id, int pinId) throws TedeeApiException {
        ContentResponse response = execute(newRequest(LOCK_PATH + id + PIN_PATH + "/" + pinId, HttpMethod.DELETE));
        if (!HttpStatus.isSuccess(response.getStatus())) {
            throw pinError(response);
        }
    }

    public String getCallbacks() throws TedeeApiException {
        ContentResponse response = execute(newRequest("/callback", HttpMethod.GET));
        if (response.getStatus() != HttpStatus.OK_200) {
            throw error(response);
        }
        return response.getContentAsString();
    }

    public String addCallback(String url, String webhookSecret) throws TedeeApiException {
        JsonObject callback = new JsonObject();
        callback.addProperty("url", url);
        callback.addProperty("method", "POST");

        JsonObject header = new JsonObject();
        header.addProperty(TedeeBindingConstants.WEBHOOK_SECRET_HEADER, webhookSecret);
        JsonArray headers = new JsonArray();
        headers.add(header);
        callback.add("headers", headers);

        Request request = newRequest("/callback", HttpMethod.POST)
                .body(new StringRequestContent("application/json", callback.toString(), StandardCharsets.UTF_8));

        ContentResponse response = execute(request);

        if (response.getStatus() < HttpStatus.OK_200 || response.getStatus() >= HttpStatus.MULTIPLE_CHOICES_300) {
            throw error(response);
        }

        return response.getContentAsString();
    }

    public void updateCallback(String callbackId, String url, String webhookSecret) throws TedeeApiException {
        JsonObject callback = new JsonObject();
        callback.addProperty("url", url);
        callback.addProperty("method", "POST");

        JsonObject header = new JsonObject();
        header.addProperty(TedeeBindingConstants.WEBHOOK_SECRET_HEADER, webhookSecret);
        JsonArray headers = new JsonArray();
        headers.add(header);
        callback.add("headers", headers);

        Request request = newRequest("/callback/" + callbackId, HttpMethod.PUT)
                .body(new StringRequestContent("application/json", callback.toString(), StandardCharsets.UTF_8));

        ContentResponse response = execute(request);

        if (response.getStatus() < HttpStatus.OK_200 || response.getStatus() >= HttpStatus.MULTIPLE_CHOICES_300) {
            throw error(response);
        }
    }

    public void deleteCallback(String callbackId) throws TedeeApiException {
        Request request = newRequest("/callback/" + callbackId, HttpMethod.DELETE);
        ContentResponse response = execute(request);

        if (response.getStatus() < HttpStatus.OK_200 || response.getStatus() >= HttpStatus.MULTIPLE_CHOICES_300) {
            throw error(response);
        }
    }

    private void post(String path) throws TedeeApiException {
        Request request = newRequest(path, HttpMethod.POST);
        request.headers(h -> h.put("Content-Length", "0"));
        ContentResponse response = execute(request);
        if (response.getStatus() != HttpStatus.NO_CONTENT_204) {
            throw error(response);
        }
    }

    private Request newRequest(String path, HttpMethod method) {
        return client.newRequest(baseUrl + path).method(method).timeout(REQUEST_TIMEOUT_SECONDS, TimeUnit.SECONDS);
    }

    private ContentResponse executeGet(String path) throws TedeeApiException {
        try {
            return execute(newRequest(path, HttpMethod.GET));
        } catch (TedeeApiException firstFailure) {
            // A Tedee Bridge can close an otherwise valid keep-alive connection without an HTTP response.
            // Retrying this idempotent GET once gives Jetty an opportunity to establish a fresh connection.
            if (firstFailure.getStatus() != HttpStatus.INTERNAL_SERVER_ERROR_500) {
                throw firstFailure;
            }
            return execute(newRequest(path, HttpMethod.GET));
        }
    }

    private ContentResponse execute(Request request) throws TedeeApiException {
        String token = encryptedToken();
        request.headers(h -> {
            h.put("api_token", token);
            h.put("Accept", "application/json");
        });
        try {
            return request.send();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new TedeeApiException("Interrupted", HttpStatus.REQUEST_TIMEOUT_408, e);
        } catch (ExecutionException | TimeoutException e) {
            throw new TedeeApiException("HTTP failed: " + e.getMessage(), HttpStatus.INTERNAL_SERVER_ERROR_500, e);
        }
    }

    private String encryptedToken() throws TedeeApiException {
        long timestamp = System.currentTimeMillis();
        try {
            String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest((apiToken + timestamp).getBytes(StandardCharsets.UTF_8)));
            return hash + timestamp;
        } catch (Exception e) {
            throw new TedeeApiException("SHA-256 unavailable", HttpStatus.INTERNAL_SERVER_ERROR_500, e);
        }
    }

    private static JsonElement parse(ContentResponse response) throws TedeeApiException {
        try {
            return JsonParser.parseString(response.getContentAsString());
        } catch (RuntimeException e) {
            throw new TedeeApiException("Invalid Tedee JSON response", HttpStatus.INTERNAL_SERVER_ERROR_500, e);
        }
    }

    private TedeeApiException pinError(ContentResponse response) {
        TedeeApiException error = error(response);
        return response.getStatus() == HttpStatus.NOT_ACCEPTABLE_406
                && lockErrorCode(response) == LOCK_ERROR_NOT_CONFIGURED
                        ? new TedeeApiException(error.getMessage() + TedeePin.KEYPAD_HINT, error.getStatus())
                        : error;
    }

    private TedeeApiException error(ContentResponse response) {
        String message = "Tedee HTTP " + response.getStatus() + " " + response.getReason();
        if (response.getStatus() == HttpStatus.NOT_ACCEPTABLE_406) {
            message += ": " + lockError(lockErrorCode(response));
        }
        return new TedeeApiException(message, response.getStatus());
    }

    /**
     * Describes why the lock refused a request that the bridge passed on to it.
     */
    private static String lockError(int code) {
        if (code == 0) {
            return "the lock gave no reason";
        }
        String name = code > 0 && code <= LOCK_ERRORS.size() ? LOCK_ERRORS.get(code - 1) : "unknown error";
        return "the lock reported " + name + " (code " + code + ")";
    }

    /**
     * Reads the result code of the lock from an error response.
     *
     * @return the result code, or 0 if the response has none
     */
    private static int lockErrorCode(ContentResponse response) {
        try {
            JsonElement code = parse(response).getAsJsonObject().get(LOCK_ERROR_CODE);
            return code == null ? 0 : code.getAsInt();
        } catch (TedeeApiException | RuntimeException e) {
            // The HTTP status alone already identifies the failure.
            return 0;
        }
    }
}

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
package org.openhab.binding.teslafi.internal;

import java.util.Locale;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jetty.client.ContentResponse;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.http.HttpHeader;
import org.eclipse.jetty.http.HttpMethod;
import org.eclipse.jetty.http.HttpStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;

/**
 * Reads the last known state of the car from the TeslaFi feed. Only the {@code lastGood} data call is used. It is
 * served from TeslaFi's own data and does not wake the car.
 *
 * @author Hakan Tandogan - Initial contribution
 */
@NonNullByDefault
public class TeslaFiApiClient {

    static final String FEED_URL = "https://www.teslafi.com/feed.php";
    static final String COMMAND = "lastGood";
    private static final int TIMEOUT_SECONDS = 20;

    private final Logger logger = LoggerFactory.getLogger(TeslaFiApiClient.class);
    private final HttpClient httpClient;

    public TeslaFiApiClient(HttpClient httpClient) {
        this.httpClient = httpClient;
    }

    /**
     * Fetches the last good data of the car.
     *
     * @param token the API token; it is sent in a header and never logged
     * @return the flat JSON object of the answer
     * @throws TeslaFiAuthenticationException if TeslaFi rejects the token
     * @throws TeslaFiVehicleAsleepException if TeslaFi says the car is asleep or unavailable
     * @throws TeslaFiCommunicationException on network errors and unusable answers
     */
    public JsonObject fetchLastGood(String token)
            throws TeslaFiAuthenticationException, TeslaFiVehicleAsleepException, TeslaFiCommunicationException {
        try {
            ContentResponse response = httpClient.newRequest(FEED_URL).method(HttpMethod.GET).param("command", COMMAND)
                    .headers(h -> h.add(HttpHeader.AUTHORIZATION, "Bearer " + token))
                    .timeout(TIMEOUT_SECONDS, TimeUnit.SECONDS).send();
            int status = response.getStatus();
            logger.trace("TeslaFi answered HTTP {}", status);
            if (status == HttpStatus.UNAUTHORIZED_401 || status == HttpStatus.FORBIDDEN_403) {
                throw new TeslaFiAuthenticationException("TeslaFi rejected the token (HTTP " + status + ")");
            }
            if (!HttpStatus.isSuccess(status)) {
                throw new TeslaFiCommunicationException("TeslaFi answered HTTP " + status);
            }
            return parseAnswer(response.getContentAsString());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new TeslaFiCommunicationException("Interrupted while reading from TeslaFi", e);
        } catch (TimeoutException | ExecutionException e) {
            throw new TeslaFiCommunicationException("Cannot reach TeslaFi: " + e.getClass().getSimpleName(), e);
        }
    }

    /**
     * Interprets the body of an answer.
     */
    static JsonObject parseAnswer(String body)
            throws TeslaFiAuthenticationException, TeslaFiVehicleAsleepException, TeslaFiCommunicationException {
        String text = body.trim();
        if (text.isEmpty()) {
            throw new TeslaFiCommunicationException("TeslaFi sent an empty answer");
        }
        JsonElement element;
        try {
            element = JsonParser.parseString(text);
        } catch (JsonParseException e) {
            // TeslaFi sends some states as plain text, which is not JSON. The wording is the only signal there is.
            if (text.toLowerCase(Locale.ROOT).contains("asleep")) {
                throw new TeslaFiVehicleAsleepException(text);
            }
            throw new TeslaFiCommunicationException("TeslaFi sent an answer that is not JSON", e);
        }
        if (!element.isJsonObject()) {
            throw new TeslaFiCommunicationException("TeslaFi sent JSON that is not an object");
        }
        JsonObject data = element.getAsJsonObject();
        if (data.has("error") && !data.get("error").isJsonNull()) {
            throw new TeslaFiCommunicationException("TeslaFi reported an error: " + data.get("error").getAsString());
        }
        if (data.has("response") && data.get("response").isJsonObject()) {
            JsonElement result = data.getAsJsonObject("response").get("result");
            if (result != null && result.isJsonPrimitive() && "unauthorized".equals(result.getAsString())) {
                throw new TeslaFiAuthenticationException("TeslaFi reported the token as unauthorized");
            }
        }
        if (!data.has("carState")) {
            throw new TeslaFiCommunicationException("TeslaFi answer has no carState");
        }
        return data;
    }
}

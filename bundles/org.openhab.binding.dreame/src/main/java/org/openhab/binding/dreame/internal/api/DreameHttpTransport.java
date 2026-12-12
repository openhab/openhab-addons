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
package org.openhab.binding.dreame.internal.api;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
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
import org.openhab.binding.dreame.internal.util.DreameDiagnostics;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonPrimitive;

/**
 * Performs authenticated HTTP requests against the selected regional cloud API.
 *
 * @author Ronny Grun - Initial contribution
 */
@NonNullByDefault
final class DreameHttpTransport {
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(15);
    private static final int MAX_FILE_CHARACTERS = 4 * 1024 * 1024;

    private final Logger logger = LoggerFactory.getLogger(DreameHttpTransport.class);
    private final HttpClient httpClient;
    private final DreameAuthenticationService authentication;
    private final Gson gson = new Gson();

    DreameHttpTransport(HttpClient httpClient, DreameAuthenticationService authentication) {
        this.httpClient = httpClient;
        this.authentication = authentication;
    }

    JsonObject post(String path, @Nullable String body, boolean authenticated) throws DreameCloudException {
        long started = System.nanoTime();
        String service = authentication.cloudService().label();
        logger.trace("{} POST {} authenticated={} body={}", service, path, authenticated,
                DreameDiagnostics.sanitize(body));
        Request request = httpClient.newRequest(apiUrl() + path).method(HttpMethod.POST)
                .timeout(REQUEST_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS).headers(h -> {
                    h.put(HttpHeader.ACCEPT, "*/*");
                    h.put(HttpHeader.ACCEPT_LANGUAGE, "en-US;q=0.8");
                    h.put(HttpHeader.ACCEPT_ENCODING, "gzip, deflate");
                    h.put(HttpHeader.USER_AGENT, authentication.cloudService().userAgent());
                    h.put(HttpHeader.AUTHORIZATION, authentication.cloudService().authorization());
                    h.put("Tenant-Id", authentication.tenantId());
                });
        if (authenticated) {
            request.headers(h -> {
                h.put(HttpHeader.CONTENT_TYPE, "application/json");
                h.put("Dreame-Auth", authentication.accessToken());
            });
        } else {
            request.headers(h -> h.put(HttpHeader.CONTENT_TYPE, "application/x-www-form-urlencoded"));
        }
        if (body != null) {
            request.body(new StringRequestContent(body, StandardCharsets.UTF_8));
        }

        try {
            ContentResponse response = request.send();
            long elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
            logger.debug("{} POST {} returned HTTP {} in {} ms", service, path, response.getStatus(), elapsed);
            if (path.endsWith("/iotuserbind/device/listV2")) {
                logger.trace("{} device-list response received (content omitted)", service);
            } else if (path.endsWith("/iotuserdata/getDeviceData")) {
                logger.trace("{} map response for {} contains {} characters", service, path,
                        response.getContentAsString().length());
            } else if (path.endsWith("/iotfile/getDownloadUrl")) {
                logger.trace("{} map download URL response received (content omitted)", service);
            } else if (path.endsWith("/device/sendCommand")) {
                logger.trace("{} command response received (content omitted)", service);
            } else {
                logger.trace("{} response for {}: {}", service, path,
                        DreameDiagnostics.sanitize(response.getContentAsString()));
            }
            if (path.endsWith("/oauth/token")
                    && isCredentialsRejected(response.getStatus(), response.getContentAsString())) {
                throw new DreameCloudException.CredentialsRejected();
            }
            if (!HttpStatus.isSuccess(response.getStatus())) {
                throw new DreameCloudException(service + " returned HTTP " + response.getStatus());
            }
            JsonElement json = gson.fromJson(response.getContentAsString(), JsonElement.class);
            if (!(json instanceof JsonObject object)) {
                throw new DreameCloudException(service + " returned an invalid response");
            }
            return object;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new DreameCloudException(service + " request was interrupted", e);
        } catch (ExecutionException | TimeoutException | JsonParseException e) {
            throw new DreameCloudException(service + " request failed", e);
        }
    }

    private boolean isCredentialsRejected(int status, String body) {
        if (status != HttpStatus.BAD_REQUEST_400 && status != HttpStatus.UNAUTHORIZED_401) {
            return false;
        }
        try {
            return gson.fromJson(body, JsonElement.class) instanceof JsonObject object
                    && object.get("error") instanceof JsonPrimitive code && code.isString()
                    && (status == HttpStatus.BAD_REQUEST_400 && "invalid_user".equals(code.getAsString())
                            || status == HttpStatus.UNAUTHORIZED_401
                                    && "limit_attempts_unauthorized".equals(code.getAsString()));
        } catch (JsonParseException e) {
            return false;
        }
    }

    String getFile(String url) throws DreameCloudException {
        String service = authentication.cloudService().label();
        Request request = httpClient.newRequest(url).method(HttpMethod.GET)
                .timeout(REQUEST_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS).headers(h -> {
                    h.put(HttpHeader.ACCEPT, "*/*");
                    h.put(HttpHeader.USER_AGENT, authentication.cloudService().userAgent());
                });
        try {
            ContentResponse response = request.send();
            if (!HttpStatus.isSuccess(response.getStatus())) {
                throw new DreameCloudException(service + " map download returned HTTP " + response.getStatus());
            }
            String content = response.getContentAsString();
            if (content.isBlank() || content.length() > MAX_FILE_CHARACTERS) {
                throw new DreameCloudException(service + " returned invalid map file data");
            }
            logger.debug("{} map file download returned {} characters", service, content.length());
            return content;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new DreameCloudException(service + " map download was interrupted", e);
        } catch (ExecutionException | TimeoutException e) {
            throw new DreameCloudException(service + " map download failed", e);
        }
    }

    private String apiUrl() {
        return authentication.cloudService().apiUrl(authentication.country());
    }
}

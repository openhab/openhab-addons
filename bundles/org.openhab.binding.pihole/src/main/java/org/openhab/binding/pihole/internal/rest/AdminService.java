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
package org.openhab.binding.pihole.internal.rest;

import java.net.ConnectException;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;

import javax.net.ssl.SSLHandshakeException;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.ContentResponse;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.Request;
import org.eclipse.jetty.http.HttpStatus;
import org.openhab.binding.pihole.internal.PiHoleException;
import org.openhab.binding.pihole.internal.rest.model.DnsStatistics;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;

/**
 * @author Martin Grzeslowski - Initial contribution
 * @author Gaël L'hopital - Changed from 'interface' to abstract class
 */
@NonNullByDefault
public abstract class AdminService {
    protected static final long TIMEOUT_SECONDS = 10L;

    private final Logger logger = LoggerFactory.getLogger(AdminService.class);
    protected final HttpClient client;
    protected final Gson gson;

    public AdminService(HttpClient client, Gson gson) {
        this.client = client;
        this.gson = gson;
    }

    /**
     * Retrieves a summary of DNS statistics.
     *
     * @return An optional containing the DNS statistics.
     * @throws PiHoleException In case of error
     */
    public abstract Optional<DnsStatistics> summary() throws PiHoleException;

    /**
     * Disables blocking for a specified duration.
     *
     * @param seconds The duration in seconds for which blocking should be disabled.
     * @throws PiHoleException In case of error
     */
    public abstract void disableBlocking(long seconds) throws PiHoleException;

    /**
     * Enables blocking.
     *
     * @throws PiHoleException In case of error
     */
    public abstract void enableBlocking() throws PiHoleException;

    protected ContentResponse send(Request request) throws PiHoleException {
        String server = server(request.getURI());
        ContentResponse response;
        try {
            response = request.send();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new PiHoleException("Interrupted while sending request to Pi-hole", e);
        } catch (TimeoutException e) {
            throw new PiHoleException(e, 0, "handler.comm.timeout", server);
        } catch (ExecutionException e) {
            throw switch (e.getCause()) {
                case SSLHandshakeException cause ->
                    new PiHoleException(cause, 0, "handler.comm.untrustedCertificate", server);
                case ConnectException cause -> new PiHoleException(cause, 0, "handler.comm.refused", server);
                case UnknownHostException cause -> new PiHoleException(cause, 0, "handler.comm.unknownHost", server);
                case TimeoutException cause -> new PiHoleException(cause, 0, "handler.comm.timeout", server);
                case null, default ->
                    new PiHoleException(e, 0, "handler.comm.failed", server, String.valueOf(e.getCause()));
            };
        }

        int status = response.getStatus();
        if (HttpStatus.isSuccess(status)) {
            return response;
        }
        String content = response.getContentAsString();
        logger.debug("Pi-hole at {} answered HTTP {}: {}", server, status, content);
        @Nullable
        String piHoleMessage = isJson(response) ? piHoleMessage(content) : null;
        if (piHoleMessage == null) {
            throw new PiHoleException(null, status, "handler.comm.notPihole", server);
        }
        if (status == HttpStatus.UNAUTHORIZED_401 || status == HttpStatus.FORBIDDEN_403) {
            throw new PiHoleException(null, status, "handler.comm.unauthorized", server, piHoleMessage);
        }
        throw new PiHoleException(null, status, "handler.comm.piholeError", server, String.valueOf(status),
                piHoleMessage);
    }

    /**
     * Parses Pi-hole's answer; an answer that is not JSON means another web server answered.
     */
    protected <T> @Nullable T parse(ContentResponse response, Class<T> clazz) throws PiHoleException {
        String content = response.getContentAsString();
        try {
            return gson.fromJson(content, clazz);
        } catch (JsonParseException e) {
            logger.debug("Answer is not Pi-hole JSON: {}", content);
            throw new PiHoleException(e, response.getStatus(), "handler.comm.notPihole",
                    server(response.getRequest().getURI()));
        }
    }

    /**
     * @return scheme and authority only: a v5 request URI carries the token in its query
     */
    protected static String server(URI uri) {
        return uri.getScheme() + "://" + uri.getRawAuthority();
    }

    private static boolean isJson(ContentResponse response) {
        String mediaType = response.getMediaType();
        return mediaType != null && mediaType.endsWith("json");
    }

    /**
     * @return the message in Pi-hole's {"error":{"message":...}} or {"session":{"message":...}} answer, or null
     */
    private static @Nullable String piHoleMessage(String content) {
        try {
            if (JsonParser.parseString(content) instanceof JsonObject root) {
                for (String member : new String[] { "error", "session" }) {
                    if (root.get(member) instanceof JsonObject inner
                            && inner.get("message") instanceof JsonElement message && message.isJsonPrimitive()) {
                        return message.getAsString();
                    }
                }
            }
        } catch (JsonParseException e) {
            // the Content-Type promised JSON but the body is not: treat it as not coming from Pi-hole
        }
        return null;
    }
}

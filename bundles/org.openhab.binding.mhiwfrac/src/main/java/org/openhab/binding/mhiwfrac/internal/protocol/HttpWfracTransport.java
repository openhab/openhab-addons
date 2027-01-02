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
package org.openhab.binding.mhiwfrac.internal.protocol;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.locks.ReentrantLock;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.CompletableResponseListener;
import org.eclipse.jetty.client.ContentResponse;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.Request;
import org.eclipse.jetty.client.StringRequestContent;
import org.eclipse.jetty.http.HttpHeader;
import org.eclipse.jetty.http.HttpMethod;
import org.eclipse.jetty.util.ssl.SslContextFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;

/**
 * HTTPS (fallback HTTP) transport: POST {@code <proto>://<ip>:<port>/beaver/command/<cmd>}. The protocol that
 * answered is kept until a request fails; the next request then tries both again.
 *
 * The module uses a self-signed certificate on a bare IP address, so the {@link HttpClient} given to this
 * transport must be the binding's own client created with {@link #sslContextFactory()}, never openHAB's common
 * client. Requests are serialised and spaced by at least 1 s, as the module handles one request at a time.
 * Calls block for that time: the handler makes them on virtual threads, never on openHAB's shared threads. The
 * lock is a {@link ReentrantLock}, as blocking inside {@code synchronized} would pin the carrier thread.
 *
 * @author Thomas May - Initial contribution
 */
@NonNullByDefault
public class HttpWfracTransport implements WfracTransport {
    private static final long MIN_SPACING_MS = 1000;
    private static final int MAX_RESPONSE_BYTES = 256 * 1024;

    private final Logger logger = LoggerFactory.getLogger(HttpWfracTransport.class);
    private final HttpClient httpClient;
    private final String host;
    private final int port;
    private final ReentrantLock lock = new ReentrantLock();
    private volatile @Nullable String protocol; // learned: "https" or "http"
    private long nextRequestAt;

    public HttpWfracTransport(HttpClient httpClient, String host, int port) {
        this.httpClient = httpClient;
        this.host = host;
        this.port = port;
    }

    /**
     * SSL settings for the binding's {@link HttpClient}: accepts the module's self-signed certificate and does
     * not check the host name (the module is addressed by IP).
     */
    public static SslContextFactory.Client sslContextFactory() {
        SslContextFactory.Client factory = new SslContextFactory.Client(true);
        factory.setEndpointIdentificationAlgorithm(null);
        return factory;
    }

    /** The protocol that answered last ("https" or "http"), or null when both are tried next. */
    @Nullable
    String protocol() {
        return protocol;
    }

    @Override
    public JsonObject post(String command, JsonObject body, int timeoutMs) throws IOException {
        lock.lock();
        try {
            long wait = nextRequestAt - System.currentTimeMillis();
            if (wait > 0) {
                try {
                    Thread.sleep(wait); // on a virtual thread: releases the carrier thread meanwhile
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new InterruptedIOException("interrupted while waiting for the module");
                }
            }
            try {
                return postOnce(command, body, timeoutMs);
            } finally {
                nextRequestAt = Math.max(nextRequestAt, System.currentTimeMillis() + MIN_SPACING_MS);
            }
        } finally {
            lock.unlock();
        }
    }

    private JsonObject postOnce(String command, JsonObject body, int timeoutMs) throws IOException {
        String learned = protocol;
        String[] order = learned != null ? new String[] { learned } : new String[] { "https", "http" };
        IOException last = null;
        for (String proto : order) {
            String url = proto + "://" + host + ":" + port + "/beaver/command/" + command;
            try {
                JsonObject result = request(url, body, timeoutMs);
                protocol = proto;
                return result;
            } catch (InterruptedIOException e) {
                throw e; // binding stopping: no further attempt
            } catch (IOException | RuntimeException e) {
                logger.debug("{} {} failed: {}", proto.toUpperCase(Locale.ROOT), command, e.getMessage());
                last = e instanceof IOException io ? io : new IOException(e.getMessage(), e);
            }
        }
        // the next request tries both again, e.g. after a firmware update changed the protocol
        protocol = null;
        throw last != null ? last : new IOException("no protocol tried");
    }

    private JsonObject request(String url, JsonObject body, int timeoutMs) throws IOException {
        logger.trace("POST {} body={}", url, body);
        Request request = httpClient.newRequest(url).method(HttpMethod.POST).followRedirects(false)
                .timeout(timeoutMs, TimeUnit.MILLISECONDS)
                .headers(headers -> headers.put(HttpHeader.CONNECTION, "close"))
                .body(new StringRequestContent("application/json", body.toString(), StandardCharsets.UTF_8));
        ContentResponse response;
        try {
            response = new CompletableResponseListener(request, MAX_RESPONSE_BYTES).send().get(timeoutMs + 1000L,
                    TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            request.abort(e);
            Thread.currentThread().interrupt();
            throw new InterruptedIOException("interrupted while waiting for the module");
        } catch (TimeoutException e) {
            request.abort(e);
            throw new IOException("timeout after " + timeoutMs + " ms");
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause == null) {
                cause = e;
            }
            throw new IOException(cause.getClass().getSimpleName() + ": " + cause.getMessage(), cause);
        }
        int status = response.getStatus();
        if (status < 200 || status >= 300) {
            throw new IOException("HTTP " + status);
        }
        String text = response.getContentAsString();
        logger.trace("Response from {}: {}", url, text.length() > 500 ? text.substring(0, 500) : text);
        try {
            return JsonParser.parseString(text).getAsJsonObject();
        } catch (JsonParseException | IllegalStateException e) {
            throw new IOException("invalid JSON response: " + e.getMessage(), e);
        }
    }
}

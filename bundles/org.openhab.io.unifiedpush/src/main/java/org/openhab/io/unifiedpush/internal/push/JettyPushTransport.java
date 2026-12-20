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
package org.openhab.io.unifiedpush.internal.push;

import java.net.URI;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jetty.client.BytesRequestContent;
import org.eclipse.jetty.client.CompletableResponseListener;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.Request;
import org.eclipse.jetty.http.HttpHeader;
import org.eclipse.jetty.http.HttpMethod;

/**
 * {@link PushTransport} using openHAB's shared Jetty {@link HttpClient} (P-8).
 *
 * @author Dominik Heidinger - Initial contribution
 */
@NonNullByDefault
public class JettyPushTransport implements PushTransport {

    private static final long TIMEOUT_SECONDS = 30;
    /** Push services answer with small bodies; a larger buffer only guards against failing on verbose errors. */
    private static final int MAX_RESPONSE_LENGTH = 64 * 1024;

    private final HttpClient httpClient;

    public JettyPushTransport(HttpClient httpClient) {
        this.httpClient = httpClient;
    }

    @Override
    public CompletableFuture<Response> post(URI endpoint, Map<String, String> headers, byte[] body) {
        Request request = httpClient.newRequest(endpoint).method(HttpMethod.POST).followRedirects(false)
                .timeout(TIMEOUT_SECONDS, TimeUnit.SECONDS).headers(fields -> headers.forEach(fields::put))
                .body(new BytesRequestContent("application/octet-stream", body));
        return new CompletableResponseListener(request, MAX_RESPONSE_LENGTH).send().thenApply(
                response -> new Response(response.getStatus(), response.getHeaders().get(HttpHeader.RETRY_AFTER)));
    }
}

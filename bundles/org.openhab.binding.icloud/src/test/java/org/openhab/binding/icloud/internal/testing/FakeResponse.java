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
package org.openhab.binding.icloud.internal.testing;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

import javax.net.ssl.SSLSession;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

/**
 * A scripted answer of {@link ScriptedTransport}.
 *
 * @author Simon Spielmann - Initial contribution
 */
@NonNullByDefault
@SuppressWarnings("null")
public class FakeResponse {

    final int status;
    final String body;
    final List<String[]> headers = new ArrayList<>();
    final @Nullable IOException failure;

    private FakeResponse(int status, String body, @Nullable IOException failure) {
        this.status = status;
        this.body = body;
        this.failure = failure;
    }

    public static FakeResponse of(int status, String body) {
        return new FakeResponse(status, body, null);
    }

    public static FakeResponse of(int status) {
        return of(status, "");
    }

    /** An answer that makes the request fail with an I/O error. */
    public static FakeResponse failure(IOException failure) {
        return new FakeResponse(0, "", failure);
    }

    public FakeResponse header(String name, String value) {
        headers.add(new String[] { name, value });
        return this;
    }

    HttpResponse<String> toHttpResponse(HttpRequest request) {
        Map<String, List<String>> map = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (String[] header : headers) {
            map.computeIfAbsent(header[0], k -> new ArrayList<>()).add(header[1]);
        }
        HttpHeaders httpHeaders = HttpHeaders.of(map, (a, b) -> true);
        return new Stub(status, body, request, httpHeaders);
    }

    @NonNullByDefault({})
    private static final class Stub implements HttpResponse<String> {
        private final int status;
        private final String body;
        private final HttpRequest request;
        private final HttpHeaders headers;

        Stub(int status, String body, HttpRequest request, HttpHeaders headers) {
            this.status = status;
            this.body = body;
            this.request = request;
            this.headers = headers;
        }

        @Override
        public int statusCode() {
            return status;
        }

        @Override
        public HttpRequest request() {
            return request;
        }

        @Override
        public Optional<HttpResponse<String>> previousResponse() {
            return Optional.empty();
        }

        @Override
        public HttpHeaders headers() {
            return headers;
        }

        @Override
        public String body() {
            return body;
        }

        @Override
        public Optional<SSLSession> sslSession() {
            return Optional.empty();
        }

        @Override
        public URI uri() {
            return request.uri();
        }

        @Override
        public HttpClient.Version version() {
            return HttpClient.Version.HTTP_1_1;
        }
    }
}

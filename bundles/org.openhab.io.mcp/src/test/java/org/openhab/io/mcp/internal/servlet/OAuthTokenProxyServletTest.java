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
package org.openhab.io.mcp.internal.servlet;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.openhab.io.mcp.internal.McpTestHelper.*;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.ContentResponse;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.Request;
import org.eclipse.jetty.http.HttpMethod;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Tests for {@link OAuthTokenProxyServlet}.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
@ExtendWith(MockitoExtension.class)
@Timeout(value = 30, unit = TimeUnit.SECONDS)
class OAuthTokenProxyServletTest {

    private static final String FORM = "grant_type=authorization_code&code=abc&code_verifier=xyz";
    private static final String FORM_TYPE = "application/x-www-form-urlencoded";

    @Mock
    @Nullable
    HttpClient httpClient;

    @Test
    void forwardsTheForm() throws Exception {
        HttpClient client = Objects.requireNonNull(httpClient);
        Request upstreamRequest = mock(Request.class);
        ContentResponse upstreamResponse = mock(ContentResponse.class);
        when(client.newRequest(URI.create("http://localhost:8080/rest/auth/token"))).thenReturn(upstreamRequest);
        when(upstreamRequest.method(any(HttpMethod.class))).thenReturn(upstreamRequest);
        when(upstreamRequest.timeout(anyLong(), any(TimeUnit.class))).thenReturn(upstreamRequest);
        when(upstreamRequest.body(any())).thenReturn(upstreamRequest);
        when(upstreamRequest.send()).thenReturn(upstreamResponse);
        when(upstreamResponse.getStatus()).thenReturn(200);
        HttpServletResponse response = mock(HttpServletResponse.class);

        servlet().doPost(request(new ByteArrayInputStream(FORM.getBytes(StandardCharsets.UTF_8))), response);

        ArgumentCaptor<Request.Content> content = ArgumentCaptor.forClass(Request.Content.class);
        verify(upstreamRequest).body(content.capture());
        assertEquals(FORM_TYPE, content.getValue().getContentType());
        assertEquals(FORM.length(), content.getValue().getLength());
        verify(response).setStatus(200);
    }

    @Test
    void refusesBodyDeclaredTooLarge() throws Exception {
        HttpServletRequest request = request(new ByteArrayInputStream(new byte[0]));
        when(request.getContentLengthLong()).thenReturn(1_000_000L);
        HttpServletResponse response = mock(HttpServletResponse.class);

        servlet().doPost(request, response);

        verify(response).sendError(eq(HttpServletResponse.SC_REQUEST_ENTITY_TOO_LARGE), anyString());
        verify(request, never()).getInputStream();
        verifyNoInteractions(Objects.requireNonNull(httpClient));
    }

    @Test
    void refusesChunkedBodyOverTheLimitWithoutReadingItAll() throws Exception {
        HttpServletResponse response = mock(HttpServletResponse.class);

        servlet().doPost(request(endlessInput()), response);

        verify(response).sendError(eq(HttpServletResponse.SC_REQUEST_ENTITY_TOO_LARGE), anyString());
        verifyNoInteractions(Objects.requireNonNull(httpClient));
    }

    @Test
    void refusesMoreThanFourRequestsAtOnce() throws Exception {
        CountDownLatch waiting = new CountDownLatch(4);
        CountDownLatch release = new CountDownLatch(1);
        when(Objects.requireNonNull(httpClient).newRequest(any(URI.class))).thenAnswer(inv -> {
            waiting.countDown();
            release.await();
            throw new IllegalStateException("no upstream");
        });
        OAuthTokenProxyServlet servlet = servlet();
        ExecutorService executor = Executors.newFixedThreadPool(4);
        try {
            List<Future<?>> running = new ArrayList<>();
            for (int i = 0; i < 4; i++) {
                HttpServletRequest request = formRequest();
                HttpServletResponse response = mock(HttpServletResponse.class);
                running.add(executor.submit(() -> {
                    servlet.doPost(request, response);
                    return null;
                }));
            }
            assertTrue(waiting.await(10, TimeUnit.SECONDS));

            HttpServletResponse fifth = mock(HttpServletResponse.class);
            servlet.doPost(formRequest(), fifth);
            verify(fifth).sendError(eq(HttpServletResponse.SC_SERVICE_UNAVAILABLE), anyString());

            release.countDown();
            for (Future<?> future : running) {
                future.get(10, TimeUnit.SECONDS);
            }
            HttpServletResponse later = mock(HttpServletResponse.class);
            servlet.doPost(formRequest(), later);
            verify(later).sendError(eq(HttpServletResponse.SC_BAD_GATEWAY), anyString());
        } finally {
            release.countDown();
            executor.shutdownNow();
        }
    }

    private static HttpServletRequest formRequest() throws Exception {
        return request(new ByteArrayInputStream(FORM.getBytes(StandardCharsets.UTF_8)));
    }

    private OAuthTokenProxyServlet servlet() {
        return new OAuthTokenProxyServlet(Objects.requireNonNull(httpClient), "http://localhost:8080");
    }

    /** A request without Content-Length, as with chunked transfer encoding. */
    private static HttpServletRequest request(InputStream body) throws Exception {
        HttpServletRequest request = mock(HttpServletRequest.class);
        lenient().when(request.getContentType()).thenReturn(FORM_TYPE);
        lenient().when(request.getContentLengthLong()).thenReturn(-1L);
        lenient().when(request.getRequestURI()).thenReturn(OAuthTokenProxyServlet.PATH);
        lenient().when(request.getInputStream()).thenReturn(servletInput(body));
        return request;
    }
}

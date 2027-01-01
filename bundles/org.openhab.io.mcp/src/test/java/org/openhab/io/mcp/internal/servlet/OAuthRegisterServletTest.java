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
import static org.mockito.Mockito.*;
import static org.openhab.io.mcp.internal.McpTestHelper.*;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Tests for {@link OAuthRegisterServlet}.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
@Timeout(value = 30, unit = TimeUnit.SECONDS)
class OAuthRegisterServletTest {

    private final OAuthRegisterServlet servlet = new OAuthRegisterServlet();
    private final ObjectMapper mapper = new ObjectMapper();
    private final StringWriter out = new StringWriter();

    @ParameterizedTest
    @ValueSource(strings = { "https://claude.ai/api/mcp/auth_callback", "http://localhost:3334/oauth/callback",
            "http://LocalHost:3334/oauth/callback", "http://127.0.0.1:8080/callback", "http://[::1]:9000/callback",
            "http://[0:0:0:0:0:0:0:1]:9000/callback" })
    void registersHttpsAndLoopbackRedirects(String redirectUri) throws Exception {
        HttpServletResponse response = response();

        servlet.doPost(request(registration(redirectUri)), response);

        verify(response).setStatus(HttpServletResponse.SC_CREATED);
        assertEquals(redirectUri, body().path("client_id").asText());
    }

    @ParameterizedTest
    @ValueSource(strings = { "http://example.com/callback", "http://192.168.1.20/callback",
            "http://localhost.example.com/callback", "http://127.0.0.1.example.com/callback",
            "http://localhost@evil.com/", "https://user@claude.ai/callback", "https://claude.ai/callback#fragment",
            "cursor://anysphere/callback", "https:no-host", "https://bad host/callback" })
    void refusesOtherRedirects(String redirectUri) throws Exception {
        HttpServletResponse response = response();

        servlet.doPost(request(registration(redirectUri)), response);

        verify(response).setStatus(HttpServletResponse.SC_BAD_REQUEST);
        assertEquals("invalid_redirect_uri", body().path("error").asText());
    }

    @Test
    void refusesOverlongRedirect() throws Exception {
        HttpServletResponse response = response();

        servlet.doPost(request(registration("https://claude.ai/" + "a".repeat(2100))), response);

        verify(response).setStatus(HttpServletResponse.SC_BAD_REQUEST);
        assertEquals("invalid_redirect_uri", body().path("error").asText());
    }

    @Test
    void refusesBodyDeclaredTooLarge() throws Exception {
        HttpServletRequest request = request(registration("https://claude.ai/callback"));
        when(request.getContentLengthLong()).thenReturn(1_000_000L);
        HttpServletResponse response = response();

        servlet.doPost(request, response);

        verify(response).setStatus(HttpServletResponse.SC_REQUEST_ENTITY_TOO_LARGE);
        verify(request, never()).getInputStream();
    }

    @Test
    void refusesChunkedBodyOverTheLimitWithoutReadingItAll() throws Exception {
        HttpServletRequest request = request(endlessInput());
        HttpServletResponse response = response();

        servlet.doPost(request, response);

        verify(response).setStatus(HttpServletResponse.SC_REQUEST_ENTITY_TOO_LARGE);
    }

    private static String registration(String redirectUri) {
        return """
                {"client_name":"test","redirect_uris":["%s"]}""".formatted(redirectUri);
    }

    private static HttpServletRequest request(String body) throws Exception {
        return request(new ByteArrayInputStream(body.getBytes(StandardCharsets.UTF_8)));
    }

    /** A request without Content-Length, as with chunked transfer encoding. */
    private static HttpServletRequest request(InputStream body) throws Exception {
        HttpServletRequest request = mock(HttpServletRequest.class);
        lenient().when(request.getContentType()).thenReturn("application/json");
        lenient().when(request.getContentLengthLong()).thenReturn(-1L);
        lenient().when(request.getRequestURI()).thenReturn(OAuthRegisterServlet.PATH);
        lenient().when(request.getInputStream()).thenReturn(servletInput(body));
        return request;
    }

    private HttpServletResponse response() throws Exception {
        HttpServletResponse response = mock(HttpServletResponse.class);
        when(response.getWriter()).thenReturn(new PrintWriter(out));
        return response;
    }

    private JsonNode body() throws Exception {
        return mapper.readTree(out.toString());
    }
}

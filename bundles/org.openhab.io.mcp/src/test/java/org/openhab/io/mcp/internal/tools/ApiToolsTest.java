/*
 * Copyright (c) 2010-2027 Contributors to the openHAB project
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
package org.openhab.io.mcp.internal.tools;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.openhab.io.mcp.internal.McpTestHelper.*;

import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.ContentResponse;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.Request;
import org.eclipse.jetty.http.HttpFields;
import org.eclipse.jetty.http.HttpMethod;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.openhab.io.mcp.internal.McpTestHelper;

import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.server.McpSyncServerExchange;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

/**
 * Tests for {@link ApiTools} request {@code Content-Type} selection.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
@ExtendWith(MockitoExtension.class)
class ApiToolsTest {

    private static final String BASE_URL = "http://localhost:8080";

    private static final String SPEC = """
            {
              "paths": {
                "/rules/{ruleUID}/enable": { "post": { "requestBody": { "content": { "text/plain": {} } } } },
                "/items/{itemname}":       { "put":  { "requestBody": { "content": { "application/json": {} } } } },
                "/items/{itemname}/x":     { "post": { "requestBody": { "content": {
                                              "application/json": {}, "text/plain": {} } } } }
              }
            }
            """;

    @Mock
    @Nullable
    HttpClient httpClient;

    @Mock
    @Nullable
    Request request;

    @Mock
    @Nullable
    ContentResponse response;

    @Mock
    @Nullable
    McpSyncServerExchange exchange;

    private final McpJsonMapper jsonMapper = McpTestHelper.newJsonMapper();

    @BeforeEach
    void setUp() throws Exception {
        Request r = requireNonNull(request);
        lenient().when(r.method(any(HttpMethod.class))).thenReturn(r);
        lenient().when(r.headers(any())).thenReturn(r);
        lenient().when(r.accept(anyString())).thenReturn(r);
        lenient().when(r.body(any())).thenReturn(r);
        lenient().when(r.send()).thenReturn(requireNonNull(response));
        lenient().when(httpClient.newRequest(any(URI.class))).thenReturn(r);
        lenient().when(exchange.sessionId()).thenReturn("session-1");
        lenient().when(requireNonNull(exchange).transportContext()).thenReturn(tokenContext("test-token"));
    }

    private ApiTools tools() {
        return new ApiTools(requireNonNull(httpClient), BASE_URL, jsonMapper);
    }

    private void stubSpecAvailable() {
        ContentResponse resp = requireNonNull(response);
        lenient().when(resp.getStatus()).thenReturn(200);
        lenient().when(resp.getContentAsString()).thenReturn(SPEC);
    }

    private void stubSpecUnavailable() {
        ContentResponse resp = requireNonNull(response);
        lenient().when(resp.getStatus()).thenReturn(500);
        lenient().when(resp.getContentAsString()).thenReturn("");
    }

    private String capturedContentType() {
        ArgumentCaptor<Request.Content> captor = ArgumentCaptor.forClass(Request.Content.class);
        verify(requireNonNull(request)).body(captor.capture());
        return requireNonNull(captor.getValue().getContentType());
    }

    private CallToolResult callApi(Map<String, Object> args) {
        return tools().handleCallApi(requireNonNull(exchange), createRequest(args));
    }

    private static <T> T requireNonNull(@Nullable T value) {
        assertNotNull(value);
        return value;
    }

    @Test
    void textPlainEndpointSendsTextPlain() {
        stubSpecAvailable();
        CallToolResult result = callApi(Map.of("method", "POST", "path", "/rules/{ruleUID}/enable", "pathParams",
                Map.of("ruleUID", "myRule"), "body", "true"));
        assertSuccess(result);
        assertEquals("text/plain", capturedContentType());
    }

    @Test
    void textPlainEndpointMatchedWhenPathParamsAreInlined() {
        stubSpecAvailable();
        // No pathParams: value inlined in the path, so the spec template is matched structurally.
        CallToolResult result = callApi(Map.of("method", "POST", "path", "/rules/myRule/enable", "body", "false"));
        assertSuccess(result);
        assertEquals("text/plain", capturedContentType());
    }

    @Test
    void jsonEndpointSendsJson() {
        stubSpecAvailable();
        CallToolResult result = callApi(Map.of("method", "PUT", "path", "/items/{itemname}", "pathParams",
                Map.of("itemname", "Light"), "body", Map.of("type", "Switch")));
        assertSuccess(result);
        assertEquals("application/json", capturedContentType());
    }

    @Test
    void endpointAcceptingBothPrefersTextForStringBody() {
        stubSpecAvailable();
        CallToolResult result = callApi(Map.of("method", "POST", "path", "/items/{itemname}/x", "pathParams",
                Map.of("itemname", "Light"), "body", "ON"));
        assertSuccess(result);
        assertEquals("text/plain", capturedContentType());
    }

    @Test
    void endpointAcceptingBothPrefersJsonForStructuredBody() {
        stubSpecAvailable();
        CallToolResult result = callApi(Map.of("method", "POST", "path", "/items/{itemname}/x", "pathParams",
                Map.of("itemname", "Light"), "body", Map.of("a", 1)));
        assertSuccess(result);
        assertEquals("application/json", capturedContentType());
    }

    @Test
    void explicitContentTypeOverrideWins() {
        stubSpecAvailable();
        CallToolResult result = callApi(Map.of("method", "POST", "path", "/rules/{ruleUID}/enable", "pathParams",
                Map.of("ruleUID", "myRule"), "body", "true", "contentType", "application/xml"));
        assertSuccess(result);
        assertEquals("application/xml", capturedContentType());
    }

    @Test
    void fallbackUsesTextPlainForStringBodyWhenSpecUnavailable() {
        stubSpecUnavailable();
        CallToolResult result = callApi(Map.of("method", "POST", "path", "/some/unknown/path", "body", "raw"));
        assertSuccess(result);
        assertEquals("text/plain", capturedContentType());
    }

    @Test
    void fallbackUsesJsonForStructuredBodyWhenSpecUnavailable() {
        stubSpecUnavailable();
        CallToolResult result = callApi(Map.of("method", "POST", "path", "/some/unknown/path", "body", Map.of("a", 1)));
        assertSuccess(result);
        assertEquals("application/json", capturedContentType());
    }

    @Test
    void textPlainEndpointSendsTextPlainForBooleanBody() {
        stubSpecAvailable();
        CallToolResult result = callApi(Map.of("method", "POST", "path", "/rules/{ruleUID}/enable", "pathParams",
                Map.of("ruleUID", "myRule"), "body", true));
        assertSuccess(result);
        assertEquals("text/plain", capturedContentType());
    }

    @Test
    void fallbackUsesTextPlainForScalarBodyWhenSpecUnavailable() {
        stubSpecUnavailable();
        CallToolResult result = callApi(Map.of("method", "POST", "path", "/some/unknown/path", "body", true));
        assertSuccess(result);
        assertEquals("text/plain", capturedContentType());
    }

    @Test
    void callApiForwardsTheTokenOfEachRequest() {
        stubSpecUnavailable();
        ApiTools t = tools();
        McpSyncServerExchange ex = requireNonNull(exchange);

        when(ex.transportContext()).thenReturn(tokenContext("token-a"));
        assertSuccess(t.handleCallApi(ex, createRequest(Map.of("method", "GET", "path", "/items"))));
        when(ex.transportContext()).thenReturn(tokenContext("token-b"));
        assertSuccess(t.handleCallApi(ex, createRequest(Map.of("method", "GET", "path", "/items"))));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Consumer<HttpFields.Mutable>> captor = ArgumentCaptor.forClass(Consumer.class);
        verify(requireNonNull(request), times(2)).headers(captor.capture());
        List<String> sent = captor.getAllValues().stream().map(c -> {
            HttpFields.Mutable headers = HttpFields.build();
            c.accept(headers);
            return headers.get("Authorization");
        }).toList();
        assertEquals(List.of("Bearer token-a", "Bearer token-b"), sent);
    }

    @Test
    void callApiWithoutTokenOnTheRequestIsRefused() {
        when(requireNonNull(exchange).transportContext()).thenReturn(McpTransportContext.EMPTY);

        CallToolResult result = callApi(Map.of("method", "GET", "path", "/items"));

        assertErrorContains(result, "bearer token");
        verifyNoInteractions(requireNonNull(httpClient));
    }

    @Test
    void toolAnnotationsDescribeSideEffects() {
        ApiTools t = tools();
        McpTestHelper.assertReadOnlyTool(t.getListApiEndpointsTool());
        McpTestHelper.assertReadOnlyTool(t.getDescribeApiEndpointTool());
        McpTestHelper.assertWriteTool(t.getCallApiTool(), true, false);
    }
}

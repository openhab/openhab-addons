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
package org.openhab.binding.chatgpt.internal.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.ContentResponse;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.Request;
import org.eclipse.jetty.http.HttpMethod;
import org.eclipse.jetty.http.HttpStatus;
import org.eclipse.jetty.io.Content;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.openhab.binding.chatgpt.internal.api.dto.ChatResponse;

import com.sun.net.httpserver.HttpServer;

/**
 * Unit tests for {@link ChatGPTApiClient}.
 *
 * @author Florian Hotze - Initial contribution
 */
@NonNullByDefault
public class ChatGPTApiClientTest {

    private static final String UNRECOGNIZED_REASONING_EFFORT_RESPONSE = """
            {
              "error" : {
                "message" : "Unrecognized request argument supplied: reasoning_effort",
                "type" : "invalid_request_error",
                "param" : null,
                "code" : null
              }
            }
            """;

    private static final String REASONING_EFFORT_ONLY_SUPPORTED_BY_RESPONSE = """
            {"error":{"type":"invalid_request_error","code":"400","message":"reasoning_effort is only supported by the 'pcc' model or a --model-provider model."}}
            """;

    private static final String REASONING_EFFORT_REJECTED_RESPONSE = """
            {"error":{"code":400,"message":"The provider rejected the request. Its error mentions `reasoning_effort`, so check that setting first.","type":"invalid_request_error","param":"reasoning_effort"}}
            """;

    private static final String REASONING_EFFORT_UNSUPPORTED_VALUE_RESPONSE = """
            {"error":{"message":"Unsupported value: 'reasoning_effort' does not support 'none' with this model.","type":"invalid_request_error","param":"reasoning_effort","code":"unsupported_value"}}
            """;

    private static final String SUCCESS_RESPONSE = """
            {
              "id": "chatcmpl-123",
              "object": "chat.completion",
              "created": 1677652288,
              "model": "gpt-4o-mini",
              "choices": [{
                "index": 0,
                "message": {
                  "role": "assistant",
                  "content": "Hello! How can I help you today?"
                },
                "finish_reason": "stop"
              }],
              "usage": {
                "prompt_tokens": 9,
                "completion_tokens": 12,
                "total_tokens": 21
              }
            }
            """;

    private HttpClient httpClient = mock(HttpClient.class);
    private Request request = mock(Request.class);
    private ContentResponse response400 = mock(ContentResponse.class);
    private ContentResponse response200 = mock(ContentResponse.class);

    private @NonNullByDefault({}) ChatGPTApiClient client;

    @BeforeEach
    public void setUp() {
        httpClient = mock(HttpClient.class);
        request = mock(Request.class);
        response400 = mock(ContentResponse.class);
        response200 = mock(ContentResponse.class);

        when(httpClient.newRequest(anyString())).thenReturn(request);
        when(request.method(any(HttpMethod.class))).thenReturn(request);
        when(request.timeout(anyLong(), any(TimeUnit.class))).thenReturn(request);
        when(request.headers(any())).thenReturn(request);
        when(request.body(any())).thenReturn(request);

        when(response400.getStatus()).thenReturn(HttpStatus.BAD_REQUEST_400);
        when(response400.getContentAsString()).thenReturn(UNRECOGNIZED_REASONING_EFFORT_RESPONSE);

        when(response200.getStatus()).thenReturn(HttpStatus.OK_200);
        when(response200.getContentAsString()).thenReturn(SUCCESS_RESPONSE);

        client = new ChatGPTApiClient(httpClient, "test-api-key", "https://api.openai.com/v1");
    }

    @Test
    public void testRetryWithoutReasoningEffortOn400BadRequest() throws Exception {
        when(request.send()).thenReturn(response400, response200);

        ChatResponse response = client.sendPrompt("gpt-4o-mini", "Hello", null, null, null, null, "medium", 10);

        assertNotNull(response);
        assertEquals(1, response.getChoices().size());
        assertEquals("Hello! How can I help you today?",
                response.getChoices().getFirst().getChatMessage().getContent());

        ArgumentCaptor<Request.Content> contentCaptor = ArgumentCaptor.forClass(Request.Content.class);
        verify(request, times(2)).body(contentCaptor.capture());

        List<Request.Content> capturedProviders = contentCaptor.getAllValues();
        assertEquals(2, capturedProviders.size());

        String firstPayload = extractPayload(capturedProviders.get(0));
        String secondPayload = extractPayload(capturedProviders.get(1));

        assertTrue(firstPayload.contains("\"reasoning_effort\":\"medium\""));
        assertFalse(secondPayload.contains("reasoning_effort"));
    }

    @Test
    public void testCachedModelDoesNotIncludeReasoningEffortOnSubsequentRequest() throws Exception {
        when(request.send()).thenReturn(response400, response200);

        // First call triggers 400 error and retries, populating modelsNotSupportingReasoningEffort cache
        client.sendPrompt("gpt-4o-mini", "Hello", null, null, null, null, "medium", 10);

        // Second call with same model should not include reasoning_effort from the start
        Request secondRequest = mock(Request.class);
        when(httpClient.newRequest(anyString())).thenReturn(secondRequest);
        when(secondRequest.method(any(HttpMethod.class))).thenReturn(secondRequest);
        when(secondRequest.timeout(anyLong(), any(TimeUnit.class))).thenReturn(secondRequest);
        when(secondRequest.headers(any())).thenReturn(secondRequest);
        when(secondRequest.body(any())).thenReturn(secondRequest);
        when(secondRequest.send()).thenReturn(response200);

        ChatResponse response = client.sendPrompt("gpt-4o-mini", "Hello again", null, null, null, null, "medium", 10);

        assertNotNull(response);
        verify(secondRequest, times(1)).send();

        ArgumentCaptor<Request.Content> contentCaptor = ArgumentCaptor.forClass(Request.Content.class);
        verify(secondRequest, times(1)).body(contentCaptor.capture());

        String payload = extractPayload(contentCaptor.getValue());
        assertFalse(payload.contains("reasoning_effort"));
    }

    @Test
    public void testRetryWithoutReasoningEffortIfOnlySupportedByOtherModels() throws Exception {
        when(response400.getContentAsString()).thenReturn(REASONING_EFFORT_ONLY_SUPPORTED_BY_RESPONSE);
        when(request.send()).thenReturn(response400, response200);

        ChatResponse response = client.sendPrompt("system", "Hello", null, null, null, null, "none", 10);

        assertEquals("Hello! How can I help you today?",
                response.getChoices().getFirst().getChatMessage().getContent());

        // The model is cached, so the next request must succeed without another retry
        client.sendPrompt("system", "Hello again", null, null, null, null, "none", 10);

        ArgumentCaptor<Request.Content> contentCaptor = ArgumentCaptor.forClass(Request.Content.class);
        verify(request, times(3)).body(contentCaptor.capture());

        List<Request.Content> capturedProviders = contentCaptor.getAllValues();
        assertTrue(extractPayload(capturedProviders.get(0)).contains("\"reasoning_effort\":\"none\""));
        assertFalse(extractPayload(capturedProviders.get(1)).contains("reasoning_effort"));
        assertFalse(extractPayload(capturedProviders.get(2)).contains("reasoning_effort"));
    }

    @Test
    public void testRetryWithoutReasoningEffortIfNoneIsRejected() throws Exception {
        when(response400.getContentAsString()).thenReturn(REASONING_EFFORT_REJECTED_RESPONSE);
        when(request.send()).thenReturn(response400, response200);

        client.sendPrompt("gpt-4o-mini", "Hello", null, null, null, null, "none", 10);

        // Only "none" is cached as rejected, other values must still be sent
        client.sendPrompt("gpt-4o-mini", "Hello", null, null, null, null, "none", 10);
        client.sendPrompt("gpt-4o-mini", "Hello", null, null, null, null, "high", 10);

        ArgumentCaptor<Request.Content> contentCaptor = ArgumentCaptor.forClass(Request.Content.class);
        verify(request, times(4)).body(contentCaptor.capture());

        List<Request.Content> capturedProviders = contentCaptor.getAllValues();
        assertTrue(extractPayload(capturedProviders.get(0)).contains("\"reasoning_effort\":\"none\""));
        assertFalse(extractPayload(capturedProviders.get(1)).contains("reasoning_effort"));
        assertFalse(extractPayload(capturedProviders.get(2)).contains("reasoning_effort"));
        assertTrue(extractPayload(capturedProviders.get(3)).contains("\"reasoning_effort\":\"high\""));
    }

    @Test
    public void testNoRetryIfOtherReasoningEffortIsRejected() throws Exception {
        when(response400.getContentAsString()).thenReturn(REASONING_EFFORT_REJECTED_RESPONSE);
        when(request.send()).thenReturn(response400);

        assertThrows(ChatGPTApiException.class,
                () -> client.sendPrompt("gpt-4o-mini", "Hello", null, null, null, null, "medium", 10));

        verify(request, times(1)).send();
    }

    @Test
    public void testNoRetryIfNoneIsUnsupportedValue() throws Exception {
        when(response400.getContentAsString()).thenReturn(REASONING_EFFORT_UNSUPPORTED_VALUE_RESPONSE);
        when(request.send()).thenReturn(response400);

        assertThrows(ChatGPTApiException.class,
                () -> client.sendPrompt("o3", "Hello", null, null, null, null, "none", 10));

        verify(request, times(1)).send();
    }

    @Test
    public void testStreamingIsExplicitlyDisabledOnRequestAndRetry() throws Exception {
        when(request.send()).thenReturn(response400, response200);

        client.sendPrompt("gpt-4o-mini", "Hello", null, null, null, null, "medium", 10);

        ArgumentCaptor<Request.Content> contentCaptor = ArgumentCaptor.forClass(Request.Content.class);
        verify(request, times(2)).body(contentCaptor.capture());

        for (Request.Content content : contentCaptor.getAllValues()) {
            assertTrue(extractPayload(content).contains("\"stream\":false"));
        }
    }

    @Test
    public void testNoRetryForOther400BadRequest() throws Exception {
        ContentResponse other400Response = mock(ContentResponse.class);
        when(other400Response.getStatus()).thenReturn(HttpStatus.BAD_REQUEST_400);
        when(other400Response.getContentAsString()).thenReturn("""
                {
                  "error": {
                    "message": "Invalid model specified",
                    "type": "invalid_request_error"
                  }
                }
                """);

        when(request.send()).thenReturn(other400Response);

        ChatGPTApiException e = assertThrows(ChatGPTApiException.class, () -> {
            client.sendPrompt("invalid-model", "Hello", null, null, null, null, "medium", 10);
        });

        assertTrue(String.valueOf(e.getMessage()).endsWith(": Invalid model specified"));
        verify(request, times(1)).send();
    }

    @Test
    public void testFetchModelsSupportsResponsesLargerThanDefaultBuffer() throws Exception {
        String description = "x".repeat(3 * 1024 * 1024);
        byte[] body = """
                {"data": [{"id": "model-a", "description": "%s"}, {"id": "model-b"}]}
                """.formatted(description).getBytes(StandardCharsets.UTF_8);

        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/v1/models", exchange -> {
            exchange.sendResponseHeaders(HttpStatus.OK_200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        HttpClient realHttpClient = new HttpClient();
        try {
            realHttpClient.start();
            String baseUrl = "http://%s:%d/v1".formatted(server.getAddress().getAddress().getHostAddress(),
                    server.getAddress().getPort());

            assertEquals(List.of("model-a", "model-b"),
                    new ChatGPTApiClient(realHttpClient, "test-api-key", baseUrl).fetchModels(10));
        } finally {
            realHttpClient.stop();
            server.stop(0);
        }
    }

    @Test
    public void testFetchModelsAbortsRequestWhenInterrupted() throws Exception {
        CountDownLatch received = new CountDownLatch(1);
        AtomicReference<@Nullable Request> sent = new AtomicReference<>();

        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        // never responds, so the client is still waiting when it gets interrupted
        server.createContext("/v1/models", exchange -> received.countDown());
        server.start();
        HttpClient realHttpClient = new HttpClient();
        try {
            realHttpClient.start();
            realHttpClient.getRequestListeners().addQueuedListener(sent::set);
            String baseUrl = "http://%s:%d/v1".formatted(server.getAddress().getAddress().getHostAddress(),
                    server.getAddress().getPort());
            ChatGPTApiClient realClient = new ChatGPTApiClient(realHttpClient, "test-api-key", baseUrl);

            AtomicBoolean interruptFlag = new AtomicBoolean();
            Thread caller = new Thread(() -> {
                assertThrows(ChatGPTApiException.class, () -> realClient.fetchModels(30));
                interruptFlag.set(Thread.currentThread().isInterrupted());
            });
            caller.start();
            assertTrue(received.await(10, TimeUnit.SECONDS));
            caller.interrupt();
            caller.join(10_000);

            assertTrue(interruptFlag.get());
            Request request = sent.get();
            assertNotNull(request);
            assertInstanceOf(InterruptedException.class, request.getAbortCause());
        } finally {
            realHttpClient.stop();
            server.stop(0);
        }
    }

    @Test
    public void testErrorWithoutJsonMessageStillReportsHttpStatus() throws Exception {
        ContentResponse errorResponse = mock(ContentResponse.class);
        when(errorResponse.getStatus()).thenReturn(HttpStatus.BAD_GATEWAY_502);
        when(errorResponse.getReason()).thenReturn("Bad Gateway");
        when(errorResponse.getContentAsString()).thenReturn("<html>Bad Gateway</html>", "", "{\"error\":\"failed\"}");
        when(request.send()).thenReturn(errorResponse);

        for (int i = 0; i < 3; i++) {
            ChatGPTApiException e = assertThrows(ChatGPTApiException.class, () -> {
                client.sendPrompt("gpt-4o-mini", "Hello", null, null, null, null, "medium", 10);
            });
            assertEquals("ChatGPT API request failed with HTTP 502 Bad Gateway", e.getMessage());
        }
    }

    private String extractPayload(Request.Content content) throws IOException {
        // Jetty 12 request bodies are a Content.Source instead of an Iterable of buffers
        return Content.Source.asString(content, StandardCharsets.UTF_8);
    }
}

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
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.io.ByteArrayInputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.openhab.io.mcp.internal.McpTestHelper;
import org.openhab.io.mcp.internal.auth.McpAuthenticator;
import org.openhab.io.mcp.internal.auth.McpUser;
import org.openhab.io.mcp.internal.tools.McpToolUtils;
import org.openhab.io.mcp.internal.util.SubscriptionManager;
import org.slf4j.LoggerFactory;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.json.schema.jackson2.DefaultJsonSchemaValidator;
import io.modelcontextprotocol.server.McpServer;
import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.server.McpSyncServer;
import io.modelcontextprotocol.spec.HttpHeaders;
import io.modelcontextprotocol.spec.McpSchema;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import jakarta.servlet.AsyncContext;
import jakarta.servlet.AsyncListener;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Tests for {@link JavaxStreamableServerTransportProvider}.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
@ExtendWith(MockitoExtension.class)
@Timeout(value = 30, unit = TimeUnit.SECONDS)
class JavaxStreamableServerTransportProviderTest {

    private static final String ADMIN_AUTH = "Bearer admin-token";
    /** Another token of the same user, after the admin role was taken away. */
    private static final String DEMOTED_AUTH = "Bearer demoted-token";
    private static final String OTHER_USER_AUTH = "Bearer bob-token";
    private static final Map<String, McpUser> USERS = Map.of(ADMIN_AUTH, new McpUser("alice", true), DEMOTED_AUTH,
            new McpUser("alice", false), OTHER_USER_AUTH, new McpUser("bob", false));

    private final McpJsonMapper jsonMapper = McpTestHelper.newJsonMapper();
    private final ObjectMapper mapper = new ObjectMapper();
    private final AtomicLong clock = new AtomicLong(System.nanoTime());
    /** Runs once, after a request found its session and before it marks the session as used. */
    private final AtomicReference<Runnable> beforeUse = new AtomicReference<>(() -> {
    });
    private final SubscriptionManager subscriptions = new SubscriptionManager();

    @Mock
    @Nullable
    McpAuthenticator authenticator;

    private @Nullable McpSyncServer server;
    private @Nullable JavaxStreamableServerTransportProvider transport;

    @BeforeEach
    void setUp() throws Exception {
        McpAuthenticator auth = Objects.requireNonNull(authenticator);
        lenient().when(auth.authenticate(any()))
                .thenAnswer(inv -> USERS.get(((HttpServletRequest) inv.getArgument(0)).getHeader("Authorization")));
        JavaxStreamableServerTransportProvider t = new JavaxStreamableServerTransportProvider(jsonMapper, auth, null,
                () -> {
                    beforeUse.getAndSet(() -> {
                    }).run();
                    return clock.get();
                });
        t.setSubscriptionManager(subscriptions);
        transport = t;

        SyncToolSpecification whoami = new SyncToolSpecification(tool("whoami"), (exchange, req) -> {
            McpUser user = McpUser.of(exchange);
            return text(user == null ? "none" : user.name() + ":" + user.admin());
        });
        SyncToolSpecification token = new SyncToolSpecification(tool("token"),
                (exchange, req) -> text(Objects.requireNonNullElse(McpUser.token(exchange), "none")));
        // A request that adds a watch while the idle task closes its session.
        SyncToolSpecification watchWhileClosing = new SyncToolSpecification(tool("watch_while_closing"),
                (exchange, req) -> {
                    t.closeIdleSessions(clock.get() + TimeUnit.HOURS.toNanos(25));
                    subscriptions.watch(exchange.sessionId(), List.of("Light"));
                    return text("watching");
                });
        SyncToolSpecification adminTool = new SyncToolSpecification(tool("admin_tool"),
                (exchange, req) -> text("admin ran"));
        server = McpServer.sync(t).jsonMapper(jsonMapper).jsonSchemaValidator(new DefaultJsonSchemaValidator())
                .serverInfo("test", "0").capabilities(McpSchema.ServerCapabilities.builder().tools(true).build())
                .tools(McpToolUtils.adminByDefault(List.of(whoami, token, watchWhileClosing, adminTool),
                        Set.of("whoami", "token", "watch_while_closing")))
                .build();
    }

    @AfterEach
    void tearDown() {
        McpSyncServer s = server;
        if (s != null) {
            s.closeGracefully();
        }
    }

    @Test
    void eachToolCallSeesTheUserOfItsOwnRequest() throws Exception {
        String sessionId = initialize(ADMIN_AUTH);

        assertEquals("alice:true", callTool(ADMIN_AUTH, sessionId, "whoami"));
        assertEquals("alice:false", callTool(DEMOTED_AUTH, sessionId, "whoami"));
        assertEquals("alice:true", callTool(ADMIN_AUTH, sessionId, "whoami"));
    }

    @Test
    void adminToolFollowsTheRequestTokenNotTheSession() throws Exception {
        String sessionId = initialize(ADMIN_AUTH);

        assertTrue(callTool(DEMOTED_AUTH, sessionId, "admin_tool").contains("administrator"));
        assertEquals("admin ran", callTool(ADMIN_AUTH, sessionId, "admin_tool"));
    }

    @Test
    void eachToolCallSeesTheTokenOfItsOwnRequest() throws Exception {
        String sessionId = initialize(ADMIN_AUTH);

        assertEquals("admin-token", callTool(ADMIN_AUTH, sessionId, "token"));
        assertEquals("demoted-token", callTool(DEMOTED_AUTH, sessionId, "token"));
    }

    @Test
    void anotherUserCannotUseTheSession() throws Exception {
        String sessionId = initialize(ADMIN_AUTH);
        JavaxStreamableServerTransportProvider t = Objects.requireNonNull(transport);

        HttpServletResponse post = response(new StringWriter());
        t.doPost(request(OTHER_USER_AUTH, sessionId, toolCall("whoami")), post);
        verify(post).setStatus(HttpServletResponse.SC_NOT_FOUND);

        HttpServletResponse get = response(new StringWriter());
        t.doGet(request(OTHER_USER_AUTH, sessionId, ""), get);
        verify(get).sendError(HttpServletResponse.SC_NOT_FOUND);

        HttpServletResponse delete = response(new StringWriter());
        t.doDelete(request(OTHER_USER_AUTH, sessionId, ""), delete);
        verify(delete).sendError(HttpServletResponse.SC_NOT_FOUND);

        assertEquals("alice:true", callTool(ADMIN_AUTH, sessionId, "whoami"));
    }

    @Test
    void logsCarryNoTokensOrBodies() throws Exception {
        assumeTrue(LoggerFactory.getILoggerFactory() instanceof LoggerContext, "needs logback");
        Logger logger = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
        Level previousLevel = logger.getLevel();
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        logger.setLevel(Level.TRACE);
        try {
            String sessionId = initialize(ADMIN_AUTH);
            // The tool returns the token, so it is in the response body as well as the header.
            assertEquals("admin-token", callTool(ADMIN_AUTH, sessionId, "token", "{\"note\":\"body-secret\"}"));
            Objects.requireNonNull(transport).doPost(
                    request(ADMIN_AUTH, sessionId, "{\"jsonrpc\":\"2.0\",\"note\":\"body-secret\"}"),
                    response(new StringWriter()));
            HttpServletResponse notified = response(new StringWriter());
            Objects.requireNonNull(transport).doPost(request(ADMIN_AUTH, sessionId, """
                    {"jsonrpc":"2.0","method":"notifications/cancelled","params":{"reason":"body-secret"}}"""),
                    notified);
            verify(notified).setStatus(HttpServletResponse.SC_ACCEPTED);
        } finally {
            logger.detachAppender(appender);
            logger.setLevel(previousLevel);
            appender.stop();
        }

        assertFalse(appender.list.isEmpty());
        for (ILoggingEvent event : appender.list) {
            String line = event.getFormattedMessage();
            assertFalse(line.contains("admin-token"), line);
            assertFalse(line.contains("body-secret"), line);
        }
    }

    @Test
    void messageWithoutAMethodNameIsRefused() throws Exception {
        String sessionId = initialize(ADMIN_AUTH);
        HttpServletResponse response = response(new StringWriter());

        Objects.requireNonNull(transport)
                .doPost(request(ADMIN_AUTH, sessionId, "{\"jsonrpc\":\"2.0\",\"method\":null}"), response);

        verify(response).setStatus(HttpServletResponse.SC_BAD_REQUEST);
    }

    @Test
    void errorResponseHasOnlyCodeAndMessage() throws Exception {
        StringWriter body = new StringWriter();
        HttpServletResponse response = response(body);

        Objects.requireNonNull(transport).doPost(request(ADMIN_AUTH, "no-such-session", toolCall("whoami")), response);

        verify(response).setStatus(HttpServletResponse.SC_NOT_FOUND);
        JsonNode json = mapper.readTree(body.toString());
        List<String> topLevel = new ArrayList<>();
        json.fieldNames().forEachRemaining(topLevel::add);
        List<String> inError = new ArrayList<>();
        json.path("error").fieldNames().forEachRemaining(inError::add);
        assertEquals(List.of("jsonrpc", "id", "error"), topLevel);
        assertTrue(json.get("id").isNull());
        assertEquals(List.of("code", "message"), inError);
        assertEquals("Session not found: no-such-session", json.path("error").path("message").asText());
    }

    @Test
    void idleSessionIsClosedWithItsWatches() throws Exception {
        JavaxStreamableServerTransportProvider t = Objects.requireNonNull(transport);
        String sessionId = initialize(ADMIN_AUTH);
        subscriptions.watch(sessionId, List.of("Light"));

        t.closeIdleSessions(clock.get() + TimeUnit.HOURS.toNanos(25));

        assertEquals(Set.of(), subscriptions.watched(sessionId));
        HttpServletResponse post = response(new StringWriter());
        t.doPost(request(ADMIN_AUTH, sessionId, toolCall("whoami")), post);
        verify(post).setStatus(HttpServletResponse.SC_NOT_FOUND);
    }

    @Test
    void requestIsRefusedWhenItsSessionExpiresJustBefore() throws Exception {
        JavaxStreamableServerTransportProvider t = Objects.requireNonNull(transport);
        String sessionId = initialize(ADMIN_AUTH);
        beforeUse.set(() -> t.closeIdleSessions(clock.get() + TimeUnit.HOURS.toNanos(25)));

        HttpServletResponse post = response(new StringWriter());
        t.doPost(request(ADMIN_AUTH, sessionId, toolCall("whoami")), post);

        verify(post).setStatus(HttpServletResponse.SC_NOT_FOUND);
    }

    @Test
    void sessionIsKeptRightAfterALongListeningStreamEnds() throws Exception {
        String sessionId = initialize(ADMIN_AUTH);
        JavaxStreamableServerTransportProvider t = Objects.requireNonNull(transport);
        HttpServletRequest get = request(ADMIN_AUTH, sessionId, "");
        t.doGet(get, response(new StringWriter()));
        clock.addAndGet(TimeUnit.HOURS.toNanos(25));

        ArgumentCaptor<AsyncListener> listener = ArgumentCaptor.forClass(AsyncListener.class);
        verify(get.startAsync()).addListener(listener.capture());
        listener.getValue().onComplete(null);
        t.closeIdleSessions(clock.get());

        assertEquals("alice:true", callTool(ADMIN_AUTH, sessionId, "whoami"));
    }

    @Test
    void watchAddedWhileTheSessionClosesIsRemoved() throws Exception {
        String sessionId = initialize(ADMIN_AUTH);

        assertEquals("watching", callTool(ADMIN_AUTH, sessionId, "watch_while_closing"));

        assertEquals(Set.of(), subscriptions.watched(sessionId));
    }

    @Test
    void recentlyUsedSessionIsKept() throws Exception {
        String sessionId = initialize(ADMIN_AUTH);

        Objects.requireNonNull(transport).closeIdleSessions(clock.get() + TimeUnit.HOURS.toNanos(23));

        assertEquals("alice:true", callTool(ADMIN_AUTH, sessionId, "whoami"));
    }

    @Test
    void sessionWithAnOpenListeningStreamIsKept() throws Exception {
        String sessionId = initialize(ADMIN_AUTH);
        JavaxStreamableServerTransportProvider t = Objects.requireNonNull(transport);
        t.doGet(request(ADMIN_AUTH, sessionId, ""), response(new StringWriter()));

        t.closeIdleSessions(clock.get() + TimeUnit.HOURS.toNanos(25));

        assertEquals("alice:true", callTool(ADMIN_AUTH, sessionId, "whoami"));
    }

    @Test
    void endOfAReplacedListeningStreamLeavesTheNewOneRegistered() throws Exception {
        String sessionId = initialize(ADMIN_AUTH);
        JavaxStreamableServerTransportProvider t = Objects.requireNonNull(transport);
        HttpServletRequest firstGet = request(ADMIN_AUTH, sessionId, "");
        t.doGet(firstGet, response(new StringWriter()));
        t.doGet(request(ADMIN_AUTH, sessionId, ""), response(new StringWriter()));

        ArgumentCaptor<AsyncListener> firstListener = ArgumentCaptor.forClass(AsyncListener.class);
        verify(firstGet.startAsync()).addListener(firstListener.capture());
        firstListener.getValue().onComplete(null);

        // The second stream is still open, so the session must not be closed as idle.
        t.closeIdleSessions(clock.get() + TimeUnit.HOURS.toNanos(25));
        assertEquals("alice:true", callTool(ADMIN_AUTH, sessionId, "whoami"));
    }

    @Test
    void replacedListeningStreamIsStillPingedAndClosedWithTheSession() throws Exception {
        String sessionId = initialize(ADMIN_AUTH);
        JavaxStreamableServerTransportProvider t = Objects.requireNonNull(transport);
        HttpServletRequest firstGet = request(ADMIN_AUTH, sessionId, "");
        HttpServletRequest secondGet = request(ADMIN_AUTH, sessionId, "");
        StringWriter firstBody = new StringWriter();
        t.doGet(firstGet, response(firstBody));
        t.doGet(secondGet, response(new StringWriter()));

        t.sendKeepAlive();
        assertTrue(firstBody.toString().contains("keep-alive"));

        t.doDelete(request(ADMIN_AUTH, sessionId, ""), response(new StringWriter()));
        verify(firstGet.startAsync()).complete();
        verify(secondGet.startAsync()).complete();
    }

    @Test
    void replacedListeningStreamIsClosedWhenItsClientIsGone() throws Exception {
        String sessionId = initialize(ADMIN_AUTH);
        JavaxStreamableServerTransportProvider t = Objects.requireNonNull(transport);
        HttpServletRequest firstGet = request(ADMIN_AUTH, sessionId, "");
        HttpServletRequest secondGet = request(ADMIN_AUTH, sessionId, "");
        HttpServletResponse gone = mock(HttpServletResponse.class);
        PrintWriter failing = mock(PrintWriter.class);
        when(failing.checkError()).thenReturn(true);
        when(gone.getWriter()).thenReturn(failing);
        t.doGet(firstGet, gone);
        t.doGet(secondGet, response(new StringWriter()));

        t.sendKeepAlive();

        verify(firstGet.startAsync()).complete();
        verify(secondGet.startAsync(), never()).complete();
    }

    @Test
    void listeningStreamOpenedWhileTheSessionClosesIsClosed() throws Exception {
        String sessionId = initialize(ADMIN_AUTH);
        JavaxStreamableServerTransportProvider t = Objects.requireNonNull(transport);
        AsyncContext asyncContext = mock(AsyncContext.class);
        HttpServletRequest get = request(ADMIN_AUTH, sessionId, "");
        when(get.startAsync()).thenAnswer(inv -> {
            t.closeIdleSessions(clock.get() + TimeUnit.HOURS.toNanos(25));
            return asyncContext;
        });

        t.doGet(get, response(new StringWriter()));

        verify(asyncContext).complete();
    }

    @Test
    void listeningStreamOpenedDuringShutdownIsClosed() throws Exception {
        String sessionId = initialize(ADMIN_AUTH);
        JavaxStreamableServerTransportProvider t = Objects.requireNonNull(transport);
        AsyncContext asyncContext = mock(AsyncContext.class);
        HttpServletRequest get = request(ADMIN_AUTH, sessionId, "");
        when(get.startAsync()).thenAnswer(inv -> {
            t.closeGracefully().block();
            return asyncContext;
        });

        t.doGet(get, response(new StringWriter()));

        verify(asyncContext).complete();
    }

    @Test
    void requestForAnUnknownMethodIsAnsweredAndEnded() throws Exception {
        String sessionId = initialize(ADMIN_AUTH);
        HttpServletRequest request = request(ADMIN_AUTH, sessionId,
                "{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"no/such\"}");
        StringWriter body = new StringWriter();

        Objects.requireNonNull(transport).doPost(request, response(body));

        assertTrue(body.toString().contains("Method not found"), body.toString());
        verify(request.startAsync()).complete();
    }

    @Test
    void rejectedTokenGets401() throws Exception {
        HttpServletResponse response = mock(HttpServletResponse.class);
        when(response.getWriter()).thenReturn(new PrintWriter(new StringWriter()));

        Objects.requireNonNull(transport).doPost(request("Bearer unknown", null, initializeBody()), response);

        verify(response).setStatus(HttpServletResponse.SC_UNAUTHORIZED);
    }

    /** A 401 would make the client throw away a token that may be fine. */
    @Test
    void uncheckedTokenGets503Not401() throws Exception {
        doThrow(new McpAuthenticator.TokenNotCheckedException()).when(Objects.requireNonNull(authenticator))
                .authenticate(any());
        HttpServletResponse response = response(new StringWriter());

        Objects.requireNonNull(transport).doPost(request(ADMIN_AUTH, null, initializeBody()), response);

        verify(response).setStatus(HttpServletResponse.SC_SERVICE_UNAVAILABLE);
        verify(response, never()).setStatus(HttpServletResponse.SC_UNAUTHORIZED);
    }

    @Test
    void unauthenticatedRequestIsRefusedWithoutReadingItsBody() throws Exception {
        // No Content-Length, as with a chunked upload.
        HttpServletRequest request = request("Bearer unknown", null, "x".repeat(100_000));
        when(request.getContentLengthLong()).thenReturn(-1L);
        HttpServletResponse response = response(new StringWriter());

        Objects.requireNonNull(transport).doPost(request, response);

        verify(response).setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        verify(request, never()).getInputStream();
        verify(request, never()).getReader();
    }

    @Test
    void oversizedBodyIsRefused() throws Exception {
        HttpServletRequest request = request(ADMIN_AUTH, null, initializeBody());
        when(request.getContentLengthLong()).thenReturn(17L * 1024 * 1024);
        HttpServletResponse response = response(new StringWriter());

        Objects.requireNonNull(transport).doPost(request, response);

        verify(response).sendError(eq(HttpServletResponse.SC_REQUEST_ENTITY_TOO_LARGE), anyString());
        verify(request, never()).getInputStream();
    }

    @Test
    void getAndDeleteNeverReadABody() throws Exception {
        String sessionId = initialize(ADMIN_AUTH);
        JavaxStreamableServerTransportProvider t = Objects.requireNonNull(transport);
        HttpServletRequest get = request(ADMIN_AUTH, sessionId, "{}");
        HttpServletRequest delete = request(ADMIN_AUTH, sessionId, "{}");

        t.doGet(get, response(new StringWriter()));
        t.doDelete(delete, response(new StringWriter()));

        verify(get, never()).getInputStream();
        verify(delete, never()).getInputStream();
    }

    private String initialize(String auth) throws Exception {
        HttpServletResponse response = response(new StringWriter());

        Objects.requireNonNull(transport).doPost(request(auth, null, initializeBody()), response);

        ArgumentCaptor<String> sessionId = ArgumentCaptor.forClass(String.class);
        verify(response).setHeader(eq(HttpHeaders.MCP_SESSION_ID), sessionId.capture());
        return sessionId.getValue();
    }

    private String callTool(String auth, String sessionId, String toolName) throws Exception {
        return callTool(auth, sessionId, toolName, "{}");
    }

    private String callTool(String auth, String sessionId, String toolName, String arguments) throws Exception {
        StringWriter body = new StringWriter();

        Objects.requireNonNull(transport).doPost(request(auth, sessionId, toolCall(toolName, arguments)),
                response(body));

        String data = body.toString().lines().filter(l -> l.startsWith("data: ")).findFirst().orElseThrow()
                .substring("data: ".length());
        JsonNode result = mapper.readTree(data).path("result");
        return result.path("content").get(0).path("text").asText();
    }

    private static HttpServletResponse response(StringWriter body) throws Exception {
        HttpServletResponse response = mock(HttpServletResponse.class);
        lenient().when(response.getWriter()).thenReturn(new PrintWriter(body));
        return response;
    }

    private static String toolCall(String toolName) {
        return toolCall(toolName, "{}");
    }

    private static String toolCall(String toolName, String arguments) {
        return """
                {"jsonrpc":"2.0","id":2,"method":"tools/call","params":{"name":"%s","arguments":%s}}"""
                .formatted(toolName, arguments);
    }

    private static String initializeBody() {
        return """
                {"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-06-18",\
                "capabilities":{},"clientInfo":{"name":"test","version":"0"}}}""";
    }

    private static HttpServletRequest request(String auth, @Nullable String sessionId, String body) throws Exception {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        ByteArrayInputStream in = new ByteArrayInputStream(bytes);
        HttpServletRequest request = mock(HttpServletRequest.class);
        lenient().when(request.getHeader("Authorization")).thenReturn(auth);
        lenient().when(request.getHeader("Accept")).thenReturn("application/json, text/event-stream");
        lenient().when(request.getHeaderNames())
                .thenAnswer(inv -> Collections.enumeration(List.of("Authorization", "Accept")));
        lenient().when(request.getHeader(HttpHeaders.MCP_SESSION_ID)).thenReturn(sessionId);
        lenient().when(request.getContentLengthLong()).thenReturn((long) bytes.length);
        lenient().when(request.getInputStream()).thenReturn(new ServletInputStream() {
            @Override
            public int read() {
                return in.read();
            }

            @Override
            public boolean isFinished() {
                return in.available() == 0;
            }

            @Override
            public boolean isReady() {
                return true;
            }

            @Override
            public void setReadListener(@Nullable ReadListener listener) {
            }
        });
        lenient().when(request.startAsync()).thenReturn(mock(AsyncContext.class));
        lenient().when(request.getMethod()).thenReturn("POST");
        lenient().when(request.getRequestURI()).thenReturn("/mcp");
        return request;
    }

    private static McpSchema.Tool tool(String name) {
        return McpSchema.Tool.builder().name(name)
                .inputSchema(new McpSchema.JsonSchema("object", Map.of(), List.of(), null, null, null)).build();
    }

    private static CallToolResult text(String text) {
        return CallToolResult.builder().content(List.of(new McpSchema.TextContent(text))).build();
    }
}

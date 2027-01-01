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

import java.io.IOException;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.LongSupplier;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.core.common.ThreadPoolManager;
import org.openhab.io.mcp.internal.McpCloudWebhookService;
import org.openhab.io.mcp.internal.auth.McpAuthenticator;
import org.openhab.io.mcp.internal.auth.McpUser;
import org.openhab.io.mcp.internal.tools.McpToolUtils;
import org.openhab.io.mcp.internal.util.SubscriptionManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.json.TypeRef;
import io.modelcontextprotocol.spec.HttpHeaders;
import io.modelcontextprotocol.spec.McpSchema;
import io.modelcontextprotocol.spec.McpStreamableServerSession;
import io.modelcontextprotocol.spec.McpStreamableServerTransport;
import io.modelcontextprotocol.spec.McpStreamableServerTransportProvider;
import io.modelcontextprotocol.spec.ProtocolVersions;
import jakarta.servlet.AsyncContext;
import jakarta.servlet.AsyncEvent;
import jakarta.servlet.AsyncListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * Port of the MCP SDK's HttpServletStreamableServerTransportProvider to
 * javax.servlet 4.0 for openHAB's HTTP whiteboard. Implements the MCP 2025-11-25
 * Streamable HTTP transport: a single endpoint that accepts POST (JSON-RPC) and
 * GET (server-initiated SSE stream). Sessions are tracked via the
 * {@code Mcp-Session-Id} header.
 * <p>
 * Adds openHAB-specific hooks on top of the SDK source: auth gate via
 * {@link McpAuthenticator}, RFC 9728 {@code WWW-Authenticate} challenge on 401,
 * sessions bound to the user that created them, closing of idle sessions, and
 * keep-alive comments to surface dead TCP peers.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public class JavaxStreamableServerTransportProvider extends HttpServlet
        implements McpStreamableServerTransportProvider {

    private static final long serialVersionUID = 1L;

    private final Logger logger = LoggerFactory.getLogger(JavaxStreamableServerTransportProvider.class);

    private static final String MESSAGE_EVENT_TYPE = "message";
    private static final String APPLICATION_JSON = "application/json";
    private static final String TEXT_EVENT_STREAM = "text/event-stream";
    private static final String ACCEPT = "Accept";
    private static final long KEEP_ALIVE_INTERVAL_SECONDS = 10;
    private static final long IDLE_SESSION_TIMEOUT_HOURS = 24;
    private static final long IDLE_CHECK_INTERVAL_MINUTES = 1;
    /** The notifications the SDK server handles. It logs any other in full, as a warning. */
    private static final Set<String> HANDLED_NOTIFICATIONS = Set.of(McpSchema.METHOD_NOTIFICATION_INITIALIZED,
            McpSchema.METHOD_NOTIFICATION_ROOTS_LIST_CHANGED);
    private static final TypeRef<Map<String, Object>> JSON_OBJECT = new TypeRef<>() {
    };
    private static final int MAX_REQUEST_BODY_BYTES = 16 * 1024 * 1024;

    private final McpJsonMapper jsonMapper;
    private final McpAuthenticator authenticator;
    private final @Nullable McpCloudWebhookService cloudWebhook;
    private final LongSupplier nanoClock;

    private McpStreamableServerSession.@Nullable Factory sessionFactory;

    private final ConcurrentHashMap<String, SessionEntry> sessions = new ConcurrentHashMap<>();
    /** A session can have several, for example until the drop of an old connection is noticed. */
    private final Set<JavaxStreamableSessionTransport> listeningTransports = ConcurrentHashMap.newKeySet();
    private final AtomicBoolean isClosing = new AtomicBoolean(false);
    private @Nullable ScheduledFuture<?> keepAliveTask;
    private @Nullable ScheduledFuture<?> idleSessionTask;
    private @Nullable SubscriptionManager subscriptionManager;

    public JavaxStreamableServerTransportProvider(McpJsonMapper jsonMapper, McpAuthenticator authenticator,
            @Nullable McpCloudWebhookService cloudWebhook) {
        this(jsonMapper, authenticator, cloudWebhook, System::nanoTime);
    }

    JavaxStreamableServerTransportProvider(McpJsonMapper jsonMapper, McpAuthenticator authenticator,
            @Nullable McpCloudWebhookService cloudWebhook, LongSupplier nanoClock) {
        this.jsonMapper = jsonMapper;
        this.authenticator = authenticator;
        this.cloudWebhook = cloudWebhook;
        this.nanoClock = nanoClock;

        ScheduledExecutorService scheduler = ThreadPoolManager.getScheduledPool("mcp");
        this.keepAliveTask = scheduler.scheduleWithFixedDelay(this::sendKeepAlive, KEEP_ALIVE_INTERVAL_SECONDS,
                KEEP_ALIVE_INTERVAL_SECONDS, TimeUnit.SECONDS);
        this.idleSessionTask = scheduler.scheduleWithFixedDelay(() -> closeIdleSessions(nanoClock.getAsLong()),
                IDLE_CHECK_INTERVAL_MINUTES, IDLE_CHECK_INTERVAL_MINUTES, TimeUnit.MINUTES);
    }

    @NonNullByDefault({})
    @Override
    public List<String> protocolVersions() {
        return List.of(ProtocolVersions.MCP_2024_11_05, ProtocolVersions.MCP_2025_03_26,
                ProtocolVersions.MCP_2025_06_18, ProtocolVersions.MCP_2025_11_25);
    }

    @NonNullByDefault({})
    @Override
    public void setSessionFactory(McpStreamableServerSession.Factory sessionFactory) {
        this.sessionFactory = sessionFactory;
    }

    public void setSubscriptionManager(SubscriptionManager manager) {
        this.subscriptionManager = manager;
    }

    @NonNullByDefault({})
    @Override
    public Mono<Void> notifyClients(String method, Object params) {
        if (sessions.isEmpty()) {
            return Mono.empty();
        }
        return Flux.fromIterable(sessions.values()).map(SessionEntry::session)
                .flatMap(session -> session.sendNotification(method, params).onErrorResume(e -> {
                    logger.debug("Failed to send notification to session {}: {}", session.getId(), e.getMessage());
                    return Mono.empty();
                })).then();
    }

    @NonNullByDefault({})
    @Override
    public Mono<Void> notifyClient(String sessionId, String method, Object params) {
        return Mono.defer(() -> {
            SessionEntry entry = sessions.get(sessionId);
            if (entry == null) {
                return Mono.empty();
            }
            return entry.session().sendNotification(method, params);
        });
    }

    @NonNullByDefault({})
    @Override
    public Mono<Void> closeGracefully() {
        ScheduledFuture<?> task = keepAliveTask;
        if (task != null) {
            task.cancel(false);
            keepAliveTask = null;
        }
        ScheduledFuture<?> idleTask = idleSessionTask;
        if (idleTask != null) {
            idleTask.cancel(false);
            idleSessionTask = null;
        }
        List<String> sessionIds = new ArrayList<>(sessions.keySet());
        return Flux.fromIterable(sessions.values()).flatMap(entry -> entry.session().closeGracefully()).then()
                .doFinally(signal -> {
                    SubscriptionManager mgr = subscriptionManager;
                    if (mgr != null) {
                        for (String sid : sessionIds) {
                            mgr.onSessionClosed(sid);
                        }
                    }
                    sessions.clear();
                    listeningTransports.forEach(JavaxStreamableSessionTransport::close);
                    listeningTransports.clear();
                });
    }

    @Override
    protected void doGet(@Nullable HttpServletRequest request, @Nullable HttpServletResponse response)
            throws ServletException, IOException {
        if (request == null || response == null) {
            return;
        }
        traceRequest(request);
        if (isClosing.get()) {
            response.sendError(HttpServletResponse.SC_SERVICE_UNAVAILABLE, "Server is shutting down");
            return;
        }

        McpUser user = authenticate(request, response);
        if (user == null) {
            return;
        }

        List<String> errors = new ArrayList<>();
        String accept = request.getHeader(ACCEPT);
        if (accept == null || !accept.contains(TEXT_EVENT_STREAM)) {
            errors.add("text/event-stream required in Accept header");
        }
        String rawSessionId = request.getHeader(HttpHeaders.MCP_SESSION_ID);
        if (rawSessionId == null || rawSessionId.isBlank()) {
            errors.add("Session ID required in mcp-session-id header");
        }
        if (!errors.isEmpty()) {
            responseError(response, HttpServletResponse.SC_BAD_REQUEST, String.join("; ", errors));
            return;
        }
        final String sessionId = Objects.requireNonNull(rawSessionId);

        McpStreamableServerSession session = findSession(sessionId, user);
        if (session == null) {
            response.sendError(HttpServletResponse.SC_NOT_FOUND);
            return;
        }

        logger.debug("Streamable GET (listening stream) session={}", sessionId);
        response.setContentType(TEXT_EVENT_STREAM);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setHeader("Cache-Control", "no-cache");
        response.setHeader("Connection", "keep-alive");

        AsyncContext asyncContext = request.startAsync();
        asyncContext.setTimeout(0);

        JavaxStreamableSessionTransport sessionTransport = new JavaxStreamableSessionTransport(sessionId, asyncContext,
                response.getWriter());
        McpStreamableServerSession.McpStreamableServerSessionStream listeningStream = session
                .listeningStream(sessionTransport);

        asyncContext.addListener(new AsyncListener() {
            @Override
            public void onComplete(@Nullable AsyncEvent event) throws IOException {
                markUsed(sessionId);
                logger.debug("Streamable listening stream completed for session {}", sessionId);
                listeningStream.close();
                listeningTransports.remove(sessionTransport);
            }

            @Override
            public void onTimeout(@Nullable AsyncEvent event) throws IOException {
                markUsed(sessionId);
                logger.debug("Streamable listening stream timed out for session {}", sessionId);
                listeningStream.close();
                listeningTransports.remove(sessionTransport);
            }

            @Override
            public void onError(@Nullable AsyncEvent event) throws IOException {
                markUsed(sessionId);
                logger.debug("Streamable listening stream error for session {}", sessionId);
                listeningStream.close();
                listeningTransports.remove(sessionTransport);
            }

            @Override
            public void onStartAsync(@Nullable AsyncEvent event) throws IOException {
            }
        });

        listeningTransports.add(sessionTransport);
        // The session may have been closed since it was looked up.
        if (!sessions.containsKey(sessionId)) {
            sessionTransport.close();
            listeningTransports.remove(sessionTransport);
        }
    }

    @Override
    protected void doPost(@Nullable HttpServletRequest request, @Nullable HttpServletResponse response)
            throws ServletException, IOException {
        if (request == null || response == null) {
            return;
        }
        traceRequest(request);
        if (isClosing.get()) {
            response.sendError(HttpServletResponse.SC_SERVICE_UNAVAILABLE, "Server is shutting down");
            return;
        }

        McpUser authenticatedUser = authenticate(request, response);
        if (authenticatedUser == null) {
            return;
        }
        // Only now: the body can be up to 16 MB, and the caller has proven who it is.
        byte[] body = McpToolUtils.readBody(request, MAX_REQUEST_BODY_BYTES);
        if (body == null) {
            logger.debug("Rejected POST {} — body exceeds {} bytes", request.getRequestURI(), MAX_REQUEST_BODY_BYTES);
            response.sendError(HttpServletResponse.SC_REQUEST_ENTITY_TOO_LARGE,
                    "Request body exceeds " + MAX_REQUEST_BODY_BYTES + " bytes");
            return;
        }

        List<String> errors = new ArrayList<>();
        String accept = request.getHeader(ACCEPT);
        if (accept == null || !accept.contains(TEXT_EVENT_STREAM)) {
            errors.add("text/event-stream required in Accept header");
        }
        if (accept == null || !accept.contains(APPLICATION_JSON)) {
            errors.add("application/json required in Accept header");
        }

        try {
            String bodyStr = new String(body, StandardCharsets.UTF_8);

            McpSchema.JSONRPCMessage message = parseMessage(bodyStr);
            logger.debug("Streamable POST session={} {} ({} chars)", request.getHeader(HttpHeaders.MCP_SESSION_ID),
                    describe(message), bodyStr.length());

            // Initialize handshake creates a fresh session and returns init result inline.
            if (message instanceof McpSchema.JSONRPCRequest jsonrpcRequest
                    && McpSchema.METHOD_INITIALIZE.equals(jsonrpcRequest.method())) {
                if (!errors.isEmpty()) {
                    responseError(response, HttpServletResponse.SC_BAD_REQUEST, String.join("; ", errors));
                    return;
                }
                McpStreamableServerSession.Factory factory = sessionFactory;
                if (factory == null) {
                    responseError(response, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "Session factory not set");
                    return;
                }
                McpSchema.InitializeRequest initializeRequest = jsonMapper.convertValue(jsonrpcRequest.params(),
                        new TypeRef<McpSchema.InitializeRequest>() {
                        });
                McpStreamableServerSession.McpStreamableServerSessionInit init = factory
                        .startSession(initializeRequest);
                sessions.put(init.session().getId(),
                        new SessionEntry(init.session(), authenticatedUser.name(), nanoClock.getAsLong()));

                McpSchema.InitializeResult initResult = init.initResult().block();
                response.setContentType(APPLICATION_JSON);
                response.setCharacterEncoding(StandardCharsets.UTF_8.name());
                response.setHeader(HttpHeaders.MCP_SESSION_ID, init.session().getId());
                response.setStatus(HttpServletResponse.SC_OK);
                String jsonResponse = jsonMapper.writeValueAsString(new McpSchema.JSONRPCResponse(
                        McpSchema.JSONRPC_VERSION, jsonrpcRequest.id(), initResult, null));
                PrintWriter writer = response.getWriter();
                writer.write(jsonResponse);
                writer.flush();
                traceResponse("initialize [session " + init.session().getId() + "]", HttpServletResponse.SC_OK,
                        APPLICATION_JSON, jsonResponse.length());
                return;
            }

            String rawSessionId = request.getHeader(HttpHeaders.MCP_SESSION_ID);
            if (rawSessionId == null || rawSessionId.isBlank()) {
                errors.add("Session ID required in mcp-session-id header");
            }
            if (!errors.isEmpty()) {
                responseError(response, HttpServletResponse.SC_BAD_REQUEST, String.join("; ", errors));
                return;
            }
            final String sessionId = Objects.requireNonNull(rawSessionId);

            McpStreamableServerSession session = findSession(sessionId, authenticatedUser);
            if (session == null) {
                responseError(response, HttpServletResponse.SC_NOT_FOUND, "Session not found: " + sessionId);
                return;
            }

            if (message instanceof McpSchema.JSONRPCResponse jsonrpcResponse) {
                session.accept(jsonrpcResponse).block();
                response.setStatus(HttpServletResponse.SC_ACCEPTED);
            } else if (message instanceof McpSchema.JSONRPCNotification jsonrpcNotification) {
                if (HANDLED_NOTIFICATIONS.contains(jsonrpcNotification.method())) {
                    session.accept(jsonrpcNotification).block();
                }
                response.setStatus(HttpServletResponse.SC_ACCEPTED);
            } else if (message instanceof McpSchema.JSONRPCRequest jsonrpcRequest) {
                response.setContentType(TEXT_EVENT_STREAM);
                response.setCharacterEncoding(StandardCharsets.UTF_8.name());
                response.setHeader("Cache-Control", "no-cache");
                response.setHeader("Connection", "keep-alive");

                AsyncContext asyncContext = request.startAsync();
                asyncContext.setTimeout(0);

                JavaxStreamableSessionTransport sessionTransport = new JavaxStreamableSessionTransport(sessionId,
                        asyncContext, response.getWriter());
                // Per request: the token or role can change during a session.
                McpTransportContext context = requestContext(authenticatedUser, McpAuthenticator.extractToken(request));
                try {
                    session.responseStream(jsonrpcRequest, sessionTransport)
                            .contextWrite(ctx -> ctx.put(McpTransportContext.KEY, context)).block();
                } catch (Exception e) {
                    logger.debug("Streamable response stream failed for session {}: {}", sessionId, e.getMessage());
                } finally {
                    // The SDK leaves the response open when it doesn't know the method.
                    sessionTransport.close();
                }
            } else {
                responseError(response, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "Unknown message type");
            }
            // The session may have been closed while this request ran; drop whatever the request added to it.
            if (!sessions.containsKey(sessionId)) {
                closeSession(sessionId, session);
            }
        } catch (IllegalArgumentException | IOException e) {
            // The message can quote the body, so only the type is logged.
            logger.debug("Streamable POST parse error: {}", e.getClass().getSimpleName());
            responseError(response, HttpServletResponse.SC_BAD_REQUEST, "Invalid message format: " + e.getMessage());
        } catch (Exception e) {
            logger.debug("Streamable POST handler error: {}", e.getMessage(), e);
            try {
                responseError(response, HttpServletResponse.SC_INTERNAL_SERVER_ERROR,
                        "Error processing message: " + e.getMessage());
            } catch (IOException ex) {
                response.sendError(HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "Error processing message");
            }
        }
    }

    @Override
    protected void doDelete(@Nullable HttpServletRequest request, @Nullable HttpServletResponse response)
            throws ServletException, IOException {
        if (request == null || response == null) {
            return;
        }
        traceRequest(request);
        McpUser user = authenticate(request, response);
        if (user == null) {
            return;
        }
        String sessionId = request.getHeader(HttpHeaders.MCP_SESSION_ID);
        if (sessionId == null) {
            responseError(response, HttpServletResponse.SC_BAD_REQUEST, "Session ID required in mcp-session-id header");
            return;
        }
        McpStreamableServerSession session = findSession(sessionId, user);
        if (session == null) {
            response.sendError(HttpServletResponse.SC_NOT_FOUND);
            return;
        }
        try {
            session.delete().block();
            forgetSession(sessionId);
            response.setStatus(HttpServletResponse.SC_OK);
        } catch (Exception e) {
            logger.debug("Streamable DELETE session {} failed: {}", sessionId, e.getMessage());
            responseError(response, HttpServletResponse.SC_INTERNAL_SERVER_ERROR,
                    Objects.requireNonNullElse(e.getMessage(), "Unknown error"));
        }
    }

    /**
     * @return the user, or {@code null} if the request was refused and the response is already sent
     */
    private @Nullable McpUser authenticate(HttpServletRequest request, HttpServletResponse response)
            throws IOException {
        try {
            McpUser user = authenticator.authenticate(request);
            if (user == null) {
                logger.debug("Streamable {} rejected: {} from {}", request.getMethod(), request.getRequestURI(),
                        request.getRemoteAddr());
                sendUnauthorized(request, response);
            }
            return user;
        } catch (McpAuthenticator.TokenNotCheckedException e) {
            response.setHeader("Retry-After", "1");
            responseError(response, HttpServletResponse.SC_SERVICE_UNAVAILABLE,
                    "The token could not be checked, try again");
            return null;
        }
    }

    /**
     * A session is only found for the user that created it. To anyone else it looks unknown, so a leaked session ID
     * can't be used by another user.
     */
    private @Nullable McpStreamableServerSession findSession(String sessionId, McpUser user) {
        SessionEntry entry = sessions.get(sessionId);
        if (entry == null) {
            return null;
        }
        if (!entry.owner().equals(user.name())) {
            logger.debug("Rejected request for session {} from a user other than its creator", sessionId);
            return null;
        }
        return entry.markUsed(nanoClock.getAsLong()) ? entry.session() : null;
    }

    /**
     * Call when a listening stream ends, before removing it, so the client has time to reconnect.
     */
    private void markUsed(String sessionId) {
        SessionEntry entry = sessions.get(sessionId);
        if (entry != null) {
            entry.markUsed(nanoClock.getAsLong());
        }
    }

    /**
     * Clients often leave without DELETE; without this their sessions and watches would stay forever.
     */
    void closeIdleSessions(long nowNanos) {
        long timeoutNanos = TimeUnit.HOURS.toNanos(IDLE_SESSION_TIMEOUT_HOURS);
        for (SessionEntry entry : sessions.values()) {
            String sessionId = entry.session().getId();
            if (hasListeningTransport(sessionId) || !entry.expire(nowNanos, timeoutNanos)) {
                continue;
            }
            if (sessions.remove(sessionId, entry)) {
                logger.debug("Closing MCP session {}, unused for {} hours", sessionId, IDLE_SESSION_TIMEOUT_HOURS);
                closeSession(sessionId, entry.session());
            }
        }
    }

    private void closeSession(String sessionId, McpStreamableServerSession session) {
        try {
            // Also clears the SDK's resource subscriptions for the session.
            session.closeGracefully().block();
        } catch (RuntimeException e) {
            logger.debug("Closing session {} failed: {}", sessionId, e.getMessage());
        }
        forgetSession(sessionId);
    }

    private void forgetSession(String sessionId) {
        sessions.remove(sessionId);
        closeListeningTransports(sessionId);
        SubscriptionManager mgr = subscriptionManager;
        if (mgr != null) {
            mgr.onSessionClosed(sessionId);
        }
    }

    private boolean hasListeningTransport(String sessionId) {
        return listeningTransports.stream().anyMatch(t -> t.sessionId.equals(sessionId));
    }

    /** The SDK only closes a session's newest listening stream. */
    private void closeListeningTransports(String sessionId) {
        for (JavaxStreamableSessionTransport transport : listeningTransports) {
            if (transport.sessionId.equals(sessionId)) {
                transport.close();
                listeningTransports.remove(transport);
            }
        }
    }

    private static McpTransportContext requestContext(McpUser user, @Nullable String token) {
        Map<String, Object> values = new HashMap<>();
        values.put(McpUser.CONTEXT_KEY, user);
        if (token != null) {
            values.put(McpUser.TOKEN_CONTEXT_KEY, token);
        }
        return McpTransportContext.create(values);
    }

    private void responseError(HttpServletResponse response, int status, String message) throws IOException {
        // Not McpError: serialized, it includes the stack trace.
        Map<String, Object> error = new LinkedHashMap<>();
        error.put("code", McpSchema.ErrorCodes.INTERNAL_ERROR);
        error.put("message", message);
        Map<String, @Nullable Object> err = new LinkedHashMap<>();
        err.put("jsonrpc", McpSchema.JSONRPC_VERSION);
        err.put("id", null);
        err.put("error", error);
        response.setContentType(APPLICATION_JSON);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setStatus(status);
        String body = jsonMapper.writeValueAsString(err);
        PrintWriter writer = response.getWriter();
        writer.write(body);
        writer.flush();
        traceResponse("error", status, APPLICATION_JSON, body.length());
    }

    /**
     * Sends an RFC 6750 401 challenge. Writes the response manually rather than via
     * {@link HttpServletResponse#sendError} because Jetty's sendError resets the
     * response buffer — which can strip the {@code WWW-Authenticate} header and
     * break OAuth discovery in the MCP client.
     */
    private void sendUnauthorized(HttpServletRequest request, HttpServletResponse response) throws IOException {
        String metadataUrl = OAuthMetadataServlet.protectedResourceMetadataUrl(request, cloudWebhook);
        String challenge = "Bearer realm=\"openhab-mcp\", resource_metadata=\"" + metadataUrl + "\"";
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        response.setHeader("WWW-Authenticate", challenge);
        response.setContentType("text/plain");
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        String body = "Authentication required";
        response.getWriter().write(body);
        response.getWriter().flush();
        traceResponse("401 unauth", HttpServletResponse.SC_UNAUTHORIZED, "text/plain", body.length());
    }

    void sendKeepAlive() {
        if (isClosing.get()) {
            return;
        }
        for (JavaxStreamableSessionTransport transport : listeningTransports) {
            try {
                transport.writeKeepAlive();
            } catch (Exception e) {
                markUsed(transport.sessionId);
                logger.debug("Keep-alive failed for streamable session {}: {}", transport.sessionId, e.getMessage());
                transport.close();
                listeningTransports.remove(transport);
            }
        }
    }

    /**
     * Headers, query and body are left out: they can carry tokens, and the logging tools can read the log back.
     */
    private void traceRequest(HttpServletRequest request) {
        logger.trace("→ {} {} from {} session={} Content-Length={}", request.getMethod(), request.getRequestURI(),
                request.getRemoteAddr(), request.getHeader(HttpHeaders.MCP_SESSION_ID), request.getContentLengthLong());
    }

    private void traceResponse(String tag, int status, @Nullable String contentType, int length) {
        logger.trace("← {} {} Content-Type={} ({} chars)", tag, status, contentType, length);
    }

    /**
     * Used instead of {@link McpSchema#deserializeJsonRpcMessage}, which logs the whole body at DEBUG.
     */
    private McpSchema.JSONRPCMessage parseMessage(String json) throws IOException {
        Map<String, Object> map = jsonMapper.readValue(json, JSON_OBJECT);
        if (map == null) {
            throw new IllegalArgumentException("not a JSON object");
        }
        if (map.get("method") instanceof String) {
            return map.containsKey("id") ? jsonMapper.convertValue(map, McpSchema.JSONRPCRequest.class)
                    : jsonMapper.convertValue(map, McpSchema.JSONRPCNotification.class);
        }
        if (map.containsKey("result") || map.containsKey("error")) {
            return jsonMapper.convertValue(map, McpSchema.JSONRPCResponse.class);
        }
        throw new IllegalArgumentException("not a JSON-RPC request, notification or response");
    }

    private static String describe(McpSchema.JSONRPCMessage message) {
        return switch (message) {
            case McpSchema.JSONRPCRequest request -> "request " + request.method();
            case McpSchema.JSONRPCNotification notification -> "notification " + notification.method();
            case McpSchema.JSONRPCResponse response -> "response " + response.id();
        };
    }

    @Override
    public void destroy() {
        isClosing.set(true);
        try {
            closeGracefully().block();
            super.destroy();
        } finally {
            isClosing.set(false);
        }
    }

    private static final class SessionEntry {
        private final McpStreamableServerSession session;
        private final String owner;
        private long lastUsedNanos;
        private boolean expired;

        SessionEntry(McpStreamableServerSession session, String owner, long nowNanos) {
            this.session = session;
            this.owner = owner;
            this.lastUsedNanos = nowNanos;
        }

        McpStreamableServerSession session() {
            return session;
        }

        String owner() {
            return owner;
        }

        /**
         * @return {@code false} if the session has expired and must not be used any more
         */
        synchronized boolean markUsed(long nowNanos) {
            if (expired) {
                return false;
            }
            lastUsedNanos = nowNanos;
            return true;
        }

        /**
         * @return {@code true} if the session was unused for the given time, so no request can use it any more
         */
        synchronized boolean expire(long nowNanos, long timeoutNanos) {
            if (nowNanos - lastUsedNanos >= timeoutNanos) {
                expired = true;
            }
            return expired;
        }
    }

    /**
     * Per-session SSE transport for server→client messages. Each in-flight client
     * request that triggers an SSE response gets one, as does a listening stream
     * started via GET.
     */
    @NonNullByDefault({})
    private class JavaxStreamableSessionTransport implements McpStreamableServerTransport {

        private final String sessionId;
        private final AsyncContext asyncContext;
        private final PrintWriter writer;
        private final ReentrantLock lock = new ReentrantLock();
        private volatile boolean closed = false;

        JavaxStreamableSessionTransport(String sessionId, AsyncContext asyncContext, PrintWriter writer) {
            this.sessionId = sessionId;
            this.asyncContext = asyncContext;
            this.writer = writer;
        }

        void writeKeepAlive() throws IOException {
            lock.lock();
            try {
                if (closed) {
                    return;
                }
                writer.write(": keep-alive\n\n");
                writer.flush();
                if (writer.checkError()) {
                    throw new IOException("Client disconnected");
                }
            } finally {
                lock.unlock();
            }
        }

        @Override
        public Mono<Void> sendMessage(McpSchema.JSONRPCMessage message) {
            return sendMessage(message, null);
        }

        @Override
        public Mono<Void> sendMessage(McpSchema.JSONRPCMessage message, @Nullable String messageId) {
            return Mono.fromRunnable(() -> {
                if (closed) {
                    return;
                }
                lock.lock();
                try {
                    if (closed) {
                        return;
                    }
                    String jsonText = jsonMapper.writeValueAsString(message);
                    String id = messageId != null ? messageId : sessionId;
                    writer.write("id: " + id + "\n");
                    writer.write("event: " + MESSAGE_EVENT_TYPE + "\n");
                    writer.write("data: " + jsonText + "\n\n");
                    writer.flush();
                    if (writer.checkError()) {
                        throw new IOException("Client disconnected");
                    }
                    logger.debug("← SSE [session {}]: {} ({} chars)", sessionId, describe(message), jsonText.length());
                } catch (Exception e) {
                    logger.debug("Failed to send to session {}: {}", sessionId, e.getMessage());
                    close();
                } finally {
                    lock.unlock();
                }
            });
        }

        @Override
        public <T> T unmarshalFrom(Object data, TypeRef<T> typeRef) {
            return jsonMapper.convertValue(data, typeRef);
        }

        @Override
        public Mono<Void> closeGracefully() {
            return Mono.fromRunnable(this::close);
        }

        @Override
        public void close() {
            lock.lock();
            try {
                if (closed) {
                    return;
                }
                closed = true;
                try {
                    asyncContext.complete();
                } catch (Exception e) {
                    logger.trace("AsyncContext complete for session {}: {}", sessionId, e.getMessage());
                }
            } finally {
                lock.unlock();
            }
        }
    }
}

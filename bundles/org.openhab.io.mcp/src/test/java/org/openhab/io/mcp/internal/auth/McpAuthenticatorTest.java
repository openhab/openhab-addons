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
package org.openhab.io.mcp.internal.auth;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.openhab.core.auth.Authentication;
import org.openhab.core.auth.AuthenticationException;
import org.openhab.core.auth.Role;
import org.openhab.core.auth.UserApiTokenCredentials;
import org.openhab.core.auth.UserRegistry;
import org.slf4j.LoggerFactory;

import com.sun.net.httpserver.HttpServer;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import jakarta.servlet.http.HttpServletRequest;

/**
 * Tests for {@link McpAuthenticator}.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
@ExtendWith(MockitoExtension.class)
class McpAuthenticatorTest {

    private static final String ADMIN_PROBE_URL = "http://localhost:8080/rest/logging/";

    @Mock
    private @Nullable UserRegistry userRegistry;

    @Mock
    private @Nullable HttpClient httpClient;

    @Mock
    private @Nullable HttpServletRequest request;

    private @Nullable McpAuthenticator authenticator;

    @BeforeEach
    void setUp() {
        authenticator = new McpAuthenticator(Objects.requireNonNull(userRegistry), Objects.requireNonNull(httpClient),
                "http://localhost:8080");
    }

    private McpAuthenticator auth() {
        McpAuthenticator a = authenticator;
        assertNotNull(a);
        return a;
    }

    private HttpServletRequest ohTokenRequest() {
        return requestWithBearer("oh.validtoken12345678");
    }

    private HttpServletRequest jwtRequest() {
        return requestWithBearer("eyJhbGciOiJSUzI1NiJ9.jwt.sig");
    }

    private HttpServletRequest requestWithBearer(String token) {
        HttpServletRequest req = Objects.requireNonNull(request);
        when(req.getHeader("Authorization")).thenReturn("Bearer " + token);
        lenient().when(req.getMethod()).thenReturn("POST");
        lenient().when(req.getRequestURI()).thenReturn("/mcp");
        return req;
    }

    private void stubProbe(int status) throws Exception {
        Request jettyRequest = mock(Request.class);
        ContentResponse response = mock(ContentResponse.class);
        when(Objects.requireNonNull(httpClient).newRequest(ADMIN_PROBE_URL)).thenReturn(jettyRequest);
        when(jettyRequest.method(any(HttpMethod.class))).thenReturn(jettyRequest);
        when(jettyRequest.headers(any())).thenReturn(jettyRequest);
        when(jettyRequest.timeout(anyLong(), any(TimeUnit.class))).thenReturn(jettyRequest);
        when(jettyRequest.send()).thenReturn(response);
        when(response.getStatus()).thenReturn(status);
        lenient().when(response.getContentAsString()).thenReturn("{}");
    }

    @Test
    void refusesMoreThanTwentyJwtChecksAtOnce() throws Exception {
        CountDownLatch waiting = new CountDownLatch(20);
        CountDownLatch release = new CountDownLatch(1);
        when(Objects.requireNonNull(httpClient).newRequest(ADMIN_PROBE_URL)).thenAnswer(inv -> {
            waiting.countDown();
            release.await();
            throw new IllegalStateException("no server");
        });
        HttpServletRequest req = jwtRequest();
        ExecutorService executor = Executors.newFixedThreadPool(20);
        try {
            List<Future<@Nullable McpUser>> running = new ArrayList<>();
            for (int i = 0; i < 20; i++) {
                running.add(executor.submit(() -> auth().authenticate(req)));
            }
            assertTrue(waiting.await(10, TimeUnit.SECONDS));

            assertThrows(McpAuthenticator.TokenNotCheckedException.class, () -> auth().authenticate(req));

            release.countDown();
            for (Future<@Nullable McpUser> future : running) {
                assertThrows(ExecutionException.class, () -> future.get(10, TimeUnit.SECONDS));
            }
            assertThrows(McpAuthenticator.TokenNotCheckedException.class, () -> auth().authenticate(req));
            // The refused check never reached openHAB; the one after the release did.
            verify(Objects.requireNonNull(httpClient), times(21)).newRequest(ADMIN_PROBE_URL);
        } finally {
            release.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void testExtractTokenFromBearerHeader() {
        HttpServletRequest req = Objects.requireNonNull(request);
        when(req.getHeader("Authorization")).thenReturn("Bearer oh.mytoken123");
        assertEquals("oh.mytoken123", McpAuthenticator.extractToken(req));
    }

    @Test
    void testExtractTokenFromAltHeader() {
        HttpServletRequest req = Objects.requireNonNull(request);
        when(req.getHeader("Authorization")).thenReturn(null);
        when(req.getHeader("X-OPENHAB-TOKEN")).thenReturn("abc123");
        assertEquals("abc123", McpAuthenticator.extractToken(req));
    }

    @Test
    void testExtractTokenReturnsNullWhenNoHeader() {
        HttpServletRequest req = Objects.requireNonNull(request);
        when(req.getHeader("Authorization")).thenReturn(null);
        when(req.getHeader("X-OPENHAB-TOKEN")).thenReturn(null);
        assertNull(McpAuthenticator.extractToken(req));
    }

    @Test
    void testExtractTokenPrefersBearer() {
        HttpServletRequest req = Objects.requireNonNull(request);
        when(req.getHeader("Authorization")).thenReturn("Bearer oh.preferred");
        assertEquals("oh.preferred", McpAuthenticator.extractToken(req));
    }

    @Test
    void testExtractTokenTrimsWhitespace() {
        HttpServletRequest req = Objects.requireNonNull(request);
        when(req.getHeader("Authorization")).thenReturn("Bearer  oh.token  ");
        assertEquals("oh.token", McpAuthenticator.extractToken(req));
    }

    @Test
    void testAuthenticateOhTokenAdmin() throws Exception {
        HttpServletRequest req = ohTokenRequest();
        when(Objects.requireNonNull(userRegistry).authenticate(any(UserApiTokenCredentials.class)))
                .thenReturn(new Authentication("alice", Role.ADMIN, Role.USER));

        assertEquals(new McpUser("alice", true), auth().authenticate(req));
        verify(Objects.requireNonNull(userRegistry)).authenticate(any(UserApiTokenCredentials.class));
        verifyNoInteractions(Objects.requireNonNull(httpClient));
    }

    @Test
    void testLogsCarryNoPartOfTheToken() throws Exception {
        assumeTrue(LoggerFactory.getILoggerFactory() instanceof LoggerContext, "needs logback");
        Logger logger = (Logger) LoggerFactory.getLogger(McpAuthenticator.class);
        Level previousLevel = logger.getLevel();
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        logger.setLevel(Level.DEBUG);
        try {
            when(Objects.requireNonNull(userRegistry).authenticate(any(UserApiTokenCredentials.class)))
                    .thenReturn(new Authentication("alice", Role.ADMIN));
            assertNotNull(auth().authenticate(ohTokenRequest()));
        } finally {
            logger.detachAppender(appender);
            logger.setLevel(previousLevel);
            appender.stop();
        }

        assertFalse(appender.list.isEmpty());
        for (ILoggingEvent event : appender.list) {
            assertFalse(event.getFormattedMessage().contains("valid"), event.getFormattedMessage());
        }
    }

    @Test
    void testAuthenticateOhTokenNonAdmin() throws Exception {
        HttpServletRequest req = ohTokenRequest();
        when(Objects.requireNonNull(userRegistry).authenticate(any(UserApiTokenCredentials.class)))
                .thenReturn(new Authentication("bob", Role.USER));

        assertEquals(new McpUser("bob", false), auth().authenticate(req));
    }

    @Test
    void testAuthenticateOhTokenFailure() throws Exception {
        HttpServletRequest req = Objects.requireNonNull(request);
        when(req.getHeader("Authorization")).thenReturn("Bearer oh.invalidtoken1234");
        lenient().when(req.getMethod()).thenReturn("POST");
        lenient().when(req.getRequestURI()).thenReturn("/mcp");

        doThrow(new AuthenticationException("bad token")).when(Objects.requireNonNull(userRegistry))
                .authenticate(any(UserApiTokenCredentials.class));

        assertNull(auth().authenticate(req));
    }

    @Test
    void testAuthenticateJwtAdmin() throws Exception {
        HttpServletRequest req = jwtRequest();
        stubProbe(200);

        assertEquals(new McpUser("", true), auth().authenticate(req));
    }

    @Test
    void testAuthenticateJwtNonAdmin() throws Exception {
        HttpServletRequest req = jwtRequest();
        stubProbe(403);

        assertEquals(new McpUser("", false), auth().authenticate(req));
    }

    @Test
    void testAuthenticateJwtTakesUsernameFromSubject() throws Exception {
        String payload = Base64.getUrlEncoder().withoutPadding()
                .encodeToString("{\"sub\":\"carol\",\"role\":[\"user\"]}".getBytes(StandardCharsets.UTF_8));
        HttpServletRequest req = requestWithBearer("eyJhbGciOiJSUzI1NiJ9." + payload + ".sig");
        stubProbe(403);

        assertEquals(new McpUser("carol", false), auth().authenticate(req));
    }

    @ParameterizedTest
    @ValueSource(strings = { "notatoken", "a.b", "a.b.c.d", "a..c", "a.b+c.d", "a.b/c.d" })
    void testTokenThatIsNeitherOhNorJwtIsRejectedWithoutProbing(String token) throws Exception {
        assertNull(auth().authenticate(requestWithBearer(token)));
        verifyNoInteractions(Objects.requireNonNull(httpClient), Objects.requireNonNull(userRegistry));
    }

    @ParameterizedTest
    @ValueSource(strings = { "a.b", "a.!!!.c", "a.e30.c", "a.eyJzdWIiOjF9.c" })
    void testJwtSubjectIsEmptyWhenMissingOrMalformed(String token) {
        assertEquals("", McpAuthenticator.jwtSubject(token));
    }

    @Test
    void testAuthenticateJwtRejectedOn401() throws Exception {
        HttpServletRequest req = jwtRequest();
        stubProbe(401);

        assertNull(auth().authenticate(req));
    }

    /** openHAB sends its 401 without WWW-Authenticate, which the real Jetty client reports as a failed request. */
    @Test
    void testAuthenticateJwtRejectedOn401WithoutChallenge() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/rest/logging/", exchange -> {
            exchange.sendResponseHeaders(401, -1);
            exchange.close();
        });
        server.start();
        HttpClient client = new HttpClient();
        client.start();
        try {
            McpAuthenticator realAuth = new McpAuthenticator(Objects.requireNonNull(userRegistry), client,
                    "http://127.0.0.1:" + server.getAddress().getPort());

            assertNull(realAuth.authenticate(jwtRequest()));
        } finally {
            client.stop();
            server.stop(0);
        }
    }

    @ParameterizedTest
    @ValueSource(ints = { 404, 500, 503 })
    void testJwtIsNotRejectedOnOtherStatus(int status) throws Exception {
        HttpServletRequest req = jwtRequest();
        stubProbe(status);

        assertThrows(McpAuthenticator.TokenNotCheckedException.class, () -> auth().authenticate(req));
    }

    @ParameterizedTest
    @ValueSource(strings = { "Bearer a b", "Bearer ", "Bearer a\tb" })
    void testTokenWithWhitespaceIsRejectedWithoutProbing(String header) throws Exception {
        HttpServletRequest req = Objects.requireNonNull(request);
        when(req.getHeader("Authorization")).thenReturn(header);
        lenient().when(req.getMethod()).thenReturn("POST");
        lenient().when(req.getRequestURI()).thenReturn("/mcp");

        assertNull(auth().authenticate(req));
        verifyNoInteractions(Objects.requireNonNull(httpClient), Objects.requireNonNull(userRegistry));
    }

    @Test
    void testAltHeaderWithWhitespaceIsRejected() {
        HttpServletRequest req = Objects.requireNonNull(request);
        when(req.getHeader("Authorization")).thenReturn(null);
        when(req.getHeader("X-OPENHAB-TOKEN")).thenReturn("a b");
        assertNull(McpAuthenticator.extractToken(req));
    }

    @Test
    void testAuthenticateJwtRestProbeException() throws Exception {
        HttpServletRequest req = Objects.requireNonNull(request);
        when(req.getHeader("Authorization")).thenReturn("Bearer eyJhbGciOiJSUzI1NiJ9.jwt.sig");
        lenient().when(req.getMethod()).thenReturn("POST");
        lenient().when(req.getRequestURI()).thenReturn("/mcp");

        when(Objects.requireNonNull(httpClient).newRequest(anyString()))
                .thenThrow(new RuntimeException("connection refused"));

        assertThrows(McpAuthenticator.TokenNotCheckedException.class, () -> auth().authenticate(req));
        verify(Objects.requireNonNull(httpClient), times(1)).newRequest(anyString());
    }

    @Test
    void testAuthenticateNoTokenReturnsFalse() throws Exception {
        HttpServletRequest req = Objects.requireNonNull(request);
        when(req.getHeader("Authorization")).thenReturn(null);
        when(req.getHeader("X-OPENHAB-TOKEN")).thenReturn(null);
        lenient().when(req.getMethod()).thenReturn("POST");
        lenient().when(req.getRequestURI()).thenReturn("/mcp");

        assertNull(auth().authenticate(req));
    }

    @Test
    void testBaseUrlTrailingSlashNormalized() {
        McpAuthenticator authWithSlash = new McpAuthenticator(Objects.requireNonNull(userRegistry),
                Objects.requireNonNull(httpClient), "http://localhost:8080/");
        assertNotNull(authWithSlash);
    }
}

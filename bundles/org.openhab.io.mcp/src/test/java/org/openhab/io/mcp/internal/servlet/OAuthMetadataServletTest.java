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
package org.openhab.io.mcp.internal.servlet;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.openhab.io.mcp.internal.McpCloudWebhookService;
import org.slf4j.LoggerFactory;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Tests that {@link OAuthMetadataServlet} advertises URLs matching the route a request
 * arrived on.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
class OAuthMetadataServletTest {

    private static final String HOOK_URL = "https://myopenhab.org/api/hooks/abc-123";

    /** A request forwarded by the webhook connector: from loopback, carrying its bundle id. */
    private static HttpServletRequest webhookRequest() {
        return request("myopenhab.org", "127.0.0.1", "org.openhab.io.openhabcloud");
    }

    /** A request straight from a client or reverse proxy. */
    private static HttpServletRequest directRequest(String host) {
        return request(host, "192.168.1.20", null);
    }

    private static HttpServletRequest request(String host, String remoteAddr, @Nullable String openhabSource) {
        HttpServletRequest request = mock(HttpServletRequest.class);
        lenient().when(request.getServerName()).thenReturn(host);
        lenient().when(request.getServerPort()).thenReturn(443);
        lenient().when(request.getScheme()).thenReturn("https");
        lenient().when(request.getRemoteAddr()).thenReturn(remoteAddr);
        lenient().when(request.getHeader("Host")).thenReturn(host);
        lenient().when(request.getHeader("X-Forwarded-Proto")).thenReturn("https");
        lenient().when(request.getHeader("x-openhab-source")).thenReturn(openhabSource);
        return request;
    }

    private static McpCloudWebhookService hook() {
        McpCloudWebhookService hook = mock(McpCloudWebhookService.class);
        when(hook.getPublicUrl()).thenReturn(HOOK_URL);
        lenient().when(hook.deriveBrowserBaseUrl()).thenReturn("https://connect.myopenhab.org");
        return hook;
    }

    @Test
    void webhookRequestGetsHookUrls() {
        var ctx = OAuthMetadataServlet.resolveUrlContext(webhookRequest(), hook());

        assertEquals(HOOK_URL, ctx.resource());
        assertEquals(HOOK_URL, ctx.issuer());
        assertEquals("https://connect.myopenhab.org/auth/authorize", ctx.authorizationEndpoint());
        assertEquals(HOOK_URL + "/oauth/token", ctx.tokenEndpoint());
        assertEquals(HOOK_URL + "/oauth/register", ctx.registrationEndpoint());
    }

    @Test
    void webhookRequestFromIpv6LoopbackGetsHookUrls() {
        var ctx = OAuthMetadataServlet
                .resolveUrlContext(request("myopenhab.org", "0:0:0:0:0:0:0:1", "org.openhab.io.openhabcloud"), hook());

        assertEquals(HOOK_URL, ctx.resource());
    }

    /** A remote client can send the marker header, so it's only trusted from loopback. */
    @Test
    void spoofedSourceHeaderFromRemoteAddressIsIgnored() {
        var ctx = OAuthMetadataServlet
                .resolveUrlContext(request("oh.example.com", "192.168.1.20", "org.openhab.io.openhabcloud"), hook());

        assertEquals("https://oh.example.com/mcp", ctx.resource());
    }

    /** Loopback alone isn't enough — a client on the openHAB host is still direct. */
    @Test
    void loopbackRequestWithoutSourceHeaderIsDirect() {
        var ctx = OAuthMetadataServlet.resolveUrlContext(request("oh.example.com", "127.0.0.1", null), hook());

        assertEquals("https://oh.example.com/mcp", ctx.resource());
    }

    /** A self-hosted cloud may share a hostname with the direct route, so host proves nothing. */
    @Test
    void directRequestSharingTheHookHostIsStillDirect() {
        var ctx = OAuthMetadataServlet.resolveUrlContext(directRequest("myopenhab.org"), hook());

        assertEquals("https://myopenhab.org/mcp", ctx.resource());
    }

    /** Guards the regression: direct requests used to be handed the webhook URL. */
    @Test
    void directRequestGetsRequestDerivedUrlsEvenWhenHookRegistered() {
        var ctx = OAuthMetadataServlet.resolveUrlContext(directRequest("oh.example.com"), hook());

        assertEquals("https://oh.example.com/mcp", ctx.resource());
        assertEquals("https://oh.example.com/mcp", ctx.issuer());
        assertEquals("https://oh.example.com/auth/authorize", ctx.authorizationEndpoint());
        assertEquals("https://oh.example.com/mcp/oauth/token", ctx.tokenEndpoint());
        assertEquals("https://oh.example.com/mcp/oauth/register", ctx.registrationEndpoint());
    }

    @Test
    void directRequestWithNoHookGetsRequestDerivedUrls() {
        var ctx = OAuthMetadataServlet.resolveUrlContext(directRequest("oh.example.com"), null);

        assertEquals("https://oh.example.com/mcp", ctx.resource());
        assertEquals("https://oh.example.com/mcp/oauth/register", ctx.registrationEndpoint());
    }

    @Test
    void protectedResourceMetadataUrlIsAbsoluteForDirectRequests() {
        assertEquals("https://oh.example.com/mcp/.well-known/oauth-protected-resource",
                OAuthMetadataServlet.protectedResourceMetadataUrl(directRequest("oh.example.com"), null));
    }

    @Test
    void protectedResourceMetadataUrlUsesHookForWebhookRequests() {
        assertEquals(HOOK_URL + "/.well-known/oauth-protected-resource",
                OAuthMetadataServlet.protectedResourceMetadataUrl(webhookRequest(), hook()));
    }

    @Test
    void unregisteredHookFallsBackToRequestUrls() {
        McpCloudWebhookService hook = mock(McpCloudWebhookService.class);
        when(hook.getPublicUrl()).thenReturn(null);

        var ctx = OAuthMetadataServlet.resolveUrlContext(directRequest("oh.example.com"), hook);

        assertEquals("https://oh.example.com/mcp", ctx.resource());
    }

    @Test
    void forwardedHostFromAReverseProxyIsUsed() {
        HttpServletRequest request = directRequest("openhab.lan");
        when(request.getHeader("X-Forwarded-Host")).thenReturn("oh.example.net");

        var ctx = OAuthMetadataServlet.resolveUrlContext(request, null);

        assertEquals("https://oh.example.net/mcp", ctx.resource());
    }

    @Test
    void firstOfSeveralForwardedHostsIsUsed() {
        HttpServletRequest request = directRequest("openhab.lan");
        when(request.getHeader("X-Forwarded-Host")).thenReturn("oh.example.net:8443, proxy.lan");

        var ctx = OAuthMetadataServlet.resolveUrlContext(request, null);

        assertEquals("https://oh.example.net:8443/mcp", ctx.resource());
    }

    @Test
    void firstOfSeveralForwardedProtosIsUsed() {
        HttpServletRequest request = directRequest("oh.example.net");
        when(request.getScheme()).thenReturn("http");
        when(request.getHeader("X-Forwarded-Proto")).thenReturn("https, http");

        var ctx = OAuthMetadataServlet.resolveUrlContext(request, null);

        assertEquals("https://oh.example.net/mcp", ctx.resource());
    }

    @Test
    void malformedForwardedHostFallsBackToServerName() {
        HttpServletRequest request = directRequest("oh.example.com");
        when(request.getHeader("X-Forwarded-Host")).thenReturn("evil.example.net\"/x");

        var ctx = OAuthMetadataServlet.resolveUrlContext(request, null);

        assertEquals("https://oh.example.com/mcp", ctx.resource());
    }

    @Test
    void metadataIsNotStoredByCaches() throws Exception {
        HttpServletRequest request = directRequest("oh.example.com");
        when(request.getRequestURI()).thenReturn(OAuthMetadataServlet.PATH_PROTECTED_RESOURCE);
        HttpServletResponse response = mock(HttpServletResponse.class);
        when(response.getWriter()).thenReturn(new PrintWriter(new StringWriter()));

        new OAuthMetadataServlet(null).doGet(request, response);

        verify(response).setHeader("Cache-Control", "no-store");
        verify(response, never()).setHeader(eq("Cache-Control"), contains("public"));
    }

    @Test
    void loginMetadataIsUnavailableWhileTheBrowserUrlIsUnknown() throws Exception {
        McpCloudWebhookService hook = hook();
        when(hook.deriveBrowserBaseUrl()).thenReturn(null);
        HttpServletRequest request = webhookRequest();
        when(request.getRequestURI()).thenReturn(OAuthMetadataServlet.PATH_AUTH_SERVER);
        HttpServletResponse response = mock(HttpServletResponse.class);

        new OAuthMetadataServlet(hook).doGet(request, response);

        verify(response).setHeader(eq("Retry-After"), anyString());
        verify(response).sendError(eq(HttpServletResponse.SC_SERVICE_UNAVAILABLE), anyString());
    }

    /** The webhook route must keep working with the loopback and source-header check. */
    @Test
    void webhookMetadataResponseUsesHookUrls() throws Exception {
        HttpServletRequest request = webhookRequest();
        when(request.getRequestURI()).thenReturn(OAuthMetadataServlet.PATH_AUTH_SERVER);
        StringWriter body = new StringWriter();
        HttpServletResponse response = mock(HttpServletResponse.class);
        when(response.getWriter()).thenReturn(new PrintWriter(body));

        List<String> log = logOf(() -> new OAuthMetadataServlet(hook()).doGet(request, response));

        assertTrue(log.stream().noneMatch(line -> line.contains(HOOK_URL)), log.toString());
        assertTrue(log.contains("OAuth metadata GET " + OAuthMetadataServlet.PATH_AUTH_SERVER + " -> 200"),
                log.toString());
        assertTrue(body.toString().contains("\"issuer\":\"" + HOOK_URL + "\""), body.toString());
        verify(response).setHeader("Cache-Control", "no-store");
    }

    private static List<String> logOf(Executable call) throws Exception {
        assumeTrue(LoggerFactory.getILoggerFactory() instanceof LoggerContext, "needs logback");
        Logger logger = (Logger) LoggerFactory.getLogger(OAuthMetadataServlet.class);
        Level previousLevel = logger.getLevel();
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        logger.setLevel(Level.TRACE);
        try {
            call.execute();
        } catch (Throwable e) {
            throw new AssertionError(e);
        } finally {
            logger.detachAppender(appender);
            logger.setLevel(previousLevel);
            appender.stop();
        }
        return appender.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
    }
}

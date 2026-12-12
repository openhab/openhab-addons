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
package org.openhab.binding.volvocars.internal.servlet;

import static java.util.Objects.requireNonNull;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.security.cert.CertificateExpiredException;
import java.util.Arrays;
import java.util.Map;

import javax.net.ssl.SSLHandshakeException;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.MockedStatic;
import org.openhab.binding.volvocars.internal.api.VolvoCarsException;
import org.openhab.binding.volvocars.internal.handler.AccountHandler;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ThingUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Tests the Volvo Cars authorization servlet and its redirect URL parsing.
 *
 * @author Michael Weger - Initial contribution
 * @author Leo Siepel - OAuth error disclosure regression test
 */
@NonNullByDefault
class VolvoCarsAuthServletTest {

    @Test
    void parsesCodeAndStateFromRedirectedUrl() {
        Map<String, String> query = VolvoCarsAuthServlet
                .parseQuery(" https://example.org/volvocars?code=abc%2Fdef&state=xyz-123 ");

        assertEquals("abc/def", query.get("code"));
        assertEquals("xyz-123", query.get("state"));
    }

    @Test
    void handlesMissingOrInvalidInput() {
        assertTrue(VolvoCarsAuthServlet.parseQuery(null).isEmpty());
        assertTrue(VolvoCarsAuthServlet.parseQuery("").isEmpty());
        assertTrue(VolvoCarsAuthServlet.parseQuery("https://example.org/volvocars").isEmpty());
        assertTrue(VolvoCarsAuthServlet.parseQuery("not a url").isEmpty());
    }

    @ParameterizedTest
    @CsvSource({ "false, invalid_scope, invalid_scope, Check the client ID",
            "true, unauthorized_client, unauthorized_client, Check the client ID",
            "false, provider-error, unrecognized, Check the client ID",
            "true, access_denied, access_denied, Volvo ID authorization was cancelled or denied." })
    void rejectedRedirectUsesSafePageAndLog(boolean pastedUrl, String error, String loggedError, String pageHint)
            throws Exception {
        String description = "provider-description";
        HttpServletRequest request = requireNonNull(mock(HttpServletRequest.class));
        HttpServletResponse response = requireNonNull(mock(HttpServletResponse.class));
        StringWriter body = new StringWriter();
        when(response.getWriter()).thenReturn(new PrintWriter(body));
        Logger logger = requireNonNull(mock(Logger.class));
        VolvoCarsAuthServlet servlet = createServlet(logger);

        if (pastedUrl) {
            when(request.getParameter("redirectedUrl"))
                    .thenReturn("https://example.org/callback?error=" + error + "&error_description=" + description);
            servlet.doPost(request, response);
        } else {
            when(request.getParameter("error")).thenReturn(error);
            when(request.getParameter("error_description")).thenReturn(description);
            servlet.doGet(request, response);
        }

        assertTrue(body.toString().contains(pageHint));
        assertFalse(body.toString().contains(error));
        assertFalse(body.toString().contains(description));
        assertFalse(body.toString().contains("client secret"));
        verify(logger).debug("Volvo ID authorization redirect error: {}", loggedError);
        assertLogOmits(logger, description);
        if ("unrecognized".equals(loggedError)) {
            assertLogOmits(logger, error);
        }
    }

    @Test
    void authorizationStartFailureUsesFixedConflictMessage() throws Exception {
        ThingUID uid = new ThingUID("volvocars:account:test");
        Bridge thing = requireNonNull(mock(Bridge.class));
        when(thing.getUID()).thenReturn(uid);
        AccountHandler account = requireNonNull(mock(AccountHandler.class));
        when(account.getThing()).thenReturn(thing);
        when(account.createAuthorizationUrl()).thenThrow(new VolvoCarsException("Internal account details"));
        HttpServletRequest request = requireNonNull(mock(HttpServletRequest.class));
        when(request.getParameter("authorize")).thenReturn(uid.getAsString());
        HttpServletResponse response = requireNonNull(mock(HttpServletResponse.class));
        VolvoCarsAuthServlet servlet = new VolvoCarsAuthServlet();
        servlet.register(account);

        servlet.doGet(request, response);

        verify(response).sendError(HttpServletResponse.SC_CONFLICT,
                "The Volvo Cars account is not configured for authorization.");
    }

    @Test
    void authorizationFailureDoesNotExposeOAuthErrorDetails() throws Exception {
        String code = "authorization-code";
        String state = "pending-state";
        String diagnostic = "Upstream OAuth diagnostic";
        Bridge thing = requireNonNull(mock(Bridge.class));
        when(thing.getUID()).thenReturn(new ThingUID("volvocars:account:test"));

        AccountHandler account = requireNonNull(mock(AccountHandler.class));
        when(account.getThing()).thenReturn(thing);
        when(account.isPendingAuthorization(state)).thenReturn(true);
        doThrow(new VolvoCarsException(diagnostic, HttpServletResponse.SC_BAD_REQUEST, false)).when(account)
                .authorize(code, state);

        HttpServletRequest request = requireNonNull(mock(HttpServletRequest.class));
        when(request.getParameter("code")).thenReturn(code);
        when(request.getParameter("state")).thenReturn(state);

        HttpServletResponse response = requireNonNull(mock(HttpServletResponse.class));
        StringWriter body = new StringWriter();
        when(response.getWriter()).thenReturn(new PrintWriter(body));

        VolvoCarsAuthServlet servlet = new VolvoCarsAuthServlet();
        servlet.register(account);
        servlet.doGet(request, response);

        assertTrue(body.toString().contains("Check the client ID, client secret, and redirect URI"));
        assertTrue(body.toString().contains("See the openHAB log for details."));
        assertFalse(body.toString().contains(diagnostic));
    }

    @Test
    void callbackLogsTransportCauseTypesWithoutMessages() throws Exception {
        String code = "authorization-code";
        String state = "pending-state";
        ThingUID uid = new ThingUID("volvocars:account:test");
        Bridge thing = requireNonNull(mock(Bridge.class));
        when(thing.getUID()).thenReturn(uid);
        AccountHandler account = requireNonNull(mock(AccountHandler.class));
        when(account.getThing()).thenReturn(thing);
        when(account.isPendingAuthorization(state)).thenReturn(true);

        SSLHandshakeException handshake = new SSLHandshakeException("Transport diagnostic");
        handshake.initCause(new CertificateExpiredException("Certificate diagnostic"));
        VolvoCarsException failure = new VolvoCarsException("Volvo ID token request failed", handshake);
        doThrow(failure).when(account).authorize(code, state);

        HttpServletRequest request = requireNonNull(mock(HttpServletRequest.class));
        when(request.getParameter("code")).thenReturn(code);
        when(request.getParameter("state")).thenReturn(state);
        HttpServletResponse response = requireNonNull(mock(HttpServletResponse.class));
        StringWriter body = new StringWriter();
        when(response.getWriter()).thenReturn(new PrintWriter(body));
        Logger logger = requireNonNull(mock(Logger.class));
        when(logger.isDebugEnabled()).thenReturn(true);
        VolvoCarsAuthServlet servlet = createServlet(logger);
        servlet.register(account);

        servlet.doGet(request, response);

        assertFalse(body.toString().contains("CertificateExpiredException"));
        verify(logger).debug("Authorization of {} failed: {}{}", uid, "Volvo ID token request failed",
                " (caused by SSLHandshakeException -> CertificateExpiredException)");
        assertLogOmits(logger, "Transport diagnostic", "Certificate diagnostic");
    }

    private static void assertLogOmits(Logger logger, String... sensitiveValues) {
        var arguments = mockingDetails(logger).getInvocations().stream()
                .flatMap(invocation -> Arrays.stream(invocation.getArguments())).toList();
        assertFalse(arguments.stream().anyMatch(Throwable.class::isInstance), "Log contains an exception object");
        for (String value : sensitiveValues) {
            assertFalse(arguments.stream().map(String::valueOf).anyMatch(argument -> argument.contains(value)),
                    "Log contains a sensitive OAuth detail");
        }
    }

    private static VolvoCarsAuthServlet createServlet(Logger logger) {
        try (MockedStatic<LoggerFactory> factory = mockStatic(LoggerFactory.class)) {
            factory.when(() -> LoggerFactory.getLogger(VolvoCarsAuthServlet.class)).thenReturn(logger);
            return new VolvoCarsAuthServlet();
        }
    }
}

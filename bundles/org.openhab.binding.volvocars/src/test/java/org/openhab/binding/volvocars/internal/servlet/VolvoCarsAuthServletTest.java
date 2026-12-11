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
import java.util.Map;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.volvocars.internal.api.VolvoCarsException;
import org.openhab.binding.volvocars.internal.handler.AccountHandler;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ThingUID;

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

        assertTrue(body.toString().contains("Volvo ID authorization failed. Please start again."));
        assertFalse(body.toString().contains(diagnostic));
    }
}

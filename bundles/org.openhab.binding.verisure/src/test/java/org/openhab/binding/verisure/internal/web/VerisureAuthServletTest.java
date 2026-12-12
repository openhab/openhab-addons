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
package org.openhab.binding.verisure.internal.web;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.verisure.internal.api.VerisureAuthManager.AuthState;
import org.openhab.binding.verisure.internal.handler.VerisureBridgeHandler;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ThingUID;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Unit tests for {@link VerisureAuthServlet}.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
class VerisureAuthServletTest {

    private static final String TEMPLATE = "<html>${messages}${bridges}</html>";

    @Test
    void doGetRendersEscapedBridgeInfo() throws Exception {
        VerisureAuthService service = mock(VerisureAuthService.class);
        VerisureBridgeHandler bridgeHandler = mock(VerisureBridgeHandler.class);
        Bridge bridge = mock(Bridge.class);

        when(bridge.getUID()).thenReturn(new ThingUID("verisure:bridge:home"));
        when(bridge.getLabel()).thenReturn("<script>alert(1)</script>");
        when(bridgeHandler.getThing()).thenReturn(bridge);
        when(bridgeHandler.getConfiguredUsername()).thenReturn("user@example.com");
        when(bridgeHandler.getAuthState()).thenReturn(AuthState.MFA_AWAITING_CODE);
        when(bridgeHandler.getAuthStatusMessage()).thenReturn("Waiting for OTP");
        when(service.getBridges()).thenReturn(List.of(bridgeHandler));

        VerisureAuthServlet servlet = new VerisureAuthServlet(service, TEMPLATE);
        HttpServletRequest req = mock(HttpServletRequest.class);
        HttpServletResponse resp = mock(HttpServletResponse.class);
        StringWriter writer = new StringWriter();
        when(resp.getWriter()).thenReturn(new PrintWriter(writer));

        servlet.doGet(req, resp);

        String html = writer.toString();
        assertTrue(html.contains("&lt;script&gt;alert(1)&lt;/script&gt;"));
        assertFalse(html.contains("<script>alert(1)</script>"));
        assertTrue(html.contains("MFA_AWAITING_CODE"));
    }

    @Test
    void doPostRejectsInvalidCsrfToken() throws Exception {
        VerisureAuthService service = mock(VerisureAuthService.class);
        when(service.getBridges()).thenReturn(List.of());

        VerisureAuthServlet servlet = new VerisureAuthServlet(service, TEMPLATE);
        HttpServletRequest req = mock(HttpServletRequest.class);
        HttpServletResponse resp = mock(HttpServletResponse.class);
        when(req.getParameter("csrfToken")).thenReturn("wrong-token");
        StringWriter writer = new StringWriter();
        when(resp.getWriter()).thenReturn(new PrintWriter(writer));

        servlet.doPost(req, resp);

        verify(resp).setStatus(HttpServletResponse.SC_FORBIDDEN);
        assertTrue(writer.toString().contains("Invalid or missing CSRF token"));
    }

    @Test
    void doPostDispatchesValidateMfaWithValidCsrfToken() throws Exception {
        VerisureAuthService service = mock(VerisureAuthService.class);
        VerisureBridgeHandler bridgeHandler = mock(VerisureBridgeHandler.class);
        when(service.getBridge("verisure:bridge:home")).thenReturn(bridgeHandler);
        when(service.getBridges()).thenReturn(List.of());

        VerisureAuthServlet servlet = new VerisureAuthServlet(service, TEMPLATE);
        HttpServletRequest req = mock(HttpServletRequest.class);
        HttpServletResponse resp = mock(HttpServletResponse.class);
        when(req.getParameter("csrfToken")).thenReturn(servlet.getCsrfToken());
        when(req.getParameter("bridgeUid")).thenReturn("verisure:bridge:home");
        when(req.getParameter("action")).thenReturn("validate-mfa");
        when(req.getParameter("code")).thenReturn("123456");
        StringWriter writer = new StringWriter();
        when(resp.getWriter()).thenReturn(new PrintWriter(writer));

        servlet.doPost(req, resp);

        verify(bridgeHandler).submitMfaCode("123456");
        assertTrue(writer.toString().contains("MFA verification succeeded"));
    }
}

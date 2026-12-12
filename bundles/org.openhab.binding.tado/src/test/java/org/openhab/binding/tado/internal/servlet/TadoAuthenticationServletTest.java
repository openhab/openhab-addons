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
package org.openhab.binding.tado.internal.servlet;

import static java.util.Objects.requireNonNull;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.io.PrintWriter;
import java.io.StringWriter;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.tado.internal.handler.TadoHandlerFactory;
import org.openhab.core.auth.client.oauth2.OAuthException;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Tests the Tado authentication servlet.
 *
 * @author Leo Siepel - Initial contribution
 */
@NonNullByDefault
class TadoAuthenticationServletTest {

    @Test
    void oauthFailureDoesNotExposeInternalDetails() throws Exception {
        String user = "test-user";
        String diagnostic = "Internal OAuth diagnostic";
        TadoHandlerFactory factory = requireNonNull(mock(TadoHandlerFactory.class));
        when(factory.hasOAuthClientService(user)).thenReturn(true);
        when(factory.getDeviceCodeResponse(user)).thenThrow(new OAuthException(diagnostic));

        HttpServletRequest request = requireNonNull(mock(HttpServletRequest.class));
        when(request.getParameter("oauth")).thenReturn("start");
        when(request.getParameter("user")).thenReturn(user);

        HttpServletResponse response = requireNonNull(mock(HttpServletResponse.class));
        StringWriter body = new StringWriter();
        when(response.getWriter()).thenReturn(new PrintWriter(body));

        new TadoAuthenticationServlet(factory).doGet(request, response);

        assertTrue(body.toString().contains("Unable to start Tado authentication. Please try again."));
        assertFalse(body.toString().contains(diagnostic));
    }
}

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
package org.openhab.binding.ring.internal;

import static java.util.Objects.requireNonNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.*;
import static org.openhab.binding.ring.RingBindingConstants.SERVLET_VIDEO_PATH;

import java.io.PrintWriter;
import java.io.StringWriter;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.core.io.rest.auth.AnonymousUserSecurityContext;
import org.openhab.core.io.rest.auth.AuthFilter;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.ws.rs.core.SecurityContext;

/**
 * Verifies openHAB API Security for the Ring video index and downloads.
 *
 * @author Leo Siepel - Initial contribution
 */
@NonNullByDefault
class RingVideoServletTest {
    @Test
    void unauthorizedRequestsCannotReachTheIndexOrFileLookup() throws Exception {
        RingVideoServlet servlet = new RingVideoServlet(mock(AuthFilter.class));
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.isSecure()).thenReturn(true);
        HttpServletResponse response = mock(HttpServletResponse.class);

        servlet.doGet(request, response);

        verify(response).setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        verify(request, never()).getRequestURI();
    }

    @Test
    void forbidsAuthenticatedRequestsWithoutARecordingRole() throws Exception {
        AuthFilter authFilter = requireNonNull(mock(AuthFilter.class));
        RingVideoServlet servlet = new RingVideoServlet(authFilter);
        HttpServletRequest request = requireNonNull(mock(HttpServletRequest.class));
        HttpServletResponse response = requireNonNull(mock(HttpServletResponse.class));
        when(request.isSecure()).thenReturn(true);
        when(authFilter.getSecurityContext(request, false)).thenReturn(mock(SecurityContext.class));

        servlet.doGet(request, response);

        verify(response).setStatus(HttpServletResponse.SC_FORBIDDEN);
        verify(request, never()).getRequestURI();
    }

    @Test
    void implicitUserRoleCanReadIndexOverHttp() throws Exception {
        AuthFilter authFilter = mock(AuthFilter.class);
        RingVideoServlet servlet = new RingVideoServlet(authFilter);
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getRequestURI()).thenReturn(SERVLET_VIDEO_PATH);
        when(authFilter.getSecurityContext(request, false)).thenReturn(new AnonymousUserSecurityContext());
        HttpServletResponse response = mock(HttpServletResponse.class);
        StringWriter output = new StringWriter();
        when(response.getWriter()).thenReturn(new PrintWriter(output));

        servlet.doGet(request, response);

        verify(response).setStatus(HttpServletResponse.SC_OK);
        assertTrue(output.toString().contains("Available video files"));
    }
}

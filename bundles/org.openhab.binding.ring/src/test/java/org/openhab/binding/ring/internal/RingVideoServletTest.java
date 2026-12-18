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
import java.nio.file.Files;
import java.nio.file.Path;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.openhab.core.auth.AuthenticationException;
import org.openhab.core.auth.Role;
import org.openhab.core.io.rest.auth.AnonymousUserSecurityContext;
import org.openhab.core.io.rest.auth.AuthFilter;
import org.openhab.core.thing.ThingUID;

import jakarta.servlet.ServletOutputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.ws.rs.core.HttpHeaders;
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

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = { HttpHeaders.AUTHORIZATION, "X-OPENHAB-TOKEN" })
    void rejectsHttpRequestsThatRequireHttps(@Nullable String credentialHeader) throws Exception {
        AuthFilter authFilter = requireNonNull(mock(AuthFilter.class));
        RingVideoServlet servlet = new RingVideoServlet(authFilter);
        HttpServletRequest request = requireNonNull(mock(HttpServletRequest.class));
        HttpServletResponse response = requireNonNull(mock(HttpServletResponse.class));
        StringWriter body = new StringWriter();
        when(response.getWriter()).thenReturn(new PrintWriter(body));
        if (credentialHeader != null) {
            when(request.getHeader(credentialHeader)).thenReturn("test-credentials");
        }

        servlet.doGet(request, response);

        verify(response).setStatus(HttpServletResponse.SC_FORBIDDEN);
        verify(response, never()).setHeader(eq(HttpHeaders.WWW_AUTHENTICATE), anyString());
        assertTrue(body.toString().contains("HTTPS is required"));
        verify(request, never()).getRequestURI();
        if (credentialHeader == null) {
            verify(authFilter).getSecurityContext(request, false);
        } else {
            verifyNoInteractions(authFilter);
        }
    }

    @Test
    void challengesWhenHttpsAuthenticationFails() throws Exception {
        AuthFilter authFilter = requireNonNull(mock(AuthFilter.class));
        RingVideoServlet servlet = new RingVideoServlet(authFilter);
        HttpServletRequest request = requireNonNull(mock(HttpServletRequest.class));
        HttpServletResponse response = requireNonNull(mock(HttpServletResponse.class));
        when(request.isSecure()).thenReturn(true);
        when(authFilter.getSecurityContext(request, false))
                .thenThrow(new AuthenticationException("Invalid credentials"));

        servlet.doGet(request, response);

        verify(response).setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        verify(response).setHeader(eq(HttpHeaders.WWW_AUTHENTICATE), startsWith("Basic "));
        verify(request, never()).getRequestURI();
    }

    @ParameterizedTest
    @ValueSource(strings = { Role.USER, Role.ADMIN })
    void downloadsRecordingsOverHttpsWithoutGrantingCrossOriginAccess(String role, @TempDir Path tempDir)
            throws Exception {
        AuthFilter authFilter = requireNonNull(mock(AuthFilter.class));
        RingVideoServlet servlet = registerRecording(authFilter, tempDir);
        SecurityContext context = requireNonNull(mock(SecurityContext.class));
        when(context.isUserInRole(role)).thenReturn(true);
        HttpServletRequest request = requireNonNull(mock(HttpServletRequest.class));
        when(request.isSecure()).thenReturn(true);
        when(request.getRequestURI()).thenReturn(SERVLET_VIDEO_PATH + "/video%2601.mp4");
        when(authFilter.getSecurityContext(request, false)).thenReturn(context);
        HttpServletResponse response = requireNonNull(mock(HttpServletResponse.class));
        when(response.getOutputStream()).thenReturn(mock(ServletOutputStream.class));

        servlet.doGet(request, response);

        verify(response).setHeader("Content-Disposition", "attachment; filename=video%2601.mp4");
        verify(response).setContentLength(3);
        verify(response, never()).setHeader(eq("Access-Control-Allow-Origin"), anyString());
    }

    @ParameterizedTest
    @CsvSource({ "'/', 404", "/..%2Fvideo%2601.mp4, 404", "/bad%00.mp4, 400" })
    void rejectsPathsThatDoNotNameARecording(String suffix, int status, @TempDir Path tempDir) throws Exception {
        AuthFilter authFilter = requireNonNull(mock(AuthFilter.class));
        RingVideoServlet servlet = registerRecording(authFilter, tempDir);
        HttpServletRequest request = requireNonNull(mock(HttpServletRequest.class));
        when(request.getRequestURI()).thenReturn(SERVLET_VIDEO_PATH + suffix);
        when(authFilter.getSecurityContext(request, false)).thenReturn(new AnonymousUserSecurityContext());
        HttpServletResponse response = requireNonNull(mock(HttpServletResponse.class));

        servlet.doGet(request, response);

        verify(response).sendError(status);
        verify(response, never()).getOutputStream();
    }

    @Test
    void implicitUserRoleCanReadIndexOverHttp(@TempDir Path tempDir) throws Exception {
        AuthFilter authFilter = mock(AuthFilter.class);
        RingVideoServlet servlet = registerRecording(authFilter, tempDir);
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getRequestURI()).thenReturn(SERVLET_VIDEO_PATH);
        when(authFilter.getSecurityContext(request, false)).thenReturn(new AnonymousUserSecurityContext());
        HttpServletResponse response = mock(HttpServletResponse.class);
        StringWriter output = new StringWriter();
        when(response.getWriter()).thenReturn(new PrintWriter(output));

        servlet.doGet(request, response);

        verify(response).setStatus(HttpServletResponse.SC_OK);
        assertTrue(output.toString().contains("Available video files"));
        assertTrue(output.toString().contains(">video&amp;01.mp4</a>"));
    }

    private RingVideoServlet registerRecording(AuthFilter authFilter, Path tempDir) throws Exception {
        RingVideoServlet servlet = new RingVideoServlet(authFilter,
                new RingVideoStorage(tempDir.resolve("conf"), tempDir.resolve("userdata")));
        Path recordings = Files.createDirectory(tempDir.resolve("recordings"));
        Files.write(recordings.resolve("video&01.mp4"), new byte[] { 1, 2, 3 });
        servlet.addVideoStoragePath(new ThingUID("ring", "account", "test"), recordings.toString());
        return servlet;
    }
}

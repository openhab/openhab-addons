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
package org.openhab.binding.unifi.internal.protect.media;

import static java.util.Objects.requireNonNull;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.io.PrintWriter;
import java.io.StringWriter;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.util.ssl.SslContextFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.openhab.core.auth.Role;
import org.openhab.core.io.net.http.HttpClientFactory;
import org.openhab.core.io.rest.auth.AnonymousUserSecurityContext;
import org.openhab.core.io.rest.auth.AuthFilter;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.SecurityContext;

/**
 * Verifies that snapshots and WebRTC signaling are protected and RTSP is bound to loopback.
 *
 * @author Leo Siepel - Initial contribution
 */
@NonNullByDefault
class MediaAuthorizationTest {
    @Test
    void rejectsUnauthenticatedPlaybackAndSnapshotRequests() throws Exception {
        assertMediaDenied(null, HttpServletResponse.SC_UNAUTHORIZED);
    }

    @Test
    void rejectsAuthenticatedPlaybackAndSnapshotRequestsWithoutAnAllowedRole() throws Exception {
        assertMediaDenied(mock(SecurityContext.class), HttpServletResponse.SC_FORBIDDEN);
    }

    private void assertMediaDenied(@Nullable SecurityContext context, int expectedStatus) throws Exception {
        AuthFilter authFilter = requireNonNull(mock(AuthFilter.class));
        HttpClientFactory clientFactory = requireNonNull(mock(HttpClientFactory.class));
        when(clientFactory.createHttpClient(eq("unifiProtectPlay"), any(SslContextFactory.Client.class)))
                .thenReturn(mock(HttpClient.class));
        UnifiMediaService mediaService = requireNonNull(mock(UnifiMediaService.class));
        PlayStreamServlet play = new PlayStreamServlet(mediaService, clientFactory, authFilter);
        ImageServlet image = new ImageServlet(mediaService, authFilter);
        HttpServletRequest request = requireNonNull(mock(HttpServletRequest.class));
        when(request.isSecure()).thenReturn(true);
        when(request.getPathInfo()).thenReturn("/unifi:camera:home:frontdoor");
        if (context != null) {
            when(request.getHeader(HttpHeaders.AUTHORIZATION)).thenReturn("Bearer test-token");
            when(authFilter.getSecurityContext(request, false)).thenReturn(context);
        }
        HttpServletResponse playResponse = requireNonNull(mock(HttpServletResponse.class));
        HttpServletResponse imageResponse = requireNonNull(mock(HttpServletResponse.class));

        play.doPost(request, playResponse);
        image.doGet(request, imageResponse);

        requireNonNull(verify(playResponse)).setStatus(expectedStatus);
        requireNonNull(verify(imageResponse)).setStatus(expectedStatus);
        verifyNoInteractions(mediaService);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = { HttpHeaders.AUTHORIZATION, "X-OPENHAB-TOKEN" })
    void rejectsHttpRequestsThatRequireHttps(@Nullable String credentialHeader) throws Exception {
        AuthFilter authFilter = requireNonNull(mock(AuthFilter.class));
        HttpServletRequest request = requireNonNull(mock(HttpServletRequest.class));
        HttpServletResponse response = requireNonNull(mock(HttpServletResponse.class));
        StringWriter body = new StringWriter();
        when(response.getWriter()).thenReturn(new PrintWriter(body));
        when(request.isSecure()).thenReturn(false);
        if (credentialHeader != null) {
            when(request.getHeader(credentialHeader)).thenReturn("test-credentials");
        }

        assertFalse(MediaRequestAuthorization.authorize(authFilter, request, response));

        verify(response).setStatus(HttpServletResponse.SC_FORBIDDEN);
        verify(response, never()).setHeader(eq(HttpHeaders.WWW_AUTHENTICATE), anyString());
        assertEquals("HTTPS is required", body.toString());
        if (credentialHeader == null) {
            verify(authFilter).getSecurityContext(request, false);
        } else {
            verifyNoInteractions(authFilter);
        }
    }

    @Test
    void challengesMalformedBasicCredentialsOverHttps() throws Exception {
        AuthFilter authFilter = requireNonNull(mock(AuthFilter.class));
        HttpServletRequest request = requireNonNull(mock(HttpServletRequest.class));
        HttpServletResponse response = requireNonNull(mock(HttpServletResponse.class));
        when(request.isSecure()).thenReturn(true);
        when(request.getHeader(HttpHeaders.AUTHORIZATION)).thenReturn("Basic %");
        when(authFilter.getSecurityContext(request, false)).thenThrow(new IllegalArgumentException());

        assertFalse(MediaRequestAuthorization.authorize(authFilter, request, response));

        verify(response).setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        verify(response).setHeader(eq(HttpHeaders.WWW_AUTHENTICATE), startsWith("Basic "));
    }

    @ParameterizedTest
    @ValueSource(strings = { Role.USER, Role.ADMIN })
    void acceptsAuthorizedRolesOverHttps(String role) throws Exception {
        AuthFilter authFilter = requireNonNull(mock(AuthFilter.class));
        HttpServletRequest request = requireNonNull(mock(HttpServletRequest.class));
        HttpServletResponse response = requireNonNull(mock(HttpServletResponse.class));
        SecurityContext context = requireNonNull(mock(SecurityContext.class));
        when(context.isUserInRole(role)).thenReturn(true);
        when(request.isSecure()).thenReturn(true);
        when(request.getHeader(HttpHeaders.AUTHORIZATION)).thenReturn("Bearer test-token");
        when(authFilter.getSecurityContext(request, false)).thenReturn(context);

        assertTrue(MediaRequestAuthorization.authorize(authFilter, request, response));
    }

    @Test
    void keepsAnonymousMediaAccessOverHttpWhenCoreAllowsIt() throws Exception {
        AuthFilter authFilter = requireNonNull(mock(AuthFilter.class));
        HttpServletRequest request = requireNonNull(mock(HttpServletRequest.class));
        HttpServletResponse response = requireNonNull(mock(HttpServletResponse.class));
        when(request.isSecure()).thenReturn(false);
        when(authFilter.getSecurityContext(request, false)).thenReturn(new AnonymousUserSecurityContext());

        assertTrue(MediaRequestAuthorization.authorize(authFilter, request, response));
    }

    @Test
    void bindsRtspToLoopback() {
        String config = new Go2RtcConfigBuilder("127.0.0.1", 1984).rtspListen(8554).build();

        assertTrue(config.contains("rtsp:\n  listen: \"127.0.0.1:8554\""));
    }
}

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
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.*;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.util.ssl.SslContextFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.openhab.core.auth.Role;
import org.openhab.core.io.net.http.HttpClientFactory;
import org.openhab.core.io.rest.auth.AnonymousUserSecurityContext;
import org.openhab.core.io.rest.auth.AuthFilter;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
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
        if (context != null) {
            when(request.getHeader("Authorization")).thenReturn("Bearer test-token");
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
    @ValueSource(strings = { Role.USER, Role.ADMIN })
    void acceptsAuthorizedRolesOverHttps(String role) throws Exception {
        AuthFilter authFilter = requireNonNull(mock(AuthFilter.class));
        HttpServletRequest request = requireNonNull(mock(HttpServletRequest.class));
        HttpServletResponse response = requireNonNull(mock(HttpServletResponse.class));
        SecurityContext context = requireNonNull(mock(SecurityContext.class));
        when(context.isUserInRole(role)).thenReturn(true);
        when(request.isSecure()).thenReturn(true);
        when(request.getHeader("Authorization")).thenReturn("Bearer test-token");
        when(authFilter.getSecurityContext(request, false)).thenReturn(context);

        assertTrue(MediaRequestAuthorization.authorize(authFilter, request, response));
    }

    @Test
    void keepsAnonymousMediaAccessWhenCoreAllowsIt() throws Exception {
        AuthFilter authFilter = requireNonNull(mock(AuthFilter.class));
        HttpServletRequest request = requireNonNull(mock(HttpServletRequest.class));
        HttpServletResponse response = requireNonNull(mock(HttpServletResponse.class));
        when(authFilter.getSecurityContext(request, false)).thenReturn(new AnonymousUserSecurityContext());

        assertTrue(MediaRequestAuthorization.authorize(authFilter, request, response));
    }

    @Test
    void bindsRtspToLoopback() {
        String config = new Go2RtcConfigBuilder("127.0.0.1", 1984).rtspListen(8554).build();

        assertTrue(config.contains("rtsp:\n  listen: \"127.0.0.1:8554\""));
    }
}

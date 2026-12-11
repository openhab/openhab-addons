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

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.*;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.util.ssl.SslContextFactory;
import org.junit.jupiter.api.Test;
import org.openhab.core.io.net.http.HttpClientFactory;
import org.openhab.core.io.rest.auth.AuthFilter;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Verifies that snapshots and WebRTC signaling are protected and RTSP is bound to loopback.
 *
 * @author Leo Siepel - Initial contribution
 */
@NonNullByDefault
class MediaAuthorizationTest {
    @Test
    void rejectsUnauthenticatedPlaybackAndSnapshotRequests() throws Exception {
        AuthFilter authFilter = mock(AuthFilter.class);
        HttpClientFactory clientFactory = mock(HttpClientFactory.class);
        when(clientFactory.createHttpClient(eq("unifiProtectPlay"), any(SslContextFactory.Client.class)))
                .thenReturn(mock(HttpClient.class));
        UnifiMediaService mediaService = mock(UnifiMediaService.class);
        PlayStreamServlet play = new PlayStreamServlet(mediaService, clientFactory, authFilter);
        ImageServlet image = new ImageServlet(mediaService, authFilter);
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.isSecure()).thenReturn(true);
        HttpServletResponse playResponse = mock(HttpServletResponse.class);
        HttpServletResponse imageResponse = mock(HttpServletResponse.class);

        play.doPost(request, playResponse);
        image.doGet(request, imageResponse);

        verify(playResponse).setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        verify(imageResponse).setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        verifyNoInteractions(mediaService);
    }

    @Test
    void bindsRtspToLoopback() {
        String config = new Go2RtcConfigBuilder("127.0.0.1", 1984).rtspListen(8554).build();

        assertTrue(config.contains("rtsp:\n  listen: \"127.0.0.1:8554\""));
    }
}

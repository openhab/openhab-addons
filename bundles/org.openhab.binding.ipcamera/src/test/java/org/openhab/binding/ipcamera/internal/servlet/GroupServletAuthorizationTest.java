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
package org.openhab.binding.ipcamera.internal.servlet;

import static java.util.Objects.requireNonNull;
import static org.mockito.Mockito.*;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.openhab.binding.ipcamera.internal.GroupConfig;
import org.openhab.binding.ipcamera.internal.handler.IpCameraGroupHandler;
import org.openhab.core.auth.Role;
import org.openhab.core.io.rest.auth.AuthFilter;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingUID;
import org.ops4j.pax.web.service.http.HttpService;

import jakarta.servlet.ServletOutputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.ws.rs.core.SecurityContext;

/**
 * Verifies authorization for group media requests.
 *
 * @author Leo Siepel - Initial contribution
 */
@NonNullByDefault
class GroupServletAuthorizationTest {
    private final IpCameraGroupHandler handler = requireNonNull(mock(IpCameraGroupHandler.class));
    private final AuthFilter authFilter = requireNonNull(mock(AuthFilter.class));
    private final GroupConfig config = requireNonNull(mock(GroupConfig.class));
    private final HttpService httpService = requireNonNull(mock(HttpService.class));

    @BeforeEach
    void configureHandler() {
        Thing thing = requireNonNull(mock(Thing.class));
        when(thing.getUID()).thenReturn(new ThingUID("ipcamera:group:front-door"));
        when(handler.getThing()).thenReturn(thing);
        handler.groupConfig = config;
        handler.hlsTurnedOn = true;
    }

    @ParameterizedTest
    @ValueSource(strings = { "Authorization", "X-OPENHAB-TOKEN" })
    void rejectsCredentialsOverHttp(String header) throws Exception {
        when(config.getIpWhitelist()).thenReturn("DISABLE");
        GroupServlet servlet = new GroupServlet(handler, httpService, authFilter);
        HttpServletRequest request = request("/ipcamera.m3u8");
        when(request.getHeader(header)).thenReturn("test-credential");
        HttpServletResponse response = requireNonNull(mock(HttpServletResponse.class));

        servlet.doGet(request, response);

        verify(response).setStatus(HttpServletResponse.SC_FORBIDDEN);
        verify(response, never()).setHeader(eq("WWW-Authenticate"), anyString());
        verifyNoInteractions(authFilter);
        verify(handler, never()).getPlayList();
    }

    @Test
    void rejectsMediaOutsideTheIpWhitelist() throws Exception {
        when(config.getIpWhitelist()).thenReturn("(192.0.2.10)");
        GroupServlet servlet = new GroupServlet(handler, httpService, authFilter);
        HttpServletRequest request = request("/ipcamera.m3u8");
        when(request.isSecure()).thenReturn(true);
        when(request.getRemoteAddr()).thenReturn("192.0.2.20");
        HttpServletResponse response = requireNonNull(mock(HttpServletResponse.class));

        servlet.doGet(request, response);

        verify(response).setStatus(HttpServletResponse.SC_FORBIDDEN);
        verifyNoInteractions(authFilter);
        verify(handler, never()).getPlayList();
    }

    @ParameterizedTest
    @ValueSource(strings = { "/ipcamera.m3u8", "/1test.ts" })
    void requiresAuthenticationForThePlaylistAndItsSegments(String path) throws Exception {
        when(config.getIpWhitelist()).thenReturn("DISABLE");
        GroupServlet servlet = new GroupServlet(handler, httpService, authFilter);
        HttpServletRequest request = request(path);
        when(request.isSecure()).thenReturn(true);
        HttpServletResponse response = requireNonNull(mock(HttpServletResponse.class));

        servlet.doGet(request, response);

        verify(response).setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        verify(handler, never()).getPlayList();
        verify(handler, never()).getOutputFolder(anyInt());
    }

    @Test
    void servesThePlaylistAndItsSegmentsToAnAuthenticatedUser(@TempDir Path tempDir) throws Exception {
        when(config.getIpWhitelist()).thenReturn("(192.0.2.10)");
        when(handler.getPlayList()).thenReturn("#EXTM3U\n1test.ts\n");
        when(handler.getOutputFolder(1)).thenReturn(tempDir + File.separator);
        Files.write(tempDir.resolve("test.ts"), new byte[] { 1, 2, 3 });
        GroupServlet servlet = new GroupServlet(handler, httpService, authFilter);
        SecurityContext context = requireNonNull(mock(SecurityContext.class));
        when(context.isUserInRole(Role.USER)).thenReturn(true);

        HttpServletResponse playlist = getAuthenticatedMedia(servlet, context, "/ipcamera.m3u8");
        HttpServletResponse segment = getAuthenticatedMedia(servlet, context, "/1test.ts");

        verify(playlist).setContentType("application/x-mpegURL");
        verify(segment).setContentType("video/MP2T");
        verify(playlist).getOutputStream();
        verify(segment).getOutputStream();
    }

    private HttpServletResponse getAuthenticatedMedia(GroupServlet servlet, SecurityContext context, String path)
            throws Exception {
        HttpServletRequest request = request(path);
        when(request.isSecure()).thenReturn(true);
        when(request.getRemoteAddr()).thenReturn("192.0.2.10");
        when(request.getHeader("Authorization")).thenReturn("Bearer test-credential");
        when(authFilter.getSecurityContext(request, false)).thenReturn(context);
        HttpServletResponse response = requireNonNull(mock(HttpServletResponse.class));
        when(response.getOutputStream()).thenReturn(mock(ServletOutputStream.class));

        servlet.doGet(request, response);
        return response;
    }

    private static HttpServletRequest request(String path) {
        HttpServletRequest request = requireNonNull(mock(HttpServletRequest.class));
        when(request.getPathInfo()).thenReturn(path);
        return request;
    }
}
